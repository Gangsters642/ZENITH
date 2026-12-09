package com.zenith.assistant.routines

import java.util.Calendar
import java.util.UUID

data class ZenithRoutine(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val prompt: String,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean = true,
    val lastRunAt: Long = 0L,
    val lastResult: String = ""
) {
    fun formattedTime(): String = String.format(java.util.Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
}

object RoutineSchedulerMath {
    fun computeInitialDelayMillis(hour: Int, minute: Int, nowMillis: Long = System.currentTimeMillis()): Long {
        val target = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMillis) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return (target.timeInMillis - nowMillis).coerceAtLeast(1_000L)
    }
}
