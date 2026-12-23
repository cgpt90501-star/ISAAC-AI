import asyncio
import unittest

from backend.shared_exness_cache import cached_read, clear_shared_exness_cache


class SharedExnessCacheTests(unittest.TestCase):
    def tearDown(self):
        clear_shared_exness_cache()

    def test_concurrent_reads_are_coalesced(self):
        async def scenario():
            calls = 0

            async def load():
                nonlocal calls
                calls += 1
                await asyncio.sleep(0.01)
                return {"equity": "1000"}

            results = await asyncio.gather(*[
                cached_read(("snapshot", "demo-1"), 1.0, load)
                for _ in range(8)
            ])
            self.assertEqual(calls, 1)
            self.assertEqual(len(results), 8)
            self.assertTrue(all(item == {"equity": "1000"} for item in results))

        asyncio.run(scenario())

    def test_cached_values_are_defensive_copies(self):
        async def scenario():
            calls = 0

            async def load():
                nonlocal calls
                calls += 1
                return {"positions": [{"id": "1"}]}

            first = await cached_read(("positions", "demo-1"), 1.0, load)
            first["positions"][0]["id"] = "tampered"
            second = await cached_read(("positions", "demo-1"), 1.0, load)
            self.assertEqual(calls, 1)
            self.assertEqual(second["positions"][0]["id"], "1")

        asyncio.run(scenario())

    def test_expired_entry_is_refetched(self):
        async def scenario():
            calls = 0

            async def load():
                nonlocal calls
                calls += 1
                return calls

            self.assertEqual(await cached_read(("short",), 0.0, load), 1)
            self.assertEqual(await cached_read(("short",), 0.0, load), 2)

        asyncio.run(scenario())


    def test_rate_limit_enters_local_cooldown_without_retrying(self):
        async def scenario():
            class RateLimited(Exception):
                http_status = 429

            calls = 0

            async def load():
                nonlocal calls
                calls += 1
                raise RateLimited("too many requests")

            with self.assertRaises(RateLimited):
                await cached_read(("rate-limit",), 1.0, load)
            with self.assertRaises(RuntimeError):
                await cached_read(("rate-limit",), 1.0, load)
            self.assertEqual(calls, 1)

        asyncio.run(scenario())

if __name__ == "__main__":
    unittest.main()
