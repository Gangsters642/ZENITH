package com.zenith.assistant.automation

import android.content.Context
import android.content.Intent
import android.net.Uri

interface DirectCommsGateway {
    fun dialNumber(phoneNumber: String): AutomationActionResult
    fun draftSms(phoneNumber: String, message: String): AutomationActionResult
    fun draftWhatsApp(phoneNumber: String, message: String): AutomationActionResult
}

class DirectCommsController(private val appContext: Context) : DirectCommsGateway {

    override fun dialNumber(phoneNumber: String): AutomationActionResult {
        val clean = sanitizePhone(phoneNumber)
        if (clean.isEmpty()) return AutomationActionResult(false, message = "Valid phone number is required.")
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchSafely(intent, "Opened Android Dialer with $clean ready to call.")
    }

    override fun draftSms(phoneNumber: String, message: String): AutomationActionResult {
        val clean = sanitizePhone(phoneNumber)
        if (clean.isEmpty()) return AutomationActionResult(false, message = "Valid phone number is required.")
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$clean")).apply {
            putExtra("sms_body", message.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSafely(intent, "Opened SMS app with draft to $clean ready to send.")
    }

    override fun draftWhatsApp(phoneNumber: String, message: String): AutomationActionResult {
        val digits = sanitizePhone(phoneNumber).replace("+", "")
        if (digits.isEmpty()) return AutomationActionResult(false, message = "Valid phone number with country code is required.")
        val url = "https://wa.me/$digits?text=${Uri.encode(message.trim())}"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchSafely(intent, "Opened WhatsApp chat draft for +$digits ready to send.")
    }

    private fun launchSafely(intent: Intent, okMsg: String): AutomationActionResult {
        return runCatching {
            appContext.startActivity(intent)
            AutomationActionResult(true, message = okMsg)
        }.getOrElse { err ->
            AutomationActionResult(false, message = "Could not open communication app: ${err.localizedMessage}")
        }
    }

    companion object {
        fun sanitizePhone(raw: String): String = raw.trim().replace(Regex("[^0-9+]"), "")
    }
}
