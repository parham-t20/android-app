package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationBlockType
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.ScheduleType
import com.example.data.db.WorkflowStepStatus
import com.example.i18n.AppLanguage
import com.example.i18n.AppStrings
import com.example.scheduler.ScheduleCalculator
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion
import java.util.Locale

fun createDefaultBlock(
    type: AutomationBlockType,
    orderIndex: Int,
    defaultKeyword: String = ""
): AutomationBlockEntity {
    return when (type) {
        AutomationBlockType.MESSAGE -> AutomationBlockEntity(
            workflowId = 0L,
            orderIndex = orderIndex,
            blockType = AutomationBlockType.MESSAGE.name,
            scheduleType = ScheduleType.ONE_TIME.name,
            intervalSeconds = 60,
            minIntervalSeconds = 60,
            maxIntervalSeconds = 65
        )
        AutomationBlockType.BUTTON -> AutomationBlockEntity(
            workflowId = 0L,
            orderIndex = orderIndex,
            blockType = AutomationBlockType.BUTTON.name,
            buttonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
            inlineKeyword = defaultKeyword,
            maxClicks = 1,
            timeoutSeconds = 10
        )
        AutomationBlockType.DELAY -> AutomationBlockEntity(
            workflowId = 0L,
            orderIndex = orderIndex,
            blockType = AutomationBlockType.DELAY.name,
            delaySeconds = 5
        )
    }
}

fun normalizeBlockOrder(blocks: List<AutomationBlockEntity>): List<AutomationBlockEntity> =
    blocks.mapIndexed { idx, block -> block.copy(orderIndex = idx) }

fun reorderBlocks(
    blocks: List<AutomationBlockEntity>,
    fromIndex: Int,
    toIndex: Int
): List<AutomationBlockEntity> {
    if (fromIndex !in blocks.indices) return blocks
    val clampedTo = toIndex.coerceIn(0, blocks.lastIndex)
    if (fromIndex == clampedTo) return normalizeBlockOrder(blocks)
    val mutable = blocks.toMutableList()
    val moved = mutable.removeAt(fromIndex)
    mutable.add(clampedTo, moved)
    return normalizeBlockOrder(mutable)
}

fun insertBlockAt(
    blocks: List<AutomationBlockEntity>,
    newBlock: AutomationBlockEntity,
    targetIndex: Int
): List<AutomationBlockEntity> {
    val mutable = blocks.toMutableList()
    val safeIndex = targetIndex.coerceIn(0, mutable.size)
    mutable.add(safeIndex, newBlock)
    return normalizeBlockOrder(mutable)
}

fun duplicateBlockAt(
    blocks: List<AutomationBlockEntity>,
    index: Int
): List<AutomationBlockEntity> {
    val source = blocks.getOrNull(index) ?: return blocks
    val copy = source.copy(
        id = 0L,
        clicksExecuted = 0,
        lastExecutedSlotKey = "",
        stepStatus = WorkflowStepStatus.IDLE.name,
        lastStepRunAtMs = 0L,
        lastStepError = ""
    )
    return insertBlockAt(blocks, copy, index + 1)
}

fun removeBlockAt(
    blocks: List<AutomationBlockEntity>,
    index: Int
): List<AutomationBlockEntity> {
    if (index !in blocks.indices) return blocks
    val mutable = blocks.toMutableList()
    mutable.removeAt(index)
    return normalizeBlockOrder(mutable)
}

fun localizedBlockTypeLabel(typeRaw: String, strings: AppStrings): String {
    return when (runCatching { AutomationBlockType.valueOf(typeRaw) }.getOrNull()) {
        AutomationBlockType.MESSAGE -> strings.blockTypeMessage
        AutomationBlockType.BUTTON -> strings.blockTypeButton
        AutomationBlockType.DELAY -> strings.blockTypeDelay
        null -> typeRaw
    }
}

