"""Unit tests for persistent DEMO controller start/pause/stop state."""
import unittest

from backend.automation_control import (
    read_automation_state, write_automation_state,
    read_ai_state, write_ai_state,
)


class MemoryStorage:
    def __init__(self, data=None):
        self.data = data if data is not None else {}
        self.alarm = None

    async def get(self, key):
        return self.data.get(key)

    async def put(self, key, value):
        self.data[key] = dict(value)

    def setAlarm(self, timestamp):
        self.alarm = timestamp

    async def getAlarm(self):
        return self.alarm


class Journal:
    def __init__(self, storage):
        self.ctx = type("Context", (), {"storage": storage})()


class AutomationControlTests(unittest.IsolatedAsyncioTestCase):
    async def test_missing_state_defaults_to_paused_and_locked(self):
        state = await read_automation_state(Journal(MemoryStorage()))
        self.assertEqual(state["state"], "PAUSED")
        self.assertFalse(state["execution_enabled"])
        self.assertFalse(state["order_submission_enabled"])

    async def test_start_requires_explicit_demo_authorization(self):
        with self.assertRaises(ValueError):
            await write_automation_state(Journal(MemoryStorage()), "start")
    
    async def test_start_persists_running_and_schedules_durable_alarm(self):
        storage = MemoryStorage()
        journal = Journal(storage)
        started = await write_automation_state(
            journal, "start", execution_authorized=True,
        )
        recovered = await read_automation_state(Journal(storage))
        self.assertEqual(recovered, started)
        self.assertEqual(recovered["state"], "RUNNING")
        self.assertTrue(recovered["execution_enabled"])
        self.assertTrue(recovered["order_submission_enabled"])
        self.assertIsNotNone(storage.alarm)

    async def test_pause_persists_and_disables_new_orders(self):
        storage = MemoryStorage()
        journal = Journal(storage)
        await write_automation_state(journal, "start", execution_authorized=True)
        paused = await write_automation_state(journal, "pause")
        self.assertEqual(paused["state"], "PAUSED")
        self.assertFalse(paused["execution_enabled"])
        self.assertFalse(paused["order_submission_enabled"])

    async def test_stop_persists_distinct_stopped_state(self):
        storage = MemoryStorage()
        journal = Journal(storage)
        await write_automation_state(journal, "start", execution_authorized=True)
        stopped = await write_automation_state(journal, "stop")
        recovered = await read_automation_state(Journal(storage))
        self.assertEqual(stopped["state"], "STOPPED")
        self.assertEqual(recovered, stopped)
        self.assertFalse(recovered["execution_enabled"])
        self.assertFalse(recovered["order_submission_enabled"])

    async def test_ai_control_is_independent_from_rule_based_control(self):
        storage = MemoryStorage()
        journal = Journal(storage)
        self.assertEqual((await read_automation_state(journal))["state"], "PAUSED")
        self.assertEqual((await read_ai_state(journal))["state"], "STOPPED")
        await write_automation_state(journal, "start", execution_authorized=True)
        await write_ai_state(journal, "start", execution_authorized=True)
        self.assertEqual((await read_automation_state(journal))["state"], "RUNNING")
        self.assertEqual((await read_ai_state(journal))["state"], "RUNNING")
        await write_ai_state(journal, "stop")
        self.assertEqual((await read_ai_state(journal))["state"], "STOPPED")
        self.assertEqual((await read_automation_state(journal))["state"], "RUNNING")

    async def test_legacy_start_requested_is_recovered_paused(self):
        storage = MemoryStorage({"isaac_automation_control_v1": {
            "state": "START_REQUESTED", "revision": 4, "updated_at_ms": 123,
            "execution_enabled": False, "order_submission_enabled": False,
        }})
        state = await read_automation_state(Journal(storage))
        self.assertEqual(state["state"], "PAUSED")
        self.assertTrue(state["state_recovered_fail_closed"])
        self.assertFalse(state["execution_enabled"])

    async def test_invalid_action_is_rejected_without_state_change(self):
        journal = Journal(MemoryStorage())
        before = await read_automation_state(journal)
        with self.assertRaises(ValueError):
            await write_automation_state(journal, "execute")
        self.assertEqual(await read_automation_state(journal), before)

    async def test_malformed_running_state_fails_closed(self):
        storage = MemoryStorage({"isaac_automation_control_v1": {
            "state": "RUNNING", "revision": 9, "updated_at_ms": 123,
            "execution_enabled": False, "order_submission_enabled": True,
        }})
        state = await read_automation_state(Journal(storage))
        self.assertEqual(state["state"], "PAUSED")
        self.assertTrue(state["state_recovered_fail_closed"])
        self.assertFalse(state["order_submission_enabled"])


if __name__ == "__main__":
    unittest.main()
