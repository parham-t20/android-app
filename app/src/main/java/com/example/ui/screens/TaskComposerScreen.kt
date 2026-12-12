package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.TeleflowRepository
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.CachedPeerEntity
import com.example.data.db.ScheduleType
import com.example.i18n.AppLanguage
import com.example.scheduler.ScheduleCalculator
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.LanguagePickerButton
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.components.StandardActionButtonsRow
import com.example.ui.components.StandardDialogActionRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TimeFieldsRow
import com.example.ui.components.TimeRangeValidator
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskComposerScreen(
    accountSlot: Int,
    targetPeers: List<CachedPeerEntity>,
    existingTask: AutomationTaskEntity?,
    useIsoDate: Boolean,
    use24HourTime: Boolean = true,
    onSelectLanguage: (AppLanguage) -> Unit,
    onCancel: () -> Unit,
    onSave: (
        name: String,
        targetIds: List<Long>,
        targetNames: List<String>,
        messageText: String,
        scheduleType: ScheduleType,
        scheduledTimestampMs: Long,
        hour: Int,
        minute: Int,
        second: Int,
        weekdays: Set<Int>,
        dayOfMonth: Int,
        intervalSeconds: Int,
        minIntervalSeconds: Int,
        maxIntervalSeconds: Int
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current

    val resolvedTargetIds = remember(existingTask, targetPeers) {
        if (targetPeers.isNotEmpty()) targetPeers.map { it.chatId }
        else existingTask?.let { TeleflowRepository.decodeLongList(it.targetPeerIdsJson) } ?: emptyList()
    }
    val resolvedTargetNames = remember(existingTask, targetPeers) {
        if (targetPeers.isNotEmpty()) targetPeers.map { it.title }
        else existingTask?.let { TeleflowRepository.decodeStringList(it.targetPeerNamesJson) } ?: emptyList()
    }

    var taskName by remember { mutableStateOf(existingTask?.name ?: "") }
    var messageText by remember { mutableStateOf(existingTask?.messageText ?: "") }
    var scheduleType by remember {
        mutableStateOf(
            existingTask?.let { runCatching { ScheduleType.valueOf(it.scheduleType) }.getOrNull() }
                ?: ScheduleType.ONE_TIME
        )
    }

    val defaultCal = remember {
        Calendar.getInstance().apply { add(Calendar.MINUTE, 5) }
    }
    var selectedDateMs by remember {
        mutableLongStateOf(
            existingTask?.scheduledTimestampMs?.takeIf { it > 0L } ?: defaultCal.timeInMillis
        )
    }
    var hourText by remember {
        mutableStateOf(
            String.format(Locale.US, "%02d", (existingTask?.timeHour ?: defaultCal.get(Calendar.HOUR_OF_DAY)).coerceIn(0, 23))
        )
    }
    var minuteText by remember {
        mutableStateOf(
            String.format(Locale.US, "%02d", (existingTask?.timeMinute ?: defaultCal.get(Calendar.MINUTE)).coerceIn(0, 59))
        )
    }

    var selectedWeekdays by remember {
        mutableStateOf(
            existingTask?.let { ScheduleCalculator.parseWeekdays(it.weekdaysCsv) }?.takeIf { it.isNotEmpty() }
                ?: setOf(1, 3, 5)
        )
    }
    var dayOfMonth by remember { mutableIntStateOf(existingTask?.dayOfMonth ?: 1) }

    // Custom Interval (HH/MM/SS)
    val initCustom = existingTask?.intervalSeconds ?: 60
    var customHours by remember { mutableStateOf(String.format(Locale.US, "%02d", (initCustom / 3600).coerceIn(0, 23))) }
    var customMinutes by remember { mutableStateOf(String.format(Locale.US, "%02d", ((initCustom % 3600) / 60).coerceIn(0, 59))) }
    var customSeconds by remember { mutableStateOf(String.format(Locale.US, "%02d", (initCustom % 60).coerceIn(0, 59))) }

    // Always (Min & Max HH/MM/SS — default 00:01:00 to 00:01:05)
    val initMin = existingTask?.minIntervalSeconds ?: 60
    val initMax = existingTask?.maxIntervalSeconds ?: 65
    var minH by remember { mutableStateOf(String.format(Locale.US, "%02d", (initMin / 3600).coerceIn(0, 23))) }
    var minM by remember { mutableStateOf(String.format(Locale.US, "%02d", ((initMin % 3600) / 60).coerceIn(0, 59))) }
    var minS by remember { mutableStateOf(String.format(Locale.US, "%02d", (initMin % 60).coerceIn(0, 59))) }
    var maxH by remember { mutableStateOf(String.format(Locale.US, "%02d", (initMax / 3600).coerceIn(0, 23))) }
    var maxM by remember { mutableStateOf(String.format(Locale.US, "%02d", ((initMax % 3600) / 60).coerceIn(0, 59))) }
    var maxS by remember { mutableStateOf(String.format(Locale.US, "%02d", (initMax % 60).coerceIn(0, 59))) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    fun toTotalSeconds(h: String, m: String, s: String): Int {
        val hh = (h.toIntOrNull() ?: 0).coerceIn(0, 23)
        val mm = (m.toIntOrNull() ?: 0).coerceIn(0, 59)
        val ss = (s.toIntOrNull() ?: 0).coerceIn(0, 59)
        return hh * 3600 + mm * 60 + ss
    }

    fun buildCombinedOneTimeTimestamp(): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = selectedDateMs
            set(Calendar.HOUR_OF_DAY, (hourText.toIntOrNull() ?: 0).coerceIn(0, 23))
            set(Calendar.MINUTE, (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    LiquidGlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, strings.back, tint = colors.textPrimary)
                    }
                    Column {
                        Text(
                            text = if (existingTask == null) strings.createScheduledTask else strings.editScheduledTask,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary
                        )
                        Text(
                            text = String.format(strings.targetRecipientsFormat, resolvedTargetIds.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.neonPrimary
                        )
                    }
                }
                LanguagePickerButton(onSelectLanguage = onSelectLanguage)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Task Name & Recipients Chip List
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        GlassTextField(
                            value = taskName,
                            onValueChange = { taskName = it; errorMsg = null },
                            label = strings.taskNameLabel,
                            placeholder = strings.taskNameHint,
                            modifier = Modifier.testTag("task_name_input")
                        )

                        if (resolvedTargetNames.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                resolvedTargetNames.take(6).forEach { name ->
                                    StatusPill(text = name, color = colors.neonSecondary)
                                }
                                if (resolvedTargetNames.size > 6) {
                                    StatusPill(text = "+${resolvedTargetNames.size - 6}", color = colors.neonPrimary)
                                }
                            }
                        }
                    }
                }

                // Message Editor
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassTextField(
                            value = messageText,
                            onValueChange = { messageText = it; errorMsg = null },
                            label = strings.messageContentLabel,
                            placeholder = strings.messageContentHint,
                            singleLine = false,
                            minLines = 4,
                            maxLines = 8,
                            modifier = Modifier.testTag("task_message_input")
                        )
                    }
                }

                // Schedule Type Selector — Fixed Order:
                // 1. One Time 2. Daily 3. Weekly 4. Monthly 5. Always 6. Custom Interval
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Schedule, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = strings.scheduleTypeLabel,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary
                            )
                        }

                        val options = listOf(
                            ScheduleType.ONE_TIME to strings.scheduleOneTime,
                            ScheduleType.DAILY to strings.scheduleDaily,
                            ScheduleType.WEEKLY to strings.scheduleWeekly,
                            ScheduleType.MONTHLY to strings.scheduleMonthly,
                            ScheduleType.ALWAYS to strings.scheduleAlways,
                            ScheduleType.CUSTOM_INTERVAL to strings.scheduleCustomInterval
                        )

                        options.forEach { (type, label) ->
                            val selected = scheduleType == type
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) colors.neonPrimary.copy(alpha = 0.14f) else Color.Transparent)
                                    .clickable {
                                        scheduleType = type
                                        errorMsg = null
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("schedule_option_${type.name.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = {
                                        scheduleType = type
                                        errorMsg = null
                                    },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = colors.neonPrimary,
                                        unselectedColor = colors.textMuted
                                    )
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (selected) colors.textPrimary else colors.textSecondary
                                )
                            }
                        }

                        val displayHour = (hourText.toIntOrNull() ?: 0).coerceIn(0, 23)
                        val displayMin = (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59)
                        val formattedClock = String.format(Locale.US, "%02d:%02d", displayHour, displayMin)

                        when (scheduleType) {
                            ScheduleType.ONE_TIME -> {
                                GlassSecondaryButton(
                                    text = "${strings.dateLabel}: ${ScheduleCalculator.formatTimestamp(selectedDateMs, language, useIsoDate, use24HourTime).substringBefore(",")}",
                                    onClick = { showDatePicker = true },
                                    leadingIcon = { Icon(Icons.Rounded.CalendarMonth, null, tint = colors.neonPrimary) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                GlassSecondaryButton(
                                    text = "${strings.selectTimePicker}: $formattedClock",
                                    onClick = { showTimePicker = true },
                                    leadingIcon = { Icon(Icons.Rounded.AccessTime, null, tint = colors.neonPrimary) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("open_time_picker_button")
                                )
                                HmTimeSection(
                                    title = strings.timeLabel,
                                    hourText = hourText,
                                    minuteText = minuteText,
                                    onHourChange = { hourText = it; errorMsg = null },
                                    onMinuteChange = { minuteText = it; errorMsg = null },
                                    onOutOfRange = { errorMsg = strings.invalidTimeRangeError }
                                )
                            }

                            ScheduleType.DAILY -> {
                                GlassSecondaryButton(
                                    text = "${strings.selectTimePicker}: $formattedClock",
                                    onClick = { showTimePicker = true },
                                    leadingIcon = { Icon(Icons.Rounded.AccessTime, null, tint = colors.neonPrimary) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("open_time_picker_button")
                                )
                                HmTimeSection(
                                    title = strings.timeLabel,
                                    hourText = hourText,
                                    minuteText = minuteText,
                                    onHourChange = { hourText = it; errorMsg = null },
                                    onMinuteChange = { minuteText = it; errorMsg = null },
                                    onOutOfRange = { errorMsg = strings.invalidTimeRangeError }
                                )
                            }

                            ScheduleType.WEEKLY -> {
                                Text(strings.selectWeekdays, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    strings.weekdayShortNames.forEachIndexed { idx, dayName ->
                                        val isoDay = idx + 1
                                        val active = isoDay in selectedWeekdays
                                        FilterChip(
                                            selected = active,
                                            onClick = {
                                                selectedWeekdays = if (active && selectedWeekdays.size > 1) {
                                                    selectedWeekdays - isoDay
                                                } else {
                                                    selectedWeekdays + isoDay
                                                }
                                            },
                                            label = { Text(dayName) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = colors.neonPrimary.copy(alpha = 0.25f),
                                                selectedLabelColor = colors.textPrimary
                                            )
                                        )
                                    }
                                }
                                GlassSecondaryButton(
                                    text = "${strings.selectTimePicker}: $formattedClock",
                                    onClick = { showTimePicker = true },
                                    leadingIcon = { Icon(Icons.Rounded.AccessTime, null, tint = colors.neonPrimary) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("open_time_picker_button")
                                )
                                HmTimeSection(
                                    title = strings.timeLabel,
                                    hourText = hourText,
                                    minuteText = minuteText,
                                    onHourChange = { hourText = it; errorMsg = null },
                                    onMinuteChange = { minuteText = it; errorMsg = null },
                                    onOutOfRange = { errorMsg = strings.invalidTimeRangeError }
                                )
                            }

                            ScheduleType.MONTHLY -> {
                                GlassTextField(
                                    value = dayOfMonth.toString(),
                                    onValueChange = { v ->
                                        val parsed = v.filter(Char::isDigit).toIntOrNull() ?: 1
                                        dayOfMonth = parsed.coerceIn(1, 31)
                                    },
                                    label = String.format(strings.dayOfMonthFormat, dayOfMonth),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                                GlassSecondaryButton(
                                    text = "${strings.selectTimePicker}: $formattedClock",
                                    onClick = { showTimePicker = true },
                                    leadingIcon = { Icon(Icons.Rounded.AccessTime, null, tint = colors.neonPrimary) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("open_time_picker_button")
                                )
                                HmTimeSection(
                                    title = strings.timeLabel,
                                    hourText = hourText,
                                    minuteText = minuteText,
                                    onHourChange = { hourText = it; errorMsg = null },
                                    onMinuteChange = { minuteText = it; errorMsg = null },
                                    onOutOfRange = { errorMsg = strings.invalidTimeRangeError }
                                )
                            }

                            ScheduleType.ALWAYS -> {
                                HmsDurationSection(
                                    title = strings.minIntervalLabel,
                                    h = minH,
                                    m = minM,
                                    s = minS,
                                    onH = { minH = it; errorMsg = null },
                                    onM = { minM = it; errorMsg = null },
                                    onS = { minS = it; errorMsg = null },
                                    onOutOfRange = { errorMsg = strings.invalidTimeRangeError }
                                )
                                HmsDurationSection(
                                    title = strings.maxIntervalLabel,
                                    h = maxH,
                                    m = maxM,
                                    s = maxS,
                                    onH = { maxH = it; errorMsg = null },
                                    onM = { maxM = it; errorMsg = null },
                                    onS = { maxS = it; errorMsg = null },
                                    onOutOfRange = { errorMsg = strings.invalidTimeRangeError }
                                )
                                SafeGuardNotice()
                            }

                            ScheduleType.CUSTOM_INTERVAL -> {
                                HmsDurationSection(
                                    title = strings.intervalDurationLabel,
                                    h = customHours,
                                    m = customMinutes,
                                    s = customSeconds,
                                    onH = { customHours = it; errorMsg = null },
                                    onM = { customMinutes = it; errorMsg = null },
                                    onS = { customSeconds = it; errorMsg = null },
                                    onOutOfRange = { errorMsg = strings.invalidTimeRangeError }
                                )
                                SafeGuardNotice()
                            }
                        }

                        Text(
                            text = String.format(strings.deviceTimezoneFormat, TimeZone.getDefault().id),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                }

                val currentError = errorMsg
                if (currentError != null) {
                    Text(
                        text = currentError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.softError,
                        modifier = Modifier.testTag("task_composer_error")
                    )
                }

                Spacer(Modifier.height(8.dp))
            }

            // Bottom Action Bar: Cancel (Left, Soft Red) & Save Task (Right, Primary) — NO Preview button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.glassCard.copy(alpha = 0.88f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                StandardActionButtonsRow(
                    cancelText = strings.cancel,
                    confirmText = if (existingTask == null) strings.createTaskAction else strings.updateTaskAction,
                    onCancel = onCancel,
                    onConfirm = {
                        if (isSaving) return@StandardActionButtonsRow
                        val isCalendarSchedule = scheduleType in setOf(
                            ScheduleType.ONE_TIME,
                            ScheduleType.DAILY,
                            ScheduleType.WEEKLY,
                            ScheduleType.MONTHLY
                        )
                        val validTime = when {
                            isCalendarSchedule -> TimeRangeValidator.isCompleteValidTime(hourText, minuteText, requireSecond = false)
                            scheduleType == ScheduleType.CUSTOM_INTERVAL -> TimeRangeValidator.isCompleteValidTime(
                                customHours.ifBlank { "0" },
                                customMinutes.ifBlank { "0" },
                                customSeconds.ifBlank { "0" },
                                requireSecond = true
                            )
                            else -> TimeRangeValidator.isCompleteValidTime(
                                minH.ifBlank { "0" },
                                minM.ifBlank { "0" },
                                minS.ifBlank { "0" },
                                requireSecond = true
                            ) && TimeRangeValidator.isCompleteValidTime(
                                maxH.ifBlank { "0" },
                                maxM.ifBlank { "0" },
                                maxS.ifBlank { "0" },
                                requireSecond = true
                            )
                        }
                        val safeMin = toTotalSeconds(minH, minM, minS)
                        val safeMax = toTotalSeconds(maxH, maxM, maxS)
                        val customSec = toTotalSeconds(customHours, customMinutes, customSeconds)

                        when {
                            resolvedTargetIds.isEmpty() -> {
                                errorMsg = strings.selectAtLeastOneTarget
                            }
                            messageText.isBlank() -> {
                                errorMsg = strings.messageContentHint
                            }
                            !validTime -> {
                                errorMsg = strings.invalidTimeRangeError
                            }
                            scheduleType == ScheduleType.ALWAYS && safeMax < safeMin -> {
                                errorMsg = strings.invalidIntervalRangeError
                            }
                            else -> {
                                isSaving = true
                                val resolvedName = taskName.ifBlank {
                                    messageText.trim().take(28).ifBlank { "Task #$accountSlot" }
                                }
                                val parsedH = (hourText.toIntOrNull() ?: 9).coerceIn(0, 23)
                                val parsedM = (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59)
                                onSave(
                                    resolvedName,
                                    resolvedTargetIds,
                                    resolvedTargetNames,
                                    messageText,
                                    scheduleType,
                                    buildCombinedOneTimeTimestamp(),
                                    parsedH,
                                    parsedM,
                                    0,
                                    selectedWeekdays,
                                    dayOfMonth,
                                    customSec.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS),
                                    safeMin.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS),
                                    safeMax.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS)
                                )
                            }
                        }
                    },
                    confirmIcon = { Icon(Icons.Rounded.Save, null, modifier = Modifier.size(18.dp)) },
                    cancelTestTag = "cancel_task_button",
                    confirmTestTag = "save_task_button"
                )
            }
        }

        if (showDatePicker) {
            val datePickerState = rememberDatePickerState(initialSelectedDateMillis = selectedDateMs)
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    StandardDialogActionRow(
                        dismissText = strings.cancel,
                        confirmText = strings.confirm,
                        onDismiss = { showDatePicker = false },
                        onConfirm = {
                            datePickerState.selectedDateMillis?.let { selectedDateMs = it }
                            showDatePicker = false
                        }
                    )
                },
                dismissButton = null
            ) {
                DatePicker(state = datePickerState)
            }
        }

        if (showTimePicker) {
            val initialH = (hourText.toIntOrNull() ?: 9).coerceIn(0, 23)
            val initialM = (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59)
            val timePickerState = rememberTimePickerState(
                initialHour = initialH,
                initialMinute = initialM,
                is24Hour = use24HourTime
            )
            AlertDialog(
                onDismissRequest = { showTimePicker = false },
                containerColor = colors.glassCardElevated,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textSecondary,
                title = { Text(strings.selectTimePicker) },
                text = {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        TimePicker(state = timePickerState)
                    }
                },
                confirmButton = {
                    StandardDialogActionRow(
                        dismissText = strings.cancel,
                        confirmText = strings.confirm,
                        onDismiss = { showTimePicker = false },
                        onConfirm = {
                            hourText = String.format(Locale.US, "%02d", timePickerState.hour)
                            minuteText = String.format(Locale.US, "%02d", timePickerState.minute)
                            errorMsg = null
                            showTimePicker = false
                        }
                    )
                },
                dismissButton = null
            )
        }
    }
}

