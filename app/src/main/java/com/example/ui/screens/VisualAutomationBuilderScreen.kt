package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationBlockType
import com.example.data.db.AutomationWorkflowEntity
import com.example.i18n.AppLanguage
import com.example.ui.components.BlockDropZoneIndicator
import com.example.ui.components.BlockFlowConnector
import com.example.ui.components.BlockLibraryChipTile
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassTextField
import com.example.ui.components.LanguagePickerButton
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.components.StandardActionButtonsRow
import com.example.ui.components.StatusPill
import com.example.ui.components.WorkflowBlockCard
import com.example.ui.components.createDefaultBlock
import com.example.ui.components.duplicateBlockAt
import com.example.ui.components.insertBlockAt
import com.example.ui.components.localizedBlockTypeLabel
import com.example.ui.components.normalizeBlockOrder
import com.example.ui.components.removeBlockAt
import com.example.ui.components.reorderBlocks
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion
import kotlin.math.roundToInt

private sealed interface ActiveDragPayload {
    data class FromLibrary(val blockType: AutomationBlockType) : ActiveDragPayload
    data class ExistingBlock(val index: Int, val blockType: AutomationBlockType) : ActiveDragPayload
}

@Composable
fun VisualAutomationBuilderScreen(
    accountSlot: Int,
    targetGroupChatId: Long,
    targetGroupTitle: String,
    existingWorkflow: AutomationWorkflowEntity?,
    existingBlocks: List<AutomationBlockEntity>,
    useIsoDate: Boolean,
    use24HourTime: Boolean,
    onSelectLanguage: (AppLanguage) -> Unit,
    onCancel: () -> Unit,
    onSaveWorkflow: (
        name: String,
        repeatEnabled: Boolean,
        maxCycles: Int,
        cycleDelaySeconds: Int,
        enableImmediately: Boolean,
        blocks: List<AutomationBlockEntity>
    ) -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current

    var workflowName by remember(existingWorkflow) {
        mutableStateOf(
            existingWorkflow?.name ?: targetGroupTitle.takeIf { it.isNotBlank() }?.let { "$it Flow" }.orEmpty()
        )
    }
    var repeatEnabled by remember(existingWorkflow) { mutableStateOf(existingWorkflow?.repeatEnabled ?: false) }
    var maxCycles by remember(existingWorkflow) { mutableIntStateOf(existingWorkflow?.maxCycles ?: 0) }
    var cycleDelaySeconds by remember(existingWorkflow) { mutableIntStateOf(existingWorkflow?.cycleDelaySeconds ?: 15) }
    var blocks by remember(existingWorkflow, existingBlocks) {
        mutableStateOf(
            normalizeBlockOrder(existingBlocks.sortedBy { it.orderIndex })
        )
    }

    var editingBlockIndex by remember { mutableStateOf<Int?>(null) }
    var showRepeatDialog by remember { mutableStateOf(false) }
    var libraryOpen by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    // Drag & Drop coordinate state
    var activeDrag by remember { mutableStateOf<ActiveDragPayload?>(null) }
    var dragPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var dropTargetIndex by remember { mutableIntStateOf(-1) }
    var workspaceBounds by remember { mutableStateOf<Rect?>(null) }
    val itemBoundsMap = remember { mutableStateMapOf<Int, Rect>() }
    val libraryTileBounds = remember { mutableStateMapOf<AutomationBlockType, Rect>() }

    fun computeDropSlot(pointerY: Float): Int {
        if (blocks.isEmpty()) return 0
        for (i in blocks.indices) {
            val rect = itemBoundsMap[i] ?: continue
            val midY = (rect.top + rect.bottom) / 2f
            if (pointerY < midY) return i
        }
        return blocks.size
    }

    fun finishDrag() {
        val current = activeDrag
        val targetSlot = dropTargetIndex
        if (current != null && targetSlot >= 0) {
            when (current) {
                is ActiveDragPayload.FromLibrary -> {
                    val created = createDefaultBlock(current.blockType, targetSlot)
                    blocks = insertBlockAt(blocks, created, targetSlot)
                    errorMsg = null
                }
                is ActiveDragPayload.ExistingBlock -> {
                    val destination = if (targetSlot > current.index) targetSlot - 1 else targetSlot
                    blocks = reorderBlocks(blocks, current.index, destination)
                    errorMsg = null
                }
            }
        }
        activeDrag = null
        dropTargetIndex = -1
    }

    LiquidGlassBackground {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        IconButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("builder_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, strings.back, tint = colors.textPrimary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.visualAutomationTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.Groups, null, tint = colors.neonPrimary, modifier = Modifier.size(14.dp))
                                Text(
                                    text = targetGroupTitle.ifBlank { "ID: $targetGroupChatId" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.neonPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            onClick = { showRepeatDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            color = if (repeatEnabled) colors.neonSecondary.copy(alpha = 0.22f) else colors.glassCardElevated,
                            border = BorderStroke(
                                1.dp,
                                if (repeatEnabled) colors.neonSecondary else colors.glassBorder
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("workflow_repeat_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Repeat,
                                    contentDescription = strings.repeatAutomationLabel,
                                    tint = if (repeatEnabled) colors.neonSecondary else colors.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (repeatEnabled) {
                                        if (maxCycles == 0) "∞" else "${maxCycles}x"
                                    } else {
                                        "1x"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (repeatEnabled) colors.neonSecondary else colors.textSecondary
                                )
                            }
                        }
                        LanguagePickerButton(onSelectLanguage = onSelectLanguage)
                    }
                }

                // Workflow Name & Toggle Library Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        GlassTextField(
                            value = workflowName,
                            onValueChange = { workflowName = it; errorMsg = null },
                            label = strings.automationNameLabel,
                            placeholder = strings.automationNameHint,
                            modifier = Modifier.testTag("workflow_name_input")
                        )
                    }
                    Surface(
                        onClick = { libraryOpen = !libraryOpen },
                        shape = RoundedCornerShape(14.dp),
                        color = if (libraryOpen) colors.neonPrimary.copy(alpha = 0.20f) else colors.glassCardElevated,
                        border = BorderStroke(1.dp, if (libraryOpen) colors.neonPrimary else colors.glassBorder),
                        modifier = Modifier
                            .size(52.dp)
                            .padding(top = 6.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("toggle_library_drawer_button")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (libraryOpen) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
                                contentDescription = strings.toggleBlockLibraryLabel,
                                tint = colors.neonPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Main Split Area: Left Block Library + Right Flow Workspace
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                ) {
                    val isWideScreen = maxWidth >= 560.dp
                    val showSidebar = libraryOpen || isWideScreen
                    val sidebarWidth = if (isWideScreen) 186.dp else 148.dp

                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AnimatedVisibility(
                            visible = showSidebar,
                            enter = expandHorizontally(tween(motion.dialogMs, easing = FastOutSlowInEasing)),
                            exit = shrinkHorizontally(tween(motion.microMs, easing = FastOutSlowInEasing))
                        ) {
                            GlassCard(
                                contentPadding = PaddingValues(10.dp),
                                cornerRadius = 20.dp,
                                modifier = Modifier
                                    .width(sidebarWidth)
                                    .fillMaxHeight()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Rounded.Widgets, null, tint = colors.neonPrimary, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = strings.blockLibraryTitle,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Text(
                                        text = strings.dragDropBlocksHint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )

                                    listOf(
                                        AutomationBlockType.MESSAGE,
                                        AutomationBlockType.BUTTON,
                                        AutomationBlockType.DELAY
                                    ).forEach { blockType ->
                                        BlockLibraryChipTile(
                                            blockType = blockType,
                                            compact = !isWideScreen,
                                            onQuickAdd = {
                                                val created = createDefaultBlock(blockType, blocks.size)
                                                blocks = insertBlockAt(blocks, created, blocks.size)
                                                errorMsg = null
                                            },
                                            onDragStartFromLibrary = { localOffset ->
                                                val base = libraryTileBounds[blockType]?.topLeft ?: Offset.Zero
                                                dragPointerRoot = base + localOffset
                                                activeDrag = ActiveDragPayload.FromLibrary(blockType)
                                                dropTargetIndex = computeDropSlot(dragPointerRoot.y)
                                            },
                                            onDragDeltaFromLibrary = { delta ->
                                                dragPointerRoot += delta
                                                val ws = workspaceBounds
                                                dropTargetIndex = if (ws != null && dragPointerRoot.x >= ws.left - 36f) {
                                                    computeDropSlot(dragPointerRoot.y)
                                                } else {
                                                    -1
                                                }
                                            },
                                            onDragEndFromLibrary = { finishDrag() },
                                            onDragCancelFromLibrary = {
                                                activeDrag = null
                                                dropTargetIndex = -1
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onGloballyPositioned { coords ->
                                                    libraryTileBounds[blockType] = coords.boundsInRoot()
                                                }
                                        )
                                    }
                                }
                            }
                        }

                        // Workspace Flow Canvas
                        GlassCard(
                            contentPadding = PaddingValues(12.dp),
                            cornerRadius = 20.dp,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .onGloballyPositioned { workspaceBounds = it.boundsInRoot() }
                                .testTag("workflow_workspace_panel")
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Rounded.AccountTree, null, tint = colors.neonSecondary, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = strings.workspaceTitle,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    StatusPill(
                                        text = String.format(strings.workflowBlocksCountFormat, blocks.size),
                                        color = colors.neonPrimary
                                    )
                                }

                                Spacer(Modifier.height(10.dp))

                                if (blocks.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .border(
                                                width = 1.5.dp,
                                                color = if (activeDrag != null) colors.neonPrimary else colors.glassBorder,
                                                shape = RoundedCornerShape(16.dp)
                                            )
                                            .padding(18.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Rounded.AccountTree, null, tint = colors.neonPrimary, modifier = Modifier.size(34.dp))
                                            Text(
                                                text = strings.emptyWorkspaceTitle,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = colors.textPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = strings.emptyWorkspaceHint,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary
                                            )
                                        }
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .testTag("workflow_workspace_lazy"),
                                        contentPadding = PaddingValues(bottom = 18.dp)
                                    ) {
                                        item(key = "drop_slot_0") {
                                            BlockDropZoneIndicator(
                                                active = activeDrag != null && dropTargetIndex == 0,
                                                accent = colors.neonPrimary
                                            )
                                        }

                                        itemsIndexed(
                                            items = blocks,
                                            key = { idx, b -> "${b.orderIndex}_${b.blockType}_$idx" }
                                        ) { idx, block ->
                                            val isDraggingThis = (activeDrag as? ActiveDragPayload.ExistingBlock)?.index == idx
                                            WorkflowBlockCard(
                                                block = block,
                                                index = idx,
                                                totalCount = blocks.size,
                                                useIsoDate = useIsoDate,
                                                use24h = use24HourTime,
                                                isBeingDragged = isDraggingThis,
                                                onTapSettings = { editingBlockIndex = idx },
                                                onToggleEnabled = { enabled ->
                                                    blocks = blocks.toMutableList().apply {
                                                        set(idx, block.copy(isEnabled = enabled))
                                                    }
                                                },
                                                onDuplicate = {
                                                    blocks = duplicateBlockAt(blocks, idx)
                                                },
                                                onMoveUp = {
                                                    if (idx > 0) {
                                                        blocks = reorderBlocks(blocks, idx, idx - 1)
                                                    }
                                                },
                                                onMoveDown = {
                                                    if (idx < blocks.lastIndex) {
                                                        blocks = reorderBlocks(blocks, idx, idx + 1)
                                                    }
                                                },
                                                onDelete = {
                                                    blocks = removeBlockAt(blocks, idx)
                                                },
                                                onDragStart = { localOffset ->
                                                    val cardTop = itemBoundsMap[idx]?.topLeft ?: Offset.Zero
                                                    dragPointerRoot = cardTop + localOffset
                                                    val bType = runCatching { AutomationBlockType.valueOf(block.blockType) }
                                                        .getOrDefault(AutomationBlockType.MESSAGE)
                                                    activeDrag = ActiveDragPayload.ExistingBlock(idx, bType)
                                                    dropTargetIndex = idx
                                                },
                                                onDragDelta = { delta ->
                                                    dragPointerRoot += delta
                                                    dropTargetIndex = computeDropSlot(dragPointerRoot.y)
                                                },
                                                onDragEnd = { finishDrag() },
                                                onDragCancel = {
                                                    activeDrag = null
                                                    dropTargetIndex = -1
                                                },
                                                modifier = Modifier.onGloballyPositioned { coords ->
                                                    itemBoundsMap[idx] = coords.boundsInRoot()
                                                }
                                            )

                                            if (idx < blocks.lastIndex) {
                                                val currentAccent = blockAccent(block.blockType, colors)
                                                val nextAccent = blockAccent(blocks[idx + 1].blockType, colors)
                                                BlockFlowConnector(
                                                    topColor = currentAccent,
                                                    bottomColor = nextAccent,
                                                    highlightedDropZone = activeDrag != null && dropTargetIndex == idx + 1
                                                )
                                            } else {
                                                BlockDropZoneIndicator(
                                                    active = activeDrag != null && dropTargetIndex == blocks.size,
                                                    accent = colors.neonSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val currentError = errorMsg
                if (!currentError.isNullOrBlank()) {
                    Text(
                        text = currentError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.softError,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("workflow_builder_error")
                    )
                }

                // Bottom Action Bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.glassCard.copy(alpha = 0.88f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    StandardActionButtonsRow(
                        cancelText = strings.cancel,
                        confirmText = strings.saveWorkflowAction,
                        onCancel = onCancel,
                        onConfirm = {
                            if (isSaving) return@StandardActionButtonsRow
                            val enabledBlocks = blocks.filter { it.isEnabled }
                            val invalidMessage = enabledBlocks.firstOrNull {
                                it.blockType == AutomationBlockType.MESSAGE.name && it.messageText.isBlank()
                            }
                            val invalidButton = enabledBlocks.firstOrNull {
                                it.blockType == AutomationBlockType.BUTTON.name &&
                                    it.buttonAutomationMode != com.example.data.db.ButtonAutomationMode.CLICK_LAST_BUTTON.name &&
                                    it.inlineKeyword.isBlank()
                            }
                            when {
                                blocks.isEmpty() || enabledBlocks.isEmpty() -> {
                                    errorMsg = strings.workflowEmptySaveError
                                }
                                invalidMessage != null -> {
                                    errorMsg = strings.workflowMessageEmptyError
                                }
                                invalidButton != null -> {
                                    errorMsg = strings.workflowPhraseEmptyError
                                }
                                else -> {
                                    isSaving = true
                                    val resolvedName = workflowName.trim().ifBlank {
                                        targetGroupTitle.ifBlank { "Automation #$accountSlot" }
                                    }
                                    onSaveWorkflow(
                                        resolvedName,
                                        repeatEnabled,
                                        maxCycles,
                                        cycleDelaySeconds,
                                        true,
                                        normalizeBlockOrder(blocks)
                                    )
                                }
                            }
                        },
                        confirmIcon = { Icon(Icons.Rounded.Save, null, modifier = Modifier.size(18.dp)) },
                        cancelTestTag = "cancel_workflow_button",
                        confirmTestTag = "save_workflow_button"
                    )
                }
            }

            // Floating drag preview ghost overlay
            val drag = activeDrag
            if (drag != null) {
                val bType = when (drag) {
                    is ActiveDragPayload.FromLibrary -> drag.blockType
                    is ActiveDragPayload.ExistingBlock -> drag.blockType
                }
                val accent = blockAccent(bType.name, colors)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.glassCardElevated.copy(alpha = 0.92f),
                    border = BorderStroke(1.5.dp, accent),
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (dragPointerRoot.x - 70f).roundToInt().coerceAtLeast(0),
                                y = (dragPointerRoot.y - 90f).roundToInt().coerceAtLeast(0)
                            )
                        }
                ) {
                    Text(
                        text = localizedBlockTypeLabel(bType.name, strings),
                        style = MaterialTheme.typography.labelLarge,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }

    editingBlockIndex?.let { idx ->
        val blockToEdit = blocks.getOrNull(idx)
        if (blockToEdit != null) {
            AutomationBlockSettingsDialog(
                block = blockToEdit,
                blockIndex = idx,
                useIsoDate = useIsoDate,
                use24HourTime = use24HourTime,
                onDismiss = { editingBlockIndex = null },
                onSave = { updated ->
                    blocks = blocks.toMutableList().apply { set(idx, updated) }
                    editingBlockIndex = null
                    errorMsg = null
                }
            )
        } else {
            editingBlockIndex = null
        }
    }

    if (showRepeatDialog) {
        WorkflowRepeatSettingsDialog(
            repeatEnabled = repeatEnabled,
            maxCycles = maxCycles,
            cycleDelaySeconds = cycleDelaySeconds,
            onDismiss = { showRepeatDialog = false },
            onSave = { rep, maxC, delayC ->
                repeatEnabled = rep
                maxCycles = maxC
                cycleDelaySeconds = delayC
                showRepeatDialog = false
            }
        )
    }
}

private fun blockAccent(
    blockTypeRaw: String,
    colors: com.example.ui.theme.TeleflowExtendedColors
): Color {
    return when (runCatching { AutomationBlockType.valueOf(blockTypeRaw) }.getOrNull()) {
        AutomationBlockType.MESSAGE -> colors.neonPrimary
        AutomationBlockType.BUTTON -> colors.neonSecondary
        AutomationBlockType.DELAY -> colors.warning
        null -> colors.neonPrimary
    }
}
