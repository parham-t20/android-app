package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScheduleSend
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TeleflowRepository
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.InlineActionStage
import com.example.data.db.ScheduleType
import com.example.data.db.TaskCategory
import com.example.data.db.TaskStatus
import com.example.scheduler.ScheduleCalculator
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassTextField
import com.example.ui.components.KineticProgressBar
import com.example.ui.components.NeonSwitch
import com.example.ui.components.StandardDialogActionRow
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBlockSummary
import com.example.ui.components.localizedBlockTypeLabel
import com.example.ui.components.localizedStepStatus
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.viewmodel.TeleflowMainState

private enum class TaskFilter {
    ALL, ACTIVE, PAUSED, COMPLETED, FAILED
}

private enum class TasksSubTab {
    MESSAGES,
    BUTTONS,
    AUTOMATIONS
}

@Composable
fun TasksScreen(
    state: TeleflowMainState,
    currentTimeMs: Long,
    onToggleTask: (AutomationTaskEntity, Boolean) -> Unit,
    onEditTask: (AutomationTaskEntity) -> Unit,
    onDeleteTask: (AutomationTaskEntity) -> Unit,
    modifier: Modifier = Modifier,
    onEditWorkflow: (AutomationWorkflowEntity) -> Unit = {},
    onDuplicateWorkflow: (AutomationWorkflowEntity) -> Unit = {},
    onToggleWorkflowEnabled: (AutomationWorkflowEntity, Boolean) -> Unit = { _, _ -> },
    onStopWorkflow: (AutomationWorkflowEntity) -> Unit = {},
    onDeleteWorkflow: (AutomationWorkflowEntity) -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current

    var selectedSubTab by rememberSaveable(
        stateSaver = Saver<TasksSubTab, String>(
            save = { it.name },
            restore = { runCatching { TasksSubTab.valueOf(it) }.getOrDefault(TasksSubTab.MESSAGES) }
        )
    ) { mutableStateOf(TasksSubTab.MESSAGES) }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable(
        stateSaver = Saver<TaskFilter, String>(
            save = { it.name },
            restore = { runCatching { TaskFilter.valueOf(it) }.getOrDefault(TaskFilter.ALL) }
        )
    ) { mutableStateOf(TaskFilter.ALL) }
    var taskForDetails by remember { mutableStateOf<AutomationTaskEntity?>(null) }
    var taskPendingDelete by remember { mutableStateOf<AutomationTaskEntity?>(null) }
    var workflowForDetails by remember { mutableStateOf<AutomationWorkflowEntity?>(null) }
    var workflowPendingDelete by remember { mutableStateOf<AutomationWorkflowEntity?>(null) }

    fun matchesStatusFilter(isEnabled: Boolean, status: String): Boolean {
        return when (selectedFilter) {
            TaskFilter.ALL -> true
            TaskFilter.ACTIVE -> isEnabled && status in setOf(
                TaskStatus.ACTIVE.name,
                TaskStatus.WAITING.name,
                TaskStatus.RUNNING.name,
                TaskStatus.WAITING_FOR_NETWORK.name,
                TaskStatus.FLOOD_WAIT.name
            )
            TaskFilter.PAUSED -> !isEnabled || status == TaskStatus.PAUSED.name
            TaskFilter.COMPLETED -> status == TaskStatus.COMPLETED.name
            TaskFilter.FAILED -> status == TaskStatus.FAILED.name
        }
    }

    // Filter tasks belonging to the active account
    val accountTasks = remember(state.allTasks, state.activeSlot, selectedFilter, searchQuery) {
        state.allTasks.filter { it.accountSlot == state.activeSlot }.filter { task ->
            val matchesFilter = matchesStatusFilter(task.isEnabled, task.status)
            val matchesQuery = searchQuery.isBlank() ||
                task.name.contains(searchQuery, ignoreCase = true) ||
                task.messageText.contains(searchQuery, ignoreCase = true) ||
                task.inlineKeyword.contains(searchQuery, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    val scheduledTasks = remember(accountTasks) {
        accountTasks.filter { it.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name }
    }
    val inlineTasks = remember(accountTasks) {
        accountTasks.filter { it.taskCategory == TaskCategory.INLINE_KEYBOARD.name }
    }

    val blocksByWorkflow = remember(state.allWorkflowBlocks) {
        state.allWorkflowBlocks.groupBy { it.workflowId }
            .mapValues { (_, list) -> list.sortedBy { it.orderIndex } }
    }

    val accountWorkflows = remember(state.allWorkflows, blocksByWorkflow, state.activeSlot, selectedFilter, searchQuery) {
        state.allWorkflows.filter { it.accountSlot == state.activeSlot }.filter { wf ->
            val matchesFilter = matchesStatusFilter(wf.isEnabled, wf.status)
            val wfBlocks = blocksByWorkflow[wf.id].orEmpty()
            val matchesQuery = searchQuery.isBlank() ||
                wf.name.contains(searchQuery, ignoreCase = true) ||
                wf.targetChatTitle.contains(searchQuery, ignoreCase = true) ||
                wfBlocks.any {
                    it.messageText.contains(searchQuery, ignoreCase = true) ||
                        it.inlineKeyword.contains(searchQuery, ignoreCase = true)
                }
            matchesFilter && matchesQuery
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(8.dp))

        // 3 Sub-Tabs: Messages | Buttons | Automations
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                Triple(TasksSubTab.MESSAGES, "${strings.tasksSubTabMessages} (${scheduledTasks.size})", "tasks_subtab_messages"),
                Triple(TasksSubTab.BUTTONS, "${strings.tasksSubTabButtons} (${inlineTasks.size})", "tasks_subtab_buttons"),
                Triple(TasksSubTab.AUTOMATIONS, "${strings.tasksSubTabAutomations} (${accountWorkflows.size})", "tasks_subtab_automations")
            ).forEach { (tab, label, tag) ->
                val selected = selectedSubTab == tab
                Surface(
                    onClick = { selectedSubTab = tab },
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) colors.neonPrimary.copy(alpha = 0.24f) else colors.glassCard,
                    border = BorderStroke(1.dp, if (selected) colors.neonPrimary else colors.glassBorder),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag(tag)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) colors.neonPrimary else colors.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        GlassTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = strings.search,
            placeholder = strings.tasksSearchHint,
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = colors.neonPrimary) },
            modifier = Modifier.testTag("tasks_search_input")
        )
        Spacer(Modifier.height(8.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val filters = listOf(
                TaskFilter.ALL to strings.filterAll,
                TaskFilter.ACTIVE to strings.filterActive,
                TaskFilter.PAUSED to strings.filterPaused,
                TaskFilter.COMPLETED to strings.filterCompleted,
                TaskFilter.FAILED to strings.filterFailed
            )
            items(filters, key = { it.first.name }) { (filter, label) ->
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { selectedFilter = filter },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.neonPrimary.copy(alpha = 0.28f),
                        selectedLabelColor = colors.textPrimary,
                        labelColor = colors.textSecondary
                    )
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        when (selectedSubTab) {
            TasksSubTab.MESSAGES -> {
                if (scheduledTasks.isEmpty()) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(strings.noTasksYet, color = colors.textSecondary)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ScheduleSend, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${strings.categoryScheduledTasks} (${scheduledTasks.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.neonPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        items(scheduledTasks, key = { it.id }) { task ->
                            TaskGlassCard(
                                task = task,
                                currentTimeMs = currentTimeMs,
                                useIsoDate = state.preferences.useIsoDateFormat,
                                use24HourTime = state.preferences.use24HourTime,
                                modifier = Modifier.animateItem(),
                                onToggle = { onToggleTask(task, it) },
                                onEdit = { onEditTask(task) },
                                onDetails = { taskForDetails = task },
                                onDelete = { taskPendingDelete = task }
                            )
                        }
                    }
                }
            }

            TasksSubTab.BUTTONS -> {
                if (inlineTasks.isEmpty()) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(strings.noTasksYet, color = colors.textSecondary)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AutoAwesome, null, tint = colors.neonSecondary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${strings.categoryInlineTasks} (${inlineTasks.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.neonSecondary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        items(inlineTasks, key = { it.id }) { task ->
                            TaskGlassCard(
                                task = task,
                                currentTimeMs = currentTimeMs,
                                useIsoDate = state.preferences.useIsoDateFormat,
                                use24HourTime = state.preferences.use24HourTime,
                                modifier = Modifier.animateItem(),
                                onToggle = { onToggleTask(task, it) },
                                onEdit = { onEditTask(task) },
                                onDetails = { taskForDetails = task },
                                onDelete = { taskPendingDelete = task }
                            )
                        }
                    }
                }
            }

            TasksSubTab.AUTOMATIONS -> {
                if (accountWorkflows.isEmpty()) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(strings.noAutomationsYet, color = colors.textSecondary)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AccountTree, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${strings.tasksSubTabAutomations} (${accountWorkflows.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.neonPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        items(accountWorkflows, key = { it.id }) { wf ->
                            WorkflowGlassCard(
                                workflow = wf,
                                blocks = blocksByWorkflow[wf.id].orEmpty(),
                                currentTimeMs = currentTimeMs,
                                useIsoDate = state.preferences.useIsoDateFormat,
                                use24HourTime = state.preferences.use24HourTime,
                                modifier = Modifier.animateItem(),
                                onToggle = { onToggleWorkflowEnabled(wf, it) },
                                onStop = { onStopWorkflow(wf) },
                                onEdit = { onEditWorkflow(wf) },
                                onDuplicate = { onDuplicateWorkflow(wf) },
                                onDetails = { workflowForDetails = wf },
                                onDelete = { workflowPendingDelete = wf }
                            )
                        }
                    }
                }
            }
        }
    }

    taskForDetails?.let { task ->
        val names = TeleflowRepository.decodeStringList(task.targetPeerNamesJson)
        val useIso = state.preferences.useIsoDateFormat
        AlertDialog(
            onDismissRequest = { taskForDetails = null },
            containerColor = colors.glassCardElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(task.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${strings.settingsAccounts}: ${if (task.accountSlot == 1) strings.accountSlot1 else strings.accountSlot2}")
                    Text("${strings.scheduleTypeLabel}: ${task.scheduleType}")
                    val use24h = state.preferences.use24HourTime
                    Text(String.format(strings.taskCreatedAtFormat, ScheduleCalculator.formatTimestamp(task.createdAtMs, language, useIso, use24h)))
                    Text(String.format(strings.taskLastRunFormat, ScheduleCalculator.formatTimestamp(task.lastRunAtMs, language, useIso, use24h)))
                    if (task.lastScheduledAtMs > 0L && task.lastActualExecutedAtMs > 0L) {
                        Text(
                            text = String.format(
                                strings.scheduledVsActualFormat,
                                ScheduleCalculator.formatTimestamp(task.lastScheduledAtMs, language, useIso, use24h),
                                ScheduleCalculator.formatTimestamp(task.lastActualExecutedAtMs, language, useIso, use24h),
                                task.lastDelayMs
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = colors.neonPrimary
                        )
                    }
                    Text(String.format(strings.taskSuccessCountFormat, task.successCount))
                    Text("${strings.targetRecipientsFormat.replace("%d", names.size.toString())}: ${names.joinToString(", ")}")
                    if (task.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name) {
                        Text("${strings.messageContentLabel}: ${task.messageText}")
                    } else {
                        val modeLabel = if (task.buttonAutomationMode == ButtonAutomationMode.MATCH_REPLY_MESSAGE.name) {
                            strings.modeMatchReplyMessageTitle
                        } else {
                            strings.modeMatchAnyButtonTitle
                        }
                        Text("${strings.buttonAutomationModeLabel}: $modeLabel")
                        Text("${strings.searchPhraseLabel}: ${task.inlineKeyword} (${task.inlineMatchMode}) • ${task.clicksExecuted}/${task.maxClicks}")
                        Text("${strings.timeOutSecondsLabel}: ${task.timeoutSeconds}s")
                        val stageLabel = localizedInlineStage(task.inlineStatusStage, strings)
                        if (stageLabel.isNotBlank()) {
                            Text(stageLabel, color = colors.neonSecondary)
                        }
                    }
                    if (task.lastErrorMessage.isNotBlank()) {
                        Text(task.lastErrorMessage, color = colors.softError)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { taskForDetails = null }) {
                    Text(strings.close, color = colors.neonPrimary)
                }
            }
        )
    }

    taskPendingDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { taskPendingDelete = null },
            containerColor = colors.glassCardElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(strings.deleteTaskTitle) },
            text = { Text("${task.name}\n\n${strings.deleteTaskConfirmMsg}") },
            confirmButton = {
                StandardDialogActionRow(
                    dismissText = strings.cancel,
                    confirmText = strings.delete,
                    onDismiss = { taskPendingDelete = null },
                    onConfirm = {
                        onDeleteTask(task)
                        taskPendingDelete = null
                    },
                    confirmIsDestructive = true
                )
            },
            dismissButton = null
        )
    }

    workflowForDetails?.let { wf ->
        val wfBlocks = blocksByWorkflow[wf.id].orEmpty()
        val useIso = state.preferences.useIsoDateFormat
        val use24h = state.preferences.use24HourTime
        AlertDialog(
            onDismissRequest = { workflowForDetails = null },
            containerColor = colors.glassCardElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(wf.name) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("${strings.settingsAccounts}: ${if (wf.accountSlot == 1) strings.accountSlot1 else strings.accountSlot2}")
                    Text("${strings.sectionGroups}: ${wf.targetChatTitle}")
                    Text(String.format(strings.taskLastRunFormat, ScheduleCalculator.formatTimestamp(wf.lastRunAtMs, language, useIso, use24h)))
                    if (wf.repeatEnabled) {
                        val maxLabel = if (wf.maxCycles == 0) "∞" else wf.maxCycles.toString()
                        Text(String.format(strings.workflowCyclesFormat, wf.cyclesCompleted, maxLabel))
                    }
                    wfBlocks.forEachIndexed { idx, block ->
                        GlassCard(contentPadding = PaddingValues(10.dp), cornerRadius = 12.dp) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "#${idx + 1} • ${localizedBlockTypeLabel(block.blockType, strings)} (${localizedStepStatus(block.stepStatus, strings)})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.neonPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = formatBlockSummary(block, strings, language, useIso, use24h),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textPrimary
                                )
                                if (block.lastStepError.isNotBlank()) {
                                    Text(
                                        text = block.lastStepError,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.softError
                                    )
                                }
                            }
                        }
                    }
                    if (wf.lastErrorMessage.isNotBlank()) {
                        Text(wf.lastErrorMessage, color = colors.softError)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { workflowForDetails = null }) {
                    Text(strings.close, color = colors.neonPrimary)
                }
            }
        )
    }

    workflowPendingDelete?.let { wf ->
        AlertDialog(
            onDismissRequest = { workflowPendingDelete = null },
            containerColor = colors.glassCardElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(strings.deleteTaskTitle) },
            text = { Text("${wf.name}\n\n${strings.deleteWorkflowConfirmMsg}") },
            confirmButton = {
                StandardDialogActionRow(
                    dismissText = strings.cancel,
                    confirmText = strings.delete,
                    onDismiss = { workflowPendingDelete = null },
                    onConfirm = {
                        onDeleteWorkflow(wf)
                        workflowPendingDelete = null
                    },
                    confirmIsDestructive = true,
                    dismissTestTag = "workflow_delete_cancel",
                    confirmTestTag = "workflow_delete_confirm"
                )
            },
            dismissButton = null
        )
    }
}

