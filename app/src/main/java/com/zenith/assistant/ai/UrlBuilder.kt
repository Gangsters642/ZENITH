package com.zenith.assistant.ai

import com.zenith.assistant.domain.model.ProviderProtocol
import java.net.URLEncoder

object UrlBuilder {

    fun isInsecureHttp(url: String): Boolean =
        url.trim().lowercase().startsWith("http://")

    /**
     * Safely joins baseUrl and endpointPath without duplicate slashes or duplicated path segments,
     * substitutes {model} placeholder if present, and appends optional query parameter.
     */
    fun buildEndpointUrl(
        rawBaseUrl: String,
        rawEndpointPath: String,
        modelName: String = "",
        queryParamName: String? = null,
        queryParamValue: String? = null
    ): Result<String> {
        val base = rawBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) {
            return Result.failure(IllegalStateException("Base URL is empty."))
        }
        if (!base.startsWith("https://") && !base.startsWith("http://")) {
            return Result.failure(IllegalArgumentException("Base URL must start with https:// or http://"))
        }

        val substitutedPath = rawEndpointPath.trim()
            .replace("{model}", modelName.trim())
            .trimStart('/')

        val combined = when {
            substitutedPath.isEmpty() -> base
            base.lowercase().endsWith("/${substitutedPath.lowercase()}") -> base
            else -> "$base/$substitutedPath"
        }

        return Result.success(appendQueryParam(combined, queryParamName, queryParamValue))
    }

    fun buildModelsUrl(
        rawBaseUrl: String,
        protocol: ProviderProtocol,
        queryParamName: String? = null,
        queryParamValue: String? = null
    ): Result<String> {
        val base = rawBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://") && !base.startsWith("http://")) {
            return Result.failure(IllegalArgumentException("Invalid Base URL."))
        }
        val cleanBase = base
            .removeSuffix("/chat/completions")
            .removeSuffix("/messages")
            .trimEnd('/')

        val modelsUrl = when (protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE,
            ProviderProtocol.GEMINI_NATIVE,
            ProviderProtocol.ANTHROPIC_NATIVE -> "$cleanBase/models"
            ProviderProtocol.MOCK_OFFLINE -> return Result.failure(IllegalStateException("Mock provider has no remote models endpoint."))
        }
        return Result.success(appendQueryParam(modelsUrl, queryParamName, queryParamValue))
    }

    private fun appendQueryParam(url: String, name: String?, value: String?): String {
        val k = name?.trim().orEmpty()
        val v = value?.trim().orEmpty()
        if (k.isEmpty() || v.isEmpty()) return url
        val separator = if (url.contains("?")) "&" else "?"
        val encKey = URLEncoder.encode(k, "UTF-8")
        val encVal = URLEncoder.encode(v, "UTF-8")
        return "$url$separator$encKey=$encVal"
    }
}
