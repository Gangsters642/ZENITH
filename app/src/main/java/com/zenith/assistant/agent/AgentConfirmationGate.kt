package com.zenith.assistant.agent

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class ActionRisk {
    LOW,
    MEDIUM,
    HIGH,
    DESTRUCTIVE
}

data class PendingConfirmation(
    val token: String,
    val actionName: String,
    val summary: String,
    val risk: ActionRisk,
    val createdAtMs: Long,
    val expiresAtMs: Long
)

sealed class ConfirmationDecision {
    data object Approved : ConfirmationDecision()
    data class NeedsConfirmation(
        val token: String,
        val promptMessage: String,
        val risk: ActionRisk
    ) : ConfirmationDecision()
}

/**
 * Enforces real programmatic confirmation for sensitive/destructive actions.
 * One-time tokens expire after 120s and prevent duplicate execution.
 */
object AgentConfirmationGate {
    private const val TOKEN_TTL_MS = 120_000L
    private val pendingByToken = ConcurrentHashMap<String, PendingConfirmation>()

    fun requireOrConsume(
        actionName: String,
        summary: String,
        risk: ActionRisk,
        providedToken: String?
    ): ConfirmationDecision {
        purgeExpired()

        val cleanedToken = providedToken?.trim().orEmpty()
        if (cleanedToken.isNotEmpty()) {
            val match = pendingByToken[cleanedToken]
            if (match != null && match.actionName == actionName && System.currentTimeMillis() <= match.expiresAtMs) {
                pendingByToken.remove(cleanedToken)
                return ConfirmationDecision.Approved
            }
        }

        val token = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
        val now = System.currentTimeMillis()
        val pending = PendingConfirmation(
            token = token,
            actionName = actionName,
            summary = summary,
            risk = risk,
            createdAtMs = now,
            expiresAtMs = now + TOKEN_TTL_MS
        )
        pendingByToken[token] = pending
        AgentTaskStateTracker.requireConfirmation(summary)

        val msg = "CONFIRMATION REQUIRED [$risk]: $summary. " +
            "Ask the user for explicit approval first. ONLY after the user confirms, re-call $actionName with confirmationToken=\"$token\"."
        return ConfirmationDecision.NeedsConfirmation(token, msg, risk)
    }

    fun listPending(): List<PendingConfirmation> {
        purgeExpired()
        return pendingByToken.values.sortedByDescending { it.createdAtMs }
    }

    fun cancelAll() {
        pendingByToken.clear()
    }

    private fun purgeExpired() {
        val now = System.currentTimeMillis()
        pendingByToken.entries.removeIf { it.value.expiresAtMs < now }
    }
}
