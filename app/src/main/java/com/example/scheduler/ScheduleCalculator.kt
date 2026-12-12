package com.example.scheduler

import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.ScheduleType
import com.example.i18n.AppLanguage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.random.Random

object ScheduleCalculator {
    const val SAFE_MIN_INTERVAL_SECONDS = 15

    fun computeNextRunAtMs(
        task: AutomationTaskEntity,
        nowMs: Long = System.currentTimeMillis(),
        random: Random = Random.Default
    ): Long {
        val type = runCatching { ScheduleType.valueOf(task.scheduleType) }
            .getOrDefault(ScheduleType.ONE_TIME)

        return when (type) {
            ScheduleType.ONE_TIME -> {
                if (task.scheduledTimestampMs > nowMs) {
                    (task.scheduledTimestampMs / 60_000L) * 60_000L
                } else {
                    nowMs
                }
            }
            ScheduleType.DAILY -> {
                nextDailyRun(task.timeHour, task.timeMinute, 0, nowMs)
            }
            ScheduleType.WEEKLY -> {
                val weekdays = parseWeekdays(task.weekdaysCsv)
                nextWeeklyRun(weekdays, task.timeHour, task.timeMinute, 0, nowMs)
            }
            ScheduleType.MONTHLY -> {
                nextMonthlyRun(task.dayOfMonth, task.timeHour, task.timeMinute, 0, nowMs)
            }
            ScheduleType.CUSTOM_INTERVAL -> {
                val safeInterval = max(task.intervalSeconds, SAFE_MIN_INTERVAL_SECONDS)
                nowMs + safeInterval * 1000L
            }
            ScheduleType.ALWAYS -> {
                val minSec = max(task.minIntervalSeconds, SAFE_MIN_INTERVAL_SECONDS)
                val maxSec = max(task.maxIntervalSeconds, minSec)
                val chosenSec = if (maxSec == minSec) minSec else random.nextInt(minSec, maxSec + 1)
                nowMs + chosenSec * 1000L
            }
        }
    }

    /**
     * Computes when a workflow Message Block should fire on the current cycle.
     * - ONE_TIME with unset or past timestamp fires immediately (`nowMs`); future timestamp waits until minute-aligned time.
     * - DAILY / WEEKLY / MONTHLY compute the next wall-clock occurrence after `lastStepRunAtMs` (or `nowMs - 1` on first entry).
     * - CUSTOM_INTERVAL / ALWAYS fire immediately on first step entry (`lastStepRunAtMs == 0L`), and enforce the safe interval
     *   relative to `lastStepRunAtMs` on repeat cycles.
     */
    fun computeBlockDueAtMs(
        block: AutomationBlockEntity,
        nowMs: Long = System.currentTimeMillis(),
        random: Random = Random.Default
    ): Long {
        val type = runCatching { ScheduleType.valueOf(block.scheduleType) }
            .getOrDefault(ScheduleType.ONE_TIME)

        return when (type) {
            ScheduleType.ONE_TIME -> {
                if (block.scheduledTimestampMs > nowMs) {
                    (block.scheduledTimestampMs / 60_000L) * 60_000L
                } else {
                    nowMs
                }
            }
            ScheduleType.DAILY -> {
                val anchor = if (block.lastStepRunAtMs > 0L) max(nowMs, block.lastStepRunAtMs) else nowMs
                nextDailyRun(block.timeHour, block.timeMinute, block.timeSecond, anchor)
            }
            ScheduleType.WEEKLY -> {
                val anchor = if (block.lastStepRunAtMs > 0L) max(nowMs, block.lastStepRunAtMs) else nowMs
                nextWeeklyRun(parseWeekdays(block.weekdaysCsv), block.timeHour, block.timeMinute, block.timeSecond, anchor)
            }
            ScheduleType.MONTHLY -> {
                val anchor = if (block.lastStepRunAtMs > 0L) max(nowMs, block.lastStepRunAtMs) else nowMs
                nextMonthlyRun(block.dayOfMonth, block.timeHour, block.timeMinute, block.timeSecond, anchor)
            }
            ScheduleType.CUSTOM_INTERVAL -> {
                if (block.lastStepRunAtMs <= 0L) {
                    nowMs
                } else {
                    val safeInterval = max(block.intervalSeconds, SAFE_MIN_INTERVAL_SECONDS)
                    max(nowMs, block.lastStepRunAtMs + safeInterval * 1000L)
                }
            }
            ScheduleType.ALWAYS -> {
                if (block.lastStepRunAtMs <= 0L) {
                    nowMs
                } else {
                    val minSec = max(block.minIntervalSeconds, SAFE_MIN_INTERVAL_SECONDS)
                    val maxSec = max(block.maxIntervalSeconds, minSec)
                    val chosenSec = if (maxSec == minSec) minSec else random.nextInt(minSec, maxSec + 1)
                    max(nowMs, block.lastStepRunAtMs + chosenSec * 1000L)
                }
            }
        }
    }

