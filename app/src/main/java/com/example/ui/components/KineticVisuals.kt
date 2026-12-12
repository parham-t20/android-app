package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.CountryInfo
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Custom Canvas Country Flag Badge.
 * For Iran ("IR"), draws the classic Green-White-Red tricolor with the Golden Lion and Sun (شیر و خورشید).
 */
@Composable
fun CountryFlagBadge(
    country: CountryInfo,
    modifier: Modifier = Modifier,
    width: Dp = 28.dp,
    height: Dp = 20.dp,
    emojiFontSize: TextUnit = 20.sp
) {
    val language = LocalAppLanguage.current
    val colors = LocalTeleflowColors.current
    val label = country.localizedName(language)

    if (country.iso == "IR") {
        Box(
            modifier = modifier
                .size(width = width, height = height)
                .clip(RoundedCornerShape(4.dp))
                .border(0.8.dp, colors.glassBorder, RoundedCornerShape(4.dp))
                .semantics { contentDescription = label }
                .testTag("iran_lion_sun_flag")
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val bandH = h / 3f

                // Tricolor: Imperial Green / White / Crimson Red
                drawRect(
                    color = Color(0xFF239F40),
                    topLeft = Offset(0f, 0f),
                    size = Size(w, bandH)
                )
                drawRect(
                    color = Color(0xFFFFFFFF),
                    topLeft = Offset(0f, bandH),
                    size = Size(w, bandH)
                )
                drawRect(
                    color = Color(0xFFDA0000),
                    topLeft = Offset(0f, bandH * 2f),
                    size = Size(w, h - bandH * 2f)
                )

                // Golden Lion & Radiant Sun emblem centered in the white band
                val gold = Color(0xFFC89B2B)
                val goldBright = Color(0xFFE8B931)
                val cx = w * 0.50f
                val cy = h * 0.50f

                // Rising radiant sun behind the lion's back
                val sunCenter = Offset(cx - w * 0.02f, cy - h * 0.04f)
                val sunR = h * 0.11f
                drawCircle(
                    color = goldBright,
                    radius = sunR,
                    center = sunCenter
                )
                for (rayIdx in -4..4) {
                    val angle = (-90f + rayIdx * 20f) * (PI / 180.0)
                    val start = Offset(
                        sunCenter.x + (sunR * 1.15f * cos(angle)).toFloat(),
                        sunCenter.y + (sunR * 1.15f * sin(angle)).toFloat()
                    )
                    val end = Offset(
                        sunCenter.x + (sunR * 1.65f * cos(angle)).toFloat(),
                        sunCenter.y + (sunR * 1.65f * sin(angle)).toFloat()
                    )
                    drawLine(
                        color = goldBright,
                        start = start,
                        end = end,
                        strokeWidth = (h * 0.028f).coerceAtLeast(1f),
                        cap = StrokeCap.Round
                    )
                }

                // Striding Lion silhouette (body, mane, head, legs, and raised curved tail)
                val lionPath = Path().apply {
                    // Back & torso
                    moveTo(cx - w * 0.12f, cy + h * 0.03f)
                    lineTo(cx + w * 0.09f, cy + h * 0.02f)
                    // Mane & head
                    lineTo(cx + w * 0.14f, cy - h * 0.04f)
                    lineTo(cx + w * 0.17f, cy + h * 0.01f)
                    lineTo(cx + w * 0.13f, cy + h * 0.08f)
                    // Front legs
                    lineTo(cx + w * 0.10f, cy + h * 0.14f)
                    lineTo(cx + w * 0.06f, cy + h * 0.14f)
                    lineTo(cx + w * 0.05f, cy + h * 0.08f)
                    // Belly & hind legs
                    lineTo(cx - w * 0.06f, cy + h * 0.08f)
                    lineTo(cx - w * 0.08f, cy + h * 0.14f)
                    lineTo(cx - w * 0.13f, cy + h * 0.14f)
                    lineTo(cx - w * 0.12f, cy + h * 0.03f)
                    close()
                }
                drawPath(lionPath, color = gold)

                // Lion's curved tail sweeping up behind the sun
                val tailPath = Path().apply {
                    moveTo(cx - w * 0.11f, cy + h * 0.03f)
                    cubicTo(
                        cx - w * 0.20f, cy - h * 0.03f,
                        cx - w * 0.18f, cy - h * 0.14f,
                        cx - w * 0.11f, cy - h * 0.12f
                    )
                }
                drawPath(
                    path = tailPath,
                    color = gold,
                    style = Stroke(width = (h * 0.038f).coerceAtLeast(1.1f), cap = StrokeCap.Round)
                )

                // Lion's raised forepaw + curved Shamshir (sword)
                val swordPath = Path().apply {
                    moveTo(cx + w * 0.11f, cy + h * 0.05f)
                    lineTo(cx + w * 0.18f, cy - h * 0.01f)
                    quadraticTo(
                        cx + w * 0.21f, cy - h * 0.11f,
                        cx + w * 0.14f, cy - h * 0.16f
                    )
                }
                drawPath(
                    path = swordPath,
                    color = gold,
                    style = Stroke(
                        width = (h * 0.036f).coerceAtLeast(1.1f),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    } else {
        Box(
            modifier = modifier
                .width(width)
                .height(height),
            contentAlignment = Alignment.Center
        ) {
            Text(text = country.flag, fontSize = emojiFontSize)
        }
    }
}

/**
 * Multi-ring counter-rotating orbital energy loader replacing plain CircularProgressIndicator.
 */
@Composable
fun TeleflowKineticLoader(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    primaryColor: Color = LocalTeleflowColors.current.neonPrimary,
    secondaryColor: Color = LocalTeleflowColors.current.neonSecondary
) {
    val animationsEnabled = LocalAnimationsEnabled.current
    val infinite = rememberInfiniteTransition(label = "kinetic_loader")

    val outerAngle by if (animationsEnabled) {
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(1250, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "outer_rot"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(45f) }
    }

    val innerAngle by if (animationsEnabled) {
        infinite.animateFloat(
            initialValue = 360f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "inner_rot"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(180f) }
    }

    val corePulse by if (animationsEnabled) {
        infinite.animateFloat(
            initialValue = 0.72f,
            targetValue = 1.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(680, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "core_pulse"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    }

    Canvas(modifier = modifier.size(size)) {
        val strokeOuter = (this.size.minDimension * 0.11f).coerceAtLeast(1.8.dp.toPx())
        val strokeInner = (this.size.minDimension * 0.085f).coerceAtLeast(1.4.dp.toPx())
        val insetOuter = strokeOuter / 2f
        val insetInner = this.size.minDimension * 0.24f

        // Outer neon orbital sweep
        drawArc(
            brush = Brush.sweepGradient(
                listOf(primaryColor.copy(alpha = 0.08f), primaryColor, secondaryColor)
            ),
            startAngle = outerAngle,
            sweepAngle = 240f,
            useCenter = false,
            topLeft = Offset(insetOuter, insetOuter),
            size = Size(this.size.width - insetOuter * 2f, this.size.height - insetOuter * 2f),
            style = Stroke(width = strokeOuter, cap = StrokeCap.Round)
        )

        // Counter-rotating inner energy arc
        drawArc(
            color = secondaryColor,
            startAngle = innerAngle,
            sweepAngle = 155f,
            useCenter = false,
            topLeft = Offset(insetInner, insetInner),
            size = Size(this.size.width - insetInner * 2f, this.size.height - insetInner * 2f),
            style = Stroke(width = strokeInner, cap = StrokeCap.Round)
        )

        // Orbiting bright energy node
        val rad = outerAngle * (PI / 180.0)
        val orbitR = (this.size.minDimension - insetOuter * 2f) / 2f
        val nodeOffset = Offset(
            center.x + (orbitR * cos(rad)).toFloat(),
            center.y + (orbitR * sin(rad)).toFloat()
        )
        drawCircle(
            color = primaryColor,
            radius = strokeOuter * 0.85f,
            center = nodeOffset
        )

        // Pulsing core
        drawCircle(
            brush = Brush.radialGradient(
                listOf(secondaryColor, primaryColor.copy(alpha = 0f))
            ),
            radius = this.size.minDimension * 0.16f * corePulse,
            center = center
        )
    }
}

/**
 * Animated vertical ticker transition for numeric counters (stats, click totals, badge numbers).
 */
@Composable
fun AnimatedStatNumber(
    value: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    val motion = LocalTeleflowMotion.current
    if (!motion.enabled) {
        Text(text = value, style = style, color = color, modifier = modifier)
        return
    }
    AnimatedContent(
        targetState = value,
        transitionSpec = {
            (slideInVertically(tween(motion.microMs)) { it / 2 } + fadeIn(tween(motion.microMs)))
                .togetherWith(slideOutVertically(tween(motion.microMs)) { -it / 2 } + fadeOut(tween(motion.microMs)))
        },
        label = "animated_stat_number",
        modifier = modifier
    ) { target ->
        Text(text = target, style = style, color = color)
    }
}

/**
 * Live kinetic audio-style telemetry bars indicating real-time engine / network heartbeat.
 */
@Composable
fun KineticWaveformBars(
    color: Color,
    active: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 5
) {
    val animationsEnabled = LocalAnimationsEnabled.current
    val infinite = rememberInfiniteTransition(label = "waveform_bars")

    Row(
        modifier = modifier.height(18.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(barCount) { idx ->
            val ratio by if (active && animationsEnabled) {
                infinite.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = 420 + (idx % 3) * 140,
                            delayMillis = idx * 85,
                            easing = FastOutSlowInEasing
                        ),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "bar_$idx"
                )
            } else {
                androidx.compose.runtime.remember(active) {
                    androidx.compose.runtime.mutableFloatStateOf(if (active) 0.6f else 0.28f)
                }
            }

            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight(ratio.coerceIn(0.22f, 1f))
                    .clip(CircleShape)
                    .background(
                        if (active) color else color.copy(alpha = 0.45f)
                    )
            )
        }
    }
}

/**
 * Animated neon progress bar used for inline click cycles (e.g. 3/4) and timeout countdowns.
 */
@Composable
fun KineticProgressBar(
    progress: Float,
    primaryColor: Color,
    secondaryColor: Color = primaryColor,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp
) {
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    val animationsEnabled = motion.enabled
    val clamped = progress.coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = clamped,
        animationSpec = if (animationsEnabled) tween(motion.microMs, easing = FastOutSlowInEasing) else tween(0),
        label = "kinetic_progress_fraction"
    )

    val shimmerOffset = 0.5f

    val trackColor = if (colors.isLight) Color(0x160F172A) else Color.White.copy(alpha = 0.08f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
    ) {
        drawRoundRect(
            color = trackColor,
            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
        )
        val fillW = size.width * animatedFraction
        if (fillW > 1f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(primaryColor, secondaryColor),
                    startX = 0f,
                    endX = fillW.coerceAtLeast(4f)
                ),
                size = Size(fillW, size.height),
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
            )
            if (animationsEnabled) {
                val glowX = fillW * shimmerOffset
                drawCircle(
                    color = Color.White.copy(alpha = 0.45f),
                    radius = size.height * 0.9f,
                    center = Offset(glowX.coerceIn(0f, fillW), size.height / 2f)
                )
            }
        }
    }
}
