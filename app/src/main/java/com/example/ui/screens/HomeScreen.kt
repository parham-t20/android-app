package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.AccountEntity
import com.example.data.db.ActivityLogEntity
import com.example.data.db.LogEventType
import com.example.data.db.TaskStatus
import com.example.i18n.AppStrings
import com.example.scheduler.ScheduleCalculator
import com.example.ui.components.AnimatedStatNumber
import com.example.ui.components.GlassCard
import com.example.ui.components.KineticWaveformBars
import com.example.ui.components.NeonPrimaryButton
import com.example.ui.components.SoftRedButton
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion
import com.example.viewmodel.ServiceRuntimeStatus
import com.example.viewmodel.TeleflowMainState
import java.io.File

@Composable
fun HomeScreen(
    state: TeleflowMainState,
    onSwitchAccount: () -> Unit,
    onSelectSlot: (Int) -> Unit,
    onAddAccount: (Int) -> Unit,
    onReconnectAccount: (Int) -> Unit = {},
    onEmergencyStopAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current
    val motion = LocalTeleflowMotion.current

    val account1 = state.accounts.firstOrNull { it.slotId == 1 }
    val account2 = state.accounts.firstOrNull { it.slotId == 2 }
    val activeAcc = state.activeAccount

    val activeTasks = state.allTasks.count {
        it.accountSlot == state.activeSlot &&
            it.isEnabled &&
            it.status !in setOf(TaskStatus.PAUSED.name, TaskStatus.COMPLETED.name, TaskStatus.FAILED.name)
    }
    val pausedTasks = state.allTasks.count {
        it.accountSlot == state.activeSlot && (!it.isEnabled || it.status == TaskStatus.PAUSED.name)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Dual Account Header + Switch Control
        item {
            AnimatedContent(
                targetState = state.activeSlot,
                transitionSpec = {
                    fadeIn(tween(motion.screenMs)) togetherWith fadeOut(tween(motion.screenExitMs))
                },
                label = "active_account_switch"
            ) { currentSlot ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AccountSlotCard(
                            slotId = 1,
                            slotTitle = strings.accountSlot1,
                            account = account1,
                            isActive = currentSlot == 1,
                            activeTasksCount = state.allTasks.count { it.accountSlot == 1 && it.isEnabled },
                            onClick = {
                                if (account1 != null) onSelectSlot(1) else onAddAccount(1)
                            },
                            onVerifyLogin = { onReconnectAccount(1) },
                            modifier = Modifier.weight(1f)
                        )
                        AccountSlotCard(
                            slotId = 2,
                            slotTitle = strings.accountSlot2,
                            account = account2,
                            isActive = currentSlot == 2,
                            activeTasksCount = state.allTasks.count { it.accountSlot == 2 && it.isEnabled },
                            onClick = {
                                if (account2 != null) onSelectSlot(2) else onAddAccount(2)
                            },
                            onVerifyLogin = { onReconnectAccount(2) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (account1 != null && account2 != null) {
                        NeonPrimaryButton(
                            text = strings.switchAccount,
                            onClick = onSwitchAccount,
                            leadingIcon = {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = null)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("switch_account_button")
                        )
                    }
                }
            }
        }

        // Active Account Live Stats Grid
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatGlassTile(
                    icon = Icons.Rounded.People,
                    label = strings.statContacts,
                    value = (activeAcc?.contactsCount ?: 0).toString(),
                    accent = colors.neonPrimary,
                    modifier = Modifier.weight(1f)
                )
                StatGlassTile(
                    icon = Icons.Rounded.Groups,
                    label = strings.statGroups,
                    value = (activeAcc?.groupsCount ?: 0).toString(),
                    accent = colors.neonSecondary,
                    modifier = Modifier.weight(1f)
                )
                StatGlassTile(
                    icon = Icons.Rounded.Campaign,
                    label = strings.statChannels,
                    value = (activeAcc?.channelsCount ?: 0).toString(),
                    accent = colors.success,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatGlassTile(
                    icon = Icons.Rounded.PlayCircle,
                    label = strings.statActiveTasks,
                    value = activeTasks.toString(),
                    accent = colors.success,
                    modifier = Modifier.weight(1f)
                )
                StatGlassTile(
                    icon = Icons.Rounded.PauseCircle,
                    label = strings.statPausedTasks,
                    value = pausedTasks.toString(),
                    accent = colors.warning,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Background Service Status + Emergency Stop
        item {
            GlassCard(
                accentBorder = state.runtimeStatus == ServiceRuntimeStatus.ACTIVE_CONNECTED,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = strings.backgroundServiceStatus,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary
                            )
                            val isEngineActive = state.runtimeStatus == ServiceRuntimeStatus.ACTIVE_CONNECTED ||
                                state.runtimeStatus == ServiceRuntimeStatus.CONNECTING
                            if (isEngineActive) {
                                KineticWaveformBars(
                                    color = if (state.runtimeStatus == ServiceRuntimeStatus.ACTIVE_CONNECTED) {
                                        colors.success
                                    } else {
                                        colors.neonPrimary
                                    },
                                    active = true
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        val (serviceText, serviceColor, servicePulsing) =
                            resolveRuntimeStatusPresentation(state.runtimeStatus, strings, colors)
                        StatusPill(
                            text = serviceText,
                            color = serviceColor,
                            pulsing = servicePulsing
                        )
                    }
                    if (state.allTasks.any { it.isEnabled }) {
                        SoftRedButton(
                            text = strings.stopAllTasks,
                            onClick = onEmergencyStopAll,
                            filled = true,
                            leadingIcon = {
                                Icon(Icons.Rounded.StopCircle, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            },
                            modifier = Modifier.testTag("emergency_stop_all_button")
                        )
                    }
                }
            }
        }

        // Recent Activity Header
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Icon(Icons.Rounded.History, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = strings.recentActivity,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
            }
        }

        if (state.recentLogs.isEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = strings.noRecentActivity,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary
                    )
                }
            }
        } else {
            items(state.recentLogs.take(20), key = { it.id }) { log ->
                ActivityLogRow(
                    log = log,
                    timeText = ScheduleCalculator.formatTimestamp(
                        log.timestampMs,
                        language,
                        state.preferences.useIsoDateFormat,
                        state.preferences.use24HourTime
                    ),
                    modifier = Modifier.animateItem()
                )
            }
        }
    }
}