fun localizedButtonModeShort(modeRaw: String, strings: AppStrings): String {
    return when (runCatching { ButtonAutomationMode.valueOf(modeRaw) }.getOrNull()) {
        ButtonAutomationMode.MATCH_ANY_BUTTON -> strings.modeMatchAnyButtonTitle
        ButtonAutomationMode.MATCH_REPLY_MESSAGE -> strings.modeMatchReplyMessageTitle
        ButtonAutomationMode.FALLBACK_BUTTON -> strings.modeFallbackButtonTitle
        ButtonAutomationMode.CLICK_LAST_BUTTON -> strings.modeClickLastButtonTitle
        null -> modeRaw
    }
}

fun localizedStepStatus(statusRaw: String, strings: AppStrings): String {
    return when (runCatching { WorkflowStepStatus.valueOf(statusRaw) }.getOrNull()) {
        WorkflowStepStatus.IDLE -> strings.workflowStepStatusIdle
        WorkflowStepStatus.WAITING_DELAY -> strings.workflowStepStatusWaitingDelay
        WorkflowStepStatus.WAITING_TRIGGER -> strings.workflowStepStatusWaitingTrigger
        WorkflowStepStatus.RUNNING -> strings.workflowStepStatusRunning
        WorkflowStepStatus.COMPLETED -> strings.workflowStepStatusCompleted
        WorkflowStepStatus.FAILED -> strings.workflowStepStatusFailed
        null -> ""
    }
}

fun formatBlockSummary(
    block: AutomationBlockEntity,
    strings: AppStrings,
    language: AppLanguage,
    useIsoDate: Boolean,
    use24h: Boolean
): String {
    return when (runCatching { AutomationBlockType.valueOf(block.blockType) }.getOrNull()) {
        AutomationBlockType.MESSAGE -> {
            val schedLabel = when (runCatching { ScheduleType.valueOf(block.scheduleType) }.getOrNull()) {
                ScheduleType.ONE_TIME -> if (block.scheduledTimestampMs > 0L) {
                    ScheduleCalculator.formatTimestamp(block.scheduledTimestampMs, language, useIsoDate, use24h)
                } else {
                    strings.scheduleOneTime
                }
                ScheduleType.DAILY -> String.format(
                    Locale.US,
                    "${strings.scheduleDaily} %02d:%02d",
                    block.timeHour.coerceIn(0, 23),
                    block.timeMinute.coerceIn(0, 59)
                )
                ScheduleType.WEEKLY -> String.format(
                    Locale.US,
                    "${strings.scheduleWeekly} %02d:%02d",
                    block.timeHour.coerceIn(0, 23),
                    block.timeMinute.coerceIn(0, 59)
                )
                ScheduleType.MONTHLY -> String.format(
                    Locale.US,
                    "${strings.scheduleMonthly} %d • %02d:%02d",
                    block.dayOfMonth,
                    block.timeHour.coerceIn(0, 23),
                    block.timeMinute.coerceIn(0, 59)
                )
                ScheduleType.CUSTOM_INTERVAL -> "${strings.scheduleCustomInterval} (${block.intervalSeconds}s)"
                ScheduleType.ALWAYS -> "${strings.scheduleAlways} (${block.minIntervalSeconds}-${block.maxIntervalSeconds}s)"
                null -> block.scheduleType
            }
            val msgSnippet = block.messageText.trim().replace("\n", " ").take(42)
            if (msgSnippet.isNotBlank()) "\"$msgSnippet\" • $schedLabel" else schedLabel
        }
        AutomationBlockType.BUTTON -> {
            val mode = runCatching { ButtonAutomationMode.valueOf(block.buttonAutomationMode) }
                .getOrDefault(ButtonAutomationMode.MATCH_ANY_BUTTON)
            val modeTitle = localizedButtonModeShort(mode.name, strings)
            val csSuffix = if (block.caseSensitive) " [Aa]" else ""
            when (mode) {
                ButtonAutomationMode.CLICK_LAST_BUTTON ->
                    "$modeTitle • ${block.maxClicks}x • ${block.timeoutSeconds}s"
                ButtonAutomationMode.FALLBACK_BUTTON ->
                    "\"${block.inlineKeyword.ifBlank { "?" }}\" → \"${block.fallbackKeyword.ifBlank { "?" }}\"$csSuffix • ${block.maxClicks}x"
                else ->
                    "\"${block.inlineKeyword.ifBlank { "?" }}\"$csSuffix ($modeTitle) • ${block.maxClicks}x • ${block.timeoutSeconds}s"
            }
        }
        AutomationBlockType.DELAY -> String.format(strings.delaySummaryFormat, block.delaySeconds.coerceAtLeast(1))
        null -> block.blockType
    }
}

