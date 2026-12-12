package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.AnimationSpeedPreset
import com.example.i18n.AppLanguage
import com.example.i18n.stringsFor

enum class TeleflowThemeVariant(
    val code: String,
    val isLight: Boolean,
    val previewSegmentA: Color,
    val previewSegmentB: Color,
    val previewSegmentC: Color
) {
    // Dark
    DARK_MIDNIGHT(
        code = "dark_midnight",
        isLight = false,
        previewSegmentA = VoidBlack,
        previewSegmentB = NeonBlue,
        previewSegmentC = ElectricViolet
    ),
    DARK_AURORA(
        code = "dark_aurora",
        isLight = false,
        previewSegmentA = AuroraVoid,
        previewSegmentB = CyanGlow,
        previewSegmentC = EmeraldAurora
    ),
    // Light
    LIGHT_PEARL(
        code = "light_pearl",
        isLight = true,
        previewSegmentA = PearlVoid,
        previewSegmentB = RoyalBlueLight,
        previewSegmentC = IndigoLight
    ),
    LIGHT_CRYSTAL(
        code = "light_crystal",
        isLight = true,
        previewSegmentA = CrystalVoid,
        previewSegmentB = GlacialSkyLight,
        previewSegmentC = GlacialTealLight
    ),
    // Signature TELEFLOW
    TELEFLOW_OBSIDIAN(
        code = "teleflow_obsidian",
        isLight = false,
        previewSegmentA = ObsidianVoid,
        previewSegmentB = ElectricViolet,
        previewSegmentC = NeonBlue
    ),
    TELEFLOW_RADIANCE(
        code = "teleflow_radiance",
        isLight = true,
        previewSegmentA = RadianceVoid,
        previewSegmentB = RadiancePrimary,
        previewSegmentC = ElectricViolet
    );

    companion object {
        fun fromCode(code: String?): TeleflowThemeVariant {
            return when (code) {
                "liquid_dark" -> DARK_MIDNIGHT
                "obsidian_violet" -> TELEFLOW_OBSIDIAN
                "cyber_cyan" -> DARK_AURORA
                else -> entries.firstOrNull { it.code == code } ?: DARK_MIDNIGHT
            }
        }
    }
}

data class TeleflowExtendedColors(
    val isLight: Boolean,
    val backgroundVoid: Color,
    val glassCard: Color,
    val glassCardElevated: Color,
    val glassBorder: Color,
    val neonPrimary: Color,
    val neonSecondary: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val softError: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color
)

val LocalTeleflowColors = staticCompositionLocalOf {
    TeleflowExtendedColors(
        isLight = false,
        backgroundVoid = VoidBlack,
        glassCard = GlassNavy.copy(alpha = 0.72f),
        glassCardElevated = GlassNavyElevated.copy(alpha = 0.82f),
        glassBorder = GlassBorderLight,
        neonPrimary = NeonBlue,
        neonSecondary = ElectricViolet,
        success = SuccessGreen,
        warning = WarningOrange,
        error = ErrorRed,
        softError = SoftErrorDark,
        textPrimary = TextPrimaryDark,
        textSecondary = TextSecondaryDark,
        textMuted = TextMutedDark
    )
}

data class TeleflowMotionTokens(
    val enabled: Boolean,
    val preset: AnimationSpeedPreset,
    val microMs: Int,
    val dialogMs: Int,
    val screenMs: Int,
    val screenExitMs: Int
) {
    companion object {
        fun forConfig(enabled: Boolean, preset: AnimationSpeedPreset): TeleflowMotionTokens {
            if (!enabled) {
                return TeleflowMotionTokens(
                    enabled = false,
                    preset = preset,
                    microMs = 0,
                    dialogMs = 0,
                    screenMs = 0,
                    screenExitMs = 0
                )
            }
            return when (preset) {
                AnimationSpeedPreset.FAST -> TeleflowMotionTokens(
                    enabled = true,
                    preset = preset,
                    microMs = 120,
                    dialogMs = 145,
                    screenMs = 180,
                    screenExitMs = 140
                )
                AnimationSpeedPreset.BALANCED -> TeleflowMotionTokens(
                    enabled = true,
                    preset = preset,
                    microMs = 155,
                    dialogMs = 175,
                    screenMs = 215,
                    screenExitMs = 165
                )
                AnimationSpeedPreset.REDUCED -> TeleflowMotionTokens(
                    enabled = true,
                    preset = preset,
                    microMs = 100,
                    dialogMs = 120,
                    screenMs = 150,
                    screenExitMs = 110
                )
            }
        }
    }
}