    /**
     * Recomputes wall-clock based schedules (DAILY, WEEKLY, MONTHLY, ONE_TIME) cleanly
     * when the system clock or timezone changes so tasks do not misfire.
     */
    fun recomputeAfterClockOrTimezoneChange(
        task: AutomationTaskEntity,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val type = runCatching { ScheduleType.valueOf(task.scheduleType) }
            .getOrDefault(ScheduleType.ONE_TIME)
        return when (type) {
            ScheduleType.DAILY -> nextDailyRun(task.timeHour, task.timeMinute, 0, nowMs)
            ScheduleType.WEEKLY -> nextWeeklyRun(
                parseWeekdays(task.weekdaysCsv),
                task.timeHour,
                task.timeMinute,
                0,
                nowMs
            )
            ScheduleType.MONTHLY -> nextMonthlyRun(
                task.dayOfMonth,
                task.timeHour,
                task.timeMinute,
                0,
                nowMs
            )
            ScheduleType.ONE_TIME -> if (task.scheduledTimestampMs > 0L) {
                (task.scheduledTimestampMs / 60_000L) * 60_000L
            } else nowMs
            ScheduleType.CUSTOM_INTERVAL,
            ScheduleType.ALWAYS -> task.nextRunAtMs
        }
    }

    fun nextDailyRun(hour: Int, minute: Int, second: Int, nowMs: Long): Long {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, second.coerceIn(0, 59))
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMs) {
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        return cal.timeInMillis
    }

    fun nextWeeklyRun(
        isoWeekdays: Set<Int>,
        hour: Int,
        minute: Int,
        second: Int,
        nowMs: Long
    ): Long {
        val activeDays = if (isoWeekdays.isEmpty()) setOf(1) else isoWeekdays
        for (offset in 0..7) {
            val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
                timeInMillis = nowMs
                add(Calendar.DAY_OF_MONTH, offset)
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, second.coerceIn(0, 59))
                set(Calendar.MILLISECOND, 0)
            }
            val isoDay = calendarDayToIso(cal.get(Calendar.DAY_OF_WEEK))
            if (isoDay in activeDays && cal.timeInMillis > nowMs) {
                return cal.timeInMillis
            }
        }
        return nowMs + 7 * 24 * 3600 * 1000L
    }

    fun nextMonthlyRun(
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        second: Int,
        nowMs: Long
    ): Long {
        val targetDay = dayOfMonth.coerceIn(1, 31)
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            timeInMillis = nowMs
            val maxInMonth = getActualMaximum(Calendar.DAY_OF_MONTH)
            set(Calendar.DAY_OF_MONTH, targetDay.coerceAtMost(maxInMonth))
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, second.coerceIn(0, 59))
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMs) {
            cal.add(Calendar.MONTH, 1)
            val maxInNextMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            cal.set(Calendar.DAY_OF_MONTH, targetDay.coerceAtMost(maxInNextMonth))
        }
        return cal.timeInMillis
    }

    fun parseWeekdays(csv: String): Set<Int> =
        csv.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..7 }
            .toSet()

    private fun calendarDayToIso(calendarDay: Int): Int = when (calendarDay) {
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        Calendar.SUNDAY -> 7
        else -> 1
    }

    fun slotKeyFor(timestampMs: Long): String = (timestampMs / 1000L).toString()

    fun formatDurationHms(totalSeconds: Long): String {
        val clamped = totalSeconds.coerceAtLeast(0L)
        val days = clamped / 86400
        val hours = (clamped % 86400) / 3600
        val minutes = (clamped % 3600) / 60
        val secs = clamped % 60
        return if (days > 0) {
            String.format(Locale.US, "%dd %02d:%02d:%02d", days, hours, minutes, secs)
        } else {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, secs)
        }
    }

    fun formatTimestamp(
        timestampMs: Long,
        language: AppLanguage,
        useIso: Boolean,
        use24HourTime: Boolean = true
    ): String {
        if (timestampMs <= 0L) return "—"
        val timePattern = if (use24HourTime) "HH:mm:ss" else "hh:mm:ss a"
        val pattern = if (useIso) "yyyy-MM-dd $timePattern" else "MMM d, $timePattern"
        val formatter = SimpleDateFormat(pattern, language.locale)
        return formatter.format(Date(timestampMs))
    }
}