@Composable
private fun AccountSlotCard(
    slotId: Int,
    slotTitle: String,
    account: AccountEntity?,
    isActive: Boolean,
    activeTasksCount: Int,
    onClick: () -> Unit,
    onVerifyLogin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    val scale by animateFloatAsState(
        targetValue = if (isActive) 1f else 0.97f,
        animationSpec = tween(motion.microMs),
        label = "slot_scale"
    )

    GlassCard(
        modifier = modifier
            .scale(scale)
            .testTag("account_slot_card_$slotId"),
        elevated = isActive,
        accentBorder = isActive,
        onClick = onClick,
        contentPadding = PaddingValues(14.dp)
    ) {
        if (account == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(142.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(colors.neonPrimary.copy(alpha = 0.16f))
                        .border(1.dp, colors.neonPrimary.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Add, null, tint = colors.neonPrimary)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = strings.addAccount,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                Text(
                    text = slotTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = slotTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isActive) colors.neonPrimary else colors.textMuted,
                        fontWeight = FontWeight.Bold
                    )
                    if (isActive) {
                        StatusPill(text = strings.activeBadge, color = colors.neonPrimary)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    AvatarBadge(
                        localPath = account.avatarLocalPath,
                        displayName = account.displayName.ifBlank { slotTitle },
                        accent = if (isActive) colors.neonPrimary else colors.neonSecondary
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = account.displayName.ifBlank { slotTitle },
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = account.maskedPhone,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val (statusText, statusColor) = resolveConnectionStatus(account, strings, colors)
                StatusPill(
                    text = statusText,
                    color = statusColor,
                    pulsing = account.connectionStatus == AccountConnectionStatus.CONNECTING.name
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${account.contactsCount + account.groupsCount + account.channelsCount} chats",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                    Text(
                        text = "$activeTasksCount ${strings.filterActive}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.neonSecondary
                    )
                }

                if (account.connectionStatus == AccountConnectionStatus.AUTH_REQUIRED.name) {
                    NeonPrimaryButton(
                        text = strings.verifyToResumeAccount,
                        onClick = onVerifyLogin,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("verify_account_button_$slotId")
                    )
                }
            }
        }
    }
}

