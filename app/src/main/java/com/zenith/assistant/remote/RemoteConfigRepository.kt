package com.zenith.assistant.remote

import org.json.JSONObject

class RemoteConfigRepository {

    fun parseConfigJson(rawJson: String): Result<RemoteConfigSnapshot> {
        return runCatching {
            val root = JSONObject(rawJson)
            val flags = mutableMapOf<String, Boolean>()
            root.optJSONObject("featureFlags")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    flags[k] = obj.optBoolean(k, false)
                }
            }
            val models = mutableMapOf<String, String>()
            root.optJSONObject("recommendedModels")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k).trim()
                    if (v.isNotEmpty()) models[k] = v
                }
            }
            RemoteConfigSnapshot(
                configVersion = root.optInt("configVersion", 1),
                defaultSystemPrompt = root.optString("defaultSystemPrompt").takeIf { it.isNotBlank() },
                personalityTagline = root.optString("personalityTagline").takeIf { it.isNotBlank() },
                featureFlags = flags,
                recommendedModels = models
            )
        }
    }
}