@Composable
private fun TaskGlassCard(
    task: AutomationTaskEntity,
    currentTimeMs: Long,
    useIsoDate: Boolean,
    use24HourTime: Boolean,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current
    val targetNames = remember(task.targetPeerNamesJson) {
        TeleflowRepository.decodeStringList(task.targetPeerNamesJson)
    }

    val (statusLabel, statusColor) = when (runCatching { TaskStatus.valueOf(task.status) }.getOrNull()) {
        TaskStatus.ACTIVE -> strings.taskStatusActive to colors.success
        TaskStatus.WAITING -> strings.taskStatusWaiting to colors.neonPrimary
        TaskStatus.RUNNING -> strings.taskStatusRunning to colors.neonSecondary
        TaskStatus.PAUSED -> strings.taskStatusPaused to colors.warning
        TaskStatus.COMPLETED -> strings.taskStatusCompleted to colors.neonPrimary
        TaskStatus.FAILED -> strings.taskStatusFailed to colors.error
        TaskStatus.WAITING_FOR_NETWORK -> strings.taskStatusWaitingForNetwork to colors.warning
        TaskStatus.FLOOD_WAIT -> strings.taskStatusFloodWait to colors.warning
        null -> strings.taskStatusPaused to colors.textMuted
    }

    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("task_card_${task.id}"),
        accentBorder = task.isEnabled,
        elevated = task.isEnabled
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = (if (task.accountSlot == 1) strings.accountSlot1 else strings.accountSlot2) +
                            " • " +
                            if (task.taskCategory == TaskCategory.INLINE_KEYBOARD.name) strings.categoryInlineTasks
                            else localizedScheduleLabel(task.scheduleType, strings),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.neonPrimary
                    )
                }

                NeonSwitch(
                    checked = task.isEnabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("task_switch_${task.id}")
                )
            }

            if (targetNames.isNotEmpty()) {
                Text(
                    text = targetNames.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (task.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name && task.isEnabled && task.nextRunAtMs > 0L) {
                val remainingSec = ((task.nextRunAtMs - currentTimeMs) / 1000L).coerceAtLeast(0L)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = String.format(
                            strings.nextExecutionFormat,
                            ScheduleCalculator.formatTimestamp(task.nextRunAtMs, language, useIsoDate, use24HourTime)
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                    Text(
                        text = String.format(strings.timeRemainingFormat, ScheduleCalculator.formatDurationHms(remainingSec)),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = colors.neonPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (task.taskCategory == TaskCategory.INLINE_KEYBOARD.name) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "\"${task.inlineKeyword}\" • ${String.format(strings.clicksUsedFormat, task.clicksExecuted, task.maxClicks)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.neonSecondary
                        )
                        val stageText = localizedInlineStage(task.inlineStatusStage, strings)
                        if (stageText.isNotBlank()) {
                            val stageColor = when (runCatching { InlineActionStage.valueOf(task.inlineStatusStage) }.getOrNull()) {
                                InlineActionStage.ACTION_COMPLETED -> colors.success
                                InlineActionStage.ACTION_FAILED, InlineActionStage.BUTTON_NOT_FOUND -> colors.softError
                                InlineActionStage.ACTION_PENDING, InlineActionStage.ACTION_TIMEOUT, InlineActionStage.NETWORK_ERROR -> colors.warning
                                else -> colors.neonSecondary
                            }
                            StatusPill(text = stageText, color = stageColor)
                        }
                    }

                    val clickProgress = if (task.maxClicks > 0) {
                        (task.clicksExecuted.toFloat() / task.maxClicks.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    KineticProgressBar(
                        progress = clickProgress,
                        primaryColor = colors.neonPrimary,
                        secondaryColor = colors.neonSecondary,
                        height = 5.dp
                    )

                    if (task.isEnabled &&
                        task.clicksExecuted in 1 until task.maxClicks &&
                        task.lastRunAtMs > 0L
                    ) {
                        val timeoutTotalMs = task.timeoutSeconds.coerceIn(1, 120) * 1000L
                        val elapsedMs = (currentTimeMs - task.lastRunAtMs).coerceAtLeast(0L)
                        val remainingMs = (timeoutTotalMs - elapsedMs).coerceAtLeast(0L)
                        val remainingRatio = (remainingMs.toFloat() / timeoutTotalMs.toFloat()).coerceIn(0f, 1f)
                        val remainingSec = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${strings.timeOutSecondsLabel}: ${remainingSec}s / ${task.timeoutSeconds}s",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = if (remainingSec <= 3L) colors.warning else colors.textSecondary
                            )
                            Text(
                                text = "${task.clicksExecuted}/${task.maxClicks}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = colors.neonPrimary
                            )
                        }
                        KineticProgressBar(
                            progress = remainingRatio,
                            primaryColor = if (remainingSec <= 3L) colors.warning else colors.neonSecondary,
                            secondaryColor = colors.neonPrimary,
                            height = 4.dp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(text = statusLabel, color = statusColor, pulsing = task.isEnabled)
                    Text(
                        text = String.format(strings.taskSuccessCountFormat, task.successCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted
                    )
                }

                Row {
                    IconButton(onClick = onDetails) {
                        Icon(Icons.Rounded.Info, strings.details, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Rounded.Edit, strings.edit, tint = colors.neonPrimary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, strings.delete, tint = colors.softError, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkflowGlassCard(
    workflow: AutomationWorkflowEntity,
    blocks: List<AutomationBlockEntity>,
    currentTimeMs: Long,
    useIsoDate: Boolean,
    use24HourTime: Boolean,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
    onStop: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current

    val (statusLabel, statusColor) = when (runCatching { TaskStatus.valueOf(workflow.status) }.getOrNull()) {
        TaskStatus.ACTIVE -> strings.taskStatusActive to colors.success
        TaskStatus.WAITING -> strings.taskStatusWaiting to colors.neonPrimary
        TaskStatus.RUNNING -> strings.taskStatusRunning to colors.neonSecondary
        TaskStatus.PAUSED -> strings.taskStatusPaused to colors.warning
        TaskStatus.COMPLETED -> strings.taskStatusCompleted to colors.neonPrimary
        TaskStatus.FAILED -> strings.taskStatusFailed to colors.error
        TaskStatus.WAITING_FOR_NETWORK -> strings.taskStatusWaitingForNetwork to colors.warning
        TaskStatus.FLOOD_WAIT -> strings.taskStatusFloodWait to colors.warning
        null -> strings.taskStatusPaused to colors.textMuted
    }

    val totalSteps = blocks.size.coerceAtLeast(1)
    val currentStepDisplay = (workflow.currentStepIndex + 1).coerceIn(1, totalSteps)
    val stepProgress = if (blocks.isEmpty()) 0f else {
        (workflow.currentStepIndex.toFloat() / blocks.size.toFloat()).coerceIn(0f, 1f)
    }
    val wakeTargetMs = maxOf(workflow.waitingUntilMs, workflow.nextRunAtMs)

    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("workflow_card_${workflow.id}"),
        accentBorder = workflow.isEnabled,
        elevated = workflow.isEnabled
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = workflow.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = (if (workflow.accountSlot == 1) strings.accountSlot1 else strings.accountSlot2) +
                            " • " + workflow.targetChatTitle.ifBlank { "ID: ${workflow.targetChatId}" } +
                            " • " + String.format(strings.workflowBlocksCountFormat, blocks.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.neonPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                NeonSwitch(
                    checked = workflow.isEnabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("workflow_toggle_switch_${workflow.id}")
                )
            }

            KineticProgressBar(
                progress = if (workflow.status == TaskStatus.COMPLETED.name) 1f else stepProgress,
                primaryColor = colors.neonPrimary,
                secondaryColor = colors.neonSecondary,
                height = 5.dp
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${currentStepDisplay}/${blocks.size}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = colors.neonSecondary
                )
                if (workflow.repeatEnabled || workflow.cyclesCompleted > 0) {
                    val maxLabel = if (workflow.maxCycles == 0) "∞" else workflow.maxCycles.toString()
                    Text(
                        text = String.format(strings.workflowCyclesFormat, workflow.cyclesCompleted, maxLabel),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = colors.textSecondary
                    )
                }
                if (workflow.isEnabled && wakeTargetMs > currentTimeMs) {
                    val remainingSec = ((wakeTargetMs - currentTimeMs) / 1000L).coerceAtLeast(0L)
                    Text(
                        text = ScheduleCalculator.formatDurationHms(remainingSec),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = colors.neonPrimary,
                        fontWeight = FontWeight.Bold
                    )
                } else if (workflow.lastRunAtMs > 0L) {
                    Text(
                        text = ScheduleCalculator.formatTimestamp(workflow.lastRunAtMs, language, useIsoDate, use24HourTime),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StatusPill(text = statusLabel, color = statusColor, pulsing = workflow.isEnabled)

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalArrangement = Arrangement.Center
                ) {
                    IconButton(
                        onClick = { onToggle(!workflow.isEnabled) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("workflow_toggle_button_${workflow.id}")
                    ) {
                        Icon(
                            imageVector = if (workflow.isEnabled) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (workflow.isEnabled) strings.workflowPauseAction else strings.workflowResumeAction,
                            tint = colors.neonPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onStop,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("workflow_stop_button_${workflow.id}")
                    ) {
                        Icon(
                            Icons.Rounded.Stop,
                            contentDescription = strings.workflowStopAction,
                            tint = colors.warning,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onDetails,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("workflow_details_button_${workflow.id}")
                    ) {
                        Icon(Icons.Rounded.Info, strings.details, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("workflow_edit_button_${workflow.id}")
                    ) {
                        Icon(Icons.Rounded.Edit, strings.edit, tint = colors.neonPrimary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = onDuplicate,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("workflow_duplicate_button_${workflow.id}")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, strings.workflowDuplicateAction, tint = colors.neonSecondary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("workflow_delete_button_${workflow.id}")
                    ) {
                        Icon(Icons.Rounded.Delete, strings.delete, tint = colors.softError, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

private fun localizedScheduleLabel(raw: String, strings: com.example.i18n.AppStrings): String {
    return when (runCatching { ScheduleType.valueOf(raw) }.getOrNull()) {
        ScheduleType.ONE_TIME -> strings.scheduleOneTime
        ScheduleType.DAILY -> strings.scheduleDaily
        ScheduleType.WEEKLY -> strings.scheduleWeekly
        ScheduleType.MONTHLY -> strings.scheduleMonthly
        ScheduleType.CUSTOM_INTERVAL -> strings.scheduleCustomInterval
        ScheduleType.ALWAYS -> strings.scheduleAlways
        null -> raw
    }
}
