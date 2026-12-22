package app.essen.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.essen.core.meta.Risk
import app.essen.platform.ThemeMode

private val Light = lightColorScheme(
    primary = Color(0xFF1E5B4F), onPrimary = Color.White,
    primaryContainer = Color(0xFFD5EDE4), onPrimaryContainer = Color(0xFF0B2E27),
    secondary = Color(0xFF52625D), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4EAE7), onSecondaryContainer = Color(0xFF1C2623),
    tertiary = Color(0xFFA35F23), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBE3CC), onTertiaryContainer = Color(0xFF3A1E05),
    background = Color(0xFFF6F5F1), onBackground = Color(0xFF1A1C1B),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF1A1C1B),
    surfaceVariant = Color(0xFFEFEDE7), onSurfaceVariant = Color(0xFF5D615E),
    surfaceContainer = Color(0xFFF1F0EB), surfaceContainerHigh = Color(0xFFEBEAE4), surfaceContainerLow = Color(0xFFFAF9F6),
    surfaceContainerLowest = Color.White, surfaceContainerHighest = Color(0xFFE5E3DC),
    outline = Color(0xFFCFCCC3), outlineVariant = Color(0xFFE3E0D8),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF86D3BC), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF1C4A40), onPrimaryContainer = Color(0xFFCFF0E4),
    secondary = Color(0xFFB7C9C2), onSecondary = Color(0xFF22332E),
    secondaryContainer = Color(0xFF2C3A36), onSecondaryContainer = Color(0xFFD3E5DE),
    tertiary = Color(0xFFF2B985), onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF5E3A14), onTertiaryContainer = Color(0xFFFFDCBE),
    background = Color(0xFF101312), onBackground = Color(0xFFE2E3E0),
    surface = Color(0xFF171B1A), onSurface = Color(0xFFE2E3E0),
    surfaceVariant = Color(0xFF232826), onSurfaceVariant = Color(0xFFB9BFBB),
    surfaceContainer = Color(0xFF1B201E), surfaceContainerHigh = Color(0xFF222826), surfaceContainerLow = Color(0xFF151918),
    surfaceContainerLowest = Color(0xFF0C0F0E), surfaceContainerHighest = Color(0xFF2B312F),
    outline = Color(0xFF3E4542), outlineVariant = Color(0xFF2E3432),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

@Immutable
data class RiskColors(val high: Color, val medium: Color, val low: Color, val info: Color, val good: Color) {
    fun of(r: Risk) = when (r) { Risk.HIGH -> high; Risk.MEDIUM -> medium; Risk.LOW -> low; Risk.INFO -> info }
}

private val LightRisk = RiskColors(Color(0xFFC2410C), Color(0xFFA16207), Color(0xFF2B5FC7), Color(0xFF6B716E), Color(0xFF1E7A4F))
private val DarkRisk = RiskColors(Color(0xFFFF9A6B), Color(0xFFF2C46B), Color(0xFF9DB8FF), Color(0xFFA3AAA6), Color(0xFF7EDBA8))

val LocalRisk = staticCompositionLocalOf { LightRisk }

private val type = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

val Mono = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp)

@Composable
fun EssenTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    CompositionLocalProvider(LocalRisk provides if (dark) DarkRisk else LightRisk) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = type, shapes = shapes, content = content)
    }
}
