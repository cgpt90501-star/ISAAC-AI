
package com.mutebi.isaacai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MUTEBI ISAAC AI - HANDS
 *
 * BRAIN THINKS.
 * HANDS EXECUTES.
 * MAIN ACTIVITY CONNECTS TO ANDROID.
 *
 * Hands never makes independent decisions.
 * Hands executes BrainDecision.actions.
 *
 * Features:
 * - Direct BrainDecision support
 * - Sequential action execution
 * - Stop and cancellation support
 * - Confirmation protection
 * - Action parsing
 * - Execution progress
 * - Error handling
 * - Execution result reporting
 */

enum class HandsResult {
    DONE,
    NEED_CONFIRMATION,
    FAILED,
    STOPPED
}

data class HandsAction(
    val name: String,
    val target: String = "",
    val extra: String = ""
)

data class HandsOutcome(
    val result: HandsResult,
    val message: String,
    /**
     * DONE is accepted only when Eyes has checked the resulting phone state.
     * Dispatching a tap or launch request alone is not completion evidence.
     */
    val eyesVerified: Boolean = false,
    val evidence: String = ""
)

/**
 * MainActivity supplies the real Android operations.
 *
 * Hands calls this executor.
 * MainActivity performs the actual phone operation.
 */
fun interface HandsExecutor {
    suspend fun execute(action: HandsAction): HandsOutcome
}

