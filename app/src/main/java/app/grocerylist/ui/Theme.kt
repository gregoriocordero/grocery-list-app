package app.grocerylist.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

data class AppColors(
    val background: Color,
    val surface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    /** Fill of selected chips, text fields, tonal buttons and the tour card. */
    val fill: Color,
    /** Sync warnings only; always shown with an icon or text too. */
    val amber: Color,
)

internal val LightTokens = AppColors(
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF111113),
    textSecondary = Color(0xFF6A6A6F),
    fill = Color(0xFFEFEFF2),
    amber = Color(0xFF8A5A00),
)

internal val DarkTokens = AppColors(
    background = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFA1A1A6),
    fill = Color(0xFF2A2A2D),
    amber = Color(0xFFFFB340),
)

private val LocalAppColors = staticCompositionLocalOf { LightTokens }

/** The brand tokens for the current light or dark mode. */
@Composable
fun appColors(): AppColors = LocalAppColors.current

private val AppTypography = Typography().copy(
    headlineMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val tokens = if (dark) DarkTokens else LightTokens
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = tokens.textPrimary,
        onPrimary = tokens.background,
        background = tokens.background,
        onBackground = tokens.textPrimary,
        surface = tokens.surface,
        onSurface = tokens.textPrimary,
        surfaceVariant = tokens.fill,
        onSurfaceVariant = tokens.textSecondary,
        // Dialogs and cards are the surface colour, not the Material tint.
        surfaceContainerLowest = tokens.surface,
        surfaceContainerLow = tokens.surface,
        surfaceContainer = tokens.surface,
        surfaceContainerHigh = tokens.surface,
        surfaceContainerHighest = tokens.surface,
    )
    CompositionLocalProvider(LocalAppColors provides tokens) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography) {
            // Text drawn outside a Scaffold has no surface to take its colour from; without this it is invisible in dark mode.
            CompositionLocalProvider(LocalContentColor provides tokens.textPrimary, content = content)
        }
    }
}
