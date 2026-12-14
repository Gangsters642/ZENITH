package com.zenith.assistant.brain.tools

import com.zenith.assistant.device.UniversalDeviceController

import com.zenith.assistant.automation.UniversalAndroidAgent

import com.zenith.assistant.BuildConfig
import com.zenith.assistant.ai.AIGatewayManager
import com.zenith.assistant.automation.AutomationActionResult
import com.zenith.assistant.automation.AutomationGateway
import com.zenith.assistant.automation.DeviceControlGateway
import com.zenith.assistant.automation.DirectCommsGateway
import com.zenith.assistant.routines.RoutineGateway
import com.zenith.assistant.voice.WakeWordGateway
import com.zenith.assistant.web.ZenithWebSearchEngine
import android.content.Context
import android.provider.ContactsContract
import android.net.Uri
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.provider.Settings
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.voice.ZenithWakeWordService
import com.zenith.assistant.web.ZenithLiveAgentBus
import com.zenith.assistant.web.ZenithNewsAndKnowledgeEngine
import com.zenith.assistant.agent.ActionRisk
import com.zenith.assistant.agent.AgentConfirmationGate
import com.zenith.assistant.agent.AgentTaskStateTracker
import com.zenith.assistant.agent.ConfirmationDecision
import com.zenith.assistant.agent.ToolArgumentValidator
import com.zenith.assistant.automation.NotificationReplyBridge
import com.zenith.assistant.contacts.ZenithContactsManager
import com.zenith.assistant.device.DeviceIntelligenceManager
import com.zenith.assistant.automation.GlobalActionType
import com.zenith.assistant.data.ChatRepository
import com.zenith.assistant.data.ProviderRepository
import com.zenith.assistant.data.SettingsRepository
import com.zenith.assistant.data.local.ConversationDao
import com.zenith.assistant.domain.model.BrainLanguage
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.ProviderProfile
import com.zenith.assistant.domain.model.ResponseStyle
import com.zenith.assistant.domain.model.VoiceLanguage
import com.zenith.assistant.domain.model.ZenithThemeStyle
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.memory.SaveOutcome
import com.zenith.assistant.speech.TextToSpeechManager
import com.zenith.assistant.ui.navigation.ZenithNavigationBus
import com.zenith.assistant.ui.navigation.ZenithRoutes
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
        chatRepository: ChatRepository? = null,
        settingsRepository: SettingsRepository? = null,
        providerRepository: ProviderRepository? = null,
        aiGatewayManager: AIGatewayManager? = null,
        ttsManager: TextToSpeechManager? = null,
        releaseService: GitHubReleaseService? = null,
        automationGateway: AutomationGateway? = null,
        deviceControl: DeviceControlGateway? = null,
        routineGateway: RoutineGateway? = null,
        wakeWordGateway: WakeWordGateway? = null,
        directCommsGateway: DirectCommsGateway? = null,
        webSearchEngine: ZenithWebSearchEngine? = null,
        appContext: Context? = null,
        contactsManager: ZenithContactsManager? = null,
        deviceIntelligence: DeviceIntelligenceManager? = null,
        enableNavigationTool: Boolean = true
    ) {
        registerMemoryTools(registry, memoryManager)
        if (appContext != null) {
            registerProEcosystemTools(registry, appContext)
        }

        if (conversationDao != null || chatRepository != null) {
            registerConversationTools(registry, conversationDao, chatRepository)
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
        if (automationGateway != null) {
            registerAutomationTools(registry, automationGateway)
        }
        if (deviceControl != null) {
            registerDeviceControlTools(registry, deviceControl)
        }
        registerPhase5Tools(registry, routineGateway, wakeWordGateway, directCommsGateway)
        if (webSearchEngine != null) { registerWebSearchTools(registry, webSearchEngine) }
        if (appContext != null && settingsRepository != null) { registerZenithSystemControlTools(registry, appContext, settingsRepository) }
        if (appContext != null) {
            registry.register(
                RegisteredTool(
                    name = "android_agent",
                    parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string","enum":["observe","open_app","open_settings","return_to_zenith","notifications","quick_settings","close_bar","tap","tap_text","long_press","type","scroll","find_scroll","swipe_item","batch","back","home","recents","lock_screen","power_menu","open_url","wait"]},"target":{"type":"string","description":"App name (for open_app), visible text/chat/button/tab/3-dot label (for tap_text/long_press/find_scroll), or URL (for open_url)"},"id":{"type":"integer","description":"Element [ID] from the latest screen map (for tap, long_press, type, swipe_item)"},"text":{"type":"string","description":"Text to type (for type)"},"submit":{"type":"boolean","description":"Set true to press Send/Search/Post after typing"},"direction":{"type":"string","enum":["DOWN","UP","LEFT","RIGHT"]},"seconds":{"type":"integer","minimum":1,"maximum":5},"maxSwipes":{"type":"integer","minimum":1,"maximum":18},"detailed":{"type":"boolean","description":"Set true with observe when you need full 160-char titles/channel names"},"clear":{"type":"boolean","description":"Set true with type and empty text to clear an input box"},"steps":{"type":"array","description":"For action=batch: run up to 5 sequential actions locally in one turn for 3x speed (e.g. open_app -> tap_text -> type)","items":{"type":"object"}}},"required":["action"]}""",
                    purpose = "THE ONE UNIVERSAL ANDROID AUTOMATION TOOL: Controls ANY Android app (WhatsApp chats/messages/delete/status/contacts, YouTube, Gallery, Settings, Chrome, Instagram, etc.) via live screen observation + hybrid native click & gesture execution. Always returns the updated live screen map so you can chain steps smoothly until the full task is complete.",
                    inputSchema = """{"action":"open_app","target":"WhatsApp"}""",
                    permissionRequirement = "Android Accessibility Service",
                    handler = { args, _ ->
                        val res = UniversalAndroidAgent.execute(
                            appContext = appContext,
                            action = args.optString("action"),
                            target = args.optString("target", ""),
                            id = args.optInt("id", -1),
                            text = args.optString("text", ""),
                            submit = args.optBoolean("submit", false),
                            direction = args.optString("direction", "DOWN"),
                            seconds = args.optInt("seconds", 2),
                            maxSwipes = args.optInt("maxSwipes", 5),
                            steps = args.optJSONArray("steps"),
                            detailed = args.optBoolean("detailed", false),
                            clear = args.optBoolean("clear", false)
                        )
                        ToolExecutionResult(
                            toolName = "android_agent",
                            status = if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
                            summary = res.message
                        )
                    }
                )
            )
        }

        if (appContext != null && deviceIntelligence != null) {
            val deviceController = UniversalDeviceController(appContext, deviceIntelligence)
            registry.register(
                RegisteredTool(
                    name = "device_settings",
                    parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string","enum":["status","brightness","auto_rotate","screen_timeout","volume","ringer_mode","dnd","flashlight","open_panel"]},"target":{"type":"string","description":"For volume stream (media/ring/alarm/notification/call), or open_panel (wifi/internet/bluetooth/mobile_data/hotspot/display/sound/battery/storage/apps/location/airplane/accessibility/notifications/privacy/security/main)"},"enabled":{"type":"boolean","description":"For auto_rotate, dnd, flashlight"},"value":{"type":"integer","description":"0-100 for brightness/volume, or seconds (15-1800) for screen_timeout"},"mode":{"type":"string","description":"For brightness (auto/up/down/max/min), volume (up/down/mute/full), ringer_mode (normal/vibrate/silent)"}},"required":["action"]}""",
                    purpose = "THE UNIVERSAL MOBILE SETTINGS & HARDWARE TOOL: Full-time control over Android system settings (brightness, auto_rotate, screen_timeout, volume, ringer_mode, dnd, flashlight, status, open_panel). For Quick Settings bar tiles (Wi-Fi, Bluetooth, Mobile Data, Hotspot, Dark Mode, Airplane Mode, Power Saving), combine with android_agent(action='quick_settings') and tap the tile!",
                    inputSchema = """{"action":"brightness","value":80}""",
                    handler = { args, _ ->
                        val enabledArg = if (args.has("enabled") && !args.isNull("enabled")) args.optBoolean("enabled") else null
                        val res = deviceController.execute(
                            action = args.optString("action"),
                            target = args.optString("target", ""),
                            enabled = enabledArg,
                            value = args.optInt("value", -1),
                            mode = args.optString("mode", "")
                        )
                        ToolExecutionResult(
                            toolName = "device_settings",
                            status = if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
                            summary = res.message,
                            dataJson = res.data.toString()
                        )
                    }
                )
            )
        }

        if (appContext != null) { registerExtraUniversalTools(registry, appContext) }
        if (deviceIntelligence != null) { registerDeviceIntelligenceTools(registry, deviceIntelligence) }
        if (appContext != null && contactsManager != null) { registerV2AutonomousTools(registry, appContext, contactsManager) }
        if (enableNavigationTool) {
            registerNavigationTools(registry)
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

    private fun registerConversationTools(
        registry: ZenithToolRegistry,
        conversationDao: ConversationDao?,
        chatRepository: ChatRepository?
    ) {
        if (conversationDao != null) {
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

        if (chatRepository != null) {
            registry.register(
                RegisteredTool(
                    name = "create_new_conversation",
                    parametersSchemaJson = """{"type":"object","properties":{}}""",
                    purpose = "Create and switch to a brand-new empty chat conversation.",
                    inputSchema = """{}""",
                    handler = { _, _ ->
                        val id = chatRepository.createNewConversation()
                        ToolExecutionResult(
                            toolName = "create_new_conversation",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = "Started a new chat conversation.",
                            dataJson = JSONObject().put("conversationId", id).toString()
                        )
                    }
                )
            )

            registry.register(
                RegisteredTool(
                    name = "open_conversation",
                    parametersSchemaJson = """{"type":"object","properties":{"titleOrId":{"type":"string"}},"required":["titleOrId"]}""",
                    purpose = "Open an existing saved chat conversation by ID or title keyword.",
                    inputSchema = """{"titleOrId":"string"}""",
                    handler = { args, _ ->
                        val q = args.optString("titleOrId").trim()
                        val convs = conversationDao?.getAllConversations().orEmpty()
                        val match = convs.firstOrNull {
                            it.id.equals(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true)
                        } ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "open_conversation",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No saved conversation matched '$q'."
                        )
                        chatRepository.openConversation(match.id)
                        ToolExecutionResult(
                            toolName = "open_conversation",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = "Opened conversation '${match.title}'."
                        )
                    }
                )
            )

            registry.register(
                RegisteredTool(
                    name = "clear_current_conversation",
                    parametersSchemaJson = """{"type":"object","properties":{}}""",
                    purpose = "Clear all messages from the currently open chat conversation.",
                    inputSchema = """{}""",
                    handler = { _, _ ->
                        chatRepository.clearCurrentConversation()
                        ToolExecutionResult(
                            toolName = "clear_current_conversation",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = "Cleared all messages in the current conversation."
                        )
                    }
                )
            )

            registry.register(
                RegisteredTool(
                    name = "delete_conversation",
                    parametersSchemaJson = """{"type":"object","properties":{"titleOrId":{"type":"string"}},"required":["titleOrId"]}""",
                    purpose = "Permanently delete a saved chat conversation by ID or title keyword.",
                    inputSchema = """{"titleOrId":"string"}""",
                    handler = { args, _ ->
                        val q = args.optString("titleOrId").trim()
                        val convs = conversationDao?.getAllConversations().orEmpty()
                        val match = convs.firstOrNull {
                            it.id.equals(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true)
                        } ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "delete_conversation",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No saved conversation matched '$q'."
                        )
                        chatRepository.deleteConversation(match.id)
                        ToolExecutionResult(
                            toolName = "delete_conversation",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = "Deleted conversation '${match.title}'."
                        )
                    }
                )
            )
        }
    }

    private fun registerSettingsTools(registry: ZenithToolRegistry, settingsRepository: SettingsRepository) {
        registry.register(
            RegisteredTool(
                name = "get_app_settings",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Read current ZENITH Brain, Voice, Theme, and Fallback Routing settings (never exposes API keys).",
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
                        put("fallbackEnabled", s.fallbackEnabled)
                        put("hasCustomSystemPrompt", s.customSystemPrompt.isNotBlank())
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
                parametersSchemaJson = """{"type":"object","properties":{"preferredLanguage":{"type":"string","enum":["AUTO","ENGLISH","ROMAN_URDU","URDU","HINDI","HINGLISH"]},"responseStyle":{"type":"string","enum":["BALANCED","CONCISE","DETAILED","CASUAL"]},"memoryEnabled":{"type":"boolean"},"contextMessageLimit":{"type":"integer","minimum":4,"maximum":30},"voiceLanguage":{"type":"string","enum":["ENGLISH_US","HINDI_IN","URDU_PK"]},"ttsSpeechRate":{"type":"number","minimum":0.5,"maximum":2.0},"themeStyle":{"type":"string","enum":["NEON_CYAN","ELECTRIC_BLUE","QUANTUM_PURPLE"]},"fallbackEnabled":{"type":"boolean"}}}""",
                purpose = "Update real ZENITH app settings (preferredLanguage, responseStyle, memoryEnabled, contextMessageLimit, voiceLanguage, ttsSpeechRate, themeStyle, fallbackEnabled).",
                inputSchema = """{"preferredLanguage":"...","responseStyle":"...","memoryEnabled":true,"contextMessageLimit":4..30,"voiceLanguage":"...","ttsSpeechRate":0.5..2.0,"themeStyle":"...","fallbackEnabled":true}""",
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
                        if (args.has("fallbackEnabled")) {
                            val v = args.optBoolean("fallbackEnabled", cur.fallbackEnabled)
                            next = next.copy(fallbackEnabled = v)
                            changed.add("fallbackEnabled=$v")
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

        registry.register(
            RegisteredTool(
                name = "set_system_prompt",
                parametersSchemaJson = """{"type":"object","properties":{"prompt":{"type":"string","description":"Custom system prompt text, or empty string to reset to default ZENITH identity"}},"required":["prompt"]}""",
                purpose = "Set or reset ZENITH's custom Brain system prompt override.",
                inputSchema = """{"prompt":"string (empty to reset default)"}""",
                handler = { args, _ ->
                    val prompt = args.optString("prompt", "").trim()
                    settingsRepository.updateSettings { it.copy(customSystemPrompt = prompt) }
                    val msg = if (prompt.isEmpty()) "Reset ZENITH system prompt to default." else "Updated ZENITH custom system prompt."
                    ToolExecutionResult("set_system_prompt", ToolExecutionStatus.COMPLETED, msg)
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
        suspend fun findProfile(target: String): ProviderProfile? {
            val cleaned = target.trim()
            if (cleaned.isEmpty()) return null
            val profiles = providerRepository.getAllProfiles()
            return profiles.firstOrNull { it.id.equals(cleaned, ignoreCase = true) }
                ?: profiles.firstOrNull { it.displayName.contains(cleaned, ignoreCase = true) }
                ?: profiles.firstOrNull { it.providerType.displayName.contains(cleaned, ignoreCase = true) }
                ?: profiles.firstOrNull { it.providerType.name.contains(cleaned, ignoreCase = true) }
                ?: if (cleaned.contains("mock", ignoreCase = true) || cleaned.contains("offline", ignoreCase = true)) {
                    profiles.firstOrNull { it.id == ProviderRepository.MOCK_PROFILE_ID || it.displayName.contains("mock", ignoreCase = true) }
                } else null
        }

        registry.register(
            RegisteredTool(
                name = "list_providers",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "List all configured AI provider profiles (including Offline Mock), their enabled/disabled state, default, fallback priority, and status — never API keys.",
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
                                put("isDefault", p.isDefault)
                                put("fallbackPriority", p.fallbackPriority)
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
                name = "set_provider_enabled",
                parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string","description":"Provider display name, type (e.g. Mock, Offline Mock, DeepSeek, OpenAI-Compatible), or ID"},"enabled":{"type":"boolean"}},"required":["nameOrId","enabled"]}""",
                purpose = "Enable or disable any saved AI provider profile (including Mock / Offline Provider).",
                inputSchema = """{"nameOrId":"string","enabled":true|false}""",
                handler = { args, _ ->
                    val target = args.optString("nameOrId").trim()
                    val enabled = args.optBoolean("enabled", true)
                    val match = findProfile(target)
                        ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "set_provider_enabled",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No saved provider profile matched '$target'."
                        )
                    providerRepository.setEnabled(match.id, enabled)
                    val stateWord = if (enabled) "enabled" else "disabled"
                    ToolExecutionResult(
                        toolName = "set_provider_enabled",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Provider '${match.displayName}' is now $stateWord.",
                        dataJson = JSONObject().put("id", match.id).put("enabled", enabled).toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "switch_active_provider",
                parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}},"required":["nameOrId"]}""",
                purpose = "Switch ZENITH's active AI provider to another saved profile by name, type, or ID.",
                inputSchema = """{"nameOrId":"string"}""",
                handler = { args, _ ->
                    val target = args.optString("nameOrId").trim()
                    val match = findProfile(target)
                        ?: return@RegisteredTool ToolExecutionResult(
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
                name = "set_default_provider",
                parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}},"required":["nameOrId"]}""",
                purpose = "Set a saved AI provider profile as the default provider.",
                inputSchema = """{"nameOrId":"string"}""",
                handler = { args, _ ->
                    val target = args.optString("nameOrId").trim()
                    val match = findProfile(target)
                        ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "set_default_provider",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No saved provider profile matched '$target'."
                        )
                    providerRepository.setDefaultProfile(match.id)
                    ToolExecutionResult(
                        toolName = "set_default_provider",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Set '${match.displayName}' as the default AI provider."
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "toggle_provider_fallback",
                parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}},"required":["nameOrId"]}""",
                purpose = "Add or remove a saved AI provider profile from the explicit fallback chain.",
                inputSchema = """{"nameOrId":"string"}""",
                handler = { args, _ ->
                    val target = args.optString("nameOrId").trim()
                    val match = findProfile(target)
                        ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "toggle_provider_fallback",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No saved provider profile matched '$target'."
                        )
                    providerRepository.toggleFallback(match.id)
                    val updated = providerRepository.getProfileById(match.id)
                    val priority = updated?.fallbackPriority ?: 0
                    val msg = if (priority > 0) "'${match.displayName}' added to fallback chain (priority #$priority)."
                    else "'${match.displayName}' removed from fallback chain."
                    ToolExecutionResult("toggle_provider_fallback", ToolExecutionStatus.COMPLETED, msg)
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_fallback_routing",
                parametersSchemaJson = """{"type":"object","properties":{"enabled":{"type":"boolean"}},"required":["enabled"]}""",
                purpose = "Turn global explicit fallback routing ON or OFF.",
                inputSchema = """{"enabled":true|false}""",
                handler = { args, _ ->
                    val enabled = args.optBoolean("enabled", false)
                    settingsRepository.updateSettings { it.copy(fallbackEnabled = enabled) }
                    ToolExecutionResult(
                        toolName = "set_fallback_routing",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Global fallback routing is now ${if (enabled) "ENABLED" else "DISABLED"}."
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "delete_provider",
                parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}},"required":["nameOrId"]}""",
                purpose = "Permanently delete a saved AI provider profile and its encrypted API key.",
                inputSchema = """{"nameOrId":"string"}""",
                handler = { args, _ ->
                    val target = args.optString("nameOrId").trim()
                    val match = findProfile(target)
                        ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "delete_provider",
                            status = ToolExecutionStatus.FAILED,
                            summary = "No saved provider profile matched '$target'."
                        )
                    providerRepository.deleteProfile(match.id)
                    val remaining = providerRepository.ensureSeeded()
                    val currentActive = settingsRepository.settingsFlow.first().activeProviderId
                    if (currentActive == match.id && remaining.isNotEmpty()) {
                        settingsRepository.updateSettings { it.copy(activeProviderId = remaining.first().id) }
                    }
                    ToolExecutionResult(
                        toolName = "delete_provider",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Deleted provider profile '${match.displayName}'."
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
                    val profile = (if (target.isNotEmpty()) findProfile(target) else providerRepository.getProfileById(activeId))
                        ?: return@RegisteredTool ToolExecutionResult(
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
                                "Update available: v${rel.versionName} (installed v${BuildConfig.VERSION_NAME})."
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


    private fun registerAutomationTools(registry: ZenithToolRegistry, automation: AutomationGateway) {
        fun mapResult(toolName: String, res: AutomationActionResult, extra: JSONObject = JSONObject()): ToolExecutionResult {
            val status = when {
                res.success -> ToolExecutionStatus.COMPLETED
                res.requiresPermission -> ToolExecutionStatus.REQUIRES_PERMISSION_OR_CONFIRMATION
                else -> ToolExecutionStatus.FAILED
            }
            return ToolExecutionResult(toolName, status, res.message, extra.toString())
        }

        registry.register(
            RegisteredTool(
                name = "get_automation_status",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Check live status of ZENITH Android Automation master toggle, Accessibility Service, and Notification Access.",
                inputSchema = "{}",
                handler = { _, _ ->
                    val st = automation.getPermissionStatus()
                    val data = JSONObject().apply {
                        put("automationMasterEnabled", st.automationMasterEnabled)
                        put("accessibilityServiceRunning", st.accessibilityServiceRunning)
                        put("notificationListenerRunning", st.notificationListenerRunning)
                        put("canInstallPackages", st.canInstallPackages)
                    }
                    ToolExecutionResult(
                        "get_automation_status",
                        ToolExecutionStatus.COMPLETED,
                        "Master=${st.automationMasterEnabled}, Accessibility=${st.accessibilityServiceRunning}, Notifications=${st.notificationListenerRunning}.",
                        data.toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "list_installed_apps",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string","description":"Optional search filter"}}}""",
                purpose = "List installed launchable Android apps on the device.",
                inputSchema = """{"query":"optional"}""",
                handler = { args, _ ->
                    val q = args.optString("query", "")
                    val apps = automation.listInstalledApps(q)
                    val arr = JSONArray().apply {
                        apps.take(30).forEach { a -> put(JSONObject().put("name", a.appName).put("package", a.packageName)) }
                    }
                    ToolExecutionResult(
                        "list_installed_apps",
                        ToolExecutionStatus.COMPLETED,
                        "Found ${apps.size} installed app(s).",
                        JSONObject().put("count", apps.size).put("apps", arr).toString()
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "open_android_app",
                parametersSchemaJson = """{"type":"object","properties":{"appNameOrPackage":{"type":"string"}},"required":["appNameOrPackage"]}""",
                purpose = "Launch an installed Android application by its display name or package ID.",
                inputSchema = """{"appNameOrPackage":"string"}""",
                handler = { args, _ ->
                    mapResult("open_android_app", automation.openApp(args.optString("appNameOrPackage")))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "perform_global_action",
                parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string","enum":["HOME","BACK","RECENTS","NOTIFICATIONS","QUICK_SETTINGS","LOCK_SCREEN"]}},"required":["action"]}""",
                purpose = "Perform an Android global navigation action via ZENITH Accessibility Service.",
                inputSchema = """{"action":"HOME|BACK|RECENTS|NOTIFICATIONS|QUICK_SETTINGS|LOCK_SCREEN"}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    val raw = args.optString("action").trim().uppercase()
                    val action = runCatching { GlobalActionType.valueOf(raw) }.getOrNull()
                        ?: return@RegisteredTool ToolExecutionResult("perform_global_action", ToolExecutionStatus.FAILED, "Unknown global action '$raw'.")
                    mapResult("perform_global_action", automation.performGlobalAction(action))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "read_current_screen",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Read visible text elements from the currently active Android window via ZENITH Accessibility Service.",
                inputSchema = "{}",
                permissionRequirement = "Android Accessibility Service",
                handler = { _, _ ->
                    val (res, lines) = automation.readCurrentScreen()
                    mapResult("read_current_screen", res, JSONObject().put("elements", JSONArray(lines)))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "click_screen_element",
                parametersSchemaJson = """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}""",
                purpose = "Tap a visible accessible UI element matching the given text via ZENITH Accessibility Service.",
                inputSchema = """{"text":"string"}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("click_screen_element", automation.clickScreenElement(args.optString("text")))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "list_active_notifications",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "List current active device notifications via ZENITH Notification Access.",
                inputSchema = "{}",
                permissionRequirement = "Android Notification Access",
                handler = { _, _ ->
                    val (res, items) = automation.listActiveNotifications()
                    val arr = JSONArray().apply {
                        items.forEach { n ->
                            put(JSONObject().apply {
                                put("key", n.key)
                                put("packageName", n.packageName)
                                put("title", n.title)
                                put("text", n.text)
                            })
                        }
                    }
                    mapResult("list_active_notifications", res, JSONObject().put("count", items.size).put("notifications", arr))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "dismiss_notification",
                parametersSchemaJson = """{"type":"object","properties":{"key":{"type":"string"}},"required":["key"]}""",
                purpose = "Dismiss a specific active device notification by its key via ZENITH Notification Access.",
                inputSchema = """{"key":"notification_key"}""",
                permissionRequirement = "Android Notification Access",
                handler = { args, _ ->
                    mapResult("dismiss_notification", automation.dismissNotification(args.optString("key")))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_alarm",
                parametersSchemaJson = """{"type":"object","properties":{"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59},"label":{"type":"string"}},"required":["hour","minute"]}""",
                purpose = "Open Android Clock to set an alarm at the requested 24-hour time.",
                inputSchema = """{"hour":0..23,"minute":0..59,"label":"optional"}""",
                handler = { args, _ ->
                    mapResult("set_alarm", automation.setAlarm(args.optInt("hour", -1), args.optInt("minute", -1), args.optString("label", "")))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_timer",
                parametersSchemaJson = """{"type":"object","properties":{"seconds":{"type":"integer","minimum":1,"maximum":86400},"label":{"type":"string"}},"required":["seconds"]}""",
                purpose = "Open Android Clock to start a countdown timer in seconds.",
                inputSchema = """{"seconds":1..86400,"label":"optional"}""",
                handler = { args, _ ->
                    mapResult("set_timer", automation.setTimer(args.optInt("seconds", 0), args.optString("label", "")))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "open_device_settings",
                parametersSchemaJson = """{"type":"object","properties":{"section":{"type":"string","enum":["GENERAL","ACCESSIBILITY","NOTIFICATIONS","WIFI","BLUETOOTH","DISPLAY","SOUND","BATTERY"]}},"required":["section"]}""",
                purpose = "Open a specific Android system settings screen.",
                inputSchema = """{"section":"GENERAL|ACCESSIBILITY|NOTIFICATIONS|WIFI|BLUETOOTH|DISPLAY|SOUND|BATTERY"}""",
                handler = { args, _ ->
                    mapResult("open_device_settings", automation.openDeviceSettings(args.optString("section", "GENERAL")))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "scroll_screen",
                parametersSchemaJson = """{"type":"object","properties":{"direction":{"type":"string","enum":["DOWN","UP"]}},"required":["direction"]}""",
                purpose = "Scroll the active Android screen DOWN or UP via Accessibility Service.",
                inputSchema = """{"direction":"DOWN|UP"}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ -> mapResult("scroll_screen", automation.scrollScreen(args.optString("direction", "DOWN"))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "type_into_focused_field",
                parametersSchemaJson = """{"type":"object","properties":{"text":{"type":"string"},"submit":{"type":"boolean","description":"Set true to automatically tap Send or Search after typing"}},"required":["text"]}""",
                purpose = "Find the active or visible text input box on any app (WhatsApp, YouTube, Chrome, etc.), type text into it, and optionally tap Send/Search.",
                inputSchema = """{"text":"string","submit":false}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ -> mapResult("type_into_focused_field", automation.typeIntoFocused(args.optString("text"), args.optBoolean("submit", false))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "whatsapp_smart_action",
                parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string","enum":["delete_last_message","clear_chat","block_contact","view_profile_photo","open_new_contact"]},"target":{"type":"string","description":"Optional contact name for view_profile_photo"},"choice":{"type":"string","description":"Optional: everyone, me, or confirm"}},"required":["action"]}""",
                purpose = "Fast native live-UI WhatsApp skill for everyday tasks: delete_last_message (choice=everyone/me), clear_chat (choice=confirm), block_contact (choice=confirm), view_profile_photo (optional target), open_new_contact. Use this first for these WhatsApp actions!",
                inputSchema = """{"action":"delete_last_message","target":"","choice":"everyone"}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    val svc = com.zenith.assistant.automation.ZenithAccessibilityService.instance
                        ?: return@RegisteredTool ToolExecutionResult("whatsapp_smart_action", ToolExecutionStatus.FAILED, "Sir ji, Accessibility on kar dein.")
                    val res = svc.performWhatsAppWorkflow(
                        action = args.optString("action"),
                        target = args.optString("target", ""),
                        choice = args.optString("choice", "")
                    )
                    ToolExecutionResult("whatsapp_smart_action", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message)
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "auto_scroll_feed",
                parametersSchemaJson = """{"type":"object","properties":{"direction":{"type":"string","enum":["DOWN","UP"]},"intervalSeconds":{"type":"integer","minimum":2,"maximum":30},"maxScrolls":{"type":"integer","minimum":1,"maximum":30}},"required":["direction"]}""",
                purpose = "Continuously scroll the current feed/screen (YouTube, Reels, Chrome, News, any app) automatically every N seconds in the background. Stops immediately when user speaks a new command or stop_auto_scroll is called.",
                inputSchema = """{"direction":"DOWN","intervalSeconds":5,"maxScrolls":12}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    val svc = com.zenith.assistant.automation.ZenithAccessibilityService.instance
                        ?: return@RegisteredTool ToolExecutionResult("auto_scroll_feed", ToolExecutionStatus.FAILED, "ZENITH Accessibility Service is not enabled.")
                    val res = svc.startAutoScrollFeed(
                        direction = args.optString("direction", "DOWN"),
                        intervalSeconds = args.optInt("intervalSeconds", 5),
                        maxScrolls = args.optInt("maxScrolls", 12)
                    )
                    ToolExecutionResult("auto_scroll_feed", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message)
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "stop_auto_scroll",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Immediately stop an active auto_scroll_feed loop.",
                inputSchema = "{}",
                handler = { _, _ ->
                    val res = com.zenith.assistant.automation.ZenithAccessibilityService.instance?.stopAutoScrollFeed()
                        ?: com.zenith.assistant.automation.AutomationActionResult(true, message = "No auto-scroll active.")
                    ToolExecutionResult("stop_auto_scroll", ToolExecutionStatus.COMPLETED, res.message)
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "fetch_latest_news",
                parametersSchemaJson = """{"type":"object","properties":{"topic":{"type":"string","description":"Optional topic e.g. Pakistan, AI, cricket, gold rate"},"category":{"type":"string","enum":["general","tech","sports"]}}}""",
                purpose = "Grab live breaking news from Google News, BBC, Al Jazeera, and TechCrunch RSS feeds. Summarize the top stories naturally in your own engaging anchor style.",
                inputSchema = """{"topic":"Pakistan","category":"general"}""",
                handler = { args, _ ->
                    ZenithLiveAgentBus.startProgress("Live News", "Grabbing fresh headlines...")
                    val (msg, data) = ZenithNewsAndKnowledgeEngine.fetchFreshNews(
                        topic = args.optString("topic", ""),
                        category = args.optString("category", "general")
                    )
                    ZenithLiveAgentBus.finishProgress()
                    ToolExecutionResult("fetch_latest_news", if (data.optInt("count", 0) > 0) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, msg, data.toString())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "search_wikipedia",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
                purpose = "Fetch clean, verified encyclopedia knowledge directly from Wikipedia for people, science, history, tech, and concepts.",
                inputSchema = """{"query":"Artificial Intelligence"}""",
                handler = { args, _ ->
                    val (msg, data) = ZenithNewsAndKnowledgeEngine.searchWikipedia(args.optString("query"))
                    val ok = data.optString("extract").isNotBlank()
                    ToolExecutionResult("search_wikipedia", if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, msg, data.toString())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "scroll_until_found",
                parametersSchemaJson = """{"type":"object","properties":{"target":{"type":"string","description":"Text, chat name, setting, or button to scroll and find"},"direction":{"type":"string","enum":["DOWN","UP"]},"maxSwipes":{"type":"integer","minimum":1,"maximum":18},"tapWhenFound":{"type":"boolean"}},"required":["target"]}""",
                purpose = "UNIVERSAL AUTO-SCROLL FINDER: Scrolls any list (WhatsApp chats, Contacts, Settings, YouTube, Instagram) up to maxSwipes times until target appears (with phonetic fuzzy match), and taps it if tapWhenFound=true. Also returns the UPDATED SCREEN immediately.",
                inputSchema = """{"target":"Rizwan","direction":"DOWN","maxSwipes":5,"tapWhenFound":true}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult(
                        "scroll_until_found",
                        automation.scrollUntilFound(
                            target = args.optString("target"),
                            direction = args.optString("direction", "DOWN"),
                            maxSwipes = args.optInt("maxSwipes", 5),
                            tapWhenFound = args.optBoolean("tapWhenFound", true)
                        )
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "find_and_tap",
                parametersSchemaJson = """{"type":"object","properties":{"target":{"type":"string","description":"Visible chat, button, video, or menu name to tap (built-in phonetic fuzzy matching handles STT typos like Matter AI -> Meta AI)"},"preferProfile":{"type":"boolean","description":"Set true ONLY if user explicitly wants to open profile photo"}},"required":["target"]}""",
                purpose = "FAST 1-STEP UNIVERSAL TAP: Finds and taps ANY chat, contact, video, button, or menu on the current screen in ONE call with built-in phonetic fuzzy matching (skips profile avatars automatically). ALWAYS call this immediately when user says open/tap/click something — do NOT stop to read the list!",
                inputSchema = """{"target":"Meta AI","preferProfile":false}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("find_and_tap", automation.findAndTapSmart(args.optString("target"), args.optBoolean("preferProfile", false)))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "see_screen",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Read the ENTIRE currently visible Android screen (ALL chats, unread badges, videos, buttons, input boxes) as a clean numbered list [1], [2], [3]... ALWAYS call this before tapping on WhatsApp, YouTube, or any app.",
                inputSchema = "{}",
                permissionRequirement = "Android Accessibility Service",
                handler = { _, _ ->
                    val (res, data) = automation.seeScreen()
                    mapResult("see_screen", res, data)
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "tap_id",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer","minimum":1,"description":"Element number from see_screen"}},"required":["id"]}""",
                purpose = "Tap the exact screen element corresponding to the numbered [id] returned by see_screen. Most reliable way to open any chat, video, or button on ANY app.",
                inputSchema = """{"id":2}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("tap_id", automation.tapElementId(args.optInt("id", -1)))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "long_press_id",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer","minimum":1},"durationMs":{"type":"integer","minimum":500,"maximum":2500}},"required":["id"]}""",
                purpose = "Long-press (press and hold) any numbered element [id] from see_screen. Essential for selecting messages/chats/photos to delete, forward, star, copy, pin, or open contextual top-bar actions on ANY app.",
                inputSchema = """{"id":5,"durationMs":800}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("long_press_id", automation.longPressElementId(args.optInt("id", -1), args.optLong("durationMs", 800L)))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "double_tap_id",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer","minimum":1}},"required":["id"]}""",
                purpose = "Double-tap any numbered element [id] from see_screen (e.g. like posts/reels, react, zoom).",
                inputSchema = """{"id":3}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("double_tap_id", automation.doubleTapElementId(args.optInt("id", -1)))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "swipe_element",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer","minimum":1},"direction":{"type":"string","enum":["LEFT","RIGHT","UP","DOWN"]}},"required":["id","direction"]}""",
                purpose = "Swipe directly on a specific element [id] in LEFT/RIGHT/UP/DOWN direction (e.g. swipe RIGHT on a chat message to reply, swipe LEFT on a chat/email to archive/delete, or swipe horizontal tabs).",
                inputSchema = """{"id":5,"direction":"RIGHT"}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("swipe_element", automation.swipeElementId(args.optInt("id", -1), args.optString("direction", "RIGHT")))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "drag_from_to",
                parametersSchemaJson = """{"type":"object","properties":{"fromId":{"type":"integer","minimum":1},"toId":{"type":"integer","minimum":1}},"required":["fromId","toId"]}""",
                purpose = "Smoothly drag from element [fromId] to element [toId] on screen.",
                inputSchema = """{"fromId":2,"toId":8}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("drag_from_to", automation.dragBetweenIds(args.optInt("fromId", -1), args.optInt("toId", -1)))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "type_in_id",
                parametersSchemaJson = """{"type":"object","properties":{"id":{"type":"integer","minimum":1,"description":"Input box [id] from see_screen"},"text":{"type":"string"},"submit":{"type":"boolean","description":"Set true to tap Send/Search after typing"}},"required":["id","text"]}""",
                purpose = "Focus a SPECIFIC input box [id] from see_screen and type text into it (essential for multi-field forms like WhatsApp New Contact, Phone Contacts, First Name, Last Name, Phone Number, Email, Search bars, and Edit Message box).",
                inputSchema = """{"id":4,"text":"Ali Khan","submit":false}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult("type_in_id", automation.typeIntoElementId(args.optInt("id", -1), args.optString("text"), args.optBoolean("submit", false)))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "clear_text_field",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Clear all text inside the active/visible input box on screen.",
                inputSchema = "{}",
                permissionRequirement = "Android Accessibility Service",
                handler = { _, _ ->
                    mapResult("clear_text_field", automation.clearFocusedTextField())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "inspect_screen",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Inspect the live UI of ANY currently open app: returns visible buttons, chats, videos, input boxes, and their exact (x, y) screen coordinates so you can tap or type accurately.",
                inputSchema = "{}",
                permissionRequirement = "Android Accessibility Service",
                handler = { _, _ ->
                    val (res, arr) = automation.inspectScreen()
                    mapResult("inspect_screen", res, JSONObject().put("elements", arr))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "swipe_screen",
                parametersSchemaJson = """{"type":"object","properties":{"direction":{"type":"string","enum":["DOWN","UP","LEFT","RIGHT"]}},"required":["direction"]}""",
                purpose = "Perform a real finger swipe gesture on ANY app (WhatsApp chats, YouTube feeds, Reels, Settings). Use DOWN to scroll down and see lower items, UP to scroll up.",
                inputSchema = """{"direction":"DOWN|UP|LEFT|RIGHT"}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ -> mapResult("swipe_screen", automation.swipeScreen(args.optString("direction", "DOWN"))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "tap_coordinates",
                parametersSchemaJson = """{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"}},"required":["x","y"]}""",
                purpose = "Tap any exact (x, y) pixel coordinate returned by inspect_screen on ANY app.",
                inputSchema = """{"x":540,"y":960}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ -> mapResult("tap_coordinates", automation.tapCoordinates(args.optInt("x", 0), args.optInt("y", 0))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "wait_seconds",
                parametersSchemaJson = """{"type":"object","properties":{"seconds":{"type":"number","minimum":0.3,"maximum":5.0}},"required":["seconds"]}""",
                purpose = "Pause briefly (0.3 to 5 seconds) after opening an app or tapping a button so the next screen finishes loading before calling inspect_screen.",
                inputSchema = """{"seconds":1.0}""",
                handler = { args, _ -> mapResult("wait_seconds", automation.waitSeconds(args.optDouble("seconds", 1.0))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "run_background_ui_task",
                parametersSchemaJson = """{"type":"object","properties":{"targetType":{"type":"string","enum":["SETTINGS","APP"]},"targetName":{"type":"string","description":"Settings section (BATTERY, WIFI, BLUETOOTH, DISPLAY, SOUND) or app name"},"clickText":{"type":"string","description":"Visible toggle or button text to tap"},"delayMs":{"type":"integer","minimum":700,"maximum":4000},"returnToZenith":{"type":"boolean"}},"required":["targetType","targetName","clickText"]}""",
                purpose = "Open a target Settings screen or app, wait for it to load, tap a toggle/button by text, and optionally return straight back to ZENITH chat automatically.",
                inputSchema = """{"targetType":"SETTINGS|APP","targetName":"string","clickText":"string","delayMs":1200,"returnToZenith":true}""",
                permissionRequirement = "Android Accessibility Service",
                handler = { args, _ ->
                    mapResult(
                        "run_background_ui_task",
                        automation.runBackgroundUiTask(
                            targetType = args.optString("targetType", "SETTINGS"),
                            targetName = args.optString("targetName", "GENERAL"),
                            clickText = args.optString("clickText", ""),
                            delayMs = args.optLong("delayMs", 1300L),
                            returnToZenith = args.optBoolean("returnToZenith", true)
                        )
                    )
                }
            )
        )
    }

    private fun registerDeviceControlTools(registry: ZenithToolRegistry, device: DeviceControlGateway) {
        fun mapDev(toolName: String, res: AutomationActionResult, extra: JSONObject = JSONObject()): ToolExecutionResult {
            val status = when {
                res.success -> ToolExecutionStatus.COMPLETED
                res.requiresPermission -> ToolExecutionStatus.REQUIRES_PERMISSION_OR_CONFIRMATION
                else -> ToolExecutionStatus.FAILED
            }
            if (res.details.isNotBlank() && !extra.has("details")) extra.put("details", res.details)
            return ToolExecutionResult(toolName, status, res.message, extra.toString())
        }

        registry.register(
            RegisteredTool(
                name = "get_device_status",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Silently read live battery %, charging state, Battery Saver status, media volume, free/total storage, RAM, and device model without leaving chat.",
                inputSchema = "{}",
                handler = { _, _ ->
                    val status = device.getDeviceStatusJson()
                    ToolExecutionResult("get_device_status", ToolExecutionStatus.COMPLETED, "Read live device status.", status.toString())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_volume",
                parametersSchemaJson = """{"type":"object","properties":{"stream":{"type":"string","enum":["MEDIA","RING","ALARM","NOTIFICATION","CALL"]},"percent":{"type":"integer","minimum":0,"maximum":100}},"required":["percent"]}""",
                purpose = "Silently set device volume (0-100%) in the background without leaving ZENITH.",
                inputSchema = """{"stream":"MEDIA|RING|ALARM|NOTIFICATION|CALL","percent":0..100}""",
                handler = { args, _ -> mapDev("set_volume", device.setVolume(args.optString("stream", "MEDIA"), args.optInt("percent", 50))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_flashlight",
                parametersSchemaJson = """{"type":"object","properties":{"enabled":{"type":"boolean"}},"required":["enabled"]}""",
                purpose = "Silently turn the phone camera flashlight ON or OFF in the background without leaving ZENITH.",
                inputSchema = """{"enabled":true|false}""",
                handler = { args, _ -> mapDev("set_flashlight", device.setFlashlight(args.optBoolean("enabled", true))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_brightness",
                parametersSchemaJson = """{"type":"object","properties":{"percent":{"type":"integer","minimum":5,"maximum":100}},"required":["percent"]}""",
                purpose = "Silently set screen brightness (5-100%) in the background without leaving ZENITH.",
                inputSchema = """{"percent":5..100}""",
                permissionRequirement = "Modify System Settings",
                handler = { args, _ -> mapDev("set_brightness", device.setBrightness(args.optInt("percent", 50))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_dnd_mode",
                parametersSchemaJson = """{"type":"object","properties":{"enabled":{"type":"boolean"}},"required":["enabled"]}""",
                purpose = "Silently turn Do Not Disturb (DND) ON or OFF in the background without leaving ZENITH.",
                inputSchema = """{"enabled":true|false}""",
                permissionRequirement = "Do Not Disturb Access",
                handler = { args, _ -> mapDev("set_dnd_mode", device.setDoNotDisturb(args.optBoolean("enabled", true))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_battery_saver",
                parametersSchemaJson = """{"type":"object","properties":{"enabled":{"type":"boolean"}},"required":["enabled"]}""",
                purpose = "Attempt direct background Battery Saver toggle (works silently if WRITE_SECURE_SETTINGS is granted; otherwise use run_background_ui_task with Accessibility).",
                inputSchema = """{"enabled":true|false}""",
                handler = { args, _ -> mapDev("set_battery_saver", device.setBatterySaverDirect(args.optBoolean("enabled", true))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "get_clipboard",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Read the current text stored in the Android clipboard.",
                inputSchema = "{}",
                handler = { _, _ -> mapDev("get_clipboard", device.getClipboardText()) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "set_clipboard",
                parametersSchemaJson = """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}""",
                purpose = "Copy text directly to the Android clipboard in the background.",
                inputSchema = """{"text":"string"}""",
                handler = { args, _ -> mapDev("set_clipboard", device.setClipboardText(args.optString("text"))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "list_storage_files",
                parametersSchemaJson = """{"type":"object","properties":{"relativePath":{"type":"string","description":"Folder under /storage/emulated/0 e.g. Download, DCIM, Documents"},"query":{"type":"string"}}}""",
                purpose = "List or search files and folders in phone internal storage in the background.",
                inputSchema = """{"relativePath":"optional e.g. Download","query":"optional"}""",
                permissionRequirement = "All Files Storage",
                handler = { args, _ ->
                    val (res, arr) = device.listFiles(args.optString("relativePath", ""), args.optString("query", ""))
                    mapDev("list_storage_files", res, JSONObject().put("files", arr))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "read_storage_file",
                parametersSchemaJson = """{"type":"object","properties":{"relativePath":{"type":"string"}},"required":["relativePath"]}""",
                purpose = "Read a small text file from phone internal storage in the background.",
                inputSchema = """{"relativePath":"e.g. Documents/notes.txt"}""",
                permissionRequirement = "All Files Storage",
                handler = { args, _ -> mapDev("read_storage_file", device.readTextFile(args.optString("relativePath"))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "write_storage_file",
                parametersSchemaJson = """{"type":"object","properties":{"relativePath":{"type":"string"},"content":{"type":"string"}},"required":["relativePath","content"]}""",
                purpose = "Create or overwrite a text file in phone internal storage in the background.",
                inputSchema = """{"relativePath":"e.g. Documents/note.txt","content":"string"}""",
                permissionRequirement = "All Files Storage",
                handler = { args, _ -> mapDev("write_storage_file", device.writeTextFile(args.optString("relativePath"), args.optString("content"))) }
            )
        )

        registry.register(
            RegisteredTool(
                name = "list_gallery_media",
                parametersSchemaJson = """{"type":"object","properties":{"type":{"type":"string","enum":["PHOTOS","VIDEOS"]},"limit":{"type":"integer","minimum":1,"maximum":30}}}""",
                purpose = "List recent photos or videos from the phone Gallery in the background.",
                inputSchema = """{"type":"PHOTOS|VIDEOS","limit":15}""",
                permissionRequirement = "Gallery / Media Access",
                handler = { args, _ ->
                    val (res, arr) = device.listGalleryMedia(args.optString("type", "PHOTOS"), args.optInt("limit", 15))
                    mapDev("list_gallery_media", res, JSONObject().put("media", arr))
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "search_contacts",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
                purpose = "Search phone contacts by name in the background.",
                inputSchema = """{"query":"string"}""",
                permissionRequirement = "Contacts Permission",
                handler = { args, _ ->
                    val (res, arr) = device.searchContacts(args.optString("query"))
                    mapDev("search_contacts", res, JSONObject().put("contacts", arr))
                }
            )
        )
    }



    private fun registerPhase5Tools(
        registry: ZenithToolRegistry,
        routineGateway: RoutineGateway?,
        wakeWordGateway: WakeWordGateway?,
        commsGateway: DirectCommsGateway?
    ) {
        fun mapRes(toolName: String, res: AutomationActionResult): ToolExecutionResult {
            val status = when {
                res.success -> ToolExecutionStatus.COMPLETED
                res.requiresPermission -> ToolExecutionStatus.REQUIRES_PERMISSION_OR_CONFIRMATION
                else -> ToolExecutionStatus.FAILED
            }
            return ToolExecutionResult(toolName, status, res.message)
        }

        if (wakeWordGateway != null) {
            registry.register(
                RegisteredTool(
                    name = "set_wake_word_service",
                    parametersSchemaJson = """{"type":"object","properties":{"enabled":{"type":"boolean"}},"required":["enabled"]}""",
                    purpose = "Turn the background 'Hey Zenith' hands-free wake-word foreground service ON or OFF.",
                    inputSchema = """{"enabled":true|false}""",
                    permissionRequirement = "RECORD_AUDIO",
                    handler = { args, _ -> mapRes("set_wake_word_service", wakeWordGateway.setWakeWordEnabled(args.optBoolean("enabled", true))) }
                )
            )
            registry.register(
                RegisteredTool(
                    name = "set_continuous_voice_mode",
                    parametersSchemaJson = """{"type":"object","properties":{"enabled":{"type":"boolean"}},"required":["enabled"]}""",
                    purpose = "Turn continuous hands-free voice conversation mode ON or OFF.",
                    inputSchema = """{"enabled":true|false}""",
                    handler = { args, _ -> mapRes("set_continuous_voice_mode", wakeWordGateway.setContinuousVoiceMode(args.optBoolean("enabled", true))) }
                )
            )
        }

        if (routineGateway != null) {
            registry.register(
                RegisteredTool(
                    name = "create_routine",
                    parametersSchemaJson = """{"type":"object","properties":{"name":{"type":"string"},"prompt":{"type":"string"},"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59}},"required":["name","prompt","hour","minute"]}""",
                    purpose = "Schedule a daily background ZENITH Brain routine using Android WorkManager.",
                    inputSchema = """{"name":"string","prompt":"string","hour":0..23,"minute":0..59}""",
                    handler = { args, _ ->
                        val r = routineGateway.createRoutine(
                            name = args.optString("name"),
                            prompt = args.optString("prompt"),
                            hour = args.optInt("hour", 8),
                            minute = args.optInt("minute", 0)
                        )
                        ToolExecutionResult("create_routine", ToolExecutionStatus.COMPLETED, "Scheduled routine '${r.name}' daily at ${r.formattedTime()}.")
                    }
                )
            )
            registry.register(
                RegisteredTool(
                    name = "list_routines",
                    parametersSchemaJson = """{"type":"object","properties":{}}""",
                    purpose = "List all scheduled ZENITH background routines.",
                    inputSchema = "{}",
                    handler = { _, _ ->
                        val all = routineGateway.getAllRoutines()
                        val arr = JSONArray().apply {
                            all.forEach { r ->
                                put(JSONObject().put("id", r.id).put("name", r.name).put("time", r.formattedTime()).put("enabled", r.enabled).put("prompt", r.prompt))
                            }
                        }
                        ToolExecutionResult("list_routines", ToolExecutionStatus.COMPLETED, "Found ${all.size} routine(s).", JSONObject().put("routines", arr).toString())
                    }
                )
            )
            registry.register(
                RegisteredTool(
                    name = "toggle_routine",
                    parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"},"enabled":{"type":"boolean"}},"required":["nameOrId","enabled"]}""",
                    purpose = "Enable or pause a scheduled ZENITH routine by name or ID.",
                    inputSchema = """{"nameOrId":"string","enabled":true|false}""",
                    handler = { args, _ ->
                        val r = routineGateway.setRoutineEnabled(args.optString("nameOrId"), args.optBoolean("enabled", true))
                        if (r != null) ToolExecutionResult("toggle_routine", ToolExecutionStatus.COMPLETED, "Routine '${r.name}' is now ${if (r.enabled) "ENABLED" else "PAUSED"}.")
                        else ToolExecutionResult("toggle_routine", ToolExecutionStatus.FAILED, "Routine not found.")
                    }
                )
            )
            registry.register(
                RegisteredTool(
                    name = "delete_routine",
                    parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}},"required":["nameOrId"]}""",
                    purpose = "Cancel and permanently delete a scheduled ZENITH routine.",
                    inputSchema = """{"nameOrId":"string"}""",
                    handler = { args, _ ->
                        val ok = routineGateway.deleteRoutine(args.optString("nameOrId"))
                        if (ok) ToolExecutionResult("delete_routine", ToolExecutionStatus.COMPLETED, "Deleted routine and cancelled its schedule.")
                        else ToolExecutionResult("delete_routine", ToolExecutionStatus.FAILED, "Routine not found.")
                    }
                )
            )
            registry.register(
                RegisteredTool(
                    name = "run_routine_now",
                    parametersSchemaJson = """{"type":"object","properties":{"nameOrId":{"type":"string"}},"required":["nameOrId"]}""",
                    purpose = "Trigger a scheduled ZENITH routine immediately in the background.",
                    inputSchema = """{"nameOrId":"string"}""",
                    handler = { args, _ ->
                        val r = routineGateway.runRoutineNow(args.optString("nameOrId"))
                        if (r != null) ToolExecutionResult("run_routine_now", ToolExecutionStatus.COMPLETED, "Queued routine '${r.name}' to execute now.")
                        else ToolExecutionResult("run_routine_now", ToolExecutionStatus.FAILED, "Routine not found.")
                    }
                )
            )
        }

        if (commsGateway != null) {
            registry.register(
                RegisteredTool(
                    name = "dial_phone_number",
                    parametersSchemaJson = """{"type":"object","properties":{"phoneNumber":{"type":"string"}},"required":["phoneNumber"]}""",
                    purpose = "Open the Android Phone Dialer pre-filled with a phone number for user-confirmed calling.",
                    inputSchema = """{"phoneNumber":"string"}""",
                    handler = { args, _ -> mapRes("dial_phone_number", commsGateway.dialNumber(args.optString("phoneNumber"))) }
                )
            )
            registry.register(
                RegisteredTool(
                    name = "draft_sms",
                    parametersSchemaJson = """{"type":"object","properties":{"phoneNumber":{"type":"string"},"message":{"type":"string"}},"required":["phoneNumber","message"]}""",
                    purpose = "Open Android Messages with a pre-filled SMS draft for user confirmation.",
                    inputSchema = """{"phoneNumber":"string","message":"string"}""",
                    handler = { args, _ -> mapRes("draft_sms", commsGateway.draftSms(args.optString("phoneNumber"), args.optString("message"))) }
                )
            )
            registry.register(
                RegisteredTool(
                    name = "draft_whatsapp_message",
                    parametersSchemaJson = """{"type":"object","properties":{"phoneNumber":{"type":"string"},"message":{"type":"string"}},"required":["phoneNumber","message"]}""",
                    purpose = "Open WhatsApp with a pre-filled chat message to a phone number (include country code e.g. +92...) for user confirmation.",
                    inputSchema = """{"phoneNumber":"string","message":"string"}""",
                    handler = { args, _ -> mapRes("draft_whatsapp_message", commsGateway.draftWhatsApp(args.optString("phoneNumber"), args.optString("message"))) }
                )
            )
        }
    }




    private fun registerV2AutonomousTools(
        registry: ZenithToolRegistry,
        appContext: Context,
        contacts: ZenithContactsManager
    ) {
        val searchSchema = """{"type":"object","properties":{"query":{"type":"string"},"limit":{"type":"integer","minimum":1,"maximum":30}},"required":["query"]}"""
        registry.register(
            RegisteredTool(
                name = "search_contacts_native",
                parametersSchemaJson = searchSchema,
                purpose = "Search Android Contacts natively via ContactsContract. Returns contactId, displayName, phones, and an ambiguity flag if multiple contacts match.",
                inputSchema = """{"query":"Ahmed","limit":15}""",
                permissionRequirement = "READ_CONTACTS",
                handler = { args, _ ->
                    val v = ToolArgumentValidator.validate(searchSchema, args)
                    if (!v.valid) return@RegisteredTool ToolExecutionResult("search_contacts_native", ToolExecutionStatus.FAILED, v.errorMessage)
                    val res = contacts.searchContacts(args.optString("query"), args.optInt("limit", 15))
                    AgentTaskStateTracker.recordToolStep("search_contacts_native", "Searching contacts", res.success, res.message)
                    ToolExecutionResult("search_contacts_native", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message, res.data.toString())
                }
            )
        )

        val createSchema = """{"type":"object","properties":{"displayName":{"type":"string"},"phoneNumber":{"type":"string"},"email":{"type":"string"},"defaultCountryCode":{"type":"string"}},"required":["displayName","phoneNumber"]}"""
        registry.register(
            RegisteredTool(
                name = "create_contact",
                parametersSchemaJson = createSchema,
                purpose = "Create a new Android Contact natively via ContactsContract with automatic E.164 phone normalization, duplicate detection, and post-write verification readback.",
                inputSchema = """{"displayName":"Ahmed Khan","phoneNumber":"03001234567","email":"","defaultCountryCode":"+92"}""",
                permissionRequirement = "READ_CONTACTS, WRITE_CONTACTS",
                handler = { args, _ ->
                    val v = ToolArgumentValidator.validate(createSchema, args)
                    if (!v.valid) return@RegisteredTool ToolExecutionResult("create_contact", ToolExecutionStatus.FAILED, v.errorMessage)
                    val res = contacts.createContact(
                        displayName = args.optString("displayName"),
                        phoneNumber = args.optString("phoneNumber"),
                        email = args.optString("email", ""),
                        defaultCountryCode = args.optString("defaultCountryCode", "+92")
                    )
                    AgentTaskStateTracker.recordToolStep("create_contact", "Saving contact", res.success, res.message)
                    ToolExecutionResult("create_contact", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message, res.data.toString())
                }
            )
        )

        val updateSchema = """{"type":"object","properties":{"contactId":{"type":"integer","minimum":1},"newDisplayName":{"type":"string"},"newPhoneNumber":{"type":"string"},"confirmationToken":{"type":"string"}},"required":["contactId"]}"""
        registry.register(
            RegisteredTool(
                name = "update_contact",
                parametersSchemaJson = updateSchema,
                purpose = "Update an existing Android Contact natively via ContactsContract. Enforces programmatic user confirmation before modifying.",
                inputSchema = """{"contactId":42,"newDisplayName":"Ahmed","newPhoneNumber":"+923001234567","confirmationToken":""}""",
                permissionRequirement = "READ_CONTACTS, WRITE_CONTACTS",
                handler = { args, _ ->
                    val v = ToolArgumentValidator.validate(updateSchema, args)
                    if (!v.valid) return@RegisteredTool ToolExecutionResult("update_contact", ToolExecutionStatus.FAILED, v.errorMessage)
                    val res = contacts.updateContact(
                        contactId = args.optLong("contactId", -1L),
                        newDisplayName = args.optString("newDisplayName").takeIf { it.isNotBlank() },
                        newPhoneNumber = args.optString("newPhoneNumber").takeIf { it.isNotBlank() },
                        confirmationToken = args.optString("confirmationToken").takeIf { it.isNotBlank() }
                    )
                    AgentTaskStateTracker.recordToolStep("update_contact", "Updating contact", res.success, res.message)
                    ToolExecutionResult("update_contact", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message, res.data.toString())
                }
            )
        )

        val deleteSchema = """{"type":"object","properties":{"contactId":{"type":"integer","minimum":1},"confirmationToken":{"type":"string"}},"required":["contactId"]}"""
        registry.register(
            RegisteredTool(
                name = "delete_contact",
                parametersSchemaJson = deleteSchema,
                purpose = "Delete an Android Contact natively via ContactsContract. Enforces programmatic destructive confirmation before deleting.",
                inputSchema = """{"contactId":42,"confirmationToken":""}""",
                permissionRequirement = "READ_CONTACTS, WRITE_CONTACTS",
                handler = { args, _ ->
                    val v = ToolArgumentValidator.validate(deleteSchema, args)
                    if (!v.valid) return@RegisteredTool ToolExecutionResult("delete_contact", ToolExecutionStatus.FAILED, v.errorMessage)
                    val res = contacts.deleteContact(
                        contactId = args.optLong("contactId", -1L),
                        confirmationToken = args.optString("confirmationToken").takeIf { it.isNotBlank() }
                    )
                    AgentTaskStateTracker.recordToolStep("delete_contact", "Deleting contact", res.success, res.message)
                    ToolExecutionResult("delete_contact", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message, res.data.toString())
                }
            )
        )

        val replySchema = """{"type":"object","properties":{"senderOrKey":{"type":"string"},"replyText":{"type":"string"},"confirmationToken":{"type":"string"}},"required":["senderOrKey","replyText"]}"""
        registry.register(
            RegisteredTool(
                name = "reply_to_notification",
                parametersSchemaJson = replySchema,
                purpose = "Reply directly to a supported incoming notification (e.g. WhatsApp/SMS) using Android RemoteInput when Notification Access is enabled. Enforces programmatic user confirmation.",
                inputSchema = """{"senderOrKey":"Ahmed","replyText":"Main raste mein hoon","confirmationToken":""}""",
                permissionRequirement = "Notification Access",
                handler = { args, _ ->
                    val v = ToolArgumentValidator.validate(replySchema, args)
                    if (!v.valid) return@RegisteredTool ToolExecutionResult("reply_to_notification", ToolExecutionStatus.FAILED, v.errorMessage)
                    val res = NotificationReplyBridge.replyToNotification(
                        context = appContext,
                        senderOrKey = args.optString("senderOrKey"),
                        replyText = args.optString("replyText"),
                        confirmationToken = args.optString("confirmationToken").takeIf { it.isNotBlank() }
                    )
                    AgentTaskStateTracker.recordToolStep("reply_to_notification", "Direct notification reply", res.success, res.message)
                    ToolExecutionResult("reply_to_notification", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message)
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "get_task_state",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Inspect the current structured AgentTaskState (objective, phase, planned/completed/pending steps, errors, confirmation status).",
                inputSchema = "{}",
                handler = { _, _ ->
                    val json = AgentTaskStateTracker.state.value.toJson()
                    ToolExecutionResult("get_task_state", ToolExecutionStatus.COMPLETED, "Current task state retrieved.", json.toString())
                }
            )
        )
    }



    private fun registerDeviceIntelligenceTools(
        registry: ZenithToolRegistry,
        dev: DeviceIntelligenceManager
    ) {
        registry.register(
            RegisteredTool(
                name = "get_storage_report",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Read real Android internal storage usage: total GB, used GB, free GB, and percentage.",
                inputSchema = "{}",
                handler = { _, _ ->
                    val (msg, data) = dev.getStorageReport()
                    ToolExecutionResult("get_storage_report", ToolExecutionStatus.COMPLETED, msg, data.toString())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "get_network_status",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Check live internet connectivity and active transport (Wi-Fi, Mobile Data, or Offline).",
                inputSchema = "{}",
                handler = { _, _ ->
                    val (msg, data) = dev.getNetworkStatus()
                    ToolExecutionResult("get_network_status", ToolExecutionStatus.COMPLETED, msg, data.toString())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "get_media_summary",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Count photos and videos stored on the device via MediaStore.",
                inputSchema = "{}",
                permissionRequirement = "Photos & Videos permission",
                handler = { _, _ ->
                    val (msg, data) = dev.getMediaSummary()
                    val ok = !data.optBoolean("requiresPermission", false)
                    ToolExecutionResult("get_media_summary", if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, msg, data.toString())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "open_power_menu",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Open the Android Power Menu dialog (Android OS does not allow third-party apps to force shutdown/reboot directly).",
                inputSchema = "{}",
                permissionRequirement = "Android Accessibility Service",
                handler = { _, _ ->
                    val res = com.zenith.assistant.automation.ZenithAccessibilityService.instance?.openPowerDialog()
                        ?: com.zenith.assistant.automation.AutomationActionResult(false, message = "ZENITH Accessibility Service is not enabled.")
                    ToolExecutionResult("open_power_menu", if (res.success) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res.message)
                }
            )
        )
    }

    private fun registerExtraUniversalTools(
        registry: ZenithToolRegistry,
        appContext: Context
    ) {
        registry.register(
            RegisteredTool(
                name = "read_clipboard",
                parametersSchemaJson = """{"type":"object","properties":{}}""",
                purpose = "Read the latest copied text from the Android system clipboard.",
                inputSchema = "{}",
                handler = { _, _ ->
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = cm.primaryClip
                    val txt = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(appContext)?.toString().orEmpty() else ""
                    if (txt.isNotBlank()) ToolExecutionResult("read_clipboard", ToolExecutionStatus.COMPLETED, "Clipboard text: ${txt.take(300)}", txt)
                    else ToolExecutionResult("read_clipboard", ToolExecutionStatus.COMPLETED, "Clipboard is empty or restricted in background.")
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "write_clipboard",
                parametersSchemaJson = """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}""",
                purpose = "Copy any text into the Android system clipboard so it can be pasted anywhere.",
                inputSchema = """{"text":"Assalam o Alaikum"}""",
                handler = { args, _ ->
                    val text = args.optString("text")
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ZENITH", text))
                    ToolExecutionResult("write_clipboard", ToolExecutionStatus.COMPLETED, "Copied text to clipboard.")
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "open_url",
                parametersSchemaJson = """{"type":"object","properties":{"url":{"type":"string","description":"Full https:// URL, YouTube link, Google Maps link, or https://wa.me/92300... direct WhatsApp link"}},"required":["url"]}""",
                purpose = "Open any URL, webpage, YouTube video, Google Maps location, or direct WhatsApp phone link (https://wa.me/923001234567) via Android ACTION_VIEW.",
                inputSchema = """{"url":"https://wa.me/923001234567"}""",
                handler = { args, _ ->
                    val raw = args.optString("url").trim()
                    val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
                    val res = runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        appContext.startActivity(intent)
                        "Opened $url."
                    }.getOrElse { "Could not open URL: ${it.localizedMessage}" }
                    ToolExecutionResult("open_url", if (res.startsWith("Opened")) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, res)
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "share_text",
                parametersSchemaJson = """{"type":"object","properties":{"text":{"type":"string"},"title":{"type":"string"}},"required":["text"]}""",
                purpose = "Open the Android Share Sheet to share text/links/summaries to any installed app.",
                inputSchema = """{"text":"Check this out","title":"Share via ZENITH"}""",
                handler = { args, _ ->
                    val text = args.optString("text")
                    val title = args.optString("title", "Share via ZENITH")
                    val ok = runCatching {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        val chooser = Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        appContext.startActivity(chooser)
                        true
                    }.getOrDefault(false)
                    ToolExecutionResult("share_text", if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, if (ok) "Opened Share Sheet." else "Failed to open Share Sheet.")
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "open_android_settings",
                parametersSchemaJson = """{"type":"object","properties":{"panel":{"type":"string","enum":["wifi","bluetooth","display","sound","battery","apps","accessibility","notifications","storage","location","date","main"]}},"required":["panel"]}""",
                purpose = "Jump directly to any Android system settings panel (wifi, bluetooth, display, sound, battery, apps, accessibility, notifications, storage, location, date, main).",
                inputSchema = """{"panel":"wifi"}""",
                handler = { args, _ ->
                    val panel = args.optString("panel", "main").lowercase()
                    val action = when (panel) {
                        "wifi" -> Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        "display" -> Settings.ACTION_DISPLAY_SETTINGS
                        "sound" -> Settings.ACTION_SOUND_SETTINGS
                        "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                        "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                        "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                        "notifications" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                        "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        "date" -> Settings.ACTION_DATE_SETTINGS
                        else -> Settings.ACTION_SETTINGS
                    }
                    val ok = runCatching {
                        appContext.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        true
                    }.getOrDefault(false)
                    ToolExecutionResult("open_android_settings", if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, if (ok) "Opened Android $panel settings." else "Could not open $panel settings.")
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "open_insert_contact_screen",
                parametersSchemaJson = """{"type":"object","properties":{"name":{"type":"string"},"phone":{"type":"string"},"email":{"type":"string"}}}""",
                purpose = "Open the native Android Add New Contact window directly on screen (optionally pre-filled with name/phone/email) so the user can visually see it and confirm/save.",
                inputSchema = """{"name":"Ahmed","phone":"+923001234567"}""",
                handler = { args, _ ->
                    val name = args.optString("name", "").trim()
                    val phone = args.optString("phone", "").trim()
                    val email = args.optString("email", "").trim()
                    val ok = runCatching {
                        val intent = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            if (name.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.NAME, name)
                            if (phone.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.PHONE, phone)
                            if (email.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.EMAIL, email)
                        }
                        appContext.startActivity(intent)
                        true
                    }.getOrDefault(false)
                    ToolExecutionResult("open_insert_contact_screen", if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED, if (ok) "Opened native Add Contact window on screen." else "Could not open Add Contact screen.")
                }
            )
        )
    }

    private fun registerZenithSystemControlTools(
        registry: ZenithToolRegistry,
        appContext: Context,
        settingsRepository: SettingsRepository
    ) {
        registry.register(
            RegisteredTool(
                name = "control_zenith_system",
                parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string","enum":["get_status","show_bubble","hide_bubble","enable_search_mode","disable_search_mode","enable_deep_think","disable_deep_think","enable_continuous_voice","disable_continuous_voice","enable_elevenlabs","disable_elevenlabs","sleep_offline_standby","full_shutdown"]},"confirmationToken":{"type":"string"}},"required":["action"]}""",
                purpose = "Full self-control over ZENITH app features & lifecycle: show/hide Floating Galaxy Bubble, toggle Search Mode or Deep Think, toggle Continuous Voice or ElevenLabs, go into silent Sleep/Offline Standby (hides bubble & stops active listening until user says wake-word Hey/Pablo/Zenith), or Full Shutdown (stops bubble and background service completely).",
                inputSchema = """{"action":"sleep_offline_standby"}""",
                handler = { args, _ ->
                    val action = args.optString("action", "get_status").trim().lowercase()
                    val msg = when (action) {
                        "get_status" -> {
                            val s = settingsRepository.settingsFlow.first()
                            "Bubble=${ZenithFloatingBubbleService.isRunning.value}, WakeService=${ZenithWakeWordService.isRunning.value}, SearchMode=${ZenithLiveAgentBus.searchModeEnabled.value}, DeepThink=${ZenithLiveAgentBus.deepThinkEnabled.value}, ContinuousVoice=${s.continuousVoiceMode}, ElevenLabs=${s.elevenLabsEnabled}, Automation=${s.automationEnabled}"
                        }
                        "show_bubble" -> {
                            settingsRepository.updateSettings { it.copy(floatingBubbleEnabled = true) }
                            if (Settings.canDrawOverlays(appContext)) {
                                ZenithFloatingBubbleService.start(appContext)
                                "Floating Galaxy Bubble ON kar diya hai."
                            } else "Display Over Apps permission required hai."
                        }
                        "hide_bubble" -> {
                            settingsRepository.updateSettings { it.copy(floatingBubbleEnabled = false) }
                            ZenithFloatingBubbleService.stop(appContext)
                            ZenithLiveAgentBus.clearHud()
                            "Floating Galaxy Bubble band kar diya hai."
                        }
                        "enable_search_mode" -> {
                            ZenithLiveAgentBus.setSearchMode(true)
                            "Live Search Mode ON kar diya hai."
                        }
                        "disable_search_mode" -> {
                            ZenithLiveAgentBus.setSearchMode(false)
                            "Live Search Mode OFF kar diya hai."
                        }
                        "enable_deep_think" -> {
                            ZenithLiveAgentBus.setDeepThinkMode(true)
                            "Deep Think Mode ON kar diya hai."
                        }
                        "disable_deep_think" -> {
                            ZenithLiveAgentBus.setDeepThinkMode(false)
                            "Deep Think Mode OFF kar diya hai."
                        }
                        "enable_continuous_voice" -> {
                            settingsRepository.updateSettings { it.copy(continuousVoiceMode = true) }
                            "Continuous Voice Mode ON kar diya hai."
                        }
                        "disable_continuous_voice" -> {
                            settingsRepository.updateSettings { it.copy(continuousVoiceMode = false) }
                            "Continuous Voice Mode OFF kar diya hai."
                        }
                        "enable_elevenlabs" -> {
                            settingsRepository.updateSettings { it.copy(elevenLabsEnabled = true) }
                            "ElevenLabs Voice ON kar diya hai."
                        }
                        "disable_elevenlabs" -> {
                            settingsRepository.updateSettings { it.copy(elevenLabsEnabled = false) }
                            "ElevenLabs Voice OFF kar diya hai."
                        }
                        "sleep_offline_standby" -> {
                            ZenithFloatingBubbleService.stop(appContext)
                            ZenithLiveAgentBus.clearHud()
                            ZenithWakeWordService.requestPendingAction("SLEEP_STANDBY")
                            "Bubble hata kar silent standby par ja raha hoon — jab Hey Pablo bolenge wapis aa jaunga."
                        }
                        "full_shutdown" -> {
                            when (val dec = AgentConfirmationGate.requireOrConsume("control_zenith_system_full_shutdown", "Stop ZENITH background service and floating bubble completely", ActionRisk.DESTRUCTIVE, args.optString("confirmationToken"))) {
                                is ConfirmationDecision.NeedsConfirmation -> dec.promptMessage
                                ConfirmationDecision.Approved -> {
                                    settingsRepository.updateSettings { it.copy(wakeWordEnabled = false) }
                                    ZenithFloatingBubbleService.stop(appContext)
                                    ZenithLiveAgentBus.clearHud()
                                    ZenithWakeWordService.requestPendingAction("FULL_SHUTDOWN")
                                    "Confirmed: stopping ZENITH background service and bubble."
                                }
                            }
                        }
                        else -> "Unknown system action: $action"
                    }
                    ToolExecutionResult("control_zenith_system", ToolExecutionStatus.COMPLETED, msg)
                }
            )
        )
    }

    private fun registerWebSearchTools(
        registry: ZenithToolRegistry,
        web: ZenithWebSearchEngine
    ) {
        registry.register(
            RegisteredTool(
                name = "web_search",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"},"maxResults":{"type":"integer","minimum":3,"maximum":15}},"required":["query"]}""",
                purpose = "Search the entire live open web (global websites, live news, weather, cricket scores, rates, Wikipedia) and return top results with URLs and snippets.",
                inputSchema = """{"query":"string","maxResults":10}""",
                handler = { args, _ ->
                    val data = web.searchOpenWeb(args.optString("query"), args.optInt("maxResults", 10))
                    val count = data.optInt("resultCount", 0)
                    ToolExecutionResult("web_search", ToolExecutionStatus.COMPLETED, "Found $count live web results.", data.toString())
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "read_webpage",
                parametersSchemaJson = """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}""",
                purpose = "Fetch and read clean text content from any website URL returned by web_search for deeper details.",
                inputSchema = """{"url":"https://..."}""",
                handler = { args, _ ->
                    val data = web.readWebpage(args.optString("url"))
                    val ok = data.optBoolean("success", false)
                    ToolExecutionResult(
                        "read_webpage",
                        if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
                        if (ok) "Read webpage content from ${data.optString("domain")}." else "Could not read webpage.",
                        data.toString()
                    )
                }
            )
        )
    }

    private fun registerNavigationTools(registry: ZenithToolRegistry) {
        registry.register(
            RegisteredTool(
                name = "navigate_to_screen",
                parametersSchemaJson = """{"type":"object","properties":{"screen":{"type":"string","enum":["HOME","CHAT","VOICE","MEMORY","SETTINGS","UPDATES","AUTOMATION","ROUTINES"]}},"required":["screen"]}""",
                purpose = "Open a specific screen inside the ZENITH app (HOME, CHAT, VOICE, MEMORY, SETTINGS, or UPDATES).",
                inputSchema = """{"screen":"HOME|CHAT|VOICE|MEMORY|SETTINGS|UPDATES"}""",
                handler = { args, _ ->
                    val raw = args.optString("screen").trim().uppercase()
                    val route = when (raw) {
                        "HOME" -> ZenithRoutes.HOME
                        "CHAT" -> ZenithRoutes.CHAT
                        "VOICE" -> ZenithRoutes.VOICE
                        "MEMORY", "MEMORY_VAULT" -> ZenithRoutes.MEMORY
                        "SETTINGS" -> ZenithRoutes.SETTINGS
                        "UPDATES", "UPDATE_CENTER" -> ZenithRoutes.UPDATES
                        "AUTOMATION", "AUTOMATION_HUB" -> ZenithRoutes.AUTOMATION
                        "ROUTINES", "WAKE_WORD" -> ZenithRoutes.ROUTINES
                        else -> null
                    } ?: return@RegisteredTool ToolExecutionResult(
                        toolName = "navigate_to_screen",
                        status = ToolExecutionStatus.FAILED,
                        summary = "Unknown screen '$raw'. Valid screens: HOME, CHAT, VOICE, MEMORY, SETTINGS, UPDATES."
                    )
                    ZenithNavigationBus.navigateTo(route)
                    ToolExecutionResult(
                        toolName = "navigate_to_screen",
                        status = ToolExecutionStatus.COMPLETED,
                        summary = "Navigated to $raw screen."
                    )
                }
            )
        )
    }

    private fun registerProEcosystemTools(registry: ZenithToolRegistry, appContext: Context) {
        registry.register(
            RegisteredTool(
                name = "pro_api_hub",
                parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string","enum":["status","set_key","clear_key"]},"service":{"type":"string","enum":["groq","gemini","tavily","youtube","mcp_url"]},"value":{"type":"string"}},"required":["action"]}""",
                purpose = "Check status of ZENITH Pro external tools or save/clear free API keys (groq, gemini, tavily, youtube, mcp_url).",
                inputSchema = """{"action":"status|set_key|clear_key","service":"groq|gemini|tavily|youtube|mcp_url","value":"API key or URL"}""",
                handler = { args, _ ->
                    when (args.optString("action").trim().lowercase()) {
                        "status" -> ToolExecutionResult(
                            toolName = "pro_api_hub",
                            status = ToolExecutionStatus.COMPLETED,
                            summary = ZenithApiHub.getStatusReport(appContext)
                        )
                        "set_key" -> {
                            val svc = args.optString("service").trim()
                            val value = args.optString("value", args.optString("key", "")).trim()
                            ZenithApiHub.saveKey(appContext, svc, value).fold(
                                onSuccess = { saved ->
                                    ToolExecutionResult(
                                        toolName = "pro_api_hub",
                                        status = ToolExecutionStatus.COMPLETED,
                                        summary = "Saved '$saved' key in ZENITH Pro API Hub.\n${ZenithApiHub.getStatusReport(appContext)}"
                                    )
                                },
                                onFailure = { err ->
                                    ToolExecutionResult(
                                        toolName = "pro_api_hub",
                                        status = ToolExecutionStatus.FAILED,
                                        summary = err.message ?: "Failed to save key."
                                    )
                                }
                            )
                        }
                        "clear_key" -> {
                            val svc = args.optString("service").trim()
                            val ok = ZenithApiHub.clearKey(appContext, svc)
                            ToolExecutionResult(
                                toolName = "pro_api_hub",
                                status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
                                summary = if (ok) "Cleared '$svc' key from API Hub." else "Unknown service '$svc'."
                            )
                        }
                        else -> ToolExecutionResult(
                            toolName = "pro_api_hub",
                            status = ToolExecutionStatus.FAILED,
                            summary = "Use action: status, set_key, or clear_key."
                        )
                    }
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "live_weather",
                parametersSchemaJson = """{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}""",
                purpose = "Get instant real-time weather, temperature, humidity, wind, and daily forecast for any city via Open-Meteo (zero key, 0.3s).",
                inputSchema = """{"city":"Faisalabad"}""",
                handler = { args, _ ->
                    val city = args.optString("city", "Faisalabad").trim()
                    ProFreeApisEngine.fetchLiveWeather(city).fold(
                        onSuccess = { ToolExecutionResult(toolName = "live_weather", status = ToolExecutionStatus.COMPLETED, summary = it) },
                        onFailure = { ToolExecutionResult(toolName = "live_weather", status = ToolExecutionStatus.FAILED, summary = it.message ?: "Weather lookup failed") }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "live_currency",
                parametersSchemaJson = """{"type":"object","properties":{"base":{"type":"string"},"target":{"type":"string"},"amount":{"type":"number"}},"required":["base","target"]}""",
                purpose = "Get live real-time foreign exchange / currency conversion rates (e.g., USD to PKR, SAR to PKR) directly via Open ER-API.",
                inputSchema = """{"base":"USD","target":"PKR","amount":1}""",
                handler = { args, _ ->
                    val base = args.optString("base", "USD").trim()
                    val target = args.optString("target", "PKR").trim()
                    val amt = args.optDouble("amount", 1.0).takeIf { !it.isNaN() && it > 0.0 } ?: 1.0
                    ProFreeApisEngine.fetchCurrencyRate(base, target, amt).fold(
                        onSuccess = { ToolExecutionResult(toolName = "live_currency", status = ToolExecutionStatus.COMPLETED, summary = it) },
                        onFailure = { ToolExecutionResult(toolName = "live_currency", status = ToolExecutionStatus.FAILED, summary = it.message ?: "Currency lookup failed") }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "clean_web_reader",
                parametersSchemaJson = """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}""",
                purpose = "Read clean article text from any http/https webpage URL via Jina Reader (r.jina.ai) without HTML clutter.",
                inputSchema = """{"url":"https://example.com/article"}""",
                handler = { args, _ ->
                    val url = args.optString("url").trim()
                    ProFreeApisEngine.readWebpageClean(url).fold(
                        onSuccess = { ToolExecutionResult(toolName = "clean_web_reader", status = ToolExecutionStatus.COMPLETED, summary = it) },
                        onFailure = { ToolExecutionResult(toolName = "clean_web_reader", status = ToolExecutionStatus.FAILED, summary = it.message ?: "Webpage read failed") }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "wiki_facts",
                parametersSchemaJson = """{"type":"object","properties":{"topic":{"type":"string"}},"required":["topic"]}""",
                purpose = "Fetch concise, verified factual summaries from Wikipedia REST API instantly (zero key).",
                inputSchema = """{"topic":"SpaceX Starship"}""",
                handler = { args, _ ->
                    val topic = args.optString("topic").trim()
                    ProFreeApisEngine.fetchWikipediaSummary(topic).fold(
                        onSuccess = { ToolExecutionResult(toolName = "wiki_facts", status = ToolExecutionStatus.COMPLETED, summary = it) },
                        onFailure = { ToolExecutionResult(toolName = "wiki_facts", status = ToolExecutionStatus.FAILED, summary = it.message ?: "Wikipedia lookup failed") }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "pro_web_search",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"},"max_results":{"type":"integer"}},"required":["query"]}""",
                purpose = "Run AI-optimized clean web search via Tavily API (uses free Tavily key in Pro API Hub).",
                inputSchema = """{"query":"latest cricket score Pakistan","max_results":5}""",
                handler = { args, _ ->
                    val query = args.optString("query").trim()
                    val maxR = args.optInt("max_results", 5)
                    ProFreeApisEngine.aiWebSearch(appContext, query, maxR).fold(
                        onSuccess = { ToolExecutionResult(toolName = "pro_web_search", status = ToolExecutionStatus.COMPLETED, summary = it) },
                        onFailure = { ToolExecutionResult(toolName = "pro_web_search", status = ToolExecutionStatus.FAILED, summary = it.message ?: "Tavily search unavailable") }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "youtube_api_search",
                parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"},"max_results":{"type":"integer"}},"required":["query"]}""",
                purpose = "Search YouTube directly via YouTube Data API v3 to get exact video titles, channel names, view counts, and URLs in 0.4s without fragile UI clicking.",
                inputSchema = """{"query":"SpaceX Starship launch","max_results":5}""",
                handler = { args, _ ->
                    val query = args.optString("query").trim()
                    val maxR = args.optInt("max_results", 5)
                    ProFreeApisEngine.searchYouTubeApi(appContext, query, maxR).fold(
                        onSuccess = { ToolExecutionResult(toolName = "youtube_api_search", status = ToolExecutionStatus.COMPLETED, summary = it) },
                        onFailure = { ToolExecutionResult(toolName = "youtube_api_search", status = ToolExecutionStatus.FAILED, summary = it.message ?: "YouTube API unavailable") }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "android_deep_link",
                parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string","enum":["play_store_search","play_store_app","youtube_search","youtube_watch","maps_search","whatsapp_chat","dial","open_url"]},"target":{"type":"string"}},"required":["action","target"]}""",
                purpose = "Jump directly to Play Store search, YouTube search/video, Maps, WhatsApp number, Dialer, or Web URL in 1 native OS Intent (eliminates search-bar clicking).",
                inputSchema = """{"action":"play_store_search|youtube_search|youtube_watch|maps_search|whatsapp_chat|dial|open_url","target":"Telegram"}""",
                handler = { args, _ ->
                    val action = args.optString("action").trim()
                    val target = args.optString("target", args.optString("query", "")).trim()
                    AndroidDeepLinkLauncher.launch(appContext, action, target).fold(
                        onSuccess = { msg ->
                            kotlinx.coroutines.delay(950L)
                            val svc = com.zenith.assistant.automation.ZenithAccessibilityService.instance
                            val screen = svc?.seeInteractiveControlsOnly(maxItems = 34).orEmpty()
                            val combined = if (screen.isNotBlank()) "$msg\n--- LOADED DEEP-LINK SCREEN ---\n$screen" else msg
                            ToolExecutionResult(toolName = "android_deep_link", status = ToolExecutionStatus.COMPLETED, summary = combined)
                        },
                        onFailure = { ToolExecutionResult(toolName = "android_deep_link", status = ToolExecutionStatus.FAILED, summary = it.message ?: "Deep link failed") }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "vision_see_screen",
                parametersSchemaJson = """{"type":"object","properties":{"question":{"type":"string"}},"required":["question"]}""",
                purpose = "Capture a live screenshot of the phone screen and inspect it visually via Gemini 2.5 Flash Vision when Accessibility text is unclear or icon-only.",
                inputSchema = """{"question":"What icons, popup options, or exact app rating/size are visible on screen?"}""",
                handler = { args, _ ->
                    val question = args.optString("question", "Describe the visible screen, active popups, and key data clearly.").trim()
                    val svc = com.zenith.assistant.automation.ZenithAccessibilityService.instance
                        ?: return@RegisteredTool ToolExecutionResult(
                            toolName = "vision_see_screen",
                            status = ToolExecutionStatus.FAILED,
                            summary = "Accessibility Service is not enabled."
                        )
                    val shot = com.zenith.assistant.automation.AccessibilityScreenshotHelper.captureJpegBase64(svc)
                    shot.fold(
                        onSuccess = { b64 ->
                            ProFreeApisEngine.analyzeScreenshotWithGeminiVision(appContext, b64, question).fold(
                                onSuccess = { ToolExecutionResult(toolName = "vision_see_screen", status = ToolExecutionStatus.COMPLETED, summary = it) },
                                onFailure = { ToolExecutionResult(toolName = "vision_see_screen", status = ToolExecutionStatus.FAILED, summary = it.message ?: "Vision analysis failed") }
                            )
                        },
                        onFailure = { err ->
                            ToolExecutionResult(toolName = "vision_see_screen", status = ToolExecutionStatus.FAILED, summary = err.message ?: "Screenshot failed")
                        }
                    )
                }
            )
        )

        registry.register(
            RegisteredTool(
                name = "mcp_bridge",
                parametersSchemaJson = """{"type":"object","properties":{"tool_name":{"type":"string"},"arguments_json":{"type":"string"}},"required":["tool_name"]}""",
                purpose = "Call an external MCP / webhook tool server configured in ZENITH Pro API Hub.",
                inputSchema = """{"tool_name":"external_tool","arguments_json":"{}"}""",
                handler = { args, _ ->
                    val tName = args.optString("tool_name").trim()
                    val argObj = runCatching { JSONObject(args.optString("arguments_json", "{}")) }.getOrElse { JSONObject() }
                    ProFreeApisEngine.callMcpBridge(appContext, tName, argObj).fold(
                        onSuccess = { ToolExecutionResult(toolName = "mcp_bridge", status = ToolExecutionStatus.COMPLETED, summary = it) },
                        onFailure = { ToolExecutionResult(toolName = "mcp_bridge", status = ToolExecutionStatus.FAILED, summary = it.message ?: "MCP bridge failed") }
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
