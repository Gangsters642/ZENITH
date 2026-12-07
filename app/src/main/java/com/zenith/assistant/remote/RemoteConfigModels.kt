package com.zenith.assistant.remote

/**
 * Strictly data-only remote configuration (never executes downloaded code).
 * Enables future non-APK updates for system prompts, personality defaults, provider presets, and feature flags.
 */
data class RemoteConfigSnapshot(
    val configVersion: Int = 1,
    val defaultSystemPrompt: String? = null,
    val personalityTagline: String? = null,
    val featureFlags: Map<String, Boolean> = emptyMap(),
    val recommendedModels: Map<String, String> = emptyMap()
)
