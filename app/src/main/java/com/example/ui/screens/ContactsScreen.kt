package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TeleflowRepository
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.CachedPeerEntity
import com.example.data.db.InlineActionStage
import com.example.data.db.PeerType
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.TaskCategory
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.KineticProgressBar
import com.example.ui.components.NeonPrimaryButton
import com.example.ui.components.NeonSwitch
import com.example.ui.components.StandardActionButtonsRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TeleflowKineticLoader
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion
import com.example.viewmodel.TeleflowMainState

@Composable
fun ContactsScreen(
    state: TeleflowMainState,
    isSyncing: Boolean,
    taskSavedSignal: Int = 0,
    onSyncPeers: () -> Unit,
    onContinueWithMessage: (List<Long>) -> Unit,
    onContinueWithButtonAutomation: (List<Long>) -> Unit,
    onApprovePending: (PendingInlineConfirmationEntity) -> Unit,
    onRejectPending: (PendingInlineConfirmationEntity) -> Unit,
    onEditRule: (AutomationTaskEntity) -> Unit,
    onToggleRule: (AutomationTaskEntity, Boolean) -> Unit,
    onDeleteRule: (AutomationTaskEntity) -> Unit,
    modifier: Modifier = Modifier,
    onContinueWithAutomation: (List<Long>) -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedChatIds by rememberSaveable(
        stateSaver = listSaver<Set<Long>, Long>(
            save = { it.toList() },
            restore = { it.toSet() }
        )
    ) { mutableStateOf(setOf<Long>()) }
    var groupRequiredNotice by remember { mutableStateOf(false) }
    var inlinePanelExpanded by rememberSaveable { mutableStateOf(false) }
    var lastClearedSaveSignal by rememberSaveable { mutableIntStateOf(taskSavedSignal) }
    var lastObservedSlot by rememberSaveable { mutableIntStateOf(state.activeSlot) }

    LaunchedEffect(state.activeSlot) {
        if (state.activeSlot != lastObservedSlot) {
            lastObservedSlot = state.activeSlot
            selectedChatIds = emptySet()
            searchQuery = ""
            groupRequiredNotice = false
        }
    }

    LaunchedEffect(taskSavedSignal) {
        if (taskSavedSignal > lastClearedSaveSignal) {
            lastClearedSaveSignal = taskSavedSignal
            selectedChatIds = emptySet()
            searchQuery = ""
            groupRequiredNotice = false
        }
    }

    val filteredPeers = remember(state.activeAccountPeers, searchQuery) {
        if (searchQuery.isBlank()) {
            state.activeAccountPeers
        } else {
            val q = searchQuery.trim()
            state.activeAccountPeers.filter { peer ->
                peer.title.contains(q, ignoreCase = true) ||
                    peer.username.contains(q, ignoreCase = true) ||
                    peer.firstName.contains(q, ignoreCase = true) ||
                    peer.lastName.contains(q, ignoreCase = true)
            }
        }
    }

    // Strict display order: 1. Contacts -> 2. Groups -> 3. Channels
    val contacts = remember(filteredPeers) { filteredPeers.filter { it.peerType == PeerType.CONTACT.name } }
    val groups = remember(filteredPeers) { filteredPeers.filter { it.peerType == PeerType.GROUP.name } }
    val channels = remember(filteredPeers) { filteredPeers.filter { it.peerType == PeerType.CHANNEL.name } }

    val inlineRules = remember(state.allTasks, state.activeSlot) {
        state.allTasks.filter {
            it.accountSlot == state.activeSlot && it.taskCategory == TaskCategory.INLINE_KEYBOARD.name
        }
    }
    val pendingForSlot = remember(state.pendingConfirmations, state.activeSlot) {
        state.pendingConfirmations.filter { it.accountSlot == state.activeSlot }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    GlassTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = strings.search,
                        placeholder = strings.contactsSearchHint,
                        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = colors.neonPrimary) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Clear, null, tint = colors.textSecondary)
                                }
                            }
                        },
                        modifier = Modifier.testTag("contacts_search_input")
                    )
                }

                GlassCard(
                    contentPadding = PaddingValues(0.dp),
                    cornerRadius = 16.dp,
                    onClick = { if (!isSyncing) onSyncPeers() },
                    modifier = Modifier
                        .size(56.dp)
                        .padding(top = 6.dp)
                        .testTag("sync_peers_button")
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (isSyncing) {
                            TeleflowKineticLoader(
                                modifier = Modifier.size(26.dp),
                                size = 26.dp,
                                primaryColor = colors.neonPrimary,
                                secondaryColor = colors.neonSecondary
                            )
                        } else {
                            Icon(Icons.Rounded.Refresh, strings.syncTargetsNow, tint = colors.neonPrimary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Selection Controls Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatusPill(
                    text = String.format(strings.selectedCountFormat, selectedChatIds.size),
                    color = if (selectedChatIds.isNotEmpty()) colors.neonPrimary else colors.textMuted
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassSecondaryButton(
                        text = strings.selectAll,
                        onClick = {
                            selectedChatIds = filteredPeers.map { it.chatId }.toSet()
                            groupRequiredNotice = false
                        },
                        enabled = filteredPeers.isNotEmpty(),
                        leadingIcon = {
                            Icon(Icons.Rounded.SelectAll, null, tint = colors.neonPrimary, modifier = Modifier.size(16.dp))
                        },
                        modifier = Modifier.testTag("select_all_peers_button")
                    )
                    if (selectedChatIds.isNotEmpty()) {
                        GlassSecondaryButton(
                            text = strings.clearSelection,
                            onClick = {
                                selectedChatIds = emptySet()
                                groupRequiredNotice = false
                            },
                            tint = colors.softError,
                            modifier = Modifier.testTag("clear_peers_button")
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (state.activeAccount == null) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = strings.connectAccountFirst,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textSecondary
                    )
                }
            } else if (filteredPeers.isEmpty() && inlineRules.isEmpty() && pendingForSlot.isEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(strings.noTargetsFound, color = colors.textSecondary)
                        NeonPrimaryButton(
                            text = strings.syncTargetsNow,
                            isLoading = isSyncing,
                            onClick = onSyncPeers
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = if (selectedChatIds.isNotEmpty()) 240.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Integrated Button Automation Status & Pending Confirmations (cleanly inside Contacts)
                    if (pendingForSlot.isNotEmpty() || inlineRules.isNotEmpty()) {
                        item {
                            IntegratedAutomationSection(
                                inlineRules = inlineRules,
                                pendingConfirmations = pendingForSlot,
                                expanded = inlinePanelExpanded || pendingForSlot.isNotEmpty(),
                                onToggleExpand = { inlinePanelExpanded = !inlinePanelExpanded },
                                onApprovePending = onApprovePending,
                                onRejectPending = onRejectPending,
                                onEditRule = onEditRule,
                                onToggleRule = onToggleRule,
                                onDeleteRule = onDeleteRule
                            )
                        }
                    }

                    // 1. Contacts
                    if (contacts.isNotEmpty()) {
                        item {
                            PeerCategoryHeader(
                                icon = Icons.Rounded.Person,
                                title = "${strings.sectionContacts} (${contacts.size})",
                                accent = colors.neonPrimary
                            )
                        }
                        items(contacts, key = { it.compositeId }) { peer ->
                            PeerRowCard(
                                peer = peer,
                                selected = peer.chatId in selectedChatIds,
                                modifier = Modifier.animateItem(),
                                onToggle = {
                                    groupRequiredNotice = false
                                    selectedChatIds = if (peer.chatId in selectedChatIds) {
                                        selectedChatIds - peer.chatId
                                    } else {
                                        selectedChatIds + peer.chatId
                                    }
                                }
                            )
                        }
                    }

                    // 2. Groups
                    if (groups.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(6.dp))
                            PeerCategoryHeader(
                                icon = Icons.Rounded.Groups,
                                title = "${strings.sectionGroups} (${groups.size})",
                                accent = colors.neonSecondary
                            )
                        }
                        items(groups, key = { it.compositeId }) { peer ->
                            PeerRowCard(
                                peer = peer,
                                selected = peer.chatId in selectedChatIds,
                                modifier = Modifier.animateItem(),
                                onToggle = {
                                    groupRequiredNotice = false
                                    selectedChatIds = if (peer.chatId in selectedChatIds) {
                                        selectedChatIds - peer.chatId
                                    } else {
                                        selectedChatIds + peer.chatId
                                    }
                                }
                            )
                        }
                    }

                    // 3. Channels
                    if (channels.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(6.dp))
                            PeerCategoryHeader(
                                icon = Icons.Rounded.Campaign,
                                title = "${strings.sectionChannels} (${channels.size})",
                                accent = colors.success
                            )
                        }
                        items(channels, key = { it.compositeId }) { peer ->
                            PeerRowCard(
                                peer = peer,
                                selected = peer.chatId in selectedChatIds,
                                modifier = Modifier.animateItem(),
                                onToggle = {
                                    groupRequiredNotice = false
                                    selectedChatIds = if (peer.chatId in selectedChatIds) {
                                        selectedChatIds - peer.chatId
                                    } else {
                                        selectedChatIds + peer.chatId
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        // Bottom Floating Multi-Action Glass Dock
        AnimatedVisibility(
            visible = selectedChatIds.isNotEmpty(),
            enter = slideInVertically(tween(motion.dialogMs, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(motion.dialogMs)),
            exit = slideOutVertically(tween(motion.microMs, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(motion.microMs)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            GlassCard(
                elevated = true,
                accentBorder = true,
                contentPadding = PaddingValues(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (groupRequiredNotice) {
                        Text(
                            text = strings.selectGroupForButtonAutomation,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warning
                        )
                    }
                    NeonPrimaryButton(
                        text = "${strings.continueWithMessage} (${selectedChatIds.size})",
                        onClick = {
                            groupRequiredNotice = false
                            onContinueWithMessage(selectedChatIds.toList())
                        },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("continue_with_message_button")
                    )
                    val selectedGroupIds = remember(selectedChatIds, state.activeAccountPeers) {
                        val groupIdSet = state.activeAccountPeers
                            .filter { it.peerType == PeerType.GROUP.name }
                            .map { it.chatId }
                            .toSet()
                        selectedChatIds.filter { it in groupIdSet }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GlassSecondaryButton(
                            text = if (selectedGroupIds.isNotEmpty()) {
                                "${strings.continueWithButtonAutomation} (${selectedGroupIds.size})"
                            } else {
                                strings.continueWithButtonAutomation
                            },
                            onClick = {
                                if (selectedGroupIds.isNotEmpty()) {
                                    groupRequiredNotice = false
                                    onContinueWithButtonAutomation(selectedGroupIds)
                                } else {
                                    groupRequiredNotice = true
                                }
                            },
                            tint = colors.neonSecondary,
                            leadingIcon = {
                                Icon(Icons.Rounded.TouchApp, contentDescription = null, tint = colors.neonSecondary, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("continue_with_button_automation_button")
                        )
                        GlassSecondaryButton(
                            text = if (selectedGroupIds.isNotEmpty()) {
                                "${strings.continueWithAutomation} (${selectedGroupIds.size})"
                            } else {
                                strings.continueWithAutomation
                            },
                            onClick = {
                                if (selectedGroupIds.isNotEmpty()) {
                                    groupRequiredNotice = false
                                    onContinueWithAutomation(selectedGroupIds)
                                } else {
                                    groupRequiredNotice = true
                                }
                            },
                            tint = colors.neonPrimary,
                            leadingIcon = {
                                Icon(Icons.Rounded.AccountTree, contentDescription = null, tint = colors.neonPrimary, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("continue_with_automation_button")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IntegratedAutomationSection(
    inlineRules: List<AutomationTaskEntity>,
    pendingConfirmations: List<PendingInlineConfirmationEntity>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onApprovePending: (PendingInlineConfirmationEntity) -> Unit,
    onRejectPending: (PendingInlineConfirmationEntity) -> Unit,
    onEditRule: (AutomationTaskEntity) -> Unit,
    onToggleRule: (AutomationTaskEntity, Boolean) -> Unit,
    onDeleteRule: (AutomationTaskEntity) -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current

    GlassCard(
        elevated = pendingConfirmations.isNotEmpty(),
        accentBorder = pendingConfirmations.isNotEmpty() || inlineRules.any { it.isEnabled },
        contentPadding = PaddingValues(12.dp),
        onClick = onToggleExpand,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("contacts_inline_automation_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.TouchApp, null, tint = colors.neonSecondary, modifier = Modifier.size(18.dp))
                    Text(
                        text = strings.categoryInlineTasks,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    StatusPill(
                        text = String.format(strings.inlineRulesCountFormat, inlineRules.size),
                        color = colors.neonSecondary,
                        pulsing = inlineRules.any { it.isEnabled }
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = colors.textSecondary
                )
            }

            if (expanded) {
                pendingConfirmations.forEach { pending ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.warning.copy(alpha = 0.12f))
                            .border(1.dp, colors.warning.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.WarningAmber, null, tint = colors.warning, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${pending.chatTitle} • [${pending.buttonText}]",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (pending.reason.isNotBlank()) {
                            Text(pending.reason, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        StandardActionButtonsRow(
                            cancelText = strings.rejectAction,
                            confirmText = strings.approveAction,
                            onCancel = { onRejectPending(pending) },
                            onConfirm = { onApprovePending(pending) }
                        )
                    }
                }

                inlineRules.forEach { rule ->
                    val groupNames = remember(rule.targetPeerNamesJson) {
                        TeleflowRepository.decodeStringList(rule.targetPeerNamesJson)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${rule.name} (${rule.clicksExecuted}/${rule.maxClicks})",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "\"${rule.inlineKeyword}\" • ${groupNames.joinToString(", ")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val ruleProgress = if (rule.maxClicks > 0) {
                                (rule.clicksExecuted.toFloat() / rule.maxClicks.toFloat()).coerceIn(0f, 1f)
                            } else 0f
                            KineticProgressBar(
                                progress = ruleProgress,
                                primaryColor = colors.neonSecondary,
                                secondaryColor = colors.neonPrimary,
                                height = 4.dp
                            )
                            if (rule.inlineStatusStage != InlineActionStage.NONE.name) {
                                Text(
                                    text = localizedInlineStage(rule.inlineStatusStage, strings),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.neonSecondary
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NeonSwitch(
                                checked = rule.isEnabled,
                                onCheckedChange = { onToggleRule(rule, it) }
                            )
                            IconButton(onClick = { onEditRule(rule) }) {
                                Icon(Icons.Rounded.Edit, strings.edit, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDeleteRule(rule) }) {
                                Icon(Icons.Rounded.Delete, strings.delete, tint = colors.softError, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

fun localizedInlineStage(rawStage: String, strings: com.example.i18n.AppStrings): String {
    return when (runCatching { InlineActionStage.valueOf(rawStage) }.getOrNull()) {
        InlineActionStage.BUTTON_FOUND -> strings.inlineStageFound
        InlineActionStage.BUTTON_VALIDATED -> strings.inlineStageValidated
        InlineActionStage.ACTION_PENDING -> strings.inlineStagePending
        InlineActionStage.ACTION_COMPLETED -> strings.inlineStageCompleted
        InlineActionStage.BUTTON_NOT_FOUND -> strings.inlineStageNotFound
        InlineActionStage.ACTION_TIMEOUT -> strings.inlineStageTimeout
        InlineActionStage.NETWORK_ERROR -> strings.inlineStageNetworkError
        InlineActionStage.ACTION_FAILED -> strings.inlineStageFailed
        else -> ""
    }
}

@Composable
private fun PeerCategoryHeader(
    icon: ImageVector,
    title: String,
    accent: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = accent,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PeerRowCard(
    peer: CachedPeerEntity,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    val selectionScale by animateFloatAsState(
        targetValue = if (motion.enabled && selected) 1.015f else 1f,
        animationSpec = tween(durationMillis = motion.microMs, easing = FastOutSlowInEasing),
        label = "peer_select_scale"
    )
    val accent = when (peer.peerType) {
        PeerType.GROUP.name -> colors.neonSecondary
        PeerType.CHANNEL.name -> colors.success
        else -> colors.neonPrimary
    }

    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .scale(selectionScale)
            .testTag("peer_card_${peer.chatId}"),
        accentBorder = selected,
        elevated = selected,
        onClick = onToggle,
        contentPadding = PaddingValues(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarBadge(
                localPath = peer.avatarLocalPath,
                displayName = peer.title,
                accent = accent,
                sizeDp = 44
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = when (peer.peerType) {
                    PeerType.CONTACT.name -> buildString {
                        if (peer.username.isNotBlank()) append("@${peer.username} • ")
                        append(if (peer.isReachable) strings.reachableLabel else strings.restrictedLabel)
                    }
                    PeerType.GROUP.name -> buildString {
                        append(String.format(strings.membersFormat, peer.memberCount.toString()))
                        append(" • ")
                        append(String.format(strings.peerIdFormat, peer.chatId))
                    }
                    else -> buildString {
                        append(String.format(strings.subscribersFormat, peer.memberCount.toString()))
                        append(" • ")
                        append(String.format(strings.peerIdFormat, peer.chatId))
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = if (peer.peerType == PeerType.CONTACT.name) MaterialTheme.typography.bodySmall.fontFamily else JetBrainsMonoFamily
                    ),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) colors.neonPrimary else colors.textMuted,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}
