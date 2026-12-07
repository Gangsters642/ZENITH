package com.zenith.assistant.brain.tools

import org.json.JSONObject

enum class ToolExecutionStatus {
    COMPLETED,
    FAILED,
    REQUIRES_PERMISSION_OR_CONFIRMATION
}

data class ToolExecutionResult(
    val toolName: String,
    val status: ToolExecutionStatus,
    val summary: String,
    val dataJson: String = "{}"
) {
    fun toPromptJson(): String {
        return JSONObject().apply {
            put("tool", toolName)
            put("status", status.name)
            put("summary", summary)
            put("data", runCatching { JSONObject(dataJson) }.getOrElse { dataJson })
        }.toString()
    }
}

data class ToolExecutionContext(
    val activeConversationId: String? = null
)

data class RegisteredTool(
    val name: String,
    val purpose: String,
    val inputSchema: String,
    val parametersSchemaJson: String = """{"type":"object","properties":{}}""",
    val permissionRequirement: String = "None",
    val isAvailable: () -> Boolean = { true },
    val handler: suspend (args: JSONObject, ctx: ToolExecutionContext) -> ToolExecutionResult
)
