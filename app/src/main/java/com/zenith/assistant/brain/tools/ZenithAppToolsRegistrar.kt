package com.zenith.assistant.brain.tools

import com.zenith.assistant.BuildConfig
import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.domain.model.BrainLanguage
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.ResponseStyle
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.memory.SaveOutcome
import com.zenith.assistant.speech.TextToSpeechManager
import com.zenith.assistant.update.GitHubReleaseService
import com.zenith.assistant.update.VersionComparator
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

object ZenithAppToolsRegistrar {

    fun registerAll(
        registry: ZenithToolRegistry,
        memoryManager: MemoryManager,
        conversationDao: ConversationDao? = null,
        settingsRepository: SettingsRepository? = null,
        providerRepository: ProviderRepository? = null,
        aiGatewayManager: AIGatewayManager? = null,
        ttsManager: TextToSpeechManager? = null,
        releaseService: GitHubReleaseService? = null
    ) {
        registerMemoryTools(registry, memoryManager)

        if (conversationDao != null) {
            registerConversationTools(registry, conversationDao)
        }
        if (settingsRepository != null) {
            registerSettingsTools(registry, settingsRepository)
        }
        if (providerRepository != null && settingsRepository != null && aiGatewayManager != null) {
            registerProviderTools(registry, providerRepository, settingsRepository, aiGatewayManager)
        }
        if (ttsManager != null && settingsRepository != null) {
            registerVoiceTools(registry, ttsManager, settingsRepository)
        }
        if (releaseService != null) {
            registerUpdateTools(registry, releaseService)
        }
    }

