package me.iyou.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import me.iyou.mobile.core.domain.models.EnclaveAccentColor
import me.iyou.mobile.core.domain.models.EnclaveThemeMode

// Base Legacy Tokens
val CanvasDark = Color(0xFF0B0F19)
val SurfaceDark = Color(0xFF161E2E)
val SurfaceCard = Color(0xFF1E293B)
val BorderDark = Color(0xFF334155)
val PrimaryBlue = Color(0xFF3B82F6)
val PrimaryBlueDark = Color(0xFF1D4ED8)
val AccentViolet = Color(0xFF8B5CF6)
val TextSlate100 = Color(0xFFF1F5F9)
val TextSlate400 = Color(0xFF94A3B8)
val SuccessGreen = Color(0xFF10B981)
val EmeraldGreen = Color(0xFF10B981)
val WarningYellow = Color(0xFFF59E0B)
val ErrorRed = Color(0xFFEF4444)
val RoseRed = Color(0xFFEF4444)

/**
 * Paired semantic design tokens for the Sovereign Enclave.
 * Strictly conforms to OMNI-ENCLAVE-UI-V1 specification.
 */
data class EnclaveColorScheme(
    val canvas: Color,
    val card: Color,
    val well: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val scrim: Color,
    /** Settings gear: high-contrast tokens so AUDITOR_DAYLIGHT is as crisp as OBSIDIAN_DARK. */
    val settingsGearSurface: Color,
    val settingsGearSurfaceAlt: Color,
    val settingsGearBorder: Color,
    val settingsGearTint: Color,
    val isDark: Boolean
) {
    fun cardColor(hasWallpaper: Boolean): Color {
        return if (hasWallpaper) card.copy(alpha = 0.88f) else card
    }
}

val ObsidianDarkColors = EnclaveColorScheme(
    canvas = Color(0xFF0B0F19),
    card = Color(0xFF111827),
    well = Color(0xFF1E293B),
    border = Color(0xFF334155),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFCBD5E1),
    accent = Color(0xFF7C3AED),
    scrim = Color(0xAD0B0F19),
    settingsGearSurface = SurfaceDark,
    settingsGearSurfaceAlt = SurfaceCard,
    settingsGearBorder = BorderDark,
    settingsGearTint = TextSlate100,
    isDark = true
)

val AuditorDaylightColors = EnclaveColorScheme(
    canvas = Color(0xFFF8FAFC),
    card = Color(0xFFFFFFFF),
    well = Color(0xFFF1F5F9),
    border = Color(0xFFCBD5E1),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    accent = Color(0xFF7C3AED),
    scrim = Color(0xBDF8FAFC),
    settingsGearSurface = Color(0xFFFFFFFF),
    settingsGearSurfaceAlt = Color(0xFFE2E8F0),
    settingsGearBorder = Color(0xFFCBD5E1),
    settingsGearTint = Color(0xFF0F172A),
    isDark = false
)

val LocalEnclaveColors = staticCompositionLocalOf { ObsidianDarkColors }

object EnclaveTheme {
    val colors: EnclaveColorScheme
        @Composable
        @ReadOnlyComposable
        get() = LocalEnclaveColors.current
}

@Composable
fun IyouTheme(
    themeMode: EnclaveThemeMode = EnclaveThemeMode.OBSIDIAN_DARK,
    accentColor: EnclaveAccentColor = EnclaveAccentColor.VIOLET,
    content: @Composable () -> Unit
) {
    val accentComposeColor = Color(accentColor.hex)
    val baseScheme = when (themeMode) {
        EnclaveThemeMode.OBSIDIAN_DARK -> ObsidianDarkColors.copy(accent = accentComposeColor)
        EnclaveThemeMode.AUDITOR_DAYLIGHT -> AuditorDaylightColors.copy(accent = accentComposeColor)
    }

    val materialColorScheme = if (baseScheme.isDark) {
        darkColorScheme(
            primary = accentComposeColor,
            onPrimary = Color.White,
            secondary = accentComposeColor,
            onSecondary = Color.White,
            background = baseScheme.canvas,
            onBackground = baseScheme.textPrimary,
            surface = baseScheme.card,
            onSurface = baseScheme.textPrimary,
            surfaceVariant = baseScheme.well,
            onSurfaceVariant = baseScheme.textSecondary,
            error = ErrorRed,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = accentComposeColor,
            onPrimary = Color.White,
            secondary = accentComposeColor,
            onSecondary = Color.White,
            background = baseScheme.canvas,
            onBackground = baseScheme.textPrimary,
            surface = baseScheme.card,
            onSurface = baseScheme.textPrimary,
            surfaceVariant = baseScheme.well,
            onSurfaceVariant = baseScheme.textSecondary,
            error = ErrorRed,
            onError = Color.White
        )
    }

    CompositionLocalProvider(LocalEnclaveColors provides baseScheme) {
        MaterialTheme(
            colorScheme = materialColorScheme,
            content = content
        )
    }
}
