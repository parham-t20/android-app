package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.TeleflowApp
import com.example.data.db.TaskCategory
import com.example.i18n.AppLanguage
import com.example.i18n.stringsFor
import com.example.notifications.TeleflowNotifier
import com.example.scheduler.ExactAlarmScheduler
import com.example.scheduler.ScheduleCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

class TeleflowSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val app = applicationContext as? TeleflowApp
        val lang = runCatching { app?.settingsDataStore?.preferencesFlow?.first()?.language }
            .getOrNull() ?: AppLanguage.EN
        val fallback = TeleflowNotifier(applicationContext)
        val notif = runCatching {
            app?.notifier?.buildForegroundNotification(
                activeAccountsCount = 0,
                activeTasksCount = 0,
                statusLabel = stringsFor(lang).serviceRunning,
                language = lang
            ) ?: fallback.buildForegroundNotification(
                activeAccountsCount = 0,
                activeTasksCount = 0,
                statusLabel = stringsFor(lang).serviceRunning,
                language = lang
            )
        }.getOrElse {
            fallback.buildFallbackForegroundNotification()
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                TeleflowNotifier.FOREGROUND_NOTIFICATION_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(TeleflowNotifier.FOREGROUND_NOTIFICATION_ID, notif)
        }
    }

    override suspend fun doWork(): Result {
        return try {
            val app = applicationContext as? TeleflowApp ?: return Result.success()
            val prefs = app.settingsDataStore.preferencesFlow.first()
            app.networkMonitor.start()
            app.repository.recoverStuckRunningTasks()
            app.repository.recoverStuckRunningWorkflows()

            val enabledTasks = app.repository.getAllEnabledTasks()
            val enabledWorkflows = app.repository.getEnabledWorkflows()
            val hasEnabledWork = enabledTasks.isNotEmpty() || enabledWorkflows.isNotEmpty()
            app.setCachedHasEnabledTasks(hasEnabledWork)
            if (hasEnabledWork && app.isAppInForeground()) {
                runCatching { setForeground(getForegroundInfo()) }
            }

            val online = app.networkMonitor.awaitOnlineBriefly(2_000L)
            if (online) {
                app.accountManager.nudgeAllSessionsWake()
                if (enabledTasks.any { it.taskCategory == TaskCategory.INLINE_KEYBOARD.name } || enabledWorkflows.isNotEmpty()) {
                    app.accountManager.restoreSavedSessions(prefs.language)
                }
            }

            app.taskExecutionEngine.startEngine()
            app.taskExecutionEngine.evaluateDueTasksAndAwait()
            app.taskExecutionEngine.runInlineFallbackPollIfDue()
            if (enabledTasks.any { it.taskCategory == TaskCategory.INLINE_KEYBOARD.name } || enabledWorkflows.isNotEmpty()) {
                delay(800L)
            }
            ExactAlarmScheduler.scheduleNextDueAlarm(applicationContext, app.repository)
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}

object TeleflowWorkScheduler {
    private const val PERIODIC_WORK_NAME = "teleflow_periodic_watchdog"
    private const val IMMEDIATE_RECOVERY_WORK_NAME = "teleflow_immediate_recovery"

    fun ensurePeriodicWatchdog(context: Context) {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<TeleflowSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }

    fun enqueueImmediateRecovery(context: Context) {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()
            val request = OneTimeWorkRequestBuilder<TeleflowSyncWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_RECOVERY_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    fun cancelWatchdog(context: Context) {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
        }
    }
}

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val isBootOrUpdate = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        val isTimeOrZoneChange = action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED

        if (isBootOrUpdate || isTimeOrZoneChange) {
            val appContext = context.applicationContext
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val wakeLock = runCatching {
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "teleflow:boot_restore_wake")
                    ?.apply { acquire(15_000L) }
            }.getOrNull()

            val pendingResult = goAsync()
            val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
            CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler).launch {
                var completedWithinBudget = false
                try {
                    completedWithinBudget = withTimeoutOrNull(7_500L) {
                        val app = appContext as? TeleflowApp ?: return@withTimeoutOrNull true
                        val prefs = app.settingsDataStore.preferencesFlow.first()
                        app.networkMonitor.start()
                        app.repository.recoverStuckRunningTasks()
                        app.repository.recoverStuckRunningWorkflows()

                        if (isTimeOrZoneChange) {
                            val now = System.currentTimeMillis()
                            val activeScheduled = app.repository.getAllActiveTasks()
                                .filter { it.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name }
                            for (task in activeScheduled) {
                                val updatedNext = ScheduleCalculator.recomputeAfterClockOrTimezoneChange(task, now)
                                if (updatedNext != task.nextRunAtMs) {
                                    app.repository.updateTask(task.copy(nextRunAtMs = updatedNext))
                                }
                            }
                        }

                        TeleflowWorkScheduler.ensurePeriodicWatchdog(appContext)
                        ExactAlarmScheduler.scheduleNextDueAlarm(appContext, app.repository)

                        val enabledTasks = app.repository.getAllEnabledTasks()
                        val enabledWorkflows = app.repository.getEnabledWorkflows()
                        val hasEnabledWork = enabledTasks.isNotEmpty() || enabledWorkflows.isNotEmpty()
                        app.setCachedHasEnabledTasks(hasEnabledWork)
                        if (hasEnabledWork) {
                            runCatching { TeleflowForegroundService.triggerDueNow(appContext) }
                            TeleflowWorkScheduler.enqueueImmediateRecovery(appContext)
                        }

                        if (app.networkMonitor.awaitOnlineBriefly(1_500L)) {
                            app.accountManager.nudgeAllSessionsWake()
                            if (enabledTasks.any { it.taskCategory == TaskCategory.INLINE_KEYBOARD.name } || enabledWorkflows.isNotEmpty()) {
                                app.accountManager.restoreSavedSessions(prefs.language)
                            }
                        }
                        app.taskExecutionEngine.startEngine()
                        app.taskExecutionEngine.evaluateDueTasksAndAwait()
                        app.taskExecutionEngine.runInlineFallbackPollIfDue()
                        if (enabledTasks.any { it.taskCategory == TaskCategory.INLINE_KEYBOARD.name } || enabledWorkflows.isNotEmpty()) {
                            delay(400L)
                        }
                        ExactAlarmScheduler.scheduleNextDueAlarm(appContext, app.repository)
                        true
                    } ?: false
                } catch (_: Throwable) {
                    completedWithinBudget = false
                } finally {
                    if (!completedWithinBudget) {
                        runCatching { TeleflowWorkScheduler.enqueueImmediateRecovery(appContext) }
                    }
                    runCatching {
                        if (wakeLock?.isHeld == true) wakeLock.release()
                    }
                    runCatching { pendingResult.finish() }
                }
            }
        }
    }
}
