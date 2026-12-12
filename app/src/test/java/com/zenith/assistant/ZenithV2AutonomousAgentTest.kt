package com.zenith.assistant

import com.zenith.assistant.agent.ActionRisk
import com.zenith.assistant.agent.AgentConfirmationGate
import com.zenith.assistant.agent.AgentExecutionContext
import com.zenith.assistant.agent.AgentPhase
import com.zenith.assistant.agent.AgentTaskStateTracker
import com.zenith.assistant.agent.ConfirmationDecision
import com.zenith.assistant.agent.ToolArgumentValidator
import com.zenith.assistant.agent.withScopedTools
import com.zenith.assistant.automation.ZenithAccessibilityService
import com.zenith.assistant.brain.MasterMindBrain
import com.zenith.assistant.brain.OwnerContext
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.domain.model.MemoryItem
import com.zenith.assistant.contacts.ZenithContactsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ZenithV2AutonomousAgentTest {

    @Before
    fun setup() {
        AgentConfirmationGate.cancelAll()
    }

    @Test
    fun validator_rejectsMissingRequiredAndInvalidTypesAndBounds() {
        val schema = """
            {
              "type": "object",
              "properties": {
                "id": {"type": "integer", "minimum": 1, "maximum": 200},
                "direction": {"type": "string", "enum": ["UP", "DOWN", "LEFT", "RIGHT"]},
                "text": {"type": "string"}
              },
              "required": ["id", "direction"]
            }
        """.trimIndent()

        // Missing required key
        val missing = ToolArgumentValidator.validate(schema, JSONObject().put("id", 2))
        assertFalse(missing.valid)

        // Below minimum
        val outOfRange = ToolArgumentValidator.validate(schema, JSONObject().put("id", 0).put("direction", "DOWN"))
        assertFalse(outOfRange.valid)

        // Invalid enum
        val badEnum = ToolArgumentValidator.validate(schema, JSONObject().put("id", 2).put("direction", "DIAGONAL"))
        assertFalse(badEnum.valid)

        // Valid payload
        val ok = ToolArgumentValidator.validate(schema, JSONObject().put("id", 5).put("direction", "DOWN").put("text", "hi"))
        assertTrue(ok.valid)
    }

    @Test
    fun confirmationGate_enforcesOneTimeTokenAndPreventsReplay() {
        val first = AgentConfirmationGate.requireOrConsume(
            actionName = "delete_contact",
            summary = "Delete contact #9",
            risk = ActionRisk.DESTRUCTIVE,
            providedToken = null
        )
        assertTrue(first is ConfirmationDecision.NeedsConfirmation)
        val token = (first as ConfirmationDecision.NeedsConfirmation).token

        // Wrong action name must NOT pass
        val wrongAction = AgentConfirmationGate.requireOrConsume(
            actionName = "update_contact",
            summary = "Update contact #9",
            risk = ActionRisk.HIGH,
            providedToken = token
        )
        assertTrue(wrongAction is ConfirmationDecision.NeedsConfirmation)

        // Correct action + token succeeds once
        val approved = AgentConfirmationGate.requireOrConsume(
            actionName = "delete_contact",
            summary = "Delete contact #9",
            risk = ActionRisk.DESTRUCTIVE,
            providedToken = token
        )
        assertEquals(ConfirmationDecision.Approved, approved)

        // Replaying same token must fail (one-time use)
        val replay = AgentConfirmationGate.requireOrConsume(
            actionName = "delete_contact",
            summary = "Delete contact #9",
            risk = ActionRisk.DESTRUCTIVE,
            providedToken = token
        )
        assertTrue(replay is ConfirmationDecision.NeedsConfirmation)
    }

    @Test
    fun scopedToolContext_isolatesConcurrentVoiceAndChatCoroutines() = runBlocking {
        val voiceSet = setOf("see_screen", "tap_id")
        val chatSet = setOf("web_search", "read_webpage", "create_contact")

        val voiceJob = async(Dispatchers.Default) {
            withScopedTools(voiceSet, "voice") {
                delay(25)
                assertEquals(voiceSet, AgentExecutionContext.currentAllowedTools())
                assertEquals("voice", AgentExecutionContext.currentSource())
                delay(25)
                AgentExecutionContext.currentAllowedTools()
            }
        }

        val chatJob = async(Dispatchers.Default) {
            withScopedTools(chatSet, "chat") {
                delay(15)
                assertEquals(chatSet, AgentExecutionContext.currentAllowedTools())
                assertEquals("chat", AgentExecutionContext.currentSource())
                delay(35)
                AgentExecutionContext.currentAllowedTools()
            }
        }

        assertEquals(voiceSet, voiceJob.await())
        assertEquals(chatSet, chatJob.await())
        assertEquals(null, AgentExecutionContext.currentAllowedTools())
    }

    @Test
    fun contactsNormalizer_formatsPakistaniAndInternationalNumbers() {
        assertEquals("+923001234567", ZenithContactsManager.normalizePhoneNumber("0300-123-4567"))
        assertEquals("+923001234567", ZenithContactsManager.normalizePhoneNumber("3001234567"))
        assertEquals("+923001234567", ZenithContactsManager.normalizePhoneNumber("0092 300 1234567"))
        assertEquals("+923001234567", ZenithContactsManager.normalizePhoneNumber("+92 300 1234567"))
        assertEquals("+14155550199", ZenithContactsManager.normalizePhoneNumber("+1 (415) 555-0199"))
    }

    @Test
    fun phoneticMatcher_matchesMatterAiToMetaAi() {
        val norm = ZenithAccessibilityService.normalizePhonetic("Matter AI")
        val score = ZenithAccessibilityService.phoneticMatchScore("Matter AI", norm, "Meta AI")
        assertTrue("Expected high phonetic match score, got $score", score >= 0.70)
    }

    @Test
    fun taskStateTracker_tracksLifecycleAndCancellation() {
        val id1 = AgentTaskStateTracker.startTask("WhatsApp par Ahmed ko message bhejo")
        AgentTaskStateTracker.setPlan("Message Ahmed", listOf("Search contact", "Open chat", "Send & verify"))
        assertEquals(AgentPhase.PLANNING, AgentTaskStateTracker.state.value.phase)
        assertEquals(3, AgentTaskStateTracker.state.value.pendingSteps.size)

        AgentTaskStateTracker.recordToolStep("search_contacts_native", "Search Ahmed", true, "Found Ahmed")
        assertEquals(1, AgentTaskStateTracker.state.value.completedSteps.size)
        assertEquals(2, AgentTaskStateTracker.state.value.pendingSteps.size)

        AgentTaskStateTracker.cancel("User interrupted")
        assertTrue(AgentTaskStateTracker.state.value.cancelled)
        assertEquals(AgentPhase.CANCELLED, AgentTaskStateTracker.state.value.phase)

        val id2 = AgentTaskStateTracker.startTask("Flashlight on")
        assertNotEquals(id1, id2)
        AgentTaskStateTracker.complete("Flashlight ON", verified = true)
        assertTrue(AgentTaskStateTracker.state.value.verified)
        assertEquals(AgentPhase.COMPLETED, AgentTaskStateTracker.state.value.phase)
    }

    @Test
    fun masterMindBrain_includesCreatorIdentityAndMemories() {
        val owner = OwnerContext(
            profileLines = listOf("Owner builds Android AI apps"),
            preferenceLines = listOf("Prefers Roman Urdu")
        )
        val mem = listOf(
            MemoryItem(
                id = "m1",
                content = "Favorite drink is doodh patti chai",
                category = MemoryCategory.PREFERENCE
            )
        )
        val prompt = MasterMindBrain.buildMasterSystemHeader(owner, mem, isVoiceMode = true)
        assertTrue(prompt.contains("Muhammad Naeem"))
        assertTrue(prompt.contains("doodh patti chai"))
        assertTrue(prompt.contains("web_search"))
    }
}
