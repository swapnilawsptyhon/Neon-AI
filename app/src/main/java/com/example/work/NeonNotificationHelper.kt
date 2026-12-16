package com.example.work

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import com.example.MainActivity
import com.example.R
import com.example.model.EngineUsed
import com.example.model.StudioTab

object NeonNotificationHelper {
    const val CHANNEL_PROGRESS_ID = "neon_ai_background_progress"
    const val CHANNEL_RESULTS_ID = "neon_ai_background_results"
    const val EXTRA_OPEN_TAB = "extra_open_neon_tab"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS_ID,
            context.getString(R.string.notif_channel_progress_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notif_channel_progress_desc)
            setShowBadge(false)
        }

        val resultsChannel = NotificationChannel(
            CHANNEL_RESULTS_ID,
            context.getString(R.string.notif_channel_results_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notif_channel_results_desc)
        }

        manager.createNotificationChannel(progressChannel)
        manager.createNotificationChannel(resultsChannel)
    }

    fun buildForegroundInfo(
        context: Context,
        taskId: String,
        taskType: BackgroundTaskType,
        activeEngine: EngineUsed
    ): ForegroundInfo {
        ensureChannels(context)
        val notificationId = taskId.hashCode() and 0x7FFFFFFF
        val notification = buildProgressNotification(
            context = context,
            taskType = taskType,
            activeEngine = activeEngine
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    fun buildProgressNotification(
        context: Context,
        taskType: BackgroundTaskType,
        activeEngine: EngineUsed
    ): Notification {
        val actionLabel = when (taskType) {
            BackgroundTaskType.CHAT -> "Processing Studio prompt"
            BackgroundTaskType.BLUEPRINT -> "Synthesizing Prompt Lab blueprint"
            BackgroundTaskType.SHOPPER -> "Curating Neon Shop picks"
        }
        val targetTab = tabForTaskType(taskType)
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_neon_notification)
            .setContentTitle(context.getString(R.string.notif_running_title, activeEngine.displayName))
            .setContentText("$actionLabel in the background…")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(createLaunchIntent(context, targetTab))
            .build()
    }

    fun postCompletionNotification(
        context: Context,
        record: BackgroundTaskRecord
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val targetTab = tabForTaskType(record.type)
        val succeeded = record.status == BackgroundTaskStatus.COMPLETED
        val title = if (succeeded) {
            when (record.type) {
                BackgroundTaskType.CHAT -> "Neon AI reply ready (${record.activeEngine.displayName})"
                BackgroundTaskType.BLUEPRINT -> "Blueprint ready: ${record.blueprintTitle ?: "Neon Blueprint"}"
                BackgroundTaskType.SHOPPER -> "Neon Shop recommendations ready"
            }
        } else {
            "Neon AI background task failed"
        }
        val preview = if (succeeded) {
            (record.blueprintSummary ?: record.resultText ?: "Tap to view result in Neon AI.")
                .replace('\n', ' ')
                .take(140)
        } else {
            record.errorMessage ?: "Tap to inspect or retry."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_RESULTS_ID)
            .setSmallIcon(R.drawable.ic_neon_notification)
            .setContentTitle(title)
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(createLaunchIntent(context, targetTab))
            .build()

        val notificationId = (record.id.hashCode() and 0x7FFFFFFF) + 1
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked between check and notify
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun tabForTaskType(type: BackgroundTaskType): StudioTab = when (type) {
        BackgroundTaskType.CHAT -> StudioTab.STUDIO
        BackgroundTaskType.BLUEPRINT -> StudioTab.LAB
        BackgroundTaskType.SHOPPER -> StudioTab.SHOP
    }

    private fun createLaunchIntent(context: Context, tab: StudioTab): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, tab.name)
        }
        return PendingIntent.getActivity(
            context,
            tab.ordinal,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
