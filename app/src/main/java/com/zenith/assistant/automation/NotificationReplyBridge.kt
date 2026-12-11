package com.zenith.assistant.automation

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.zenith.assistant.agent.ActionRisk
import com.zenith.assistant.agent.AgentConfirmationGate
import com.zenith.assistant.agent.ConfirmationDecision
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class ReplyableNotificationInfo(
    val key: String,
    val packageName: String,
    val sender: String,
    val preview: String,
    val action: Notification.Action,
    val remoteInputs: Array<RemoteInput>
)

/**
 * Stores currently active reply-capable notifications received by NotificationListenerService
 * and executes direct replies via Android RemoteInput PendingIntent when permitted and confirmed.
 */
object NotificationReplyBridge {
    @Volatile
    var isListenerConnected: Boolean = false

    private val activeReplyable = ConcurrentHashMap<String, ReplyableNotificationInfo>()

    fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val n = sbn.notification ?: return
        val action = findReplyAction(n) ?: return
        val inputs = action.remoteInputs ?: return
        if (inputs.isEmpty()) return

        val extras = n.extras
        val sender = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (sender.isEmpty() && text.isEmpty()) return

        activeReplyable[sbn.key] = ReplyableNotificationInfo(
            key = sbn.key,
            packageName = sbn.packageName.orEmpty(),
            sender = sender,
            preview = text.take(140),
            action = action,
            remoteInputs = inputs
        )
    }

    fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        activeReplyable.remove(sbn.key)
    }

    fun clearAll() {
        activeReplyable.clear()
    }

    fun listReplyableJson(): JSONArray {
        val arr = JSONArray()
        activeReplyable.values.forEach { item ->
            arr.put(JSONObject().apply {
                put("key", item.key)
                put("packageName", item.packageName)
                put("sender", item.sender)
                put("preview", item.preview)
            })
        }
        return arr
    }

    fun replyToNotification(
        context: Context,
        senderOrKey: String,
        replyText: String,
        confirmationToken: String?
    ): AutomationActionResult {
        if (!isListenerConnected && activeReplyable.isEmpty()) {
            return AutomationActionResult(
                success = false,
                requiresPermission = true,
                message = "Notification Listener is not connected or no reply-capable notification is cached. Enable Notification Access for ZENITH."
            )
        }
        val query = senderOrKey.trim()
        val msgText = replyText.trim()
        if (query.isEmpty() || msgText.isEmpty()) {
            return AutomationActionResult(false, message = "Both senderOrKey and replyText are required.")
        }

        val matches = activeReplyable.values.filter {
            it.key == query || it.sender.contains(query, ignoreCase = true)
        }
        if (matches.isEmpty()) {
            return AutomationActionResult(
                success = false,
                message = "No active reply-capable notification found for \"$query\"."
            )
        }
        if (matches.size > 1) {
            val names = matches.joinToString(", ") { "${it.sender} (${it.packageName})" }
            return AutomationActionResult(
                success = false,
                message = "Ambiguous notification target \"$query\". Matches: $names. Ask user which one to reply to."
            )
        }

        val target = matches.first()
        val summary = "Send direct notification reply to ${target.sender} (${target.packageName}): \"$msgText\""
        when (val decision = AgentConfirmationGate.requireOrConsume("reply_to_notification", summary, ActionRisk.HIGH, confirmationToken)) {
            is ConfirmationDecision.NeedsConfirmation -> {
                return AutomationActionResult(
                    success = false,
                    message = decision.promptMessage
                )
            }
            ConfirmationDecision.Approved -> Unit
        }

        return runCatching {
            val fillIn = Intent()
            val bundle = Bundle()
            for (input in target.remoteInputs) {
                bundle.putCharSequence(input.resultKey, msgText)
            }
            RemoteInput.addResultsToIntent(target.remoteInputs, fillIn, bundle)
            target.action.actionIntent.send(context, 0, fillIn)
            AutomationActionResult(
                success = true,
                message = "Dispatched RemoteInput reply to ${target.sender}: \"$msgText\"."
            )
        }.getOrElse { err ->
            AutomationActionResult(
                success = false,
                message = "Direct notification reply failed (target app may have dismissed or restricted it): ${err.localizedMessage}"
            )
        }
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        notification.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }?.let { return it }
        return Notification.WearableExtender(notification).actions
            ?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
    }
}
