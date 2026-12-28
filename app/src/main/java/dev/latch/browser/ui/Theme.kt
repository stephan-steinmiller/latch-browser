package dev.latch.browser.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.latch.browser.data.Prefs

private val LatchLight = lightColorScheme(
    primary = Color(0xFF8E3F63), onPrimary = Color.White, primaryContainer = Color(0xFFFFD8E6), onPrimaryContainer = Color(0xFF3A0020),
    secondary = Color(0xFF735760), onSecondary = Color.White, secondaryContainer = Color(0xFFFFD9E2), onSecondaryContainer = Color(0xFF2A151D),
    tertiary = Color(0xFF7C5635), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFDCC2), onTertiaryContainer = Color(0xFF2E1500),
    background = Color(0xFFFFF8F8), onBackground = Color(0xFF22191C), surface = Color(0xFFFFF8F8), onSurface = Color(0xFF22191C),
    surfaceVariant = Color(0xFFF2DDE2), onSurfaceVariant = Color(0xFF514347), outline = Color(0xFF837377), outlineVariant = Color(0xFFD5C2C6),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFF0F3), surfaceContainer = Color(0xFFFAEAED),
    surfaceContainerHigh = Color(0xFFF4E4E7), surfaceContainerHighest = Color(0xFFEEDEE2),
)

private val LatchDark = darkColorScheme(
    primary = Color(0xFFFFB0CD), onPrimary = Color(0xFF561D3A), primaryContainer = Color(0xFF722751), onPrimaryContainer = Color(0xFFFFD8E6),
    secondary = Color(0xFFE2BDC7), onSecondary = Color(0xFF422931), secondaryContainer = Color(0xFF5A3F48), onSecondaryContainer = Color(0xFFFFD9E2),
    tertiary = Color(0xFFEFBD94), onTertiary = Color(0xFF48290B), tertiaryContainer = Color(0xFF623F20), onTertiaryContainer = Color(0xFFFFDCC2),
    background = Color(0xFF191114), onBackground = Color(0xFFEFDFE2), surface = Color(0xFF191114), onSurface = Color(0xFFEFDFE2),
    surfaceVariant = Color(0xFF514347), onSurfaceVariant = Color(0xFFD5C2C6), outline = Color(0xFF9E8C91), outlineVariant = Color(0xFF514347),
    surfaceContainerLowest = Color(0xFF130C0E), surfaceContainerLow = Color(0xFF22191C), surfaceContainer = Color(0xFF261D20),
    surfaceContainerHigh = Color(0xFF31282A), surfaceContainerHighest = Color(0xFF3C3235),
)

/** True-black variant for OLED screens. Keeps accents, flattens every surface to black/near-black. */
private fun ColorScheme.oled() = copy(
    background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF070707), surfaceContainer = Color(0xFF0E0E0E),
    surfaceContainerHigh = Color(0xFF161616), surfaceContainerHighest = Color(0xFF1F1F1F), surfaceBright = Color(0xFF262626),
    surfaceVariant = Color(0xFF1A1A1A),
)

/** Theme studio accents. Index 0 means “Latch rose”, the built-in look. */
val ThemeAccents = listOf(
    Color(0xFF8E3F63), Color(0xFF2F6B5F), Color(0xFF3D5A96), Color(0xFF8A5A2B),
    Color(0xFF6B4E8E), Color(0xFF2F7D6E), Color(0xFF9A4A3C), Color(0xFF4D6B2F),
)

fun arkAccent(index: Int): Color? = ThemeAccents.getOrNull(index - 1)

fun arkCustomAccent(): Color? = if (Prefs.accentCustom == 0L) null else runCatching { Color(Prefs.accentCustom.toInt()) }.getOrNull()

private fun accentNow(): Color? = if (Prefs.accentColor == -1) arkCustomAccent() else arkAccent(Prefs.accentColor)

/** Corner roundness slider: every card, sheet and pill follows it. */
fun latchCorner(dp: Dp): Dp = dp * Prefs.cornerScale.coerceIn(0.4f, 1.6f)

private fun Color.mix(other: Color, t: Float) = copy(alpha = t.coerceIn(0f, 1f)).compositeOver(other)

private fun ColorScheme.withAccent(accent: Color, dark: Boolean): ColorScheme {
    val primary = if (dark) accent.mix(Color.White, 0.28f) else accent
    val onPrimary = if (primary.luminance() > 0.5f) Color(0xFF1A1114) else Color.White
    val container = if (dark) accent.mix(Color.Black, 0.55f) else accent.mix(Color.White, 0.82f)
    val onContainer = if (container.luminance() > 0.5f) Color(0xFF1A1114) else Color.White
    val secondaryContainer = if (dark) accent.mix(surface, 0.32f) else accent.mix(Color.White, 0.88f)
    val onSecondaryContainer = if (secondaryContainer.luminance() > 0.5f) Color(0xFF1A1114) else Color.White
    return copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = container,
        onPrimaryContainer = onContainer,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = if (dark) accent.mix(Color.White, 0.42f) else accent.mix(Color.Black, 0.25f),
    )
}

@Composable
fun isAppDark(): Boolean = when {
    Prefs.themeMode == 1 -> false
    Prefs.themeMode == 2 -> true
    else -> isSystemInDarkTheme()
}

private val base = Typography()
// One compact, consistent type scale. Material's defaults run from 57sp to 11sp; the biggest steps are
// pulled in so headings, sheets and cards sit at the same visual weight as body text, and the UI scale
// setting moves everything together instead of only the oversized headers.
private val LatchType = Typography(
    displayLarge = base.displayLarge.copy(fontSize = 44.sp, lineHeight = 50.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.0).sp),
    displayMedium = base.displayMedium.copy(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.7).sp),
    displaySmall = base.displaySmall.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineLarge = base.headlineLarge.copy(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineMedium = base.headlineMedium.copy(fontSize = 23.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    headlineSmall = base.headlineSmall.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = base.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = base.labelLarge.copy(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = base.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = base.labelSmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
)

/** Shared chrome sizes so the bars, buttons and icons keep one rhythm instead of drifting per screen. */
val LatchBarHeight = 64.dp
val LatchSwitcherFooter = 64.dp

const val UI_SCALE_MIN = 0.6f
const val UI_SCALE_MAX = 1.4f
const val TEXT_SCALE_MIN = 0.7f
const val TEXT_SCALE_MAX = 1.6f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LatchTheme(content: @Composable () -> Unit) {
    val dark = isAppDark()
    val ctx = LocalContext.current
    var scheme = when {
        Prefs.dynamicColor && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> LatchDark
        else -> LatchLight
    }
    accentNow()?.let { scheme = scheme.withAccent(it, dark) }
    if (dark && Prefs.oled) scheme = scheme.oled()
    // Latch's own text and layout scale independently of the system: text size moves fontScale, display size
    // moves density (padding, bars, cards). Website text is Gecko's, and still follows page zoom.
    val base = LocalDensity.current
    val textScale = Prefs.uiTextScale.coerceIn(TEXT_SCALE_MIN, TEXT_SCALE_MAX)
    val displayScale = Prefs.uiScale.coerceIn(UI_SCALE_MIN, UI_SCALE_MAX)
    val scaled = remember(base, textScale, displayScale) {
        Density(
            density = base.density * displayScale,
            fontScale = (base.fontScale * textScale).coerceAtMost(2f),
        )
    }
    CompositionLocalProvider(LocalDensity provides scaled) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            typography = LatchType,
            content = content,
        )
    }
}
