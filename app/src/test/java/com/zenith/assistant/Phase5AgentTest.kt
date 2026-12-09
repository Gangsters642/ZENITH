package com.zenith.assistant

import com.zenith.assistant.automation.DirectCommsController
import com.zenith.assistant.brain.tools.ToolExecutionContext
import com.zenith.assistant.brain.tools.ToolExecutionStatus
import com.zenith.assistant.brain.tools.ZenithAppToolsRegistrar
import com.zenith.assistant.brain.tools.ZenithToolRegistry
import com.zenith.assistant.data.local.MemoryDao
import com.zenith.assistant.data.local.MemoryEntity
import com.zenith.assistant.domain.model.MemoryCategory
import com.zenith.assistant.memory.MemoryManager
import com.zenith.assistant.routines.RoutineGateway
import com.zenith.assistant.routines.RoutineSchedulerMath
import com.zenith.assistant.routines.ZenithRoutine
import com.zenith.assistant.security.BackupCrypto
import com.zenith.assistant.voice.WakeWordMatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5AgentTest {

    private class EmptyMemDao : MemoryDao {
        private val f = MutableStateFlow<List<MemoryEntity>>(emptyList())
        override fun observeAllMemories(): Flow<List<MemoryEntity>> = f
        override fun observeMemoryCount(): Flow<Int> = f.map { it.size }
        override suspend fun getAllMemories(): List<MemoryEntity> = emptyList()
        override suspend fun getMemoryById(id: String): MemoryEntity? = null
        override suspend fun getMemoriesByCategory(category: MemoryCategory): List<MemoryEntity> = emptyList()
        override suspend fun getRecentMemories(limit: Int): List<MemoryEntity> = emptyList()
        override suspend fun getImportantMemories(minImportance: Int, limit: Int): List<MemoryEntity> = emptyList()
        override suspend fun searchMemories(query: String): List<MemoryEntity> = emptyList()
        override suspend fun insertMemory(memory: MemoryEntity) {}
        override suspend fun updateMemory(memory: MemoryEntity) {}
        override suspend fun deleteMemoryById(id: String) {}
        override suspend fun clearAllMemories() {}
    }

    private class FakeRoutineGateway : RoutineGateway {
        private val items = MutableStateFlow<List<ZenithRoutine>>(emptyList())
        override fun observeRoutines(): Flow<List<ZenithRoutine>> = items
        override suspend fun getAllRoutines(): List<ZenithRoutine> = items.value
        override suspend fun getById(id: String): ZenithRoutine? = items.value.firstOrNull { it.id == id }
        override suspend fun createRoutine(name: String, prompt: String, hour: Int, minute: Int): ZenithRoutine {
            val r = ZenithRoutine(name = name, prompt = prompt, hour = hour, minute = minute)
            items.value = items.value + r
            return r
        }
        override suspend fun setRoutineEnabled(nameOrId: String, enabled: Boolean): ZenithRoutine? {
            val found = items.value.firstOrNull { it.name.contains(nameOrId, ignoreCase = true) } ?: return null
            val upd = found.copy(enabled = enabled)
            items.value = items.value.map { if (it.id == found.id) upd else it }
            return upd
        }
        override suspend fun deleteRoutine(nameOrId: String): Boolean {
            val before = items.value.size
            items.value = items.value.filterNot { it.name.contains(nameOrId, ignoreCase = true) }
            return items.value.size < before
        }
        override suspend fun runRoutineNow(nameOrId: String): ZenithRoutine? =
            items.value.firstOrNull { it.name.contains(nameOrId, ignoreCase = true) }
        override suspend fun recordRun(id: String, summary: String) {}
    }

    @Test
    fun wakeWordMatcherDetectsNaturalVariationsAndRejectsNoise() {
        assertTrue(WakeWordMatcher.matches("Hey Zenith open YouTube"))
        assertTrue(WakeWordMatcher.matches("OK ZENITH!"))
        assertTrue(WakeWordMatcher.matches("zenith battery kitni hai"))
        assertFalse(WakeWordMatcher.matches("hello world how are you"))
    }

    @Test
    fun backupCryptoEncryptsAndDecryptsAndRejectsWrongPassphrase() {
        val secretPayload = """{"provider":"deepseek","apiKey":"sk-test-12345"}"""
        val encrypted = BackupCrypto.encrypt(secretPayload, "StrongPass2026")
        assertTrue(encrypted.startsWith("ZBAK1:"))
        assertFalse(encrypted.contains("sk-test-12345"))

        val decrypted = BackupCrypto.decrypt(encrypted, "StrongPass2026").getOrThrow()
        assertEquals(secretPayload, decrypted)

        val wrong = BackupCrypto.decrypt(encrypted, "WrongPass")
        assertTrue(wrong.isFailure)
    }

    @Test
    fun routineSchedulerMathAndBrainToolsWorkEndToEnd() = runTest {
        val delay = RoutineSchedulerMath.computeInitialDelayMillis(8, 30)
        assertTrue(delay >= 1_000L)
        assertEquals("+923001234567", DirectCommsController.sanitizePhone("+92 300-123-4567"))

        val routines = FakeRoutineGateway()
        val registry = ZenithToolRegistry()
        ZenithAppToolsRegistrar.registerAll(
            registry = registry,
            memoryManager = MemoryManager(EmptyMemDao()),
            routineGateway = routines
        )

        val ctx = ToolExecutionContext()
        val create = registry.execute(
            "create_routine",
            JSONObject("""{"name":"Morning Briefing","prompt":"Check battery and notifications","hour":8,"minute":0}"""),
            ctx
        )
        assertEquals(ToolExecutionStatus.COMPLETED, create.status)
        assertEquals(1, routines.getAllRoutines().size)

        val pause = registry.execute("toggle_routine", JSONObject("""{"nameOrId":"Morning","enabled":false}"""), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, pause.status)
        assertFalse(routines.getAllRoutines().first().enabled)

        val del = registry.execute("delete_routine", JSONObject("""{"nameOrId":"Morning"}"""), ctx)
        assertEquals(ToolExecutionStatus.COMPLETED, del.status)
        assertTrue(routines.getAllRoutines().isEmpty())
    }
}