@Composable
private fun HmTimeSection(
    title: String,
    hourText: String,
    minuteText: String,
    onHourChange: (String) -> Unit,
    onMinuteChange: (String) -> Unit,
    onOutOfRange: () -> Unit
) {
    val colors = LocalTeleflowColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        TimeFieldsRow(
            hourText = hourText,
            minuteText = minuteText,
            onHourChange = onHourChange,
            onMinuteChange = onMinuteChange,
            showSeconds = false,
            onOutOfRangeAttempt = onOutOfRange,
            hourTestTag = "task_hour_input",
            minuteTestTag = "task_minute_input"
        )
    }
}

@Composable
private fun HmsDurationSection(
    title: String,
    h: String,
    m: String,
    s: String,
    onH: (String) -> Unit,
    onM: (String) -> Unit,
    onS: (String) -> Unit,
    onOutOfRange: () -> Unit
) {
    val colors = LocalTeleflowColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        TimeFieldsRow(
            hourText = h,
            minuteText = m,
            secondText = s,
            onHourChange = onH,
            onMinuteChange = onM,
            onSecondChange = onS,
            showSeconds = true,
            onOutOfRangeAttempt = onOutOfRange
        )
    }
}

@Composable
private fun SafeGuardNotice() {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.warning.copy(alpha = 0.12f))
            .border(BorderStroke(1.dp, colors.warning.copy(alpha = 0.35f)), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Info, null, tint = colors.warning, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(strings.safeMinIntervalNotice, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}
