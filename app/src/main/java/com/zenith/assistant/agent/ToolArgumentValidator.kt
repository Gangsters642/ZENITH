package com.zenith.assistant.agent

import org.json.JSONObject

data class ArgumentValidationResult(
    val valid: Boolean,
    val errorMessage: String = ""
)

/**
 * Validates JSON tool arguments against a JSON Schema definition before dispatching handlers.
 * Rejects missing required keys, wrong types, out-of-range numbers, blank required strings, and invalid enums.
 */
object ToolArgumentValidator {

    fun validate(schemaJson: String, args: JSONObject): ArgumentValidationResult {
        val schema = runCatching { JSONObject(schemaJson) }.getOrNull()
            ?: return ArgumentValidationResult(true)

        val properties = schema.optJSONObject("properties") ?: JSONObject()
        val requiredArr = schema.optJSONArray("required")

        if (requiredArr != null) {
            for (i in 0 until requiredArr.length()) {
                val reqKey = requiredArr.optString(i)
                if (reqKey.isNotEmpty() && (!args.has(reqKey) || args.isNull(reqKey))) {
                    return ArgumentValidationResult(false, "Missing required argument '$reqKey'.")
                }
            }
        }

        val keys = args.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val propSpec = properties.optJSONObject(key) ?: continue
            val expectedType = propSpec.optString("type").lowercase()
            val value = args.opt(key) ?: continue

            when (expectedType) {
                "string" -> {
                    if (value !is String) {
                        return ArgumentValidationResult(false, "Argument '$key' must be a string.")
                    }
                    val isReq = requiredArr != null && (0 until requiredArr.length()).any { requiredArr.optString(it) == key }
                    if (isReq && value.trim().isEmpty()) {
                        return ArgumentValidationResult(false, "Required string argument '$key' cannot be blank.")
                    }
                    val enumArr = propSpec.optJSONArray("enum")
                    if (enumArr != null) {
                        val allowed = (0 until enumArr.length()).map { enumArr.optString(it) }
                        if (value !in allowed && allowed.none { it.equals(value, ignoreCase = true) }) {
                            return ArgumentValidationResult(false, "Argument '$key' value '$value' must be one of $allowed.")
                        }
                    }
                }
                "integer" -> {
                    val numVal = when (value) {
                        is Int -> value.toDouble()
                        is Long -> value.toDouble()
                        is Number -> if (value.toDouble() % 1.0 == 0.0) value.toDouble() else return ArgumentValidationResult(false, "Argument '$key' must be an integer.")
                        else -> return ArgumentValidationResult(false, "Argument '$key' must be an integer.")
                    }
                    if (propSpec.has("minimum") && numVal < propSpec.optDouble("minimum")) {
                        return ArgumentValidationResult(false, "Argument '$key' must be >= ${propSpec.optDouble("minimum").toLong()}.")
                    }
                    if (propSpec.has("maximum") && numVal > propSpec.optDouble("maximum")) {
                        return ArgumentValidationResult(false, "Argument '$key' must be <= ${propSpec.optDouble("maximum").toLong()}.")
                    }
                }
                "number" -> {
                    if (value !is Number) {
                        return ArgumentValidationResult(false, "Argument '$key' must be a number.")
                    }
                    val numVal = value.toDouble()
                    if (propSpec.has("minimum") && numVal < propSpec.optDouble("minimum")) {
                        return ArgumentValidationResult(false, "Argument '$key' must be >= ${propSpec.optDouble("minimum")}.")
                    }
                    if (propSpec.has("maximum") && numVal > propSpec.optDouble("maximum")) {
                        return ArgumentValidationResult(false, "Argument '$key' must be <= ${propSpec.optDouble("maximum")}.")
                    }
                }
                "boolean" -> {
                    if (value !is Boolean) {
                        return ArgumentValidationResult(false, "Argument '$key' must be a boolean.")
                    }
                }
            }
        }
        return ArgumentValidationResult(true)
    }
}
