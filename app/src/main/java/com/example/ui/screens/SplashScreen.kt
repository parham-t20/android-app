package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AnimationSpeedPreset
import com.example.ui.components.KineticWaveformBars
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val colors = LocalTeleflowColors.current
    val strings = LocalAppStrings.current
    val motion = LocalTeleflowMotion.current

    val scale = remember { Animatable(0.84f) }
    val alpha = remember { Animatable(0f) }

    val infinite = rememberInfiniteTransition(label = "splash_ring")
    val ringRotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_rot"
    )
    val counterRotation by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "counter_rot"
    )
    val shockwave by infinite.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shockwave"
    )

    LaunchedEffect(Unit) {
        val enterMs = motion.screenMs.coerceAtLeast(120)
        alpha.animateTo(1f, tween(enterMs, easing = FastOutSlowInEasing))
        scale.animateTo(1f, tween(enterMs, easing = FastOutSlowInEasing))
        val holdMs = when {
            !motion.enabled || motion.preset == AnimationSpeedPreset.REDUCED -> 220L
            motion.preset == AnimationSpeedPreset.FAST -> 420L
            else -> 650L
        }
        delay(holdMs)
        onFinished()
    }

    LiquidGlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .alpha(alpha.value)
                .scale(scale.value),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(164.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(
                                colors.neonPrimary.copy(alpha = 0.28f),
                                colors.neonSecondary.copy(alpha = 0.08f),
                                androidx.compose.ui.graphics.Color.Transparent
                            )
                        ),
                        radius = (size.minDimension / 2f) * shockwave
                    )
                    drawArc(
                        brush = Brush.sweepGradient(
                            listOf(
                                colors.neonPrimary,
                                colors.neonSecondary,
                                colors.neonPrimary.copy(alpha = 0.08f),
                                colors.neonPrimary
                            )
                        ),
                        startAngle = ringRotation,
                        sweepAngle = 270f,
                        useCenter = false,
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    )
                    val innerInset = 13.dp.toPx()
                    drawArc(
                        color = colors.neonSecondary.copy(alpha = 0.78f),
                        startAngle = counterRotation,
                        sweepAngle = 190f,
                        useCenter = false,
                        topLeft = Offset(innerInset, innerInset),
                        size = Size(size.width - innerInset * 2f, size.height - innerInset * 2f),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                Image(
                    painter = painterResource(id = R.drawable.ic_teleflow_foreground_1796806029755),
                    contentDescription = strings.appName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(104.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .border(1.4.dp, colors.neonPrimary.copy(alpha = 0.6f), RoundedCornerShape(28.dp))
                )
            }
            Spacer(Modifier.height(26.dp))
            Text(
                text = strings.appName,
                style = MaterialTheme.typography.displayLarge,
                fontWeight = FontWeight.Bold,
                letterSpacing = 3.sp,
                color = colors.textPrimary
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = strings.appTagline,
                style = MaterialTheme.typography.titleMedium,
                color = colors.neonPrimary
            )
            Spacer(Modifier.height(20.dp))
            KineticWaveformBars(
                color = colors.neonSecondary,
                active = true,
                barCount = 7
            )
        }
    }
}
