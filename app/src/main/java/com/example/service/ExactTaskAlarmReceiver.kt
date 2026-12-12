package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import com.example.TeleflowApp
import com.example.data.db.TaskCategory
import com.example.scheduler.ExactAlarmScheduler
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class ExactTaskAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_EXACT_TASK_ALARM) return

        val appContext = context.applicationContext
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "teleflow:exact_alarm_wake")
                ?.apply { acquire(15_000L) }
        }.getOrNull()

        val pendingResult = goAsync()
        val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
        CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler).launch {
            var completedWithinBudget = false
            try {
                completedWithinBudget = withTimeoutOrNull(8_500L) {
                    val app = appContext as? TeleflowApp ?: return@withTimeoutOrNull true
                    val prefs = app.settingsDataStore.preferencesFlow.first()
                    app.networkMonitor.start()
                    app.repository.recoverStuckRunningTasks()
                    app.repository.recoverStuckRunningWorkflows()

                    val enabledTasks = app.repository.getAllEnabledTasks()
                    val enabledWorkflows = app.repository.getEnabledWorkflows()
                    val hasEnabledWork = enabledTasks.isNotEmpty() || enabledWorkflows.isNotEmpty()
                    app.setCachedHasEnabledTasks(hasEnabledWork)

                    if (hasEnabledWork && !TeleflowForegroundService.isForegroundRunning.value) {
                        runCatching { TeleflowForegroundService.triggerDueNow(appContext) }
                    }

                    val online = app.networkMonitor.awaitOnlineBriefly(1_800L)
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
                        delay(500L)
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

    companion object {
        const val ACTION_EXACT_TASK_ALARM = "com.example.teleflow.action.EXACT_TASK_ALARM"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_IS_RECOVERY = "extra_is_recovery"
    }
}