class Hands(
    private val executor: HandsExecutor? = null
) {

    private val stopped = AtomicBoolean(false)

    private val stateLock = Any()

    @Volatile
    private var activeJob: Job? = null

    /**
     * Immediately stop current execution.
     */
    fun stop() {
        val job: Job?

        synchronized(stateLock) {
            stopped.set(true)
            job = activeJob
        }

        job?.cancel(
            CancellationException("Stopped by user.")
        )
    }

    /**
     * Reset the stop state.
     *
     * Do not call this while another task is running.
     */
    fun reset() {
        synchronized(stateLock) {
            if (activeJob == null) {
                stopped.set(false)
            }
        }
    }

    /**
     * Check whether Hands has been stopped.
     */
    fun isStopped(): Boolean {
        return stopped.get()
    }

    /**
     * Check whether Hands has an active task.
     */
    fun isRunning(): Boolean {
        return activeJob?.isActive == true
    }

    /**
     * MAIN BRAIN CONNECTION.
     *
     * Hands receives the complete decision
     * produced by Brain and executes its actions.
     *
     * Confirmation must be granted before
     * executing sensitive operations.
     */
    suspend fun doDecision(
        decision: BrainDecision,
        originalInstruction: String,
        confirmed: Boolean = false,
        onProgress: (String) -> Unit = {}
    ): HandsOutcome {

        if (decision.intent == BrainIntent.STOP ||
            decision.actions.any {
                normalizeAction(it) == "STOP_ALL_ACTIONS"
            }
        ) {
            stop()

            return HandsOutcome(
                HandsResult.STOPPED,
                "Brain requested that execution stop."
            )
        }

        if (!decision.understood) {
            return HandsOutcome(
                HandsResult.FAILED,
                "Brain could not understand the instruction."
            )
        }

        if (decision.requiresConfirmation && !confirmed) {
            return HandsOutcome(
                HandsResult.NEED_CONFIRMATION,
                "Confirmation required before execution."
            )
        }

        return doActions(
            actions = decision.actions,
            originalInstruction = originalInstruction,
            onProgress = onProgress
        )
    }

    /**
     * Execute actions one by one.
     *
     * This method is compatible with:
     * BrainDecision.actions
     */
    suspend fun doActions(
        actions: List<String>,
        originalInstruction: String,
        onProgress: (String) -> Unit = {}
    ): HandsOutcome {

        if (actions.isEmpty()) {
            return HandsOutcome(
                HandsResult.FAILED,
                "Brain provided no actions."
            )
        }

        val currentJob = currentCoroutineContext()[Job]

        if (currentJob == null) {
            return HandsOutcome(
                HandsResult.FAILED,
                "Execution requires a coroutine Job."
            )
        }

        synchronized(stateLock) {

            if (activeJob?.isActive == true) {
                return HandsOutcome(
                    HandsResult.FAILED,
                    "Another Hands task is already running."
                )
            }

            stopped.set(false)
            activeJob = currentJob
        }

        val verifiedEvidence = mutableListOf<String>()

        try {

            for ((index, rawAction) in actions.withIndex()) {

                currentCoroutineContext().ensureActive()

                if (stopped.get()) {
                    return HandsOutcome(
                        HandsResult.STOPPED,
                        "Stopped by user."
                    )
                }

                val action = parseAction(
                    rawAction,
                    originalInstruction
                )

                if (action.name == "STOP_ALL_ACTIONS" ||
                    action.name == "STOP"
                ) {
                    stop()

                    return HandsOutcome(
                        HandsResult.STOPPED,
                        "Execution stopped."
                    )
                }

                if (action.name == "UNKNOWN" ||
                    action.name.isBlank()
                ) {
                    return HandsOutcome(
                        HandsResult.FAILED,
                        "Unknown action: $rawAction"
                    )
                }

                onProgress(
                    "Executing ${index + 1}/${actions.size}: " +
                        "${action.name} ${action.target}".trim()
                )

                if (stopped.get()) {
                    return HandsOutcome(
                        HandsResult.STOPPED,
                        "Stopped before executing the action."
                    )
                }

                val actionExecutor = executor
                    ?: return HandsOutcome(
                        HandsResult.FAILED,
                        "HandsExecutor is not connected to MainActivity."
                    )

                val outcome = try {

                    actionExecutor.execute(action)

                } catch (e: CancellationException) {

                    if (stopped.get()) {
                        return HandsOutcome(
                            HandsResult.STOPPED,
                            "Stopped by user."
                        )
                    }

                    throw e

                } catch (e: Exception) {

                    return HandsOutcome(
                        HandsResult.FAILED,
                        "Action ${action.name} failed: " +
                            (e.localizedMessage ?: "Unknown error")
                    )
                }

                currentCoroutineContext().ensureActive()

                if (stopped.get()) {
                    return HandsOutcome(
                        HandsResult.STOPPED,
                        "Stopped by user."
                    )
                }

                when (outcome.result) {

                    HandsResult.FAILED -> {
                        return outcome
                    }

                    HandsResult.NEED_CONFIRMATION -> {
                        return outcome
                    }

                    HandsResult.STOPPED -> {
                        stop()
                        return outcome
                    }

                    HandsResult.DONE -> {
                        if (!outcome.eyesVerified) {
                            return HandsOutcome(
                                HandsResult.FAILED,
                                "Eyes did not verify the result of ${action.name}; " +
                                    "the action was not marked complete."
                            )
                        }
                        verifiedEvidence.add(
                            outcome.evidence.ifBlank { "${action.name} changed the observed screen." }
                        )
                        onProgress(
                            "Verified by Eyes: ${action.name}" +
                                if (outcome.evidence.isBlank()) "" else " — ${outcome.evidence}"
                        )
                    }
                }
            }

            return HandsOutcome(
                HandsResult.DONE,
                "All Brain instructions were executed and verified by Eyes.",
                eyesVerified = verifiedEvidence.isNotEmpty(),
                evidence = verifiedEvidence.joinToString("; ")
            )

        } catch (e: CancellationException) {

            if (stopped.get()) {
                return HandsOutcome(
                    HandsResult.STOPPED,
                    "Execution cancelled by user."
                )
            }

            throw e

        } catch (e: Exception) {

            return HandsOutcome(
                HandsResult.FAILED,
                "Hands execution error: " +
                    (e.localizedMessage ?: "Unknown error")
            )

        } finally {

            synchronized(stateLock) {
                if (activeJob === currentJob) {
                    activeJob = null
                }
            }
        }
    }

    /**
     * Convert Brain action strings into HandsAction.
     *
     * Examples:
     *
     * OPEN_APP:WhatsApp
     * SEARCH:Google
     * SEND_MESSAGE:John
     * MAKE_CALL:John
     * SCROLL:DOWN
     * TYPE_TEXT:Hello
     *
     * MainActivity receives the complete instruction
     * through extra for additional context.
     */
    private fun parseAction(
        raw: String,
        instruction: String
    ): HandsAction {

        val cleaned = raw.trim()

        if (cleaned.isBlank()) {
            return HandsAction(
                name = "UNKNOWN",
                extra = instruction
            )
        }

        val parts = cleaned.split(
            ":",
            limit = 2
        )

        val name = normalizeAction(
            parts.first()
        )

        val explicitTarget = parts
            .getOrNull(1)
            ?.trim()
            .orEmpty()

        val target = if (explicitTarget.isNotBlank()) {
            explicitTarget
        } else {
            extractTarget(name, instruction)
        }

        return HandsAction(
            name = name,
            target = target,
            extra = instruction
        )
    }

    private fun extractAppTarget(instruction: String): String {
        val match = Regex(
            """(?i)\\b(?:open|launch|start|go\\s+to|switch\\s+to)\\s+(?:the\\s+)?(.+?)(?=\\s+(?:and|then|to|for|with)\\b|[,!?\\.]|$)"""
        ).find(instruction)?.groupValues?.getOrNull(1)?.trim()

        if (match.isNullOrBlank()) return instruction

        return match
            .removeSuffix(" app")
            .removeSuffix(" application")
            .removeSuffix(" browser")
            .trim()
            .ifBlank { instruction }
    }

    /**
     * Standardize action names.
     */
    private fun normalizeAction(value: String): String {

        return value.trim()
            .uppercase()
            .replace(Regex("[\\s-]+"), "_")
    }

    /**
     * Supply context when Brain does not
     * provide an explicit action target.
     */
    private fun extractTarget(
        actionName: String,
        instruction: String
    ): String {

        return when (actionName) {

            "OPEN_APP" -> extractAppTarget(instruction)

            "CLOSE_APP",
            "SEARCH",
            "SEND_MESSAGE",
            "MAKE_CALL",
            "TYPE_TEXT",
            "SCROLL",
            "IDENTIFY_APP",
            "IDENTIFY_RECIPIENT",
            "READ_SCREEN",
            "TAKE_PHOTO",
            "SYSTEM_CONTROL",
            "POST",
            "PAYMENT",
            "DELETE",
            "TRADE",
            "MULTI_STEP_TASK" -> instruction

            else -> ""
        }
    }
}
