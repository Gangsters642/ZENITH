package com.zenith.assistant.agent

import com.zenith.assistant.web.ZenithLiveAgentBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AgentPhase(val hudTag: String) {
    IDLE(""),
    LISTENING("LISTENING"),
    THINKING("THINKING"),
    PLANNING("PLANNING"),
    EXECUTING("EXECUTING"),
    WAITING_CONFIRMATION("CONFIRMATION REQUIRED"),
    VERIFYING("VERIFYING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    CANCELLED("CANCELLED")
}

data class AgentStepRecord(
    val index: Int,
    val description: String,
    val toolName: String? = null,
    val succeeded: Boolean? = null,
    val detail: String = ""
)

data class AgentTaskState(
    val taskId: String = "",
    val originalRequest: String = "",
    val currentObjective: String = "",
    val phase: AgentPhase = AgentPhase.IDLE,
    val plannedSteps: List<String> = emptyList(),
    val completedSteps: List<AgentStepRecord> = emptyList(),
    val pendingSteps: List<String> = emptyList(),
    val currentStep: String = "",
    val errors: List<String> = emptyList(),
    val retryCount: Int = 0,
    val cancelled: Boolean = false,
    val verified: Boolean = false,
    val finalOutcome: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("taskId", taskId)
        put("originalRequest", originalRequest)
        put("currentObjective", currentObjective)
        put("phase", phase.name)
        put("currentStep", currentStep)
        put("plannedSteps", JSONArray(plannedSteps))
        put("pendingSteps", JSONArray(pendingSteps))
        put("completedCount", completedSteps.size)
        put("errors", JSONArray(errors))
        put("retryCount", retryCount)
        put("cancelled", cancelled)
        put("verified", verified)
        put("finalOutcome", finalOutcome)
    }
}

object AgentTaskStateTracker {
    private val _state = MutableStateFlow(AgentTaskState())
    val state: StateFlow<AgentTaskState> = _state.asStateFlow()

    fun startTask(request: String, objective: String = request): String {
        val id = UUID.randomUUID().toString().take(8)
        _state.value = AgentTaskState(
            taskId = id,
            originalRequest = request,
            currentObjective = objective,
            phase = AgentPhase.THINKING,
            currentStep = "Understanding request",
            updatedAtMs = System.currentTimeMillis()
        )
        ZenithLiveAgentBus.setHudStream(AgentPhase.THINKING.hudTag, request.take(72), isLiveStream = false)
        return id
    }

    fun setPlan(objective: String, steps: List<String>) {
        _state.update {
            it.copy(
                currentObjective = objective.ifBlank { it.currentObjective },
                phase = AgentPhase.PLANNING,
                plannedSteps = steps,
                pendingSteps = steps,
                currentStep = steps.firstOrNull().orEmpty(),
                updatedAtMs = System.currentTimeMillis()
            )
        }
        val label = steps.firstOrNull() ?: objective
        ZenithLiveAgentBus.setHudStream(AgentPhase.PLANNING.hudTag, label.take(72), isLiveStream = false)
    }

    fun setPhase(phase: AgentPhase, detail: String = "") {
        _state.update {
            it.copy(
                phase = phase,
                currentStep = detail.ifBlank { it.currentStep },
                cancelled = it.cancelled || phase == AgentPhase.CANCELLED,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        if (phase == AgentPhase.IDLE) {
            ZenithLiveAgentBus.clearHud()
        } else if (detail.isNotBlank()) {
            ZenithLiveAgentBus.setHudStream(phase.hudTag, detail, isLiveStream = (phase == AgentPhase.LISTENING))
        }
    }

    fun recordToolStep(toolName: String, description: String, succeeded: Boolean, detail: String) {
        _state.update { cur ->
            val record = AgentStepRecord(
                index = cur.completedSteps.size + 1,
                description = description,
                toolName = toolName,
                succeeded = succeeded,
                detail = detail.take(180)
            )
            val remaining = if (cur.pendingSteps.isNotEmpty()) cur.pendingSteps.drop(1) else emptyList()
            cur.copy(
                phase = if (succeeded) AgentPhase.VERIFYING else AgentPhase.EXECUTING,
                completedSteps = (cur.completedSteps + record).takeLast(20),
                pendingSteps = remaining,
                errors = if (!succeeded) (cur.errors + "$toolName: $detail").takeLast(10) else cur.errors,
                retryCount = if (!succeeded) cur.retryCount + 1 else cur.retryCount,
                currentStep = detail.take(80),
                updatedAtMs = System.currentTimeMillis()
            )
        }
        ZenithLiveAgentBus.setHudStream(
            if (succeeded) AgentPhase.VERIFYING.hudTag else AgentPhase.EXECUTING.hudTag,
            detail.take(76),
            isLiveStream = false
        )
    }

    fun requireConfirmation(summary: String) {
        setPhase(AgentPhase.WAITING_CONFIRMATION, summary)
    }

    fun complete(outcome: String, verified: Boolean = true) {
        _state.update {
            it.copy(
                phase = AgentPhase.COMPLETED,
                verified = verified,
                pendingSteps = emptyList(),
                finalOutcome = outcome,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        ZenithLiveAgentBus.setHudStream(AgentPhase.COMPLETED.hudTag, outcome, isLiveStream = false)
    }

    fun fail(reason: String) {
        _state.update {
            it.copy(
                phase = AgentPhase.FAILED,
                errors = (it.errors + reason).takeLast(10),
                finalOutcome = reason,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        ZenithLiveAgentBus.setHudStream(AgentPhase.FAILED.hudTag, reason, isLiveStream = false)
    }

    fun cancel(reason: String = "Task cancelled by user.") {
        _state.update {
            it.copy(
                phase = AgentPhase.CANCELLED,
                cancelled = true,
                finalOutcome = reason,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        ZenithLiveAgentBus.setHudStream(AgentPhase.CANCELLED.hudTag, reason, isLiveStream = false)
    }
}
