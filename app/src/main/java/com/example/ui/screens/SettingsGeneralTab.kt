package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import com.example.data.AnimationSpeedPreset
import com.example.data.AppPreferences
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.TeleflowThemeVariant
import com.example.viewmodel.ServiceRuntimeStatus
import java.util.TimeZone

@Composable
internal fun GeneralSettingsContent(
    prefs: AppPreferences,
    notificationsGranted: Boolean,
    exactAlarmsGranted: Boolean,
    batteryUnrestricted: Boolean,
    backgroundDataUnrestricted: Boolean,
    fgServiceRunning: Boolean,
    runtimeStatus: ServiceRuntimeStatus,
    onSelectTheme: (TeleflowThemeVariant) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onToggle24HourTime: (Boolean) -> Unit,
    onToggleIsoDate: (Boolean) -> Unit,
    onToggleHapticFeedback: (Boolean) -> Unit,
    onToggleAnimations: (Boolean) -> Unit,
    onSelectAnimationSpeed: (AnimationSpeedPreset) -> Unit = {},
    onToggleNotifications: (Boolean) -> Unit,
    onShowPrivacyPolicy: () -> Unit,
    onShowTermsOfService: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var showOemGuide by remember { mutableStateOf(false) }

    val versionInfo = remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val vName = info.versionName ?: "1.2.0"
            val vCode = PackageInfoCompat.getLongVersionCode(info).toString()
            vName to vCode
        }.getOrDefault("1.2.0" to "1")
    }

    val themeCards = listOf(
        TeleflowThemeVariant.DARK_MIDNIGHT to strings.themeDarkMidnight,
        TeleflowThemeVariant.DARK_AURORA to strings.themeDarkAurora,
        TeleflowThemeVariant.LIGHT_PEARL to strings.themeLightPearl,
        TeleflowThemeVariant.LIGHT_CRYSTAL to strings.themeLightCrystal,
        TeleflowThemeVariant.TELEFLOW_OBSIDIAN to strings.themeTeleflowObsidian,
        TeleflowThemeVariant.TELEFLOW_RADIANCE to strings.themeTeleflowRadiance
    )

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 1. Appearance & Themes (Strict 3x2 grid of compact cards: 3-segment circular preview + name only)
        SettingsSectionHeader(Icons.Rounded.Palette, strings.appearanceAndThemes)
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("themes_grid_card")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                themeCards.chunked(3).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { (variant, name) ->
                            val selected = prefs.themeVariant == variant
                            ThemeGridCard(
                                variant = variant,
                                title = name,
                                selected = selected,
                                onClick = {
                                    if (prefs.hapticFeedbackEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onSelectTheme(variant)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // 2. Permissions & Background Readiness
        SettingsSectionHeader(Icons.Rounded.VerifiedUser, strings.permissionsReadinessTitle)

        // Card 1: Notifications
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("perm_card_notifications")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Notifications,
                            contentDescription = null,
                            tint = if (notificationsGranted) colors.success else colors.softError,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = strings.permNotifications,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                    }
                    StatusPill(
                        text = if (notificationsGranted) strings.permGranted else strings.permNotGranted,
                        color = if (notificationsGranted) colors.success else colors.softError
                    )
                }
                Text(
                    text = strings.permNotificationsDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                if (!notificationsGranted) {
                    GlassSecondaryButton(
                        text = strings.permOpenSettings,
                        onClick = onOpenNotificationSettings,
                        tint = colors.warning,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Card 2: Exact Alarms
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("perm_card_exact_alarms")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Alarm,
                            contentDescription = null,
                            tint = if (exactAlarmsGranted) colors.success else colors.warning,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = strings.permExactAlarms,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                    }
                    StatusPill(
                        text = if (exactAlarmsGranted) strings.permGranted else strings.permNotGranted,
                        color = if (exactAlarmsGranted) colors.success else colors.warning
                    )
                }
                Text(
                    text = strings.permExactAlarmsDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                if (!exactAlarmsGranted) {
                    GlassSecondaryButton(
                        text = strings.permOpenSettings,
                        onClick = onOpenExactAlarmSettings,
                        tint = colors.warning,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Card 3: Battery Optimization Unrestricted (+ OEM Battery Guide)
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("perm_card_battery_optimization")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = null,
                            tint = if (batteryUnrestricted) colors.success else colors.warning,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = strings.permBatteryOptimization,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                    }
                    StatusPill(
                        text = if (batteryUnrestricted) strings.permGranted else strings.permNotGranted,
                        color = if (batteryUnrestricted) colors.success else colors.warning
                    )
                }
                Text(
                    text = strings.permBatteryOptimizationDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                if (!batteryUnrestricted) {
                    GlassSecondaryButton(
                        text = strings.permOpenSettings,
                        onClick = onOpenBatterySettings,
                        tint = colors.warning,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showOemGuide = !showOemGuide }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = colors.neonPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = strings.oemBatteryGuideTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.neonPrimary
                        )
                    }
                    Icon(
                        imageVector = if (showOemGuide) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = colors.neonPrimary
                    )
                }
                AnimatedVisibility(visible = showOemGuide) {
                    Text(
                        text = strings.oemBatteryGuideBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }
        }

        // Card 4: Unrestricted Background Network
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("perm_card_unrestricted_network")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Wifi,
                            contentDescription = null,
                            tint = if (backgroundDataUnrestricted) colors.success else colors.warning,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = strings.permBackgroundData,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                    }
                    StatusPill(
                        text = if (backgroundDataUnrestricted) strings.permGranted else strings.permNotGranted,
                        color = if (backgroundDataUnrestricted) colors.success else colors.warning
                    )
                }
                Text(
                    text = strings.permNetworkDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                if (!backgroundDataUnrestricted) {
                    GlassSecondaryButton(
                        text = strings.permOpenSettings,
                        onClick = onOpenNetworkSettings,
                        tint = colors.warning,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Card 5: Foreground Service Active Status
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("perm_card_foreground_service")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val (serviceText, serviceColor, servicePulsing) =
                        resolveRuntimeStatusPresentation(runtimeStatus, strings, colors)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = null,
                            tint = if (fgServiceRunning) serviceColor else colors.warning,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = strings.permServiceStatusTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                    }
                    StatusPill(
                        text = serviceText,
                        color = serviceColor,
                        pulsing = servicePulsing
                    )
                }
                Text(
                    text = strings.permServiceNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.neonPrimary
                )
                Text(
                    text = strings.permServiceStatusDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }

        // 3. General Preferences (Time Format, Date Format, Haptics, Animations, Notifications — NO Language options)
        SettingsSectionHeader(Icons.Rounded.Tune, strings.generalPreferencesTitle)
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsToggleRow(
                    icon = Icons.Rounded.Schedule,
                    title = strings.timeFormatTitle,
                    subtitle = if (prefs.use24HourTime) strings.timeFormat24h else strings.timeFormat12h,
                    checked = prefs.use24HourTime,
                    onCheckedChange = onToggle24HourTime
                )

                SettingsToggleRow(
                    icon = null,
                    title = strings.settingsDateFormat,
                    subtitle = if (prefs.useIsoDateFormat) strings.dateFormatIso else strings.dateFormatRegional,
                    checked = prefs.useIsoDateFormat,
                    onCheckedChange = onToggleIsoDate
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.settingsTimezone, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                    StatusPill(text = TimeZone.getDefault().id, color = colors.neonPrimary)
                }

                SettingsToggleRow(
                    icon = Icons.Rounded.Vibration,
                    title = strings.hapticFeedbackTitle,
                    subtitle = strings.hapticFeedbackDesc,
                    checked = prefs.hapticFeedbackEnabled,
                    onCheckedChange = onToggleHapticFeedback
                )

                SettingsToggleRow(
                    icon = null,
                    title = strings.animationSettingsTitle,
                    subtitle = strings.animationSettingsDesc,
                    checked = prefs.animationsEnabled,
                    onCheckedChange = onToggleAnimations
                )

                if (prefs.animationsEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = strings.animationSpeedTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                AnimationSpeedPreset.FAST to strings.animationSpeedFast,
                                AnimationSpeedPreset.BALANCED to strings.animationSpeedBalanced,
                                AnimationSpeedPreset.REDUCED to strings.animationSpeedReduced
                            ).forEach { (preset, label) ->
                                val selected = prefs.animationSpeed == preset
                                Surface(
                                    onClick = { onSelectAnimationSpeed(preset) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) {
                                        colors.neonPrimary.copy(alpha = 0.22f)
                                    } else {
                                        colors.glassCard.copy(alpha = 0.55f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) colors.neonPrimary else colors.glassBorder
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("animation_speed_${preset.code}")
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) colors.neonPrimary else colors.textSecondary,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                SettingsToggleRow(
                    icon = Icons.Rounded.Notifications,
                    title = strings.settingsNotifications,
                    subtitle = strings.notificationPreferencesDesc,
                    checked = prefs.notificationsEnabled,
                    onCheckedChange = onToggleNotifications
                )
            }
        }

        // 4. About (ONLY inside General tab)
        SettingsSectionHeader(Icons.Rounded.Info, strings.settingsAbout)
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_about_card")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                InfoRow(strings.appName, strings.appTagline)
                InfoRow(strings.appVersionLabel, versionInfo.first)
                InfoRow(strings.buildNumberLabel, versionInfo.second)
                InfoRow(strings.developerInfoLabel, strings.developerNameValue)
                InfoRow(strings.telegramApiInfoLabel, "TDLib MTProto")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassSecondaryButton(
                        text = strings.privacyPolicyLabel,
                        onClick = onShowPrivacyPolicy,
                        modifier = Modifier.weight(1f)
                    )
                    GlassSecondaryButton(
                        text = strings.termsOfServiceLabel,
                        onClick = onShowTermsOfService,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeGridCard(
    variant: TeleflowThemeVariant,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTeleflowColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            colors.neonPrimary.copy(alpha = if (colors.isLight) 0.14f else 0.20f)
        } else {
            colors.glassCardElevated.copy(alpha = if (colors.isLight) 0.90f else 0.56f)
        },
        border = BorderStroke(
            width = if (selected) 1.6.dp else 1.dp,
            color = if (selected) colors.neonPrimary else colors.glassBorder
        ),
        modifier = modifier
            .height(104.dp)
            .testTag("theme_card_${variant.code}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp)
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = colors.neonPrimary,
                    modifier = Modifier
                        .size(16.dp)
                        .align(Alignment.TopEnd)
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 3-color circular segment preview
                Canvas(modifier = Modifier.size(38.dp)) {
                    val diameter = size.minDimension
                    // Segment 1 (Background base)
                    drawArc(
                        color = variant.previewSegmentA,
                        startAngle = -90f,
                        sweepAngle = 120f,
                        useCenter = true
                    )
                    // Segment 2 (Primary accent)
                    drawArc(
                        color = variant.previewSegmentB,
                        startAngle = 30f,
                        sweepAngle = 120f,
                        useCenter = true
                    )
                    // Segment 3 (Secondary accent)
                    drawArc(
                        color = variant.previewSegmentC,
                        startAngle = 150f,
                        sweepAngle = 120f,
                        useCenter = true
                    )
                    drawCircle(
                        color = if (selected) colors.neonPrimary else colors.glassBorder,
                        radius = diameter / 2f,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) colors.neonPrimary else colors.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun SettingsSectionHeader(icon: ImageVector, title: String) {
    val colors = LocalTeleflowColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = colors.neonPrimary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
internal fun SettingsToggleRow(
    icon: ImageVector?,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalTeleflowColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            if (icon != null) {
                Icon(icon, null, tint = colors.neonPrimary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
            }
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        com.example.ui.components.NeonSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun InfoRow(label: String, value: String) {
    val colors = LocalTeleflowColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, fontWeight = FontWeight.Medium)
    }
}