@Composable
fun AvatarBadge(
    localPath: String?,
    displayName: String,
    accent: Color,
    sizeDp: Int = 40
) {
    val file = localPath?.let { File(it) }?.takeIf { it.exists() }
    val initials = displayName.trim().split(" ")
        .filter { it.isNotEmpty() }
        .take(2)
        .map { it.first().uppercaseChar() }
        .joinToString("")
        .ifBlank { "TF" }

    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.22f))
            .border(1.dp, accent.copy(alpha = 0.55f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (file != null) {
            AsyncImage(
                model = file,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = initials,
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun StatGlassTile(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalTeleflowColors.current
    GlassCard(modifier = modifier, contentPadding = PaddingValues(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            AnimatedStatNumber(
                value = value,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = colors.textPrimary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ActivityLogRow(
    log: ActivityLogEntity,
    timeText: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalTeleflowColors.current
    val accent = when (runCatching { LogEventType.valueOf(log.eventType) }.getOrNull()) {
        LogEventType.ACCOUNT_CONNECTED, LogEventType.TASK_EXECUTED, LogEventType.INLINE_MATCHED -> colors.success
        LogEventType.TASK_FAILED, LogEventType.TELEGRAM_ERROR -> colors.error
        LogEventType.INLINE_CONFIRM_REQUIRED, LogEventType.ACCOUNT_DISCONNECTED -> colors.warning
        else -> colors.neonPrimary
    }

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Bolt, null, tint = accent, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = log.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (log.detail.isNotBlank()) {
                    Text(
                        text = log.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = colors.textMuted
            )
        }
    }
}

fun resolveConnectionStatus(
    account: AccountEntity?,
    strings: AppStrings,
    colors: com.example.ui.theme.TeleflowExtendedColors
): Pair<String, Color> {
    if (account == null) return strings.statusDisconnected to colors.textMuted
    return when (runCatching { AccountConnectionStatus.valueOf(account.connectionStatus) }.getOrNull()) {
        AccountConnectionStatus.CONNECTED -> strings.statusConnected to colors.success
        AccountConnectionStatus.CONNECTING -> strings.statusConnecting to colors.neonPrimary
        AccountConnectionStatus.AUTH_REQUIRED -> strings.statusAuthRequired to colors.warning
        AccountConnectionStatus.FLOOD_WAIT ->
            String.format(strings.statusFloodWaitFormat, account.floodWaitSeconds) to colors.warning
        else -> strings.statusDisconnected to colors.error
    }
}

fun resolveRuntimeStatusPresentation(
    status: ServiceRuntimeStatus,
    strings: AppStrings,
    colors: com.example.ui.theme.TeleflowExtendedColors
): Triple<String, Color, Boolean> {
    return when (status) {
        ServiceRuntimeStatus.ACTIVE_CONNECTED -> Triple(strings.serviceRunning, colors.success, true)
        ServiceRuntimeStatus.CONNECTING -> Triple(strings.statusConnecting, colors.neonPrimary, true)
        ServiceRuntimeStatus.WAITING_FOR_NETWORK -> Triple(strings.taskStatusWaitingForNetwork, colors.warning, false)
        ServiceRuntimeStatus.AUTH_REQUIRED -> Triple(strings.statusAuthRequired, colors.softError, false)
        ServiceRuntimeStatus.FLOOD_WAIT -> Triple(strings.taskStatusFloodWait, colors.warning, false)
        ServiceRuntimeStatus.ENGINE_IDLE -> Triple(strings.serviceStatusEngineIdle, colors.neonSecondary, false)
        ServiceRuntimeStatus.PAUSED -> Triple(strings.serviceStatusPaused, colors.textMuted, false)
    }
}