val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.EN }
val LocalAppStrings = staticCompositionLocalOf { stringsFor(AppLanguage.EN) }
val LocalAnimationsEnabled = staticCompositionLocalOf { true }
val LocalAnimationSpeed = staticCompositionLocalOf { AnimationSpeedPreset.FAST }
val LocalTeleflowMotion = staticCompositionLocalOf {
    TeleflowMotionTokens.forConfig(enabled = true, preset = AnimationSpeedPreset.FAST)
}

val TeleflowShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun TeleflowTheme(
    language: AppLanguage = AppLanguage.EN,
    themeVariant: TeleflowThemeVariant = TeleflowThemeVariant.DARK_MIDNIGHT,
    animationsEnabled: Boolean = true,
    animationSpeed: AnimationSpeedPreset = AnimationSpeedPreset.FAST,
    content: @Composable () -> Unit
) {
    val extended = when (themeVariant) {
        TeleflowThemeVariant.DARK_MIDNIGHT -> TeleflowExtendedColors(
            isLight = false,
            backgroundVoid = VoidBlack,
            glassCard = GlassNavy.copy(alpha = 0.72f),
            glassCardElevated = GlassNavyElevated.copy(alpha = 0.84f),
            glassBorder = GlassBorderLight,
            neonPrimary = NeonBlue,
            neonSecondary = ElectricViolet,
            success = SuccessGreen,
            warning = WarningOrange,
            error = ErrorRed,
            softError = SoftErrorDark,
            textPrimary = TextPrimaryDark,
            textSecondary = TextSecondaryDark,
            textMuted = TextMutedDark
        )
        TeleflowThemeVariant.DARK_AURORA -> TeleflowExtendedColors(
            isLight = false,
            backgroundVoid = AuroraVoid,
            glassCard = AuroraGlass.copy(alpha = 0.74f),
            glassCardElevated = AuroraGlassElevated.copy(alpha = 0.86f),
            glassBorder = GlassBorderLight,
            neonPrimary = CyanGlow,
            neonSecondary = EmeraldAurora,
            success = SuccessGreen,
            warning = WarningOrange,
            error = ErrorRed,
            softError = SoftErrorDark,
            textPrimary = TextPrimaryDark,
            textSecondary = TextSecondaryDark,
            textMuted = TextMutedDark
        )
        TeleflowThemeVariant.TELEFLOW_OBSIDIAN -> TeleflowExtendedColors(
            isLight = false,
            backgroundVoid = ObsidianVoid,
            glassCard = ObsidianGlass.copy(alpha = 0.74f),
            glassCardElevated = ObsidianGlassElevated.copy(alpha = 0.86f),
            glassBorder = GlassBorderLight,
            neonPrimary = ElectricViolet,
            neonSecondary = NeonBlue,
            success = SuccessGreen,
            warning = WarningOrange,
            error = ErrorRed,
            softError = SoftErrorDark,
            textPrimary = TextPrimaryDark,
            textSecondary = TextSecondaryDark,
            textMuted = TextMutedDark
        )
        TeleflowThemeVariant.LIGHT_PEARL -> TeleflowExtendedColors(
            isLight = true,
            backgroundVoid = PearlVoid,
            glassCard = PearlGlass.copy(alpha = 0.88f),
            glassCardElevated = PearlGlassElevated.copy(alpha = 0.96f),
            glassBorder = GlassBorderSubtleDark,
            neonPrimary = RoyalBlueLight,
            neonSecondary = IndigoLight,
            success = SuccessGreenLight,
            warning = WarningOrangeLight,
            error = ErrorRedLight,
            softError = SoftErrorLight,
            textPrimary = TextPrimaryLight,
            textSecondary = TextSecondaryLight,
            textMuted = TextMutedLight
        )
        TeleflowThemeVariant.LIGHT_CRYSTAL -> TeleflowExtendedColors(
            isLight = true,
            backgroundVoid = CrystalVoid,
            glassCard = CrystalGlass.copy(alpha = 0.88f),
            glassCardElevated = CrystalGlassElevated.copy(alpha = 0.96f),
            glassBorder = GlassBorderSubtleDark,
            neonPrimary = GlacialSkyLight,
            neonSecondary = GlacialTealLight,
            success = SuccessGreenLight,
            warning = WarningOrangeLight,
            error = ErrorRedLight,
            softError = SoftErrorLight,
            textPrimary = TextPrimaryLight,
            textSecondary = TextSecondaryLight,
            textMuted = TextMutedLight
        )
        TeleflowThemeVariant.TELEFLOW_RADIANCE -> TeleflowExtendedColors(
            isLight = true,
            backgroundVoid = RadianceVoid,
            glassCard = RadianceGlass.copy(alpha = 0.88f),
            glassCardElevated = RadianceGlassElevated.copy(alpha = 0.96f),
            glassBorder = GlassBorderSubtleDark,
            neonPrimary = RadiancePrimary,
            neonSecondary = ElectricViolet,
            success = SuccessGreenLight,
            warning = WarningOrangeLight,
            error = ErrorRedLight,
            softError = SoftErrorLight,
            textPrimary = TextPrimaryLight,
            textSecondary = TextSecondaryLight,
            textMuted = TextMutedLight
        )
    }

    val colorScheme = if (extended.isLight) {
        lightColorScheme(
            primary = extended.neonPrimary,
            onPrimary = Color.White,
            primaryContainer = extended.neonPrimary.copy(alpha = 0.14f),
            onPrimaryContainer = extended.neonPrimary,
            secondary = extended.neonSecondary,
            onSecondary = Color.White,
            secondaryContainer = extended.neonSecondary.copy(alpha = 0.14f),
            onSecondaryContainer = extended.neonSecondary,
            tertiary = extended.neonSecondary,
            background = extended.backgroundVoid,
            onBackground = extended.textPrimary,
            surface = extended.glassCard,
            onSurface = extended.textPrimary,
            surfaceVariant = extended.glassCardElevated,
            onSurfaceVariant = extended.textSecondary,
            outline = extended.glassBorder,
            error = extended.error,
            onError = Color.White
        )
    } else {
        darkColorScheme(
            primary = extended.neonPrimary,
            onPrimary = Color.White,
            primaryContainer = extended.neonPrimary.copy(alpha = 0.22f),
            onPrimaryContainer = NeonBlueBright,
            secondary = extended.neonSecondary,
            onSecondary = Color.White,
            secondaryContainer = extended.neonSecondary.copy(alpha = 0.22f),
            onSecondaryContainer = ElectricVioletSoft,
            tertiary = CyanGlow,
            background = extended.backgroundVoid,
            onBackground = extended.textPrimary,
            surface = extended.glassCard,
            onSurface = extended.textPrimary,
            surfaceVariant = extended.glassCardElevated,
            onSurfaceVariant = extended.textSecondary,
            outline = extended.glassBorder,
            error = extended.error,
            onError = Color.White
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = extended.isLight
                controller.isAppearanceLightNavigationBars = extended.isLight
            }
        }
    }

    val strings = stringsFor(language)
    val motionTokens = TeleflowMotionTokens.forConfig(animationsEnabled, animationSpeed)

    CompositionLocalProvider(
        LocalLayoutDirection provides language.layoutDirection,
        LocalAppLanguage provides language,
        LocalAppStrings provides strings,
        LocalTeleflowColors provides extended,
        LocalAnimationsEnabled provides animationsEnabled,
        LocalAnimationSpeed provides animationSpeed,
        LocalTeleflowMotion provides motionTokens
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = teleflowTypography(language),
            shapes = TeleflowShapes,
            content = content
        )
    }
}