@Composable
fun BlockLibraryChipTile(
    blockType: AutomationBlockType,
    compact: Boolean = false,
    onQuickAdd: () -> Unit,
    onDragStartFromLibrary: (Offset) -> Unit = {},
    onDragDeltaFromLibrary: (Offset) -> Unit = {},
    onDragEndFromLibrary: () -> Unit = {},
    onDragCancelFromLibrary: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val (accent, icon, title, desc, tag) = when (blockType) {
        AutomationBlockType.MESSAGE -> BlockPaletteMeta(
            colors.neonPrimary,
            Icons.AutoMirrored.Rounded.Send,
            strings.blockTypeMessage,
            strings.blockDescMessage,
            "library_block_message"
        )
        AutomationBlockType.BUTTON -> BlockPaletteMeta(
            colors.neonSecondary,
            Icons.Rounded.TouchApp,
            strings.blockTypeButton,
            strings.blockDescButton,
            "library_block_button"
        )
        AutomationBlockType.DELAY -> BlockPaletteMeta(
            colors.warning,
            Icons.Rounded.HourglassTop,
            strings.blockTypeDelay,
            strings.blockDescDelay,
            "library_block_delay"
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.glassCardElevated.copy(alpha = if (colors.isLight) 0.94f else 0.78f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onQuickAdd)
            .pointerInput(blockType) {
                detectDragGesturesAfterLongPress(
                    onDragStart = onDragStartFromLibrary,
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDragDeltaFromLibrary(dragAmount)
                    },
                    onDragEnd = onDragEndFromLibrary,
                    onDragCancel = onDragCancelFromLibrary
                )
            }
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.18f))
                    .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!compact) {
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private data class BlockPaletteMeta(
    val accent: Color,
    val icon: ImageVector,
    val title: String,
    val desc: String,
    val testTag: String
)

@Composable
fun BlockDropZoneIndicator(
    active: Boolean,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val motion = LocalTeleflowMotion.current
    val lineColor by animateColorAsState(
        targetValue = if (active) accent else accent.copy(alpha = 0.25f),
        animationSpec = tween(motion.microMs),
        label = "drop_zone_color"
    )
    if (active) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(3.dp)
                    .background(lineColor, CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
        }
    }
}

