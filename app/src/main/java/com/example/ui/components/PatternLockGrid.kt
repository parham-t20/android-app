package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalTeleflowColors
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive 3x3 Android lock pattern grid (nodes 0..8) supporting both swipe gestures
 * and tap-to-connect accessibility. Pattern output format: "0-1-2-5-8".
 */
@Composable
fun PatternLockGrid(
    selectedNodes: List<Int>,
    onNodesChanged: (List<Int>) -> Unit,
    onPatternFinished: (String) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    contentDescriptionLabel: String = "3x3 pattern lock grid"
) {
    val colors = LocalTeleflowColors.current
    val haptic = LocalHapticFeedback.current
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var dragPosition by remember { mutableStateOf<Offset?>(null) }
    var currentNodes by remember(selectedNodes) { mutableStateOf(selectedNodes) }

    val activeColor: Color = when {
        isError -> colors.error
        else -> colors.neonPrimary
    }

    fun nodeCenters(size: IntSize): List<Offset> {
        if (size.width == 0 || size.height == 0) return emptyList()
        val cellW = size.width / 3f
        val cellH = size.height / 3f
        return (0 until 9).map { idx ->
            val col = idx % 3
            val row = idx / 3
            Offset(
                x = cellW * (col + 0.5f),
                y = cellH * (row + 0.5f)
            )
        }
    }

    fun hitNode(point: Offset, centers: List<Offset>, hitRadius: Float): Int? {
        centers.forEachIndexed { idx, center ->
            if (hypot(point.x - center.x, point.y - center.y) <= hitRadius) {
                return idx
            }
        }
        return null
    }

    fun appendNodeWithIntermediate(list: List<Int>, next: Int): List<Int> {
        if (next in list) return list
        val updated = list.toMutableList()
        val last = updated.lastOrNull()
        if (last != null) {
            val r1 = last / 3
            val c1 = last % 3
            val r2 = next / 3
            val c2 = next % 3
            if ((r1 + r2) % 2 == 0 && (c1 + c2) % 2 == 0) {
                val mid = ((r1 + r2) / 2) * 3 + ((c1 + c2) / 2)
                if (mid !in updated) {
                    updated.add(mid)
                }
            }
        }
        updated.add(next)
        return updated
    }

    Box(
        modifier = modifier
            .sizeIn(maxWidth = 260.dp, maxHeight = 260.dp)
            .aspectRatio(1f)
            .onSizeChanged { canvasSize = it }
            .semantics { contentDescription = contentDescriptionLabel }
            .testTag("pattern_lock_grid")
            .pointerInput(canvasSize) {
                detectTapGestures { offset ->
                    val centers = nodeCenters(canvasSize)
                    val hitRadius = min(canvasSize.width, canvasSize.height) / 7.2f
                    val node = hitNode(offset, centers, hitRadius) ?: return@detectTapGestures
                    val nextList = appendNodeWithIntermediate(currentNodes, node)
                    if (nextList.size != currentNodes.size) {
                        currentNodes = nextList
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNodesChanged(nextList)
                        if (nextList.size >= 4) {
                            onPatternFinished(nextList.joinToString("-"))
                        }
                    }
                }
            }
            .pointerInput(canvasSize) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        val centers = nodeCenters(canvasSize)
                        val hitRadius = min(canvasSize.width, canvasSize.height) / 6.8f
                        val startNode = hitNode(startOffset, centers, hitRadius)
                        val initial = if (startNode != null) listOf(startNode) else emptyList()
                        currentNodes = initial
                        dragPosition = startOffset
                        if (initial.isNotEmpty()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onNodesChanged(initial)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val pos = change.position
                        dragPosition = pos
                        val centers = nodeCenters(canvasSize)
                        val hitRadius = min(canvasSize.width, canvasSize.height) / 6.8f
                        val node = hitNode(pos, centers, hitRadius)
                        if (node != null) {
                            val nextList = appendNodeWithIntermediate(currentNodes, node)
                            if (nextList.size != currentNodes.size) {
                                currentNodes = nextList
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onNodesChanged(nextList)
                            }
                        }
                    },
                    onDragEnd = {
                        dragPosition = null
                        if (currentNodes.isNotEmpty()) {
                            onPatternFinished(currentNodes.joinToString("-"))
                        }
                    },
                    onDragCancel = {
                        dragPosition = null
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val centers = nodeCenters(canvasSize)
            if (centers.isEmpty()) return@Canvas
            val minSide = min(size.width, size.height)
            val outerRadius = minSide / 11.5f
            val innerRadius = minSide / 26f

            // Connecting path lines
            if (currentNodes.isNotEmpty()) {
                val path = Path()
                currentNodes.forEachIndexed { idx, nodeIdx ->
                    val pt = centers[nodeIdx]
                    if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                }
                dragPosition?.let { pointer ->
                    path.lineTo(pointer.x, pointer.y)
                }
                // Soft outer glow
                drawPath(
                    path = path,
                    color = activeColor.copy(alpha = 0.25f),
                    style = Stroke(
                        width = 14f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                // Crisp inner stroke
                drawPath(
                    path = path,
                    color = activeColor,
                    style = Stroke(
                        width = 6f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            // 9 grid nodes
            centers.forEachIndexed { idx, center ->
                val selected = idx in currentNodes
                val ringColor = if (selected) activeColor else colors.textMuted.copy(alpha = 0.45f)
                val fillColor = if (selected) activeColor.copy(alpha = 0.16f) else colors.glassCardElevated.copy(alpha = 0.55f)

                drawCircle(
                    color = fillColor,
                    radius = outerRadius,
                    center = center
                )
                drawCircle(
                    color = ringColor,
                    radius = outerRadius,
                    center = center,
                    style = Stroke(width = if (selected) 3.2f else 1.8f)
                )
                drawCircle(
                    color = if (selected) activeColor else colors.textSecondary.copy(alpha = 0.7f),
                    radius = if (selected) innerRadius * 1.35f else innerRadius,
                    center = center
                )
            }
        }
    }
}
