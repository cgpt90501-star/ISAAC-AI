"""Unit tests for persistent fail-closed automation intent controls."""
import unittest

from backend.automation_control import read_automation_state, write_automation_state


class MemoryStorage:
    def __init__(self, data=None):
        self.data = data if data is not None else {}

    async def get(self, key):
        return self.data.get(key)

    async def put(self, key, value):
        self.data[key] = dict(value)


class Journal:
    def __init__(self, storage):
        self.ctx = type("Context", (), {"storage": storage})()


class AutomationControlTests(unittest.IsolatedAsyncioTestCase):
    async def test_missing_state_defaults_to_paused_and_locked(self):
        journal = Journal(MemoryStorage())
        state = await read_automation_state(journal)
        self.assertEqual(state["state"], "PAUSED")
        self.assertFalse(state["execution_enabled"])
        self.assertFalse(state["order_submission_enabled"])

    async def test_start_is_persisted_but_never_enables_execution(self):
        storage = MemoryStorage()
        first_instance = Journal(storage)
        started = await write_automation_state(first_instance, "start")
        restarted_instance = Journal(storage)
        recovered = await read_automation_state(restarted_instance)
        self.assertEqual(recovered, started)
        self.assertEqual(recovered["state"], "START_REQUESTED")
        self.assertFalse(recovered["execution_enabled"])
        self.assertFalse(recovered["order_submission_enabled"])

    async def test_pause_persists_and_advances_revision(self):
        storage = MemoryStorage()
        journal = Journal(storage)
        await write_automation_state(journal, "start")
        paused = await write_automation_state(journal, "pause")
        self.assertEqual(paused["state"], "PAUSED")
        self.assertEqual(paused["revision"], 2)
        self.assertFalse(paused["execution_enabled"])

    async def test_stop_persists_distinct_stopped_state_without_enabling_execution(self):
        storage = MemoryStorage()
        journal = Journal(storage)
        await write_automation_state(journal, "start")
        stopped = await write_automation_state(journal, "stop")
        recovered = await read_automation_state(Journal(storage))
        self.assertEqual(stopped["state"], "STOPPED")
        self.assertEqual(recovered, stopped)
        self.assertFalse(recovered["execution_enabled"])
        self.assertFalse(recovered["order_submission_enabled"])

    async def test_invalid_action_is_rejected_without_state_change(self):
        storage = MemoryStorage()
        journal = Journal(storage)
        before = await read_automation_state(journal)
        with self.assertRaises(ValueError):
            await write_automation_state(journal, "execute")
        self.assertEqual(await read_automation_state(journal), before)

    async def test_malformed_persisted_state_fails_closed(self):
        storage = MemoryStorage({"isaac_automation_control_v1": {
            "state": "RUNNING", "revision": 9, "updated_at_ms": 123,
            "execution_enabled": True, "order_submission_enabled": True,
        }})
        state = await read_automation_state(Journal(storage))
        self.assertEqual(state["state"], "PAUSED")
        self.assertTrue(state["state_recovered_fail_closed"])
        self.assertFalse(state["execution_enabled"])
        self.assertFalse(state["order_submission_enabled"])


if __name__ == "__main__":
    unittest.main()