@Composable
fun BlockFlowConnector(
    topColor: Color,
    bottomColor: Color,
    highlightedDropZone: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (highlightedDropZone) {
            BlockDropZoneIndicator(active = true, accent = bottomColor)
        } else {
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(18.dp)
                    .background(
                        Brush.verticalGradient(listOf(topColor.copy(alpha = 0.85f), bottomColor.copy(alpha = 0.85f))),
                        CircleShape
                    )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkflowBlockCard(
    block: AutomationBlockEntity,
    index: Int,
    totalCount: Int,
    useIsoDate: Boolean,
    use24h: Boolean,
    isBeingDragged: Boolean = false,
    onTapSettings: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDuplicate: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: (Offset) -> Unit = {},
    onDragDelta: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current
    val motion = LocalTeleflowMotion.current

    val accent = when (runCatching { AutomationBlockType.valueOf(block.blockType) }.getOrNull()) {
        AutomationBlockType.MESSAGE -> colors.neonPrimary
        AutomationBlockType.BUTTON -> colors.neonSecondary
        AutomationBlockType.DELAY -> colors.warning
        null -> colors.neonPrimary
    }
    val icon = when (runCatching { AutomationBlockType.valueOf(block.blockType) }.getOrNull()) {
        AutomationBlockType.MESSAGE -> Icons.AutoMirrored.Rounded.Send
        AutomationBlockType.BUTTON -> Icons.Rounded.TouchApp
        AutomationBlockType.DELAY -> Icons.Rounded.HourglassTop
        null -> Icons.AutoMirrored.Rounded.Send
    }

    val dragScale by animateFloatAsState(
        targetValue = if (motion.enabled && isBeingDragged) 1.03f else 1f,
        animationSpec = tween(motion.microMs, easing = FastOutSlowInEasing),
        label = "block_drag_scale"
    )

    val summary = formatBlockSummary(block, strings, language, useIsoDate, use24h)
    val typeLabel = localizedBlockTypeLabel(block.blockType, strings)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .scale(dragScale)
            .alpha(if (isBeingDragged) 0.55f else if (block.isEnabled) 1f else 0.65f),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Top connection port dot
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accent)
                    .border(1.5.dp, colors.backgroundVoid, CircleShape)
            )

            GlassCard(
                elevated = isBeingDragged || block.isEnabled,
                accentBorder = block.isEnabled,
                onClick = onTapSettings,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (isBeingDragged) 2.dp else 1.2.dp,
                        color = accent.copy(alpha = if (block.isEnabled) 0.72f else 0.30f),
                        shape = RoundedCornerShape(18.dp)
                    )
                    .testTag("workflow_block_card_$index")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .minimumInteractiveComponentSize()
                                    .pointerInput(block.orderIndex, index) {
                                        detectDragGestures(
                                            onDragStart = onDragStart,
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                onDragDelta(dragAmount)
                                            },
                                            onDragEnd = onDragEnd,
                                            onDragCancel = onDragCancel
                                        )
                                    }
                                    .testTag("block_drag_handle_$index"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DragIndicator,
                                    contentDescription = strings.dragDropBlocksHint,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(8.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "#${index + 1}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                        color = accent,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = typeLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        NeonSwitch(
                            checked = block.isEnabled,
                            onCheckedChange = onToggleEnabled,
                            modifier = Modifier.testTag("block_enable_switch_$index")
                        )
                    }

                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val stepStatusText = if (block.stepStatus != WorkflowStepStatus.IDLE.name) {
                            localizedStepStatus(block.stepStatus, strings)
                        } else {
                            ""
                        }
                        if (stepStatusText.isNotBlank()) {
                            StatusPill(text = stepStatusText, color = accent)
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalArrangement = Arrangement.Center
                        ) {
                            IconButton(
                                onClick = onTapSettings,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("block_settings_button_$index")
                            ) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = strings.blockSettingsTitle,
                                    tint = accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onDuplicate,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("block_duplicate_button_$index")
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = strings.duplicateBlockAction,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onMoveUp,
                                enabled = index > 0,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("block_move_up_button_$index")
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowUpward,
                                    contentDescription = strings.moveUpAction,
                                    tint = if (index > 0) colors.neonPrimary else colors.textMuted.copy(alpha = 0.4f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onMoveDown,
                                enabled = index < totalCount - 1,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("block_move_down_button_$index")
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowDownward,
                                    contentDescription = strings.moveDownAction,
                                    tint = if (index < totalCount - 1) colors.neonPrimary else colors.textMuted.copy(alpha = 0.4f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onDelete,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("block_delete_button_$index")
                            ) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = strings.delete,
                                    tint = colors.softError,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Bottom connection port dot
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accent)
                    .border(1.5.dp, colors.backgroundVoid, CircleShape)
            )
        }
    }
}
