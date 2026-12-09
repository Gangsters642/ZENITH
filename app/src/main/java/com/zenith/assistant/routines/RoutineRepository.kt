package com.zenith.assistant.routines

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val Context.routinesDataStore by preferencesDataStore(name = "zenith_routines_store")

interface RoutineGateway {
    fun observeRoutines(): Flow<List<ZenithRoutine>>
    suspend fun getAllRoutines(): List<ZenithRoutine>
    suspend fun getById(id: String): ZenithRoutine?
    suspend fun createRoutine(name: String, prompt: String, hour: Int, minute: Int): ZenithRoutine
    suspend fun setRoutineEnabled(nameOrId: String, enabled: Boolean): ZenithRoutine?
    suspend fun deleteRoutine(nameOrId: String): Boolean
    suspend fun runRoutineNow(nameOrId: String): ZenithRoutine?
    suspend fun recordRun(id: String, summary: String)
}

class RoutineRepository(private val appContext: Context) : RoutineGateway {

    private val keyJson = stringPreferencesKey("routines_json")

    override fun observeRoutines(): Flow<List<ZenithRoutine>> =
        appContext.routinesDataStore.data.map { prefs -> decode(prefs[keyJson].orEmpty()) }

    override suspend fun getAllRoutines(): List<ZenithRoutine> = observeRoutines().first()

    override suspend fun getById(id: String): ZenithRoutine? = getAllRoutines().firstOrNull { it.id == id }

    override suspend fun createRoutine(name: String, prompt: String, hour: Int, minute: Int): ZenithRoutine {
        val routine = ZenithRoutine(
            name = name.trim().ifEmpty { "Daily Routine" },
            prompt = prompt.trim(),
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            enabled = true
        )
        val current = getAllRoutines().toMutableList()
        current.add(routine)
        saveAll(current)
        scheduleWork(routine)
        return routine
    }

    override suspend fun setRoutineEnabled(nameOrId: String, enabled: Boolean): ZenithRoutine? {
        val current = getAllRoutines().toMutableList()
        val idx = findIndex(current, nameOrId)
        if (idx < 0) return null
        val updated = current[idx].copy(enabled = enabled)
        current[idx] = updated
        saveAll(current)
        if (enabled) scheduleWork(updated) else cancelWork(updated.id)
        return updated
    }

    override suspend fun deleteRoutine(nameOrId: String): Boolean {
        val current = getAllRoutines().toMutableList()
        val idx = findIndex(current, nameOrId)
        if (idx < 0) return false
        val removed = current.removeAt(idx)
        saveAll(current)
        cancelWork(removed.id)
        return true
    }

    override suspend fun runRoutineNow(nameOrId: String): ZenithRoutine? {
        val current = getAllRoutines()
        val idx = findIndex(current, nameOrId)
        if (idx < 0) return null
        val target = current[idx]
        val req = OneTimeWorkRequestBuilder<ZenithRoutineWorker>()
            .setInputData(Data.Builder().putString(ZenithRoutineWorker.KEY_ROUTINE_ID, target.id).build())
            .build()
        WorkManager.getInstance(appContext).enqueue(req)
        return target
    }

    override suspend fun recordRun(id: String, summary: String) {
        val current = getAllRoutines().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) {
            current[idx] = current[idx].copy(lastRunAt = System.currentTimeMillis(), lastResult = summary)
            saveAll(current)
        }
    }

    private fun scheduleWork(routine: ZenithRoutine) {
        val delayMs = RoutineSchedulerMath.computeInitialDelayMillis(routine.hour, routine.minute)
        val req = PeriodicWorkRequestBuilder<ZenithRoutineWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(Data.Builder().putString(ZenithRoutineWorker.KEY_ROUTINE_ID, routine.id).build())
            .build()
        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
            uniqueWorkName(routine.id),
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
    }

    private fun cancelWork(id: String) {
        WorkManager.getInstance(appContext).cancelUniqueWork(uniqueWorkName(id))
    }

    private fun uniqueWorkName(id: String) = "zenith_routine_$id"

    private fun findIndex(list: List<ZenithRoutine>, q: String): Int {
        val cleaned = q.trim()
        return list.indexOfFirst { it.id.equals(cleaned, ignoreCase = true) || it.name.contains(cleaned, ignoreCase = true) }
    }

    private suspend fun saveAll(list: List<ZenithRoutine>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("name", r.name)
                put("prompt", r.prompt)
                put("hour", r.hour)
                put("minute", r.minute)
                put("enabled", r.enabled)
                put("lastRunAt", r.lastRunAt)
                put("lastResult", r.lastResult)
            })
        }
        appContext.routinesDataStore.edit { it[keyJson] = arr.toString() }
    }

    private fun decode(raw: String): List<ZenithRoutine> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ZenithRoutine(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    prompt = o.optString("prompt"),
                    hour = o.optInt("hour", 8),
                    minute = o.optInt("minute", 0),
                    enabled = o.optBoolean("enabled", true),
                    lastRunAt = o.optLong("lastRunAt", 0L),
                    lastResult = o.optString("lastResult", "")
                )
            }
        }.getOrDefault(emptyList())
    }
}
