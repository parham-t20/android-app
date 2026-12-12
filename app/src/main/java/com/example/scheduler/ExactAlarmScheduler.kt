package com.example.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.data.TeleflowRepository
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.TaskCategory
import com.example.data.db.TaskStatus
import com.example.service.ExactTaskAlarmReceiver

object ExactAlarmScheduler {
    private const val REQUEST_CODE_NEXT_TASK = 41001
    private const val REQUEST_CODE_RECOVERY = 41002
    private const val DEDUP_TOLERANCE_MS = 250L

    private val lock = Any()

    @Volatile
    private var lastScheduledTriggerMs: Long = -1L

    @Volatile
    private var lastScheduledTaskId: Long = Long.MIN_VALUE

    data class AlarmScheduleSpec(
        val triggerAtMs: Long,
        val targetTaskId: Long
    )

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun computeNextAlarmSpec(
        tasks: List<com.example.data.db.AutomationTaskEntity>,
        now: Long,
        workflows: List<AutomationWorkflowEntity> = emptyList()
    ): AlarmScheduleSpec? {
        val nextScheduled = tasks
            .filter {
                it.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name &&
                    it.isEnabled &&
                    it.nextRunAtMs > 0L &&
                    it.status != TaskStatus.PAUSED.name &&
                    it.status != TaskStatus.COMPLETED.name &&
                    it.status != TaskStatus.FAILED.name
            }
            .minByOrNull { it.nextRunAtMs }

        val activeInline = tasks.filter {
            it.taskCategory == TaskCategory.INLINE_KEYBOARD.name &&
                it.isEnabled &&
                it.status != TaskStatus.PAUSED.name &&
                it.status != TaskStatus.COMPLETED.name &&
                it.status != TaskStatus.FAILED.name
        }

        val activeWorkflows = workflows.filter {
            it.isEnabled &&
                it.status != TaskStatus.PAUSED.name &&
                it.status != TaskStatus.COMPLETED.name &&
                it.status != TaskStatus.FAILED.name
        }

        val nextWorkflowDeadlineMs = activeWorkflows
            .mapNotNull { wf ->
                val target = when {
                    wf.waitingUntilMs > 0L -> wf.waitingUntilMs
                    wf.nextRunAtMs > 0L -> wf.nextRunAtMs
                    else -> null
                }
                target?.let { maxOf(it, now + 150L) }
            }
            .minOrNull()

        if (nextScheduled == null && activeInline.isEmpty() && nextWorkflowDeadlineMs == null && activeWorkflows.isEmpty()) {
            return null
        }

        val scheduledAtMs = nextScheduled?.let { maxOf(it.nextRunAtMs, now + 150L) }
        val inlineTimeoutRule = activeInline
            .filter { it.clicksExecuted in 1 until it.maxClicks && it.lastRunAtMs > 0L }
            .minByOrNull { maxOf(it.lastRunAtMs + it.timeoutSeconds.coerceIn(1, 120) * 1000L, now + 250L) }
        val inlineTimeoutAtMs = inlineTimeoutRule?.let {
            maxOf(it.lastRunAtMs + it.timeoutSeconds.coerceIn(1, 120) * 1000L, now + 250L)
        }
        val inlineHeartbeatAtMs = if (activeInline.isNotEmpty() || activeWorkflows.isNotEmpty()) {
            val minPollSec = activeInline.minOfOrNull { it.pollIntervalSeconds.coerceIn(15, 60) } ?: 30
            now + minPollSec * 1000L
        } else null

        val triggerAtMs = listOfNotNull(scheduledAtMs, inlineTimeoutAtMs, nextWorkflowDeadlineMs, inlineHeartbeatAtMs)
            .minOrNull() ?: return null
        val targetTaskId = when {
            scheduledAtMs != null && scheduledAtMs == triggerAtMs -> nextScheduled.id
            inlineTimeoutAtMs != null && inlineTimeoutAtMs == triggerAtMs -> inlineTimeoutRule.id
            else -> -1L
        }
        return AlarmScheduleSpec(triggerAtMs = triggerAtMs, targetTaskId = targetTaskId)
    }

    fun shouldReschedule(triggerAtMs: Long, targetTaskId: Long): Boolean {
        synchronized(lock) {
            val prevTrigger = lastScheduledTriggerMs
            val prevTask = lastScheduledTaskId
            if (prevTrigger > 0L &&
                prevTask == targetTaskId &&
                kotlin.math.abs(prevTrigger - triggerAtMs) <= DEDUP_TOLERANCE_MS
            ) {
                return false
            }
            lastScheduledTriggerMs = triggerAtMs
            lastScheduledTaskId = targetTaskId
            return true
        }
    }

    fun resetDeduplicationCache() {
        synchronized(lock) {
            lastScheduledTriggerMs = -1L
            lastScheduledTaskId = Long.MIN_VALUE
        }
    }

    suspend fun scheduleNextDueAlarm(context: Context, repository: TeleflowRepository) {
        runCatching {
            val tasks = repository.getAllActiveTasks()
            val workflows = repository.getActiveWorkflows()
            val now = System.currentTimeMillis()
            val spec = computeNextAlarmSpec(tasks, now, workflows)
            if (spec == null) {
                cancelAlarm(context)
                return
            }
            if (!shouldReschedule(spec.triggerAtMs, spec.targetTaskId)) return
            scheduleExactAt(context, spec.triggerAtMs, spec.targetTaskId)
        }
    }

    fun scheduleExactAt(context: Context, triggerAtMs: Long, taskId: Long = -1L) {
        runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildPendingIntent(
                context = context,
                taskId = taskId,
                requestCode = REQUEST_CODE_NEXT_TASK,
                isRecovery = false
            ) ?: return
            scheduleAlarmInternal(context, am, triggerAtMs, pi)
        }
    }

    fun scheduleRecoveryCheckAt(context: Context, triggerAtMs: Long) {
        runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildPendingIntent(
                context = context,
                taskId = -1L,
                requestCode = REQUEST_CODE_RECOVERY,
                isRecovery = true
            ) ?: return
            scheduleAlarmInternal(context, am, triggerAtMs, pi)
        }
    }

    private fun scheduleAlarmInternal(
        context: Context,
        am: AlarmManager,
        triggerAtMs: Long,
        pi: PendingIntent
    ) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (canScheduleExactAlarms(context)) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                }
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        }
    }

    fun cancelAlarm(context: Context) {
        runCatching {
            resetDeduplicationCache()
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            buildPendingIntent(context, -1L, REQUEST_CODE_NEXT_TASK, isRecovery = false)?.let {
                runCatching { am.cancel(it) }
            }
            buildPendingIntent(context, -1L, REQUEST_CODE_RECOVERY, isRecovery = true)?.let {
                runCatching { am.cancel(it) }
            }
        }
    }

    private fun buildPendingIntent(
        context: Context,
        taskId: Long,
        requestCode: Int = REQUEST_CODE_NEXT_TASK,
        isRecovery: Boolean = false
    ): PendingIntent? {
        return runCatching {
            val intent = Intent(context, ExactTaskAlarmReceiver::class.java).apply {
                action = ExactTaskAlarmReceiver.ACTION_EXACT_TASK_ALARM
                putExtra(ExactTaskAlarmReceiver.EXTRA_TASK_ID, taskId)
                putExtra(ExactTaskAlarmReceiver.EXTRA_IS_RECOVERY, isRecovery)
            }
            PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }.getOrNull()
    }
}
