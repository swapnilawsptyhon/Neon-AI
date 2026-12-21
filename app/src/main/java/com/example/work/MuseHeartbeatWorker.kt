package com.example.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R
import com.example.model.MuseApprovalStatus
import com.example.model.MuseAuditEntry
import com.example.model.MuseRiskLevel
import com.example.muse.MuseWorkspaceStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

class MuseHeartbeatWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val heartbeatId = inputData.getString(KEY_HEARTBEAT_ID) ?: return Result.success()
        val store = MuseWorkspaceStore(applicationContext)
        val state = store.load()
        val heartbeat = state.heartbeats.firstOrNull { it.id == heartbeatId }
            ?: return Result.success()
        if (!heartbeat.isEnabled) return Result.success()

        val pendingApprovals = state.approvals.count { it.status == MuseApprovalStatus.PENDING }
        val activeGoals = state.goals.size
        val now = SimpleDateFormat("MMM d • HH:mm", Locale.getDefault()).format(Date())
        val summaryText = "$activeGoals active goal(s), $pendingApprovals approval(s) waiting. Open Muse Hub to run an AI check-in."

        val updatedHeartbeats = state.heartbeats.map { hb ->
            if (hb.id == heartbeatId) {
                hb.copy(lastRunAt = now, lastBrief = summaryText)
            } else {
                hb
            }
        }
        val updatedAudit = if (state.sentinelPolicy.auditAllEvents) {
            (listOf(
                MuseAuditEntry(
                    id = UUID.randomUUID().toString(),
                    action = "Heartbeat Triggered",
                    detail = "${heartbeat.title}: $summaryText",
                    risk = MuseRiskLevel.LOW,
                    outcome = "Notified",
                    timestamp = now
                )
            ) + state.auditLog).take(MuseWorkspaceStore.MAX_AUDIT_ENTRIES)
        } else {
            state.auditLog
        }
        store.save(state.copy(heartbeats = updatedHeartbeats, auditLog = updatedAudit))

        postHeartbeatNotification(
            context = applicationContext,
            notificationId = (heartbeatId.hashCode() and 0x7FFFFFFF) + 2000,
            title = "Muse Heartbeat: ${heartbeat.title}",
            body = summaryText
        )
        return Result.success()
    }

    private fun postHeartbeatNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String
    ) {
        if (!NeonNotificationHelper.canPostNotifications(context)) return
        NeonNotificationHelper.ensureChannels(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, NeonNotificationHelper.CHANNEL_RESULTS_ID)
            .setSmallIcon(R.drawable.ic_neon_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked between check and notify
        }
    }

    companion object {
        const val KEY_HEARTBEAT_ID = "heartbeat_id"
        private const val WORK_NAME_PREFIX = "muse_heartbeat_"

        fun scheduleHeartbeat(
            context: Context,
            heartbeatId: String,
            intervalHours: Int
        ) {
            val safeHours = intervalHours.coerceIn(1, 168).toLong()
            val request = PeriodicWorkRequestBuilder<MuseHeartbeatWorker>(safeHours, TimeUnit.HOURS)
                .setInputData(workDataOf(KEY_HEARTBEAT_ID to heartbeatId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                uniqueWorkName(heartbeatId),
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun cancelHeartbeat(context: Context, heartbeatId: String) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(uniqueWorkName(heartbeatId))
        }

        private fun uniqueWorkName(heartbeatId: String): String = "$WORK_NAME_PREFIX$heartbeatId"
    }
}
