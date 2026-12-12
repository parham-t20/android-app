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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationBlockType
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.InlineMatchMode
import com.example.data.db.ScheduleType
import com.example.scheduler.ScheduleCalculator
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.NeonSwitch
import com.example.ui.components.StandardDialogActionRow
import com.example.ui.components.TimeFieldsRow
import com.example.ui.components.TimeRangeValidator
import com.example.ui.components.localizedBlockTypeLabel
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutomationBlockSettingsDialog(
    block: AutomationBlockEntity,
    blockIndex: Int,
    useIsoDate: Boolean,
    use24HourTime: Boolean,
    onDismiss: () -> Unit,
    onSave: (AutomationBlockEntity) -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current
    val blockType = runCatching { AutomationBlockType.valueOf(block.blockType) }
        .getOrDefault(AutomationBlockType.MESSAGE)

    var isEnabled by remember(block) { mutableStateOf(block.isEnabled) }
    var errorMsg by remember(block) { mutableStateOf<String?>(null) }

    // Message state
    var messageText by remember(block) { mutableStateOf(block.messageText) }
    var scheduleType by remember(block) {
        mutableStateOf(
            runCatching { ScheduleType.valueOf(block.scheduleType) }.getOrDefault(ScheduleType.ONE_TIME)
        )
    }
    var selectedDateMs by remember(block) {
        mutableLongStateOf(if (block.scheduledTimestampMs > 0L) block.scheduledTimestampMs else System.currentTimeMillis())
    }
    var hourText by remember(block) { mutableStateOf(String.format(Locale.US, "%02d", block.timeHour.coerceIn(0, 23))) }
    var minuteText by remember(block) { mutableStateOf(String.format(Locale.US, "%02d", block.timeMinute.coerceIn(0, 59))) }
    var selectedWeekdays by remember(block) {
        mutableStateOf(ScheduleCalculator.parseWeekdays(block.weekdaysCsv).ifEmpty { setOf(1, 3, 5) })
    }
    var dayOfMonth by remember(block) { mutableIntStateOf(block.dayOfMonth.coerceIn(1, 31)) }
    var customIntervalText by remember(block) { mutableStateOf(block.intervalSeconds.coerceAtLeast(15).toString()) }
    var minIntervalText by remember(block) { mutableStateOf(block.minIntervalSeconds.coerceAtLeast(15).toString()) }
    var maxIntervalText by remember(block) { mutableStateOf(block.maxIntervalSeconds.coerceAtLeast(15).toString()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    // Button state
    var buttonMode by remember(block) {
        mutableStateOf(
            runCatching { ButtonAutomationMode.valueOf(block.buttonAutomationMode) }
                .getOrDefault(ButtonAutomationMode.MATCH_ANY_BUTTON)
        )
    }
    var keyword by remember(block) { mutableStateOf(block.inlineKeyword) }
    var fallbackKeyword by remember(block) { mutableStateOf(block.fallbackKeyword) }
    var matchMode by remember(block) {
        mutableStateOf(
            runCatching { InlineMatchMode.valueOf(block.inlineMatchMode) }.getOrDefault(InlineMatchMode.CONTAINS)
        )
    }
    var caseSensitive by remember(block) { mutableStateOf(block.caseSensitive) }
    var maxClicksText by remember(block) { mutableStateOf(block.maxClicks.coerceAtLeast(1).toString()) }
    var timeoutSecondsText by remember(block) { mutableStateOf(block.timeoutSeconds.coerceIn(1, 120).toString()) }

    // Delay state
    var delaySecondsText by remember(block) { mutableStateOf(block.delaySeconds.coerceAtLeast(1).toString()) }

    fun buildCombinedOneTimeTimestamp(): Long {
        if (block.scheduledTimestampMs <= 0L && selectedDateMs <= System.currentTimeMillis()) {
            // Preserve immediate one-time trigger unless user picks date/time
            val calPicked = Calendar.getInstance().apply {
                timeInMillis = selectedDateMs
                set(Calendar.HOUR_OF_DAY, (hourText.toIntOrNull() ?: 9).coerceIn(0, 23))
                set(Calendar.MINUTE, (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return if (calPicked.timeInMillis > System.currentTimeMillis()) calPicked.timeInMillis else 0L
        }
        return Calendar.getInstance().apply {
            timeInMillis = selectedDateMs
            set(Calendar.HOUR_OF_DAY, (hourText.toIntOrNull() ?: 9).coerceIn(0, 23))
            set(Calendar.MINUTE, (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colors.glassCardElevated,
            border = BorderStroke(1.dp, colors.glassBorder),
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .testTag("block_settings_dialog")
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .heightIn(max = 620.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${strings.blockSettingsTitle} #${blockIndex + 1}",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = localizedBlockTypeLabel(blockType.name, strings),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.neonPrimary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (isEnabled) strings.enabled else strings.disabled,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isEnabled) colors.success else colors.textMuted
                        )
                        NeonSwitch(
                            checked = isEnabled,
                            onCheckedChange = { isEnabled = it },
                            modifier = Modifier.testTag("block_settings_enabled_switch")
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (blockType) {
                        AutomationBlockType.MESSAGE -> {
                            GlassTextField(
                                value = messageText,
                                onValueChange = { messageText = it; errorMsg = null },
                                label = strings.messageContentLabel,
                                placeholder = strings.messageContentHint,
                                singleLine = false,
                                minLines = 3,
                                maxLines = 6,
                                modifier = Modifier.testTag("block_message_input")
                            )

                            Text(
                                text = strings.scheduleTypeLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    ScheduleType.ONE_TIME to strings.scheduleOneTime,
                                    ScheduleType.DAILY to strings.scheduleDaily,
                                    ScheduleType.WEEKLY to strings.scheduleWeekly,
                                    ScheduleType.MONTHLY to strings.scheduleMonthly,
                                    ScheduleType.ALWAYS to strings.scheduleAlways,
                                    ScheduleType.CUSTOM_INTERVAL to strings.scheduleCustomInterval
                                ).forEach { (type, label) ->
                                    FilterChip(
                                        selected = scheduleType == type,
                                        onClick = { scheduleType = type; errorMsg = null },
                                        label = { Text(label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = colors.neonPrimary.copy(alpha = 0.28f),
                                            selectedLabelColor = colors.textPrimary
                                        ),
                                        modifier = Modifier.testTag("block_schedule_${type.name.lowercase()}")
                                    )
                                }
                            }

                            when (scheduleType) {
                                ScheduleType.ONE_TIME -> {
                                    GlassSecondaryButton(
                                        text = "${strings.dateLabel}: ${ScheduleCalculator.formatTimestamp(selectedDateMs, language, useIsoDate, use24HourTime).substringBefore(",")}",
                                        onClick = { showDatePicker = true },
                                        leadingIcon = { Icon(Icons.Rounded.CalendarMonth, null, tint = colors.neonPrimary) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    GlassSecondaryButton(
                                        text = "${strings.selectTimePicker}: ${hourText.ifBlank { "09" }}:${minuteText.ifBlank { "00" }}",
                                        onClick = { showTimePicker = true },
                                        leadingIcon = { Icon(Icons.Rounded.AccessTime, null, tint = colors.neonPrimary) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    TimeFieldsRow(
                                        hourText = hourText,
                                        minuteText = minuteText,
                                        onHourChange = { hourText = it; errorMsg = null },
                                        onMinuteChange = { minuteText = it; errorMsg = null },
                                        onOutOfRangeAttempt = { errorMsg = strings.invalidTimeRangeError },
                                        hourTestTag = "block_hour_input",
                                        minuteTestTag = "block_minute_input"
                                    )
                                }
                                ScheduleType.DAILY -> {
                                    GlassSecondaryButton(
                                        text = "${strings.selectTimePicker}: ${hourText.ifBlank { "09" }}:${minuteText.ifBlank { "00" }}",
                                        onClick = { showTimePicker = true },
                                        leadingIcon = { Icon(Icons.Rounded.AccessTime, null, tint = colors.neonPrimary) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    TimeFieldsRow(
                                        hourText = hourText,
                                        minuteText = minuteText,
                                        onHourChange = { hourText = it; errorMsg = null },
                                        onMinuteChange = { minuteText = it; errorMsg = null },
                                        onOutOfRangeAttempt = { errorMsg = strings.invalidTimeRangeError },
                                        hourTestTag = "block_hour_input",
                                        minuteTestTag = "block_minute_input"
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
                                                label = { Text(dayName) }
                                            )
                                        }
                                    }
                                    TimeFieldsRow(
                                        hourText = hourText,
                                        minuteText = minuteText,
                                        onHourChange = { hourText = it; errorMsg = null },
                                        onMinuteChange = { minuteText = it; errorMsg = null },
                                        onOutOfRangeAttempt = { errorMsg = strings.invalidTimeRangeError },
                                        hourTestTag = "block_hour_input",
                                        minuteTestTag = "block_minute_input"
                                    )
                                }
                                ScheduleType.MONTHLY -> {
                                    GlassTextField(
                                        value = dayOfMonth.toString(),
                                        onValueChange = { v ->
                                            dayOfMonth = (v.filter(Char::isDigit).toIntOrNull() ?: 1).coerceIn(1, 31)
                                        },
                                        label = String.format(strings.dayOfMonthFormat, dayOfMonth),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                    )
                                    TimeFieldsRow(
                                        hourText = hourText,
                                        minuteText = minuteText,
                                        onHourChange = { hourText = it; errorMsg = null },
                                        onMinuteChange = { minuteText = it; errorMsg = null },
                                        onOutOfRangeAttempt = { errorMsg = strings.invalidTimeRangeError },
                                        hourTestTag = "block_hour_input",
                                        minuteTestTag = "block_minute_input"
                                    )
                                }
                                ScheduleType.CUSTOM_INTERVAL -> {
                                    GlassTextField(
                                        value = customIntervalText,
                                        onValueChange = { customIntervalText = it.filter(Char::isDigit).take(5); errorMsg = null },
                                        label = strings.intervalDurationLabel,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                    )
                                    Text(strings.safeMinIntervalNotice, style = MaterialTheme.typography.bodySmall, color = colors.warning)
                                }
                                ScheduleType.ALWAYS -> {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        GlassTextField(
                                            value = minIntervalText,
                                            onValueChange = { minIntervalText = it.filter(Char::isDigit).take(5); errorMsg = null },
                                            label = strings.minIntervalLabel,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.weight(1f)
                                        )
                                        GlassTextField(
                                            value = maxIntervalText,
                                            onValueChange = { maxIntervalText = it.filter(Char::isDigit).take(5); errorMsg = null },
                                            label = strings.maxIntervalLabel,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    Text(strings.safeMinIntervalNotice, style = MaterialTheme.typography.bodySmall, color = colors.warning)
                                }
                            }
                        }

                        AutomationBlockType.BUTTON -> {
                            Text(
                                text = strings.buttonAutomationModeLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary
                            )
                            listOf(
                                Triple(ButtonAutomationMode.MATCH_ANY_BUTTON, strings.modeMatchAnyButtonTitle, strings.modeMatchAnyButtonDesc),
                                Triple(ButtonAutomationMode.MATCH_REPLY_MESSAGE, strings.modeMatchReplyMessageTitle, strings.modeMatchReplyMessageDesc),
                                Triple(ButtonAutomationMode.FALLBACK_BUTTON, strings.modeFallbackButtonTitle, strings.modeFallbackButtonDesc),
                                Triple(ButtonAutomationMode.CLICK_LAST_BUTTON, strings.modeClickLastButtonTitle, strings.modeClickLastButtonDesc)
                            ).forEach { (mode, title, desc) ->
                                val selected = buttonMode == mode
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (selected) colors.neonSecondary.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.03f))
                                        .border(
                                            width = if (selected) 1.4.dp else 1.dp,
                                            color = if (selected) colors.neonSecondary else colors.glassBorder,
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .clickable { buttonMode = mode; errorMsg = null }
                                        .padding(10.dp)
                                        .testTag("block_button_mode_${mode.name.lowercase()}"),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (selected) colors.neonSecondary else colors.textMuted,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (selected) colors.neonSecondary else colors.textPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(desc, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                    }
                                }
                            }

                            if (buttonMode == ButtonAutomationMode.CLICK_LAST_BUTTON) {
                                Text(
                                    text = strings.modeClickLastSafetyNotice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.warning
                                )
                            } else {
                                GlassTextField(
                                    value = keyword,
                                    onValueChange = { keyword = it; errorMsg = null },
                                    label = if (buttonMode == ButtonAutomationMode.FALLBACK_BUTTON) {
                                        strings.primarySearchPhraseLabel
                                    } else {
                                        strings.searchPhraseLabel
                                    },
                                    placeholder = strings.keywordDefaultValue,
                                    modifier = Modifier.testTag("block_keyword_input")
                                )

                                if (buttonMode == ButtonAutomationMode.FALLBACK_BUTTON) {
                                    GlassTextField(
                                        value = fallbackKeyword,
                                        onValueChange = { fallbackKeyword = it; errorMsg = null },
                                        label = strings.fallbackSearchPhraseLabel,
                                        placeholder = strings.keywordDefaultValue,
                                        modifier = Modifier.testTag("block_fallback_keyword_input")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(strings.caseSensitiveLabel, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                        Text(strings.caseSensitiveDesc, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                    }
                                    NeonSwitch(
                                        checked = caseSensitive,
                                        onCheckedChange = { caseSensitive = it },
                                        modifier = Modifier.testTag("block_case_sensitive_switch")
                                    )
                                }

                                Text(strings.inlineMatchModeLabel, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        InlineMatchMode.CONTAINS to strings.matchModeContains,
                                        InlineMatchMode.EXACT to strings.matchModeExact,
                                        InlineMatchMode.STARTS_WITH to strings.matchModeStartsWith
                                    ).forEach { (m, label) ->
                                        FilterChip(
                                            selected = matchMode == m,
                                            onClick = { matchMode = m },
                                            label = { Text(label) },
                                            modifier = Modifier.testTag("block_match_mode_${m.name.lowercase()}")
                                        )
                                    }
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GlassTextField(
                                    value = maxClicksText,
                                    onValueChange = { maxClicksText = it.filter(Char::isDigit).take(4); errorMsg = null },
                                    label = strings.maximumActionsLabel,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("block_max_clicks_input")
                                )
                                GlassTextField(
                                    value = timeoutSecondsText,
                                    onValueChange = { timeoutSecondsText = it.filter(Char::isDigit).take(3); errorMsg = null },
                                    label = strings.timeOutSecondsLabel,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("block_timeout_input")
                                )
                            }
                            Text(strings.timeOutHelper, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }

                        AutomationBlockType.DELAY -> {
                            GlassTextField(
                                value = delaySecondsText,
                                onValueChange = { delaySecondsText = it.filter(Char::isDigit).take(5); errorMsg = null },
                                label = strings.delaySecondsLabel,
                                placeholder = "5",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.testTag("block_delay_seconds_input")
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(3, 5, 10, 30, 60).forEach { preset ->
                                    FilterChip(
                                        selected = delaySecondsText == preset.toString(),
                                        onClick = { delaySecondsText = preset.toString(); errorMsg = null },
                                        label = { Text("${preset}s") }
                                    )
                                }
                            }
                        }
                    }

                    val err = errorMsg
                    if (!err.isNullOrBlank()) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.softError,
                            modifier = Modifier.testTag("block_settings_error")
                        )
                    }
                }

                StandardDialogActionRow(
                    dismissText = strings.cancel,
                    confirmText = strings.saveChangesAction,
                    onDismiss = onDismiss,
                    onConfirm = {
                        when (blockType) {
                            AutomationBlockType.MESSAGE -> {
                                val isCal = scheduleType in setOf(
                                    ScheduleType.ONE_TIME,
                                    ScheduleType.DAILY,
                                    ScheduleType.WEEKLY,
                                    ScheduleType.MONTHLY
                                )
                                val validTime = if (isCal) {
                                    TimeRangeValidator.isCompleteValidTime(hourText.ifBlank { "9" }, minuteText.ifBlank { "0" })
                                } else {
                                    true
                                }
                                val customSec = (customIntervalText.toIntOrNull() ?: 60)
                                    .coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS)
                                val minSec = (minIntervalText.toIntOrNull() ?: 60)
                                    .coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS)
                                val maxSec = (maxIntervalText.toIntOrNull() ?: 65).coerceAtLeast(minSec)

                                when {
                                    isEnabled && messageText.isBlank() -> {
                                        errorMsg = strings.workflowMessageEmptyError
                                    }
                                    !validTime -> {
                                        errorMsg = strings.invalidTimeRangeError
                                    }
                                    else -> {
                                        onSave(
                                            block.copy(
                                                isEnabled = isEnabled,
                                                messageText = messageText,
                                                scheduleType = scheduleType.name,
                                                scheduledTimestampMs = buildCombinedOneTimeTimestamp(),
                                                timeHour = (hourText.toIntOrNull() ?: 9).coerceIn(0, 23),
                                                timeMinute = (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59),
                                                timeSecond = 0,
                                                weekdaysCsv = selectedWeekdays.sorted().joinToString(","),
                                                dayOfMonth = dayOfMonth.coerceIn(1, 31),
                                                intervalSeconds = customSec,
                                                minIntervalSeconds = minSec,
                                                maxIntervalSeconds = maxSec
                                            )
                                        )
                                    }
                                }
                            }
                            AutomationBlockType.BUTTON -> {
                                val requiresKeyword = buttonMode != ButtonAutomationMode.CLICK_LAST_BUTTON
                                val clicks = (maxClicksText.toIntOrNull() ?: 1).coerceAtLeast(1)
                                val timeoutSec = (timeoutSecondsText.toIntOrNull() ?: 10).coerceIn(1, 120)
                                when {
                                    isEnabled && requiresKeyword && keyword.isBlank() -> {
                                        errorMsg = strings.workflowPhraseEmptyError
                                    }
                                    isEnabled && buttonMode == ButtonAutomationMode.FALLBACK_BUTTON && fallbackKeyword.isBlank() -> {
                                        errorMsg = strings.fallbackSearchPhraseHelper
                                    }
                                    else -> {
                                        onSave(
                                            block.copy(
                                                isEnabled = isEnabled,
                                                buttonAutomationMode = buttonMode.name,
                                                inlineKeyword = keyword.trim(),
                                                fallbackKeyword = fallbackKeyword.trim(),
                                                inlineMatchMode = matchMode.name,
                                                caseSensitive = caseSensitive,
                                                maxClicks = clicks,
                                                timeoutSeconds = timeoutSec
                                            )
                                        )
                                    }
                                }
                            }
                            AutomationBlockType.DELAY -> {
                                val delaySec = delaySecondsText.toIntOrNull()
                                if (delaySec == null || delaySec < 1) {
                                    errorMsg = strings.delayValidationError
                                } else {
                                    onSave(
                                        block.copy(
                                            isEnabled = isEnabled,
                                            delaySeconds = delaySec.coerceAtLeast(1)
                                        )
                                    )
                                }
                            }
                        }
                    },
                    dismissTestTag = "block_settings_cancel_button",
                    confirmTestTag = "block_settings_save_button"
                )
            }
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
        val timePickerState = rememberTimePickerState(
            initialHour = (hourText.toIntOrNull() ?: 9).coerceIn(0, 23),
            initialMinute = (minuteText.toIntOrNull() ?: 0).coerceIn(0, 59),
            is24Hour = use24HourTime
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            containerColor = colors.glassCardElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(strings.selectTimePicker) },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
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
                        showTimePicker = false
                    }
                )
            },
            dismissButton = null
        )
    }
}

@Composable
fun WorkflowRepeatSettingsDialog(
    repeatEnabled: Boolean,
    maxCycles: Int,
    cycleDelaySeconds: Int,
    onDismiss: () -> Unit,
    onSave: (repeatEnabled: Boolean, maxCycles: Int, cycleDelaySeconds: Int) -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    var enabled by remember(repeatEnabled) { mutableStateOf(repeatEnabled) }
    var cyclesText by remember(maxCycles) { mutableStateOf(maxCycles.coerceAtLeast(0).toString()) }
    var delayText by remember(cycleDelaySeconds) { mutableStateOf(cycleDelaySeconds.coerceAtLeast(1).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.glassCardElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Repeat, null, tint = colors.neonPrimary, modifier = Modifier.size(20.dp))
                Text(strings.repeatAutomationLabel)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (enabled) strings.enabled else strings.disabled,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    NeonSwitch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        modifier = Modifier.testTag("workflow_repeat_switch")
                    )
                }

                GlassTextField(
                    value = cyclesText,
                    onValueChange = { cyclesText = it.filter(Char::isDigit).take(4) },
                    label = strings.maxCyclesLabel,
                    placeholder = "0",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.testTag("workflow_max_cycles_input")
                )
                Text(strings.maxCyclesUnlimitedHint, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)

                GlassTextField(
                    value = delayText,
                    onValueChange = { delayText = it.filter(Char::isDigit).take(5) },
                    label = strings.cycleDelaySecondsLabel,
                    placeholder = "15",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.testTag("workflow_cycle_delay_input")
                )
            }
        },
        confirmButton = {
            StandardDialogActionRow(
                dismissText = strings.cancel,
                confirmText = strings.saveChangesAction,
                onDismiss = onDismiss,
                onConfirm = {
                    val cycles = (cyclesText.toIntOrNull() ?: 0).coerceAtLeast(0)
                    val delay = (delayText.toIntOrNull() ?: 15).coerceAtLeast(1)
                    onSave(enabled, cycles, delay)
                },
                dismissTestTag = "repeat_cancel_button",
                confirmTestTag = "repeat_save_button"
            )
        },
        dismissButton = null
    )
}
