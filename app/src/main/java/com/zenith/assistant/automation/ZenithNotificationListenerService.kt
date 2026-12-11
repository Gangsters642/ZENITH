package com.zenith.assistant.automation

import android.app.Notification
import android.service.notification.NotificationListenerService
import com.zenith.assistant.automation.NotificationReplyBridge

class ZenithNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        NotificationReplyBridge.isListenerConnected = true
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        NotificationReplyBridge.isListenerConnected = false
        NotificationReplyBridge.clearAll()
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun getCurrentNotifications(limit: Int = 20): List<ActiveNotificationItem> {
        val active = runCatching { activeNotifications }.getOrNull() ?: return emptyList()
        return active.take(limit).mapNotNull { sbn ->
            val extras = sbn.notification?.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            if (title.isEmpty() && text.isEmpty()) return@mapNotNull null
            ActiveNotificationItem(
                key = sbn.key,
                packageName = sbn.packageName,
                title = title.take(80),
                text = text.take(180),
                postTime = sbn.postTime
            )
        }
    }

    fun dismissByKey(key: String): Boolean {
        return runCatching {
            cancelNotification(key)
            true
        }.getOrDefault(false)
    }

    companion object {
        @Volatile
        var instance: ZenithNotificationListenerService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
