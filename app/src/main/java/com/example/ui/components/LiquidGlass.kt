package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AnimationSpeedPreset
import com.example.i18n.AppLanguage
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion

@Composable
fun LiquidGlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    val drift = if (motion.enabled && motion.preset != AnimationSpeedPreset.REDUCED) {
        val infinite = rememberInfiniteTransition(label = "ambient_glow")
        val value by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(5500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "drift"
        )
        value
    } else {
        0.35f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundVoid)
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_teleflow_hero_1796806029575),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (colors.isLight) 0.05f else 0.14f)
        )

        Box(
            modifier = Modifier
                .offset(x = (-54 + drift * 28).dp, y = (-36 + drift * 22).dp)
                .size(260.dp)
                .background(
                    Brush.radialGradient(
                        listOf(
                            colors.neonPrimary.copy(alpha = if (colors.isLight) 0.16f else 0.24f),
                            Color.Transparent
                        )
                    ),
                    CircleShape
                )
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = (62 - drift * 24).dp, y = (54 - drift * 20).dp)
                .size(280.dp)
                .background(
                    Brush.radialGradient(
                        listOf(
                            colors.neonSecondary.copy(alpha = if (colors.isLight) 0.14f else 0.22f),
                            Color.Transparent
                        )
                    ),
                    CircleShape
                )
        )

        content()
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    elevated: Boolean = false,
    accentBorder: Boolean = false,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    val shape = RoundedCornerShape(cornerRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (motion.enabled && pressed && onClick != null) 0.985f else 1f,
        animationSpec = tween(durationMillis = motion.microMs, easing = FastOutSlowInEasing),
        label = "card_press_scale"
    )

    val neutralEdge = if (colors.isLight) Color(0x280F172A) else Color.White.copy(alpha = 0.22f)
    val neutralEdgeSoft = if (colors.isLight) Color(0x120F172A) else Color.White.copy(alpha = 0.06f)

    val borderBrush = if (accentBorder) {
        Brush.linearGradient(
            colors = listOf(
                colors.neonPrimary.copy(alpha = 0.85f),
                neutralEdge,
                colors.neonSecondary.copy(alpha = 0.76f)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                neutralEdge,
                neutralEdgeSoft,
                colors.neonPrimary.copy(alpha = 0.22f)
            )
        )
    }

    val surfaceColor = if (elevated) colors.glassCardElevated else colors.glassCard
    val cardElevation = when {
        !elevated -> 0.dp
        colors.isLight -> 4.dp
        else -> 8.dp
    }

    Box(
        modifier = modifier
            .scale(scale)
            .then(
                if (cardElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = cardElevation,
                        shape = shape,
                        ambientColor = colors.neonPrimary.copy(alpha = if (colors.isLight) 0.10f else 0.18f),
                        spotColor = colors.neonSecondary.copy(alpha = if (colors.isLight) 0.10f else 0.18f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        surfaceColor.copy(alpha = if (colors.isLight) 0.95f else 0.86f),
                        surfaceColor.copy(alpha = if (colors.isLight) 0.89f else 0.68f)
                    )
                )
            )
            .border(width = 1.dp, brush = borderBrush, shape = shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(color = colors.neonPrimary),
                        onClick = onClick
                    )
                } else Modifier
            )
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun NeonPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    val shape = RoundedCornerShape(16.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (motion.enabled && pressed && enabled && !isLoading) 0.965f else 1f,
        animationSpec = tween(durationMillis = motion.microMs, easing = FastOutSlowInEasing),
        label = "neon_btn_press"
    )

    val gradient = if (enabled) {
        Brush.linearGradient(
            colors = listOf(
                colors.neonPrimary,
                colors.neonSecondary
            )
        )
    } else {
        Brush.horizontalGradient(
            colors = listOf(colors.textMuted.copy(alpha = 0.35f), colors.textMuted.copy(alpha = 0.25f))
        )
    }

    Button(
        onClick = onClick,
        enabled = enabled && !isLoading,
        interactionSource = interactionSource,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            contentColor = Color.White,
            disabledContentColor = colors.textSecondary
        ),
        contentPadding = PaddingValues(0.dp),
        modifier = modifier
            .scale(pressScale)
            .height(52.dp)
            .minimumInteractiveComponentSize()
            .shadow(
                elevation = if (enabled) 6.dp else 0.dp,
                shape = shape,
                ambientColor = colors.neonPrimary.copy(alpha = 0.32f),
                spotColor = colors.neonSecondary.copy(alpha = 0.32f)
            )
            .clip(shape)
            .background(gradient)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (isLoading) {
                TeleflowKineticLoader(
                    modifier = Modifier.size(22.dp),
                    size = 22.dp,
                    primaryColor = Color.White,
                    secondaryColor = Color.White.copy(alpha = 0.72f)
                )
                Spacer(Modifier.width(10.dp))
            } else if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun GlassSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalTeleflowColors.current.textPrimary,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val colors = LocalTeleflowColors.current
    val shape = RoundedCornerShape(16.dp)
    val borderStrokeColor = if (colors.isLight) Color(0x280F172A) else Color.White.copy(alpha = 0.16f)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = colors.glassCardElevated.copy(alpha = if (colors.isLight) 0.92f else 0.65f),
        border = BorderStroke(1.dp, borderStrokeColor),
        modifier = modifier
            .height(48.dp)
            .minimumInteractiveComponentSize()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) tint else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 6,
    minLines: Int = 1,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val colors = LocalTeleflowColors.current
    val unfocusedBorder = if (colors.isLight) Color(0x300F172A) else Color.White.copy(alpha = 0.14f)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        placeholder = {
            if (placeholder.isNotEmpty()) {
                Text(placeholder, color = colors.textMuted)
            }
        },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.glassCardElevated.copy(alpha = if (colors.isLight) 0.95f else 0.65f),
            unfocusedContainerColor = colors.glassCard.copy(alpha = if (colors.isLight) 0.90f else 0.55f),
            focusedBorderColor = colors.neonPrimary,
            unfocusedBorderColor = unfocusedBorder,
            errorBorderColor = colors.error,
            focusedLabelColor = colors.neonPrimary,
            unfocusedLabelColor = colors.textSecondary,
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            cursorColor = colors.neonPrimary
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun NeonSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    val uncheckedTrack = if (colors.isLight) Color(0x1E0F172A) else Color.White.copy(alpha = 0.10f)
    val uncheckedBorder = if (colors.isLight) Color(0x300F172A) else Color.White.copy(alpha = 0.16f)
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.neonPrimary.copy(alpha = 0.42f) else uncheckedTrack,
        animationSpec = tween(motion.microMs),
        label = "switch_track"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) colors.neonPrimary else colors.textSecondary,
        animationSpec = tween(motion.microMs),
        label = "switch_thumb"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = tween(durationMillis = motion.microMs, easing = FastOutSlowInEasing),
        label = "switch_offset"
    )

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .width(52.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(
                1.dp,
                if (checked) colors.neonPrimary.copy(alpha = 0.8f) else uncheckedBorder,
                CircleShape
            )
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(22.dp)
                .shadow(
                    elevation = if (checked) 8.dp else 2.dp,
                    shape = CircleShape,
                    ambientColor = colors.neonPrimary,
                    spotColor = colors.neonPrimary
                )
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    pulsing: Boolean = false
) {
    val animationsEnabled = LocalAnimationsEnabled.current
    val infinite = rememberInfiniteTransition(label = "pill_pulse")
    val alpha by if (pulsing && animationsEnabled) {
        infinite.animateFloat(
            initialValue = 0.5f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dot_alpha"
        )
    } else {
        remember { mutableStateOf(1f) }
    }
    val rippleScale by if (pulsing && animationsEnabled) {
        infinite.animateFloat(
            initialValue = 0.8f,
            targetValue = 2.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(1400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ripple_scale"
        )
    } else {
        remember { mutableStateOf(1f) }
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.42f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(12.dp),
            contentAlignment = Alignment.Center
        ) {
            if (pulsing && animationsEnabled) {
                val rippleAlpha = ((2.2f - rippleScale) / 1.4f).coerceIn(0f, 0.55f)
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .scale(rippleScale)
                        .alpha(rippleAlpha)
                        .clip(CircleShape)
                        .background(color)
                )
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(color)
            )
        }
        Spacer(Modifier.width(5.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun TeleflowLogo(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val colors = LocalTeleflowColors.current
    val strings = LocalAppStrings.current
    val animationsEnabled = LocalAnimationsEnabled.current
    val haloScale = if (animationsEnabled) {
        val infinite = rememberInfiniteTransition(label = "logo_halo")
        val value by infinite.animateFloat(
            initialValue = 0.98f,
            targetValue = 1.04f,
            animationSpec = infiniteRepeatable(
                animation = tween(2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "halo_scale"
        )
        value
    } else {
        1f
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 36.dp else 48.dp)
                .scale(haloScale)
                .shadow(12.dp, RoundedCornerShape(12.dp), ambientColor = colors.neonPrimary, spotColor = colors.neonSecondary)
                .clip(RoundedCornerShape(12.dp))
                .border(1.2.dp, colors.neonPrimary.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_teleflow_foreground_1796806029755),
                contentDescription = strings.appName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                text = strings.appName,
                style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.6.sp,
                color = colors.textPrimary
            )
            if (!compact) {
                Text(
                    text = strings.appTagline,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.neonPrimary
                )
            }
        }
    }
}

@Composable
fun LanguagePickerButton(
    onSelectLanguage: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentLanguage = LocalAppLanguage.current
    val colors = LocalTeleflowColors.current
    val strings = LocalAppStrings.current
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(14.dp),
            color = colors.glassCardElevated.copy(alpha = if (colors.isLight) 0.94f else 0.78f),
            border = BorderStroke(1.dp, colors.neonPrimary.copy(alpha = 0.35f)),
            modifier = Modifier
                .size(44.dp)
                .minimumInteractiveComponentSize()
                .testTag("language_picker_button")
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    imageVector = Icons.Rounded.Language,
                    contentDescription = strings.chooseLanguage,
                    tint = colors.neonPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = colors.glassCardElevated,
            border = BorderStroke(1.dp, colors.glassBorder),
            shape = RoundedCornerShape(16.dp)
        ) {
            AppLanguage.entries.forEach { lang ->
                val selected = lang == currentLanguage
                DropdownMenuItem(
                    text = {
                        Text(
                            text = lang.nativeLabel,
                            color = if (selected) colors.neonPrimary else colors.textPrimary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    trailingIcon = {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = colors.neonPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectLanguage(lang)
                    },
                    modifier = Modifier.testTag("language_option_${lang.code}")
                )
            }
        }
    }
}

@Composable
fun SoftRedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val colors = LocalTeleflowColors.current
    val shape = RoundedCornerShape(16.dp)
    val container = if (filled) {
        if (enabled) colors.softError else colors.textMuted.copy(alpha = 0.25f)
    } else {
        colors.softError.copy(alpha = 0.14f)
    }
    val contentColor = if (filled) {
        if (enabled) Color.White else colors.textSecondary
    } else {
        if (enabled) colors.softError else colors.textMuted
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = container,
        border = if (filled) null else BorderStroke(1.dp, colors.softError.copy(alpha = 0.55f)),
        modifier = modifier
            .height(52.dp)
            .minimumInteractiveComponentSize()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Standardized primary / negative action bar with fixed physical positions across all languages:
 * LEFT = Cancel / Dismiss (Soft Red), RIGHT = Confirm / Save / Approve (Primary or Soft Red).
 */
@Composable
fun StandardActionButtonsRow(
    cancelText: String,
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    confirmEnabled: Boolean = true,
    cancelEnabled: Boolean = true,
    confirmIsDestructive: Boolean = false,
    cancelIcon: (@Composable () -> Unit)? = null,
    confirmIcon: (@Composable () -> Unit)? = null,
    cancelTestTag: String? = null,
    confirmTestTag: String? = null
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SoftRedButton(
                text = cancelText,
                onClick = onCancel,
                enabled = cancelEnabled,
                filled = false,
                leadingIcon = cancelIcon,
                modifier = Modifier
                    .weight(1f)
                    .let { if (cancelTestTag != null) it.testTag(cancelTestTag) else it }
            )
            if (confirmIsDestructive) {
                SoftRedButton(
                    text = confirmText,
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                    filled = true,
                    leadingIcon = confirmIcon,
                    modifier = Modifier
                        .weight(1f)
                        .let { if (confirmTestTag != null) it.testTag(confirmTestTag) else it }
                )
            } else {
                NeonPrimaryButton(
                    text = confirmText,
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                    leadingIcon = confirmIcon,
                    modifier = Modifier
                        .weight(1f)
                        .let { if (confirmTestTag != null) it.testTag(confirmTestTag) else it }
                )
            }
        }
    }
}

/**
 * Standardized AlertDialog action row locked to physical LTR order:
 * LEFT = Cancel / Dismiss (Soft Red), RIGHT = Confirm / Save / Delete.
 */
@Composable
fun StandardDialogActionRow(
    dismissText: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    confirmIsDestructive: Boolean = false,
    dismissTestTag: String? = null,
    confirmTestTag: String? = null
) {
    val colors = LocalTeleflowColors.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onDismiss,
                modifier = if (dismissTestTag != null) Modifier.testTag(dismissTestTag) else Modifier
            ) {
                Text(
                    text = dismissText,
                    color = colors.softError,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onConfirm,
                enabled = confirmEnabled,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (confirmIsDestructive) colors.softError else colors.neonPrimary,
                    contentColor = Color.White,
                    disabledContainerColor = colors.textMuted.copy(alpha = 0.25f),
                    disabledContentColor = colors.textSecondary
                ),
                modifier = if (confirmTestTag != null) Modifier.testTag(confirmTestTag) else Modifier
            ) {
                Text(
                    text = confirmText,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}

object TimeRangeValidator {
    fun isAcceptableHourInput(raw: String): Boolean {
        if (raw.isEmpty()) return true
        if (raw.length > 2 || !raw.all { it.isDigit() }) return false
        val num = raw.toIntOrNull() ?: return false
        return num in 0..23
    }

    fun isAcceptableMinuteOrSecondInput(raw: String): Boolean {
        if (raw.isEmpty()) return true
        if (raw.length > 2 || !raw.all { it.isDigit() }) return false
        val num = raw.toIntOrNull() ?: return false
        return num in 0..59
    }

    fun isCompleteValidTime(
        hourStr: String,
        minuteStr: String,
        secondStr: String = "00",
        requireSecond: Boolean = false
    ): Boolean {
        val h = hourStr.toIntOrNull() ?: return false
        val m = minuteStr.toIntOrNull() ?: return false
        if (h !in 0..23 || m !in 0..59) return false
        if (requireSecond) {
            val s = secondStr.toIntOrNull() ?: return false
            if (s !in 0..59) return false
        }
        return true
    }
}

/**
 * Geometric Right-to-Left Time Fields Row across ALL languages (EN, FA, DE, AR):
 * Right = Hour (00..23), Middle = Minute (00..59), Left = Second (00..59, optional).
 */
@Composable
fun TimeFieldsRow(
    hourText: String,
    minuteText: String,
    secondText: String = "00",
    onHourChange: (String) -> Unit,
    onMinuteChange: (String) -> Unit,
    onSecondChange: ((String) -> Unit)? = null,
    showSeconds: Boolean = false,
    isError: Boolean = false,
    onOutOfRangeAttempt: () -> Unit = {},
    hourTestTag: String? = null,
    minuteTestTag: String? = null,
    secondTestTag: String? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    // Force RTL on Row so children placed as [Hour, Minute, Second] always appear geometrically:
    // Right = Hour, Middle = Minute, Left = Second regardless of app locale!
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                GlassTextField(
                    value = hourText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(2)
                        if (digits.isEmpty() || TimeRangeValidator.isAcceptableHourInput(digits)) {
                            onHourChange(digits)
                        } else {
                            onOutOfRangeAttempt()
                        }
                    },
                    label = strings.hourLabel,
                    placeholder = "00",
                    isError = isError || (hourText.isNotEmpty() && !TimeRangeValidator.isAcceptableHourInput(hourText)),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .let { if (hourTestTag != null) it.testTag(hourTestTag) else it }
                )
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                GlassTextField(
                    value = minuteText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(2)
                        if (digits.isEmpty() || TimeRangeValidator.isAcceptableMinuteOrSecondInput(digits)) {
                            onMinuteChange(digits)
                        } else {
                            onOutOfRangeAttempt()
                        }
                    },
                    label = strings.minuteLabel,
                    placeholder = "00",
                    isError = isError || (minuteText.isNotEmpty() && !TimeRangeValidator.isAcceptableMinuteOrSecondInput(minuteText)),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .let { if (minuteTestTag != null) it.testTag(minuteTestTag) else it }
                )
            }

            if (showSeconds && onSecondChange != null) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    GlassTextField(
                        value = secondText,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(2)
                            if (digits.isEmpty() || TimeRangeValidator.isAcceptableMinuteOrSecondInput(digits)) {
                                onSecondChange(digits)
                            } else {
                                onOutOfRangeAttempt()
                            }
                        },
                        label = strings.secondLabel,
                        placeholder = "00",
                        isError = isError || (secondText.isNotEmpty() && !TimeRangeValidator.isAcceptableMinuteOrSecondInput(secondText)),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .let { if (secondTestTag != null) it.testTag(secondTestTag) else it }
                    )
                }
            }
        }
    }
}
