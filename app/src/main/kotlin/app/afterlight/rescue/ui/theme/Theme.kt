package app.afterlight.rescue.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/*
 * WCAG 2.x contrast ratios, computed with the relative-luminance formula (2026-11-24):
 *   OnBackground #F2F2F2 on Background #0B0D10   17.4:1
 *   Muted #B8C0C8 on Surface / SurfaceHigh         9.7:1 / 8.7:1
 *   Ember #FFB347 on Background / SurfaceHigh     10.9:1 / 9.0:1
 *   OnEmber #1A1000 on Ember (filled buttons)     10.5:1
 *   White on SOS red #C8102E                       5.9:1
 *   Signal #5EE6B5 on Surface                     11.4:1
 *   Outline #6B7783 on Background / SurfaceHigh    4.3:1 / 3.5:1 (non-text UI needs 3:1)
 */
private val Background = Color(0xFF0B0D10)
private val Surface = Color(0xFF14181D)
private val SurfaceHigh = Color(0xFF1C2229)
private val OnBackground = Color(0xFFF2F2F2)
private val Muted = Color(0xFFB8C0C8)
private val Ember = Color(0xFFFFB347)
private val OnEmber = Color(0xFF1A1000)
private val SosRed = Color(0xFFC8102E)
private val Signal = Color(0xFF5EE6B5)
private val Outline = Color(0xFF6B7783)

/** Colours with a meaning. Always paired with text and a symbol, never used alone. */
@Immutable
data class AfterlightColors(
    val sos: Color = SosRed,
    val onSos: Color = Color.White,
    val confirmed: Color = Signal,
    val pending: Color = Muted,
    val accent: Color = Ember,
)

val LocalAfterlightColors = staticCompositionLocalOf { AfterlightColors() }

private val ColorScheme = darkColorScheme(
    background = Background,
    onBackground = OnBackground,
    surface = Surface,
    onSurface = OnBackground,
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = Muted,
    surfaceContainer = Surface,
    surfaceContainerHigh = SurfaceHigh,
    primary = Ember,
    onPrimary = OnEmber,
    secondary = Signal,
    onSecondary = Background,
    secondaryContainer = Color(0xFF3A2A10),
    onSecondaryContainer = Ember,
    surfaceContainerLow = Surface,
    surfaceContainerHighest = SurfaceHigh,
    error = SosRed,
    onError = Color.White,
    outline = Outline,
)

@Composable
fun AfterlightTheme(content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalAfterlightColors provides AfterlightColors()) {
        MaterialTheme(colorScheme = ColorScheme, content = content)
    }
}

object AfterlightTheme {
    val colors: AfterlightColors
        @Composable get() = LocalAfterlightColors.current
}
