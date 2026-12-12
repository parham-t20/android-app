package com.example.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AppPreferences
import com.example.data.db.AutomationTaskEntity
import com.example.i18n.AppLanguage
import com.example.i18n.stringsFor

interface TaskEventNotifier {
    fun notifyTaskCompleted(task: AutomationTaskEntity, prefs: AppPreferences)
    fun notifyTaskFailed(task: AutomationTaskEntity, reason: String, prefs: AppPreferences)
    fun notifyAutomationDetected(
        task: AutomationTaskEntity,
        chatTitle: String,
        buttonText: String,
        prefs: AppPreferences
    )
}

class TeleflowNotifier(private val context: Context) : TaskEventNotifier {

    companion object {
        const val CHANNEL_SERVICE = "teleflow_service_channel"
        const val CHANNEL_EVENTS = "teleflow_events_channel"
        const val FOREGROUND_NOTIFICATION_ID = 1001
    }

    private val notificationManager: NotificationManager?
        get() = runCatching {
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        }.getOrNull()

    fun ensureChannels(language: AppLanguage = AppLanguage.EN) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val strings = stringsFor(language)
                val serviceChannel = NotificationChannel(
                    CHANNEL_SERVICE,
                    strings.notifServiceChannelName,
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                }
                val eventsChannel = NotificationChannel(
                    CHANNEL_EVENTS,
                    strings.notifEventsChannelName,
                    NotificationManager.IMPORTANCE_DEFAULT
                )
                notificationManager?.createNotificationChannel(serviceChannel)
                notificationManager?.createNotificationChannel(eventsChannel)
            }
        }
    }

    private fun launchAppPendingIntent(): PendingIntent? {
        return runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }.getOrNull()
    }

    fun buildFallbackForegroundNotification(): Notification {
        ensureChannels(AppLanguage.EN)
        val builder = NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_teleflow)
            .setContentTitle("TELEFLOW")
            .setContentText("Background Service Active")
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        launchAppPendingIntent()?.let { builder.setContentIntent(it) }
        val notification = builder.build()
        notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
        return notification
    }

    fun buildForegroundNotification(
        activeAccountsCount: Int,
        activeTasksCount: Int,
        statusLabel: String,
        language: AppLanguage
    ): Notification {
        return runCatching {
            ensureChannels(language)
            val strings = stringsFor(language)
            val body = runCatching {
                String.format(
                    strings.notifServiceRunningBodyFormat,
                    activeAccountsCount,
                    activeTasksCount,
                    statusLabel
                )
            }.getOrElse {
                "$activeAccountsCount • $activeTasksCount • $statusLabel"
            }
            val builder = NotificationCompat.Builder(context, CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_stat_teleflow)
                .setContentTitle(strings.notifServiceRunningTitle)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
            launchAppPendingIntent()?.let { builder.setContentIntent(it) }
            val notification = builder.build()
            notification.flags = notification.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            notification
        }.getOrElse {
            buildFallbackForegroundNotification()
        }
    }

    fun notifyTaskStarted(task: AutomationTaskEntity, prefs: AppPreferences) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = (2000 + (task.id % 10000L)).toInt(),
            title = "${strings.notifTaskStarted} • ${accountLabel(task.accountSlot, prefs.language)}",
            body = task.name,
            prefs = prefs
        )
    }

    fun notifyTaskPaused(task: AutomationTaskEntity, prefs: AppPreferences) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = (2100 + (task.id % 10000L)).toInt(),
            title = "${strings.notifTaskPaused} • ${accountLabel(task.accountSlot, prefs.language)}",
            body = task.name,
            prefs = prefs
        )
    }

    override fun notifyTaskCompleted(task: AutomationTaskEntity, prefs: AppPreferences) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = (2200 + (task.id % 10000L)).toInt(),
            title = "${strings.notifTaskCompleted} • ${accountLabel(task.accountSlot, prefs.language)}",
            body = task.name,
            prefs = prefs
        )
    }

    override fun notifyTaskFailed(task: AutomationTaskEntity, reason: String, prefs: AppPreferences) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = (2300 + (task.id % 10000L)).toInt(),
            title = "${strings.notifTaskFailed} • ${accountLabel(task.accountSlot, prefs.language)}",
            body = "${task.name}: $reason",
            prefs = prefs
        )
    }

    override fun notifyAutomationDetected(
        task: AutomationTaskEntity,
        chatTitle: String,
        buttonText: String,
        prefs: AppPreferences
    ) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = (2400 + (System.currentTimeMillis() % 1000)).toInt(),
            title = "${strings.notifAutomationDetected} • ${accountLabel(task.accountSlot, prefs.language)}",
            body = "${task.name} ($chatTitle): [$buttonText]",
            prefs = prefs
        )
    }

    fun notifyConnectionLost(slotId: Int, prefs: AppPreferences) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = 3000 + slotId,
            title = "${strings.notifConnectionLost} • ${accountLabel(slotId, prefs.language)}",
            body = strings.statusDisconnected,
            prefs = prefs
        )
    }

    fun notifyConnectionRestored(slotId: Int, prefs: AppPreferences) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = 3100 + slotId,
            title = "${strings.notifConnectionRestored} • ${accountLabel(slotId, prefs.language)}",
            body = strings.statusConnected,
            prefs = prefs
        )
    }

    fun notifyAuthRequired(slotId: Int, prefs: AppPreferences) {
        val strings = stringsFor(prefs.language)
        postEventNotification(
            id = 3200 + slotId,
            title = "${strings.notifAuthRequired} • ${accountLabel(slotId, prefs.language)}",
            body = strings.verifyTitle,
            prefs = prefs
        )
    }

    private fun accountLabel(slotId: Int, language: AppLanguage): String {
        val strings = stringsFor(language)
        return if (slotId == 1) strings.accountSlot1 else strings.accountSlot2
    }

    private fun postEventNotification(
        id: Int,
        title: String,
        body: String,
        prefs: AppPreferences
    ) {
        runCatching {
            if (!prefs.notificationsEnabled) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }
            ensureChannels(prefs.language)
            val builder = NotificationCompat.Builder(context, CHANNEL_EVENTS)
                .setSmallIcon(R.drawable.ic_stat_teleflow)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            launchAppPendingIntent()?.let { builder.setContentIntent(it) }
            val notification = builder.build()
            NotificationManagerCompat.from(context).notify(id, notification)
        }
    }
}
