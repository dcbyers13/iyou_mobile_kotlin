package me.iyou.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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
val WarningYellow = Color(0xFFF59E0B)
val ErrorRed = Color(0xFFEF4444)

private val DarkColorScheme = darkColorScheme(
    primary = PrimaryBlue,
    onPrimary = Color.White,
    secondary = AccentViolet,
    onSecondary = Color.White,
    background = CanvasDark,
    onBackground = TextSlate100,
    surface = SurfaceDark,
    onSurface = TextSlate100,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextSlate400,
    error = ErrorRed,
    onError = Color.White
)

@Composable
fun IyouTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        content = content
    )
}
