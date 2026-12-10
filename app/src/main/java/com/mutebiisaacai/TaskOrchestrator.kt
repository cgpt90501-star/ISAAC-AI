package com.mutebi.isaacai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.io.File

enum class GoalTaskStatus { ACTIVE, PAUSED, COMPLETED, CANCELLED }

data class TaskActionRecord(
    val action: String,
    val screenFingerprint: String,
    val succeeded: Boolean,
    val detail: String
)

data class GoalTaskSnapshot(
    val id: String,
    val goal: String,
    val status: GoalTaskStatus,
    val history: List<TaskActionRecord>
)

/**
 * Keeps the user's objective separate from transient Android actions.
 * A failed action is not retried against the same screen without a changed
 * strategy or new screen evidence.
 */
class TaskOrchestrator(private val store: TaskCheckpointStore? = null) {
    private var snapshot: GoalTaskSnapshot? = null

    @Synchronized
    fun start(goal: String): GoalTaskSnapshot {
        require(goal.isNotBlank()) { "A task goal cannot be blank." }
        return GoalTaskSnapshot(
            id = UUID.randomUUID().toString(),
            goal = goal.trim(),
            status = GoalTaskStatus.ACTIVE,
            history = emptyList()
        ).also {
            snapshot = it
            persist()
            store?.appendEvent("TASK_STARTED", it.goal, detail = "A new adaptive task checkpoint was created.")
        }
    }

    @Synchronized
    fun restore(): GoalTaskSnapshot? {
        snapshot = store?.load()
        return snapshot
    }

    @Synchronized
    fun current(): GoalTaskSnapshot? = snapshot

    @Synchronized
    fun canAttempt(action: String, screenText: String): Boolean {
        val current = snapshot ?: return false
        if (current.status != GoalTaskStatus.ACTIVE || action.isBlank()) return false
        val actionKey = normalize(action)
        val screenKey = fingerprint(screenText)
        val lastAttempt = current.history.lastOrNull {
            normalize(it.action) == actionKey &&
                it.screenFingerprint == screenKey
        }
        return lastAttempt == null
    }

    @Synchronized
    fun record(action: String, screenText: String, succeeded: Boolean, detail: String = "") {
        val current = snapshot ?: return
        val record = TaskActionRecord(
            action = action.trim(),
            screenFingerprint = fingerprint(screenText),
            succeeded = succeeded,
            detail = detail.take(500)
        )
        snapshot = current.copy(history = (current.history + record).takeLast(MAX_HISTORY))
        persist()
        store?.appendEvent(
            event = if (succeeded) "ACTION_SUCCEEDED" else "ACTION_FAILED",
            goal = current.goal,
            action = record.action,
            detail = record.detail
        )
    }

    @Synchronized
    fun pause() = updateStatus(GoalTaskStatus.PAUSED)

    @Synchronized
    fun resume(): Boolean {
        val current = snapshot ?: return false
        if (current.status != GoalTaskStatus.PAUSED) return false
        snapshot = current.copy(status = GoalTaskStatus.ACTIVE)
        persist()
        store?.appendEvent("TASK_RESUMED", current.goal, detail = "The saved goal was resumed.")
        return true
    }

    @Synchronized
    fun complete() = updateStatus(GoalTaskStatus.COMPLETED)

    @Synchronized
    fun cancel() = updateStatus(GoalTaskStatus.CANCELLED)

    @Synchronized
    fun clear() {
        val previous = snapshot
        snapshot = null
        store?.clear()
        previous?.let { store?.appendEvent("TASK_CHECKPOINT_CLEARED", it.goal) }
    }

    private fun updateStatus(status: GoalTaskStatus) {
        val current = snapshot ?: return
        if (current.status == GoalTaskStatus.COMPLETED ||
            current.status == GoalTaskStatus.CANCELLED
        ) return
        snapshot = current.copy(status = status)
        persist()
        store?.appendEvent("TASK_${status.name}", current.goal, detail = "Task status changed to ${status.name}.")
    }

    private fun persist() {
        snapshot?.let { store?.save(it) }
    }

    private fun fingerprint(value: String): String =
        normalize(value).take(1200).hashCode().toString()

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("\\s+"), " ").trim()

    companion object { private const val MAX_HISTORY = 40 }
}

/** Small SharedPreferences checkpoint store; no screen contents beyond bounded history are retained. */
class TaskCheckpointStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext
        .getSharedPreferences("isaac_task_checkpoint_v1", Context.MODE_PRIVATE)

    fun save(snapshot: GoalTaskSnapshot) {
        val history = JSONArray()
        snapshot.history.forEach { item ->
            history.put(
                JSONObject()
                    .put("action", item.action)
                    .put("screen", item.screenFingerprint)
                    .put("succeeded", item.succeeded)
                    .put("detail", item.detail)
            )
        }
        val json = JSONObject()
            .put("id", snapshot.id)
            .put("goal", snapshot.goal)
            .put("status", snapshot.status.name)
            .put("history", history)
        // Checkpoints are small and must survive activity/process termination.
        preferences.edit().putString(KEY, json.toString()).commit()
    }

    fun load(): GoalTaskSnapshot? {
        val raw = preferences.getString(KEY, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val entries = json.optJSONArray("history") ?: JSONArray()
            val history = buildList {
                for (index in 0 until entries.length()) {
                    val item = entries.optJSONObject(index) ?: continue
                    add(
                        TaskActionRecord(
                            action = item.optString("action"),
                            screenFingerprint = item.optString("screen"),
                            succeeded = item.optBoolean("succeeded"),
                            detail = item.optString("detail")
                        )
                    )
                }
            }
            GoalTaskSnapshot(
                id = json.getString("id"),
                goal = json.getString("goal"),
                status = GoalTaskStatus.valueOf(json.getString("status")),
                history = history
            )
        }.getOrNull()
    }

    fun clear() { preferences.edit().remove(KEY).commit() }

    fun appendEvent(
        event: String,
        goal: String,
        action: String = "",
        detail: String = ""
    ) {
        try {
            val record = JSONObject()
                .put("timestamp_ms", System.currentTimeMillis())
                .put("event", event.take(80))
                .put("goal", redact(goal).take(300))
                .put("action", redact(action).take(180))
                .put("detail", redact(detail).take(500))
            File(appContext.filesDir, "message_reader_diagnostics.jsonl")
                .appendText(record.toString() + "\n")
        } catch (_: Exception) {
            // Diagnostic logging must never interrupt task execution.
        }
    }

    private fun redact(value: String): String = value.replace(
        Regex("(?i)(password|passcode|one[- ]time code|verification code|otp)\\s*[:=]?\\s*[^\\s,;]+"),
        "$1=[redacted]"
    )

    companion object { private const val KEY = "active_task" }
}
