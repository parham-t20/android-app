package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TeleflowRepository
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.CachedPeerEntity
import com.example.data.db.InlineMatchMode
import com.example.data.db.PeerType
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.TaskCategory
import com.example.i18n.AppLanguage
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.LanguagePickerButton
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.components.NeonPrimaryButton
import com.example.ui.components.NeonSwitch
import com.example.ui.components.StandardActionButtonsRow
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.viewmodel.TeleflowMainState

@Composable
fun AutomationScreen(
    state: TeleflowMainState,
    onCreateInlineRule: () -> Unit,
    onEditInlineRule: (AutomationTaskEntity) -> Unit,
    onToggleRule: (AutomationTaskEntity, Boolean) -> Unit,
    onDeleteRule: (AutomationTaskEntity) -> Unit,
    onApprovePending: (PendingInlineConfirmationEntity) -> Unit,
    onRejectPending: (PendingInlineConfirmationEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current

    val accountTasks = remember(state.allTasks, state.activeSlot) {
        state.allTasks.filter { it.accountSlot == state.activeSlot }
    }
    val scheduledCount = remember(accountTasks) {
        accountTasks.count { it.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name }
    }
    val inlineRules = remember(accountTasks) {
        accountTasks.filter { it.taskCategory == TaskCategory.INLINE_KEYBOARD.name }
    }
    val pendingForSlot = remember(state.pendingConfirmations, state.activeSlot) {
        state.pendingConfirmations.filter { it.accountSlot == state.activeSlot }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GlassCard(elevated = true, accentBorder = true, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.automationTitle,
                                style = MaterialTheme.typography.headlineMedium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = strings.automationSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        val (statusLabel, statusColor, statusPulsing) =
                            resolveRuntimeStatusPresentation(state.runtimeStatus, strings, colors)
                        StatusPill(
                            text = statusLabel,
                            color = statusColor,
                            pulsing = statusPulsing
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(
                            text = String.format(strings.scheduledRulesCountFormat, scheduledCount),
                            color = colors.neonPrimary
                        )
                        StatusPill(
                            text = String.format(strings.inlineRulesCountFormat, inlineRules.size),
                            color = colors.neonSecondary
                        )
                    }

                    NeonPrimaryButton(
                        text = strings.createInlineRule,
                        onClick = onCreateInlineRule,
                        leadingIcon = { Icon(Icons.Rounded.Add, null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_inline_rule_button")
                    )
                }
            }
        }

        if (pendingForSlot.isNotEmpty()) {
            item {
                Text(
                    text = strings.pendingConfirmTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.warning,
                    fontWeight = FontWeight.Bold
                )
            }
            items(pendingForSlot, key = { it.id }) { pending ->
                GlassCard(
                    accentBorder = true,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.WarningAmber, null, tint = colors.warning)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${pending.chatTitle} • [${pending.buttonText}]",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = pending.reason.ifBlank { strings.pendingConfirmDesc },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                        }
                        StandardActionButtonsRow(
                            cancelText = strings.rejectAction,
                            confirmText = strings.approveAction,
                            onCancel = { onRejectPending(pending) },
                            onConfirm = { onApprovePending(pending) }
                        )
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.TouchApp, null, tint = colors.neonSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = strings.categoryInlineTasks,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
            }
        }

        if (inlineRules.isEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(strings.noData, style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
                        Text(strings.trustedCallbackNotice, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                    }
                }
            }
        } else {
            items(inlineRules, key = { it.id }) { rule ->
                val groupNames = remember(rule.targetPeerNamesJson) {
                    TeleflowRepository.decodeStringList(rule.targetPeerNamesJson)
                }
                GlassCard(
                    accentBorder = rule.isEnabled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = rule.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${strings.keywordLabel}: \"${rule.inlineKeyword}\"",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.neonSecondary
                                )
                            }
                            NeonSwitch(
                                checked = rule.isEnabled,
                                onCheckedChange = { onToggleRule(rule, it) }
                            )
                        }

                        Text(
                            text = groupNames.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                text = String.format(strings.clicksUsedFormat, rule.clicksExecuted, rule.maxClicks),
                                color = colors.neonPrimary
                            )
                            Row {
                                IconButton(onClick = { onEditInlineRule(rule) }) {
                                    Icon(Icons.Rounded.Edit, strings.edit, tint = colors.neonPrimary)
                                }
                                IconButton(onClick = { onDeleteRule(rule) }) {
                                    Icon(Icons.Rounded.Delete, strings.delete, tint = colors.softError)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlineRuleEditorScreen(
    availableGroups: List<CachedPeerEntity>,
    preselectedGroupIds: Set<Long> = emptySet(),
    existingRule: AutomationTaskEntity?,
    onSelectLanguage: (AppLanguage) -> Unit,
    onCancel: () -> Unit,
    onSaveRule: (
        name: String,
        groupIds: List<Long>,
        groupNames: List<String>,
        keyword: String,
        matchMode: InlineMatchMode,
        buttonAutomationMode: ButtonAutomationMode,
        maxClicks: Int,
        timeoutSeconds: Int,
        pollIntervalSeconds: Int,
        isEnabled: Boolean,
        fallbackKeyword: String,
        caseSensitive: Boolean
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current

    val initialSelectedIds = remember(existingRule, preselectedGroupIds) {
        existingRule?.let { TeleflowRepository.decodeLongList(it.targetPeerIdsJson).toSet() }
            ?: preselectedGroupIds
    }
    var selectedGroupIds by rememberSaveable(
        stateSaver = listSaver<Set<Long>, Long>(
            save = { it.toList() },
            restore = { it.toSet() }
        )
    ) { mutableStateOf(initialSelectedIds) }
    var step by rememberSaveable {
        mutableIntStateOf(if (existingRule != null || preselectedGroupIds.isNotEmpty()) 2 else 1)
    }

    var ruleName by remember { mutableStateOf(existingRule?.name ?: "") }
    var automationMode by remember {
        mutableStateOf(
            runCatching {
                ButtonAutomationMode.valueOf(
                    existingRule?.buttonAutomationMode ?: ButtonAutomationMode.MATCH_ANY_BUTTON.name
                )
            }.getOrDefault(ButtonAutomationMode.MATCH_ANY_BUTTON)
        )
    }
    var keyword by remember { mutableStateOf(existingRule?.inlineKeyword ?: strings.keywordDefaultValue) }
    var fallbackKeyword by remember { mutableStateOf(existingRule?.fallbackKeyword ?: "") }
    var caseSensitive by remember { mutableStateOf(existingRule?.caseSensitive ?: false) }
    var matchMode by remember {
        mutableStateOf(
            runCatching {
                InlineMatchMode.valueOf(existingRule?.inlineMatchMode ?: InlineMatchMode.CONTAINS.name)
            }.getOrDefault(InlineMatchMode.CONTAINS)
        )
    }
    var maxClicksMode by remember {
        mutableIntStateOf(
            when (existingRule?.maxClicks) {
                1, null -> 1
                2 -> 2
                5 -> 5
                else -> -1
            }
        )
    }
    var customClicksText by remember { mutableStateOf((existingRule?.maxClicks ?: 3).toString()) }
    var timeoutSecondsText by remember { mutableStateOf((existingRule?.timeoutSeconds ?: 10).toString()) }
    var pollIntervalText by remember { mutableStateOf((existingRule?.pollIntervalSeconds ?: 30).toString()) }
    var isRuleEnabled by remember { mutableStateOf(existingRule?.isEnabled ?: true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val groupsOnly = remember(availableGroups) {
        availableGroups.filter { it.peerType == PeerType.GROUP.name }
    }
    val chosenGroupNames = remember(selectedGroupIds, groupsOnly, existingRule) {
        val matched = groupsOnly.filter { it.chatId in selectedGroupIds }.map { it.title }
        if (matched.isNotEmpty()) matched
        else existingRule?.let { TeleflowRepository.decodeStringList(it.targetPeerNamesJson) } ?: emptyList()
    }

    BackHandler(enabled = step == 2 && existingRule == null && preselectedGroupIds.isEmpty()) {
        step = 1
    }

    LiquidGlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(onClick = {
                        if (step == 2 && existingRule == null && preselectedGroupIds.isEmpty()) {
                            step = 1
                        } else {
                            onCancel()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, strings.back, tint = colors.textPrimary)
                    }
                    Text(
                        text = if (existingRule == null) strings.createInlineRule else strings.editInlineRule,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary
                    )
                }
                LanguagePickerButton(onSelectLanguage = onSelectLanguage)
            }

            if (step == 1) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.selectGroupsForMonitor,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        StatusPill(
                            text = String.format(strings.selectedCountFormat, selectedGroupIds.size),
                            color = colors.neonSecondary
                        )
                    }

                    if (groupsOnly.isEmpty()) {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text(strings.noTargetsFound, color = colors.textSecondary)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(groupsOnly, key = { it.compositeId }) { group ->
                                val selected = group.chatId in selectedGroupIds
                                GlassCard(
                                    accentBorder = selected,
                                    elevated = selected,
                                    onClick = {
                                        selectedGroupIds = if (selected) {
                                            selectedGroupIds - group.chatId
                                        } else {
                                            selectedGroupIds + group.chatId
                                        }
                                    },
                                    contentPadding = PaddingValues(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Groups, null, tint = colors.neonSecondary)
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(group.title, color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                String.format(strings.membersFormat, group.memberCount.toString()),
                                                color = colors.textSecondary,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        Icon(
                                            imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (selected) colors.neonSecondary else colors.textMuted
                                        )
                                    }
                                }
                            }
                        }
                    }

                    NeonPrimaryButton(
                        text = "${strings.continueLabel} (${selectedGroupIds.size})",
                        enabled = selectedGroupIds.isNotEmpty(),
                        onClick = { step = 2 },
                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ArrowForward, null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp)
                            .testTag("inline_groups_continue_button")
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Selected Groups
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Groups, null, tint = colors.neonSecondary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = strings.selectedGroupsTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                StatusPill(
                                    text = String.format(strings.ruleTargetGroupsFormat, selectedGroupIds.size),
                                    color = colors.neonSecondary
                                )
                            }

                            if (chosenGroupNames.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    chosenGroupNames.take(6).forEach { name ->
                                        StatusPill(text = name, color = colors.neonPrimary)
                                    }
                                    if (chosenGroupNames.size > 6) {
                                        StatusPill(text = "+${chosenGroupNames.size - 6}", color = colors.neonSecondary)
                                    }
                                }
                            }

                            GlassSecondaryButton(
                                text = strings.changeGroupsButton,
                                onClick = { step = 1 },
                                tint = colors.neonPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("change_inline_groups_button")
                            )
                        }
                    }

                    // 2. Automation Mode (Mode 01 / Mode 02)
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.TouchApp, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = strings.buttonAutomationModeLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            listOf(
                                Triple(
                                    ButtonAutomationMode.MATCH_ANY_BUTTON,
                                    strings.modeMatchAnyButtonTitle,
                                    strings.modeMatchAnyButtonDesc
                                ),
                                Triple(
                                    ButtonAutomationMode.MATCH_REPLY_MESSAGE,
                                    strings.modeMatchReplyMessageTitle,
                                    strings.modeMatchReplyMessageDesc
                                ),
                                Triple(
                                    ButtonAutomationMode.FALLBACK_BUTTON,
                                    strings.modeFallbackButtonTitle,
                                    strings.modeFallbackButtonDesc
                                ),
                                Triple(
                                    ButtonAutomationMode.CLICK_LAST_BUTTON,
                                    strings.modeClickLastButtonTitle,
                                    strings.modeClickLastButtonDesc
                                )
                            ).forEach { (mode, title, desc) ->
                                val selected = automationMode == mode
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (selected) colors.neonPrimary.copy(alpha = 0.14f)
                                            else Color.White.copy(alpha = 0.03f)
                                        )
                                        .border(
                                            width = if (selected) 1.4.dp else 1.dp,
                                            color = if (selected) colors.neonPrimary else colors.glassBorder,
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .clickable { automationMode = mode }
                                        .padding(12.dp)
                                        .testTag("automation_mode_${mode.name.lowercase()}"),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (selected) colors.neonPrimary else colors.textMuted,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (selected) colors.neonPrimary else colors.textPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = desc,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 3. Search Phrase & Match Condition
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (automationMode == ButtonAutomationMode.CLICK_LAST_BUTTON) {
                                Text(
                                    text = strings.modeClickLastSafetyNotice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.warning
                                )
                            } else {
                                GlassTextField(
                                    value = keyword,
                                    onValueChange = { keyword = it; errorMsg = null },
                                    label = if (automationMode == ButtonAutomationMode.FALLBACK_BUTTON) {
                                        strings.primarySearchPhraseLabel
                                    } else {
                                        strings.searchPhraseLabel
                                    },
                                    placeholder = strings.keywordDefaultValue,
                                    modifier = Modifier.testTag("inline_keyword_input")
                                )
                                Text(
                                    text = when (automationMode) {
                                        ButtonAutomationMode.MATCH_REPLY_MESSAGE -> strings.searchPhraseDescMode2
                                        ButtonAutomationMode.FALLBACK_BUTTON -> strings.fallbackSearchPhraseHelper
                                        else -> strings.searchPhraseDescMode1
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )

                                if (automationMode == ButtonAutomationMode.FALLBACK_BUTTON) {
                                    GlassTextField(
                                        value = fallbackKeyword,
                                        onValueChange = { fallbackKeyword = it; errorMsg = null },
                                        label = strings.fallbackSearchPhraseLabel,
                                        placeholder = strings.keywordDefaultValue,
                                        modifier = Modifier.testTag("inline_fallback_keyword_input")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = strings.caseSensitiveLabel,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = strings.caseSensitiveDesc,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                    NeonSwitch(
                                        checked = caseSensitive,
                                        onCheckedChange = { caseSensitive = it },
                                        modifier = Modifier.testTag("inline_case_sensitive_switch")
                                    )
                                }

                                Text(
                                    text = strings.inlineMatchModeLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        InlineMatchMode.CONTAINS to strings.matchModeContains,
                                        InlineMatchMode.EXACT to strings.matchModeExact,
                                        InlineMatchMode.STARTS_WITH to strings.matchModeStartsWith
                                    ).forEach { (mode, label) ->
                                        FilterChip(
                                            selected = matchMode == mode,
                                            onClick = { matchMode = mode },
                                            label = { Text(label) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = colors.neonPrimary.copy(alpha = 0.28f),
                                                selectedLabelColor = colors.textPrimary
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Maximum Actions
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = strings.maximumActionsLabel,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    1 to strings.clickPreset1,
                                    2 to strings.clickPreset2,
                                    5 to strings.clickPreset5,
                                    -1 to strings.clickPresetCustom
                                ).forEach { (preset, label) ->
                                    FilterChip(
                                        selected = maxClicksMode == preset,
                                        onClick = { maxClicksMode = preset },
                                        label = { Text(label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = colors.neonSecondary.copy(alpha = 0.28f),
                                            selectedLabelColor = colors.textPrimary
                                        )
                                    )
                                }
                            }
                            if (maxClicksMode == -1) {
                                GlassTextField(
                                    value = customClicksText,
                                    onValueChange = { customClicksText = it.filter(Char::isDigit).take(4) },
                                    label = strings.maximumActionsLabel,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.testTag("inline_custom_max_actions_input")
                                )
                            }
                        }
                    }

                    // 5. Time Out
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Timer, null, tint = colors.warning, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = strings.timeOutSecondsLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            GlassTextField(
                                value = timeoutSecondsText,
                                onValueChange = { timeoutSecondsText = it.filter(Char::isDigit).take(3) },
                                label = strings.timeOutSecondsLabel,
                                placeholder = "10",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.testTag("inline_timeout_seconds_input")
                            )
                            Text(
                                text = strings.timeOutHelper,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                    }

                    // 6. Additional Settings
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Tune, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = strings.additionalSettingsTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            GlassTextField(
                                value = ruleName,
                                onValueChange = { ruleName = it },
                                label = strings.taskNameLabel,
                                placeholder = "Inline: ${keyword.ifBlank { strings.keywordDefaultValue }}"
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isRuleEnabled) strings.enabled else strings.disabled,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (isRuleEnabled) colors.success else colors.textMuted
                                )
                                NeonSwitch(
                                    checked = isRuleEnabled,
                                    onCheckedChange = { isRuleEnabled = it },
                                    modifier = Modifier.testTag("inline_rule_enabled_switch")
                                )
                            }

                            GlassTextField(
                                value = pollIntervalText,
                                onValueChange = { pollIntervalText = it.filter(Char::isDigit).take(4) },
                                label = strings.checkIntervalLabel,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.neonPrimary.copy(alpha = 0.10f))
                                    .border(BorderStroke(1.dp, colors.neonPrimary.copy(alpha = 0.25f)), RoundedCornerShape(12.dp))
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Security, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = strings.trustedCallbackNotice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }

                    val currentError = errorMsg
                    if (currentError != null) {
                        Text(currentError, color = colors.softError, style = MaterialTheme.typography.bodySmall)
                    }

                    Spacer(Modifier.height(6.dp))
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.glassCard.copy(alpha = 0.88f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    StandardActionButtonsRow(
                        cancelText = strings.cancel,
                        confirmText = if (existingRule == null) strings.createInlineRuleAction else strings.updateTaskAction,
                        onCancel = onCancel,
                        onConfirm = {
                            if (isSaving) return@StandardActionButtonsRow
                            val resolvedClicks = if (maxClicksMode > 0) {
                                maxClicksMode
                            } else {
                                (customClicksText.toIntOrNull() ?: 1).coerceAtLeast(1)
                            }
                            val resolvedTimeout = (timeoutSecondsText.toIntOrNull() ?: 10).coerceIn(1, 120)
                            val chosenGroups = groupsOnly.filter { it.chatId in selectedGroupIds }
                            val ids = if (chosenGroups.isNotEmpty()) chosenGroups.map { it.chatId } else selectedGroupIds.toList()
                            val names = if (chosenGroups.isNotEmpty()) chosenGroups.map { it.title }
                            else existingRule?.let { TeleflowRepository.decodeStringList(it.targetPeerNamesJson) } ?: emptyList()

                            val requiresPhrase = automationMode != ButtonAutomationMode.CLICK_LAST_BUTTON
                            if (ids.isEmpty()) {
                                errorMsg = strings.selectGroupForButtonAutomation
                            } else if (requiresPhrase && keyword.isBlank()) {
                                errorMsg = strings.keywordHelper
                            } else if (automationMode == ButtonAutomationMode.FALLBACK_BUTTON && fallbackKeyword.isBlank()) {
                                errorMsg = strings.fallbackSearchPhraseHelper
                            } else {
                                isSaving = true
                                val displayPhrase = if (requiresPhrase) keyword.trim() else "Last Button"
                                onSaveRule(
                                    ruleName.ifBlank { "Inline: $displayPhrase" },
                                    ids,
                                    names,
                                    keyword.trim(),
                                    matchMode,
                                    automationMode,
                                    resolvedClicks,
                                    resolvedTimeout,
                                    (pollIntervalText.toIntOrNull() ?: 30).coerceAtLeast(15),
                                    isRuleEnabled,
                                    fallbackKeyword.trim(),
                                    caseSensitive
                                )
                            }
                        },
                        confirmIcon = { Icon(Icons.Rounded.Save, null, modifier = Modifier.size(18.dp)) },
                        cancelTestTag = "cancel_inline_rule_button",
                        confirmTestTag = "save_inline_rule_button"
                    )
                }
            }
        }
    }
}
