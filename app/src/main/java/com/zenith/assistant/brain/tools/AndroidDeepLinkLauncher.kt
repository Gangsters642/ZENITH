package com.zenith.assistant.brain.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

/**
 * OS-Native Deep-Link Launcher.
 * Jumps directly to target pages across Play Store, YouTube, WhatsApp, Maps, and Web
 * in a single system Intent — eliminating fragile multi-step search-bar tapping.
 */
object AndroidDeepLinkLauncher {

    private fun enc(s: String): String = URLEncoder.encode(s.trim(), "UTF-8")

    fun launch(context: Context, action: String, queryOrTarget: String): Result<String> {
        val target = queryOrTarget.trim()
        if (target.isBlank()) {
            return Result.failure(IllegalArgumentException("Target/query cannot be empty"))
        }

        val uri: Uri = when (action.trim().lowercase()) {
            "play_store_search", "playstore" -> Uri.parse("market://search?q=${enc(target)}&c=apps")
            "play_store_app" -> Uri.parse("market://details?id=${enc(target)}")
            "youtube_search" -> Uri.parse("https://www.youtube.com/results?search_query=${enc(target)}")
            "youtube_watch" -> {
                if (target.startsWith("http")) Uri.parse(target)
                else Uri.parse("https://youtu.be/$target")
            }
            "maps_search", "maps" -> Uri.parse("geo:0,0?q=${enc(target)}")
            "whatsapp_chat" -> {
                val digits = target.filter { it.isDigit() }
                if (digits.length >= 7) Uri.parse("https://wa.me/$digits")
                else return Result.failure(IllegalArgumentException("whatsapp_chat requires phone number with country code"))
            }
            "dial" -> Uri.parse("tel:${enc(target)}")
            "open_url", "web" -> {
                val url = if (target.startsWith("http://") || target.startsWith("https://")) target else "https://$target"
                Uri.parse(url)
            }
            else -> return Result.failure(
                IllegalArgumentException("Unsupported deep_link action '$action'. Use: play_store_search, youtube_search, youtube_watch, maps_search, whatsapp_chat, dial, open_url")
            )
        }

        return runCatching {
            val intentAction = if (action.trim().lowercase() == "dial") Intent.ACTION_DIAL else Intent.ACTION_VIEW
            val intent = Intent(intentAction, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened OS Deep Link [$action] -> $uri"
        }.recoverCatching { firstErr ->
            // Fallback to web Play Store URL if market:// handler is unavailable
            if (action.trim().lowercase() == "play_store_search") {
                val webUri = Uri.parse("https://play.google.com/store/search?q=${enc(target)}&c=apps")
                val fallbackIntent = Intent(Intent.ACTION_VIEW, webUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
                "Opened Web Play Store Deep Link -> $webUri"
            } else {
                throw firstErr
            }
        }
    }
}
