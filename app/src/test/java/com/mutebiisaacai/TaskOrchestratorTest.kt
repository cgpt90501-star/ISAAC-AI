package com.mutebi.isaacai

import org.junit.Assert.*
import org.junit.Test

class TaskOrchestratorTest {
    @Test fun goalIsPreservedAcrossPauseAndResume() {
        val task = TaskOrchestrator()
        val started = task.start("Find a BMW video and play it")
        task.pause()
        assertEquals(started.goal, task.current()?.goal)
        assertTrue(task.resume())
        assertEquals(GoalTaskStatus.ACTIVE, task.current()?.status)
    }

    @Test fun sameFailedActionOnSameScreenIsBlocked() {
        val task = TaskOrchestrator()
        task.start("Find a funny video")
        task.record("CLICK:Search", "YouTube home screen", false, "No matching node")
        assertFalse(task.canAttempt("CLICK:Search", "YouTube home screen"))
    }

    @Test fun changedScreenAllowsReevaluation() {
        val task = TaskOrchestrator()
        task.start("Find a funny video")
        task.record("CLICK:Search", "YouTube home screen", false)
        assertTrue(task.canAttempt("CLICK:Search", "YouTube search overlay"))
    }

    @Test fun successfulActionCanBeRepeatedOnlyAfterNewPlannerChoice() {
        val task = TaskOrchestrator()
        task.start("Open YouTube")
        task.record("OPEN_APP:YouTube", "Launcher", true)
        assertTrue(task.canAttempt("OPEN_APP:YouTube", "Launcher"))
    }

    @Test fun stopAndCompletionHaveDistinctStates() {
        val task = TaskOrchestrator()
        task.start("Test")
        task.complete()
        assertEquals(GoalTaskStatus.COMPLETED, task.current()?.status)
        task.cancel()
        assertEquals(GoalTaskStatus.COMPLETED, task.current()?.status)
    }
}