    private fun registerMemoryTools(registry: ZenithToolRegistry, memoryManager: MemoryManager) {
        registry.register(
            RegisteredTool(
                name = "save_memory",
                parametersSchemaJson = """{"type":"object","properties":{"content":{"type":"string"},"category":{"type":"string","enum":["OWNER_PROFILE","PREFERENCE","IMPORTANT_FACT","PROJECTS_GOALS","CONVERSATION_SUMMARY","REMINDER_CONTEXT"]},"importance":{"type":"integer","minimum":1,"maximum":5},"tags":{"type":"array","items":{"type":"string"}}},"required":["content"]}""",
                purpose = "Save or update a persistent long-term memory in ZENITH Memory Vault.",
                inputSchema = """{"content":"string","category":"OWNER_PROFILE|PREFERENCE|IMPORTANT_FACT|PROJECTS_GOALS|CONVERSATION_SUMMARY|REMINDER_CONTEXT","importance":1..5,"tags":["string"]}""",
                handler = { args, ctx ->
                    val content = args.optString("content").trim()
                    val category = parseCategory(args.optString("category"))
                    val importance = args.optInt("importance", 3).coerceIn(1, 5)
                    val tags = parseStringList(args.optJSONArray("tags"))
                    val res = memoryManager.saveMemory(
                        content = content,
                        category = category,
                        importance = importance,
                        sourceConversationId = ctx.activeConversationId,
                        tags = tags
                    )
                    when (res.outcome) {
                        SaveOutcome.CREATED, SaveOutcome.UPDATED_EXISTING -> ToolExecutionResult(
                            toolName = "save_memory",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = "${res.message} (id=${res.memory?.id}, category=${category.displayName}).",
                            dataJson = JSONObject().apply {
                                put("id", res.memory?.id.orEmpty())
                                put("outcome", res.outcome.name)
                                put("content", res.memory?.content.orEmpty())
                            }.toString()
                        )
                        SaveOutcome.REJECTED_EMPTY, SaveOutcome.REJECTED_SENSITIVE -> ToolExecutionResult(
                            toolName = "save_memory",
                            status = ToolExecutionStatus.FAILED,
                            summary = res.message
                        )
                    }
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "search_memory",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
                purpose = "Search persistent memories in Memory Vault by keyword or tag.",
                inputSchema = """{"query":"string"}""",
                handler = { args, _ ->
                    val query = args.optString("query").trim()
                    val matches = memoryManager.searchMemories(query)
                    val arr = JSONArray().apply {
                        matches.forEach { m ->
                            put(JSONObject().apply {
                                put("id", m.id)
                                put("category", m.category.name)
                                put("content", m.content)
                                put("importance", m.importance)
                            })
                        }
                    }
                    ToolExecutionResult(
                        toolName = "search_memory",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Found ${matches.size} matching memory record(s).",
                        dataJson = JSONObject().put("count", matches.size).put("memories", arr).toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "list_memories",
                parametersSchemaJson = """{"type":"object","properties":{"category":{"type":"string"}}}""",
                purpose = "List all persistent memories currently stored in the Memory Vault.",
                inputSchema = """{"category":"optional category name"}""",
                handler = { args, _ ->
                    val filterCat = args.optString("category").trim().takeIf { it.isNotEmpty() }?.let { parseCategory(it) }
                    val all = memoryManager.getAllMemories().let { list ->
                        if (filterCat != null) list.filter { it.category == filterCat } else list
                    }
                    val arr = JSONArray().apply {
                        all.forEach { m ->
                            put(JSONObject().apply {
                                put("id", m.id)
                                put("category", m.category.name)
                                put("content", m.content)
                                put("importance", m.importance)
                            })
                        }
                    }
                    ToolExecutionResult(
                        toolName = "list_memories",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Memory Vault currently contains ${all.size} record(s).",
                        dataJson = JSONObject().put("count", all.size).put("memories", arr).toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "get_memory_details",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}""",
                purpose = "Retrieve full details of a single memory by ID.",
                inputSchema = """{"id":"memory_id"}""",
                handler = { args, _ ->
                    val id = args.optString("id").trim()
                    val item = memoryManager.getMemoryById(id)
                        ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "get_memory_details",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No memory found with ID '$id'."
                        )
                    ToolExecutionResult(
                        toolName = "get_memory_details",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Loaded memory '${item.content}'.",
                        dataJson = JSONObject().apply {
                            put("id", item.id)
                            put("category", item.category.name)
                            put("content", item.content)
                            put("importance", item.importance)
                            put("tags", JSONArray(item.tags))
                        }.toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "update_memory",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"string"},"query":{"type":"string"},"content":{"type":"string"},"category":{"type":"string"},"importance":{"type":"integer","minimum":1,"maximum":5}}}""",
                purpose = "Update an existing memory by ID (or by matching query if ID not provided).",
                inputSchema = """{"id":"optional memory_id","query":"optional match query","content":"new content","category":"optional","importance":1..5}""",
                handler = { args, _ ->
                    val id = args.optString("id").trim()
                    val query = args.optString("query").trim()
                    val newContent = args.optString("content").trim()
                    val existing = when {
                        id.isNotEmpty() -> memoryManager.getMemoryById(id)
                        query.isNotEmpty() -> memoryManager.searchMemories(query).firstOrNull()
                        else -> null
                    } ?: return@RegisteredTool ToolExecutionResult(
                        toolName = "update_memory",
                        status = ToolExecutionStatus.FAILED,
                        summary = "Target memory not found to update."
                    )

                    val catStr = args.optString("category").trim()
                    val updatedCat = if (catStr.isNotEmpty()) parseCategory(catStr) else existing.category
                    val updatedImp = if (args.has("importance")) args.optInt("importance", existing.importance) else existing.importance

                    val res = memoryManager.updateMemory(
                        existing.copy(
                            content = newContent.ifEmpty { existing.content },
                            category = updatedCat,
                            importance = updatedImp
                        )
                    )
                    res.fold(
                        onSuccess = { saved ->
                            ToolExecutionResult(
                                toolName = "update_memory",
                                status = ToolExecutionStatus.COMPLETED,
                                summary = "Updated memory (id=${saved.id}) to: ${saved.content}",
                                dataJson = JSONObject().put("id", saved.id).put("content", saved.content).toString()
                            )
                        },
                        onFailure = { err ->
                            ToolExecutionResult(
                                toolName = "update_memory",
                                status = ToolExecutionStatus.FAILED,
                                summary = err.localizedMessage ?: "Failed to update memory."
                            )
                        }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "delete_memory",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"string"},"query":{"type":"string"},"category":{"type":"string"}}}""",
                purpose = "Permanently delete a specific memory by ID or matching keyword/category from the SQLite database.",
                inputSchema = """{"id":"optional memory_id","query":"optional keyword","category":"optional category"}""",
                handler = { args, _ ->
                    val id = args.optString("id").trim()
                    val query = args.optString("query").trim()
                    val categoryStr = args.optString("category").trim()

                    if (id.isNotEmpty()) {
                        val res = memoryManager.deleteMemoryVerified(id)
                        return@RegisteredTool if (res.success) {
                            ToolExecutionResult(
                                toolName = "delete_memory",
                                status = ToolExecutionStatus.COMPLETED,
                                summary = "Permanently deleted memory '${res.deletedMemory?.content}' from database.",
                                dataJson = JSONObject().put("deletedCount", 1).toString()
                            )
                        } else {
                            ToolExecutionResult(
                                toolName = "delete_memory",
                                status = ToolExecutionStatus.FAILED,
                                summary = res.errorMessage ?: "Failed to delete memory."
                            )
                        }
                    }

                    val targets = when {
                        categoryStr.isNotEmpty() -> {
                            val cat = parseCategory(categoryStr)
                            memoryManager.getAllMemories().filter { it.category == cat }
                        }
                        query.isNotEmpty() -> memoryManager.searchMemories(query)
                        else -> emptyList()
                    }

                    if (targets.isEmpty()) {
                        return@RegisteredTool ToolExecutionResult(
                            toolName = "delete_memory",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No matching memories found in the database to delete."
                        )
                    }

                    var deleted = 0
                    for (t in targets) {
                        if (memoryManager.deleteMemoryVerified(t.id).success) deleted++
                    }
                    val remaining = memoryManager.getAllMemories().size
                    ToolExecutionResult(
                        toolName = "delete_memory",
                        status = if (deleted > 0) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
                        summary = "Verified deletion of $deleted memory record(s). Remaining in Memory Vault: $remaining.",
                        dataJson = JSONObject().put("deletedCount", deleted).put("remainingCount", remaining).toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "delete_all_memories",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Transaction-safely erase ALL persistent memories in Memory Vault and verify database is empty (does NOT delete chat history, API keys, or settings).",
                inputSchema = """{}""",
                handler = { _, _ ->
                    val res = memoryManager.clearAllMemoriesVerified()
                    if (res.success && res.remainingCount == 0) {
                        ToolExecutionResult(
                            toolName = "delete_all_memories",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = "Verified: deleted ${res.deletedCount} memory record(s). Memory Vault database now has 0 records. Chat history, API keys, and settings were preserved.",
                            dataJson = JSONObject()
                                .put("deletedCount", res.deletedCount)
                                .put("remainingCount", 0)
                                .toString()
                        )
                    } else {
                        ToolExecutionResult(
                            toolName = "delete_all_memories",
                            status = ToolExecutionStatus.FAILED,
                            summary = res.errorMessage ?: "Failed to erase all memories.",
                            dataJson = JSONObject()
                                .put("deletedCount", res.deletedCount)
                                .put("remainingCount", res.remainingCount)
                                .toString()
                        )
                    }
                }
            )
        )
    }

    private fun registerConversationTools(registry: ZenithToolRegistry, conversationDao: ConversationDao) {
        registry.register(
            RegisteredTool(
                name = "list_conversations",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "List saved chat conversations in ZENITH.",
                inputSchema = """{}""",
                handler = { _, _ ->
                    val convs = conversationDao.getAllConversations()
                    val arr = JSONArray().apply {
                        convs.take(15).forEach { c ->
                            put(JSONObject().put("id", c.id).put("title", c.title))
                        }
                    }
                    ToolExecutionResult(
                        toolName = "list_conversations",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Found ${convs.size} saved conversation(s).",
                        dataJson = JSONObject().put("count", convs.size).put("conversations", arr).toString()
                    )
                }
            )
        )
    }

    private fun registerSettingsTools(registry: ZenithToolRegistry, settingsRepository: SettingsRepository) {
        registry.register(
            RegisteredTool(
                name = "get_app_settings",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Read current ZENITH Brain, Voice, and Theme settings (never exposes API keys).",
                inputSchema = """{}""",
                handler = { _, _ ->
                    val s = settingsRepository.settingsFlow.first()
                    val data = JSONObject().apply {
                        put("preferredLanguage", s.preferredLanguage.name)
                        put("responseStyle", s.responseStyle.name)
                        put("memoryEnabled", s.memoryEnabled)
                        put("contextMessageLimit", s.contextMessageLimit)
                        put("voiceLanguage", s.voiceLanguage.name)
                        put("ttsSpeechRate", s.ttsSpeechRate)
                        put("themeStyle", s.themeStyle.name)
                    }
                    ToolExecutionResult(
                        toolName = "get_app_settings",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Loaded current ZENITH settings.",
                        dataJson = data.toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "update_app_settings",
                parametersSchemaJson = """{"type":"object","properties":{"preferredLanguage":{"type":"string","enum":["AUTO","ENGLISH","ROMAN_URDU","URDU","HINDI","HINGLISH"]},"responseStyle":{"type":"string","enum":["BALANCED","CONCISE","DETAILED","CASUAL"]},"memoryEnabled":{"type":"boolean"},"contextMessageLimit":{"type":"integer","minimum":4,"maximum":30},"voiceLanguage":{"type":"string","enum":["ENGLISH_US","HINDI_IN","URDU_PK"]},"ttsSpeechRate":{"type":"number","minimum":0.5,"maximum":2.0},"themeStyle":{"type":"string","enum":["NEON_CYAN","ELECTRIC_BLUE","QUANTUM_PURPLE"]}}}""",
                purpose = "Update real ZENITH app settings (preferredLanguage, responseStyle, memoryEnabled, contextMessageLimit, voiceLanguage, ttsSpeechRate, themeStyle).",
                inputSchema = """{"preferredLanguage":"AUTO|ENGLISH|ROMAN_URDU|URDU|HINDI|HINGLISH","responseStyle":"BALANCED|CONCISE|DETAILED|CASUAL","memoryEnabled":true,"contextMessageLimit":4..30,"voiceLanguage":"ENGLISH_US|HINDI_IN|URDU_PK","ttsSpeechRate":0.5..2.0,"themeStyle":"NEON_CYAN|ELECTRIC_BLUE|QUANTUM_PURPLE"}""",
                handler = { args, _ ->
                    val changed = mutableListOf<String>()
                    settingsRepository.updateSettings { cur ->
                        var next = cur
                        args.optString("preferredLanguage").takeIf { it.isNotBlank() }?.let { raw ->
                            runCatching { BrainLanguage.valueOf(raw.uppercase()) }.getOrNull()?.let {
                                next = next.copy(preferredLanguage = it)
                                changed.add("preferredLanguage=${it.displayName}")
                            }
                        }
                        args.optString("responseStyle").takeIf { it.isNotBlank() }?.let { raw ->
                            runCatching { ResponseStyle.valueOf(raw.uppercase()) }.getOrNull()?.let {
                                next = next.copy(responseStyle = it)
                                changed.add("responseStyle=${it.displayName}")
                            }
                        }
                        if (args.has("memoryEnabled")) {
                            val v = args.optBoolean("memoryEnabled", cur.memoryEnabled)
                            next = next.copy(memoryEnabled = v)
                            changed.add("memoryEnabled=$v")
                        }
                        if (args.has("contextMessageLimit")) {
                            val v = args.optInt("contextMessageLimit", cur.contextMessageLimit).coerceIn(4, 30)
                            next = next.copy(contextMessageLimit = v)
                            changed.add("contextMessageLimit=$v")
                        }
                        args.optString("voiceLanguage").takeIf { it.isNotBlank() }?.let { raw ->
                            runCatching { VoiceLanguage.valueOf(raw.uppercase()) }.getOrNull()?.let {
                                next = next.copy(voiceLanguage = it)
                                changed.add("voiceLanguage=${it.label}")
                            }
                        }
                        if (args.has("ttsSpeechRate")) {
                            val v = args.optDouble("ttsSpeechRate", cur.ttsSpeechRate.toDouble()).toFloat().coerceIn(0.5f, 2.0f)
                            next = next.copy(ttsSpeechRate = v)
                            changed.add("ttsSpeechRate=$v")
                        }
                        args.optString("themeStyle").takeIf { it.isNotBlank() }?.let { raw ->
                            runCatching { ZenithThemeStyle.valueOf(raw.uppercase()) }.getOrNull()?.let {
                                next = next.copy(themeStyle = it)
                                changed.add("themeStyle=${it.displayName}")
                            }
                        }
                        next
                    }
                    if (changed.isEmpty()) {
                        ToolExecutionResult(
                            toolName = "update_app_settings",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No valid settings fields were provided."
                        )
                    } else {
                        ToolExecutionResult(
                            toolName = "update_app_settings",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = "Updated ZENITH settings: ${changed.joinToString(", ")}.",
                            dataJson = JSONObject().put("updated", JSONArray(changed)).toString()
                        )
                    }
                }
            )
        )
    }

    private fun registerProviderTools(
        registry: ZenithToolRegistry,
        providerRepository: ProviderRepository,
        settingsRepository: SettingsRepository,
        aiGatewayManager: AIGatewayManager
    ) {
        registry.register(
            RegisteredTool(
                name = "list_providers",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "List configured AI provider profiles (names, models, status — never API keys).",
                inputSchema = """{}""",
                handler = { _, _ ->
                    val profiles = providerRepository.getAllProfiles()
                    val activeId = settingsRepository.settingsFlow.first().activeProviderId
                    val arr = JSONArray().apply {
                        profiles.forEach { p ->
                            put(JSONObject().apply {
                                put("id", p.id)
                                put("displayName", p.displayName)
                                put("providerType", p.providerType.displayName)
                                put("modelName", p.modelName)
                                put("enabled", p.enabled)
                                put("isActive", p.id == activeId)
                                put("status", p.connectionStatus.label)
                            })
                        }
                    }
                    ToolExecutionResult(
                        toolName = "list_providers",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Found ${profiles.size} configured AI provider profile(s).",
                        dataJson = JSONObject().put("providers", arr).toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "switch_active_provider",
                parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}},"required":["nameOrId"]}""",
                purpose = "Switch ZENITH's active AI provider to another saved profile by displayName or id.",
                inputSchema = """{"nameOrId":"string"}""",
                handler = { args, _ ->
                    val target = args.optString("nameOrId").trim()
                    val match = providerRepository.getAllProfiles().firstOrNull {
                        it.id.equals(target, ignoreCase = true) ||
                            it.displayName.contains(target, ignoreCase = true)
                    } ?: return@RegisteredTool ToolExecutionResult(
                        toolName = "switch_active_provider",
                        status = ToolExecutionStatus.FAILED,
                        summary = "No saved provider profile matched '$target'."
                    )
                    providerRepository.setEnabled(match.id, true)
                    settingsRepository.updateSettings { it.copy(activeProviderId = match.id) }
                    ToolExecutionResult(
                        toolName = "switch_active_provider",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Switched active AI provider to '${match.displayName}' (model: ${match.modelName})."
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "test_provider_connection",
                parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}}}""",
                purpose = "Run a real network connection test against a saved AI provider profile.",
                inputSchema = """{"nameOrId":"optional; defaults to active provider"}""",
                handler = { args, _ ->
                    val target = args.optString("nameOrId").trim()
                    val activeId = settingsRepository.settingsFlow.first().activeProviderId
                    val profile = if (target.isNotEmpty()) {
                        providerRepository.getAllProfiles().firstOrNull {
                            it.id.equals(target, ignoreCase = true) ||
                                it.displayName.contains(target, ignoreCase = true)
                        }
                    } else {
                        providerRepository.getProfileById(activeId)
                    } ?: return@RegisteredTool ToolExecutionResult(
                        toolName = "test_provider_connection",
                        status = ToolExecutionStatus.FAILED,
                        summary = "Provider profile not found."
                    )

                    val result = aiGatewayManager.testProfile(profile.id)
                    ToolExecutionResult(
                        toolName = "test_provider_connection",
                        status = if (result.isSuccess) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
                        summary = "${profile.displayName}: ${result.status.label} — ${result.message}"
                    )
                }
            )
        )
    }

    private fun registerVoiceTools(
        registry: ZenithToolRegistry,
        ttsManager: TextToSpeechManager,
        settingsRepository: SettingsRepository
    ) {
        registry.register(
            RegisteredTool(
                name = "speak_text",
                parametersSchemaJson = """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}""",
                purpose = "Speak text aloud using ZENITH's Android Text-to-Speech engine.",
                inputSchema = """{"text":"string"}""",
                handler = { args, _ ->
                    val text = args.optString("text").trim()
                    if (text.isEmpty()) {
                        ToolExecutionResult("speak_text", ToolExecutionStatus.FAILED, "Text to speak was empty.")
                    } else {
                        val s = settingsRepository.settingsFlow.first()
                        ttsManager.speak(text, s.voiceLanguage.localeTag, s.ttsSpeechRate)
                        ToolExecutionResult("speak_text", ToolExecutionStatus.COMPLETED, "Started Text-to-Speech playback.")
                    }
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "stop_speaking",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Stop active Text-to-Speech playback.",
                inputSchema = """{}""",
                handler = { _, _ ->
                    ttsManager.stop()
                    ToolExecutionResult("stop_speaking", ToolExecutionStatus.COMPLETED, "Stopped Text-to-Speech playback.")
                }
            )
        )
    }

    private fun registerUpdateTools(registry: ZenithToolRegistry, releaseService: GitHubReleaseService) {
        registry.register(
            RegisteredTool(
                name = "check_for_updates",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Check GitHub Releases for a newer stable ZENITH APK version.",
                inputSchema = """{}""",
                handler = { _, _ ->
                    val res = releaseService.fetchLatestStableRelease(BuildConfig.GITHUB_OWNER, BuildConfig.GITHUB_REPO)
                    res.fold(
                        onSuccess = { rel ->
                            val newer = VersionComparator.isNewerRelease(
                                BuildConfig.VERSION_CODE,
                                BuildConfig.VERSION_NAME,
                                rel.versionCode,
                                rel.versionName
                            )
                            val msg = if (newer) {
                                "Update available: v${rel.versionName} (installed v${BuildConfig.VERSION_NAME}). Open Settings → System → Updates to download and install."
                            } else {
                                "ZENITH v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) is up to date."
                            }
                            ToolExecutionResult("check_for_updates", ToolExecutionStatus.COMPLETED, msg)
                        },
                        onFailure = { err ->
                            ToolExecutionResult(
                                "check_for_updates",
                                ToolExecutionStatus.FAILED,
                                err.localizedMessage ?: "Failed to check GitHub Releases."
                            )
                        }
                    )
                }
            )
        )
    }

    private fun parseCategory(raw: String): MemoryCategory {
        return when (raw.trim().uppercase()) {
            "OWNER_PROFILE", "PROFILE", "IDENTITY" -> MemoryCategory.OWNER_PROFILE
            "PREFERENCE", "PREFERENCES" -> MemoryCategory.PREFERENCE
            "IMPORTANT_FACT", "FACT" -> MemoryCategory.IMPORTANT_FACT
            "PROJECTS_GOALS", "PROJECT", "GOAL" -> MemoryCategory.PROJECTS_GOALS
            "CONVERSATION_SUMMARY", "SUMMARY" -> MemoryCategory.CONVERSATION_SUMMARY
            "REMINDER_CONTEXT", "REMINDER", "CONTEXT" -> MemoryCategory.REMINDER_CONTEXT
            else -> MemoryCategory.IMPORTANT_FACT
        }
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) list.add(s)
        }
        return list
    }
}
