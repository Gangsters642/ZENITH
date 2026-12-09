package com.zenith.assistant.routines

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.zenith.assistant.ZenithApplication
import kotlinx.coroutines.flow.first

class ZenithRoutineWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val routineId = inputData.getString(KEY_ROUTINE_ID) ?: return Result.failure()
        val app = applicationContext as? ZenithApplication ?: return Result.failure()
        val container = app.container
        val routine = container.routineRepository.getById(routineId) ?: return Result.success()

        val settings = container.settingsRepository.settingsFlow.first()
        val outcome = container.chatRepository.sendMessage(
            text = "[Scheduled Routine: ${routine.name}] ${routine.prompt}",
            settings = settings
        )

        val summary = outcome.fold(
            onSuccess = { it.aiMessage.content.take(300) },
            onFailure = { "Routine failed: ${it.localizedMessage ?: "Provider unreachable"}" }
        )

        container.routineRepository.recordRun(routineId, summary)
        postResultNotification(routine.name, summary)
        return Result.success()
    }

    private fun postResultNotification(title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "ZENITH Scheduled Routines", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("ZENITH Routine: $title")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        nm.notify(title.hashCode(), notif)
    }

    companion object {
        const val KEY_ROUTINE_ID = "routine_id"
        private const val CHANNEL_ID = "zenith_routines_channel"
    }
}
