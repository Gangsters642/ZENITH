package com.zenith.assistant.brain.tools

import com.zenith.assistant.agent.AgentExecutionContext

import com.zenith.assistant.ai.AIToolSpec
import org.json.JSONObject

class ZenithToolRegistry {

    private val tools = linkedMapOf<String, RegisteredTool>()

    @Volatile
    var activeAllowedToolNames: Set<String>? = null

    private fun filteredTools(): List<RegisteredTool> {
        val allow = AgentExecutionContext.currentAllowedTools() ?: activeAllowedToolNames
        return if (allow.isNullOrEmpty()) tools.values.toList()
        else tools.values.filter { it.name in allow }
    }

    fun register(tool: RegisteredTool) {
        tools[tool.name] = tool
    }

    fun getAllTools(): List<RegisteredTool> = filteredTools()

    fun getTool(name: String): RegisteredTool? = tools[name]

    fun toAIToolSpecs(): List<AIToolSpec> {
        return filteredTools()
            .filter { it.isAvailable() }
            .map { tool ->
                AIToolSpec(
                    name = tool.name,
                    description = tool.purpose,
                    parametersSchemaJson = tool.parametersSchemaJson
                )
            }
    }

    fun buildCapabilityManifest(): String {
        val available = filteredTools().filter { it.isAvailable() }
        if (available.isEmpty()) return "No application tools are currently registered."
        return available.joinToString("\n") { tool ->
            "- ${tool.name}: ${tool.purpose} | input=${tool.inputSchema} | permissions=${tool.permissionRequirement}"
        }
    }

    suspend fun execute(
        toolName: String,
        args: JSONObject,
        context: ToolExecutionContext
    ): ToolExecutionResult {
        val tool = tools[toolName]
            ?: return ToolExecutionResult(
                toolName = toolName,
                status = ToolExecutionStatus.FAILED,
                summary = "Tool '$toolName' is not registered in ZENITH. Do not claim this action succeeded."
            )

        if (!tool.isAvailable()) {
            return ToolExecutionResult(
                toolName = toolName,
                status = ToolExecutionStatus.FAILED,
                summary = "Tool '$toolName' is currently unavailable on this device."
            )
        }

        return try {
            tool.handler(args, context)
        } catch (e: Exception) {
            ToolExecutionResult(
                toolName = toolName,
                status = ToolExecutionStatus.FAILED,
                summary = "Tool '$toolName' failed: ${e.localizedMessage ?: "Unexpected error"}"
            )
        }
    }
}
