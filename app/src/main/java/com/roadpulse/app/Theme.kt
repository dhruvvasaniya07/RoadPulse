package com.roadpulse.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

/** Every colour role of the Stitch design system (light and dark), plus the brand colours. */
class RpColors(
    val primary: Color, val onPrimary: Color, val primaryContainer: Color, val onPrimaryContainer: Color,
    val secondary: Color, val onSecondary: Color, val secondaryContainer: Color, val onSecondaryContainer: Color,
    val tertiary: Color, val onTertiary: Color, val tertiaryContainer: Color, val onTertiaryContainer: Color,
    val error: Color, val onError: Color, val errorContainer: Color, val onErrorContainer: Color,
    val background: Color, val onBackground: Color, val surface: Color, val surfaceDim: Color,
    val surfaceLowest: Color, val surfaceLow: Color, val surfaceContainer: Color, val surfaceHigh: Color, val surfaceHighest: Color,
    val onSurface: Color, val surfaceVariant: Color, val onSurfaceVariant: Color, val outline: Color, val outlineVariant: Color,
    val inverseSurface: Color, val inverseOnSurface: Color, val inversePrimary: Color,
    val warning: Color, val onWarning: Color, val warningContainer: Color, val onWarningContainer: Color,
    val success: Color, val onSuccess: Color, val successContainer: Color, val onSuccessContainer: Color,
    val dark: Boolean,
) {
    companion object {
        val Navy = Color(0xFF1B2A41)
        val Teal = Color(0xFF2C6E63)
        val Amber = Color(0xFFC77A1E)
    }
}

private fun c(hex: Long) = Color(0xFF000000 or hex)

val LightRp = RpColors(
    primary = c(0x05152B), onPrimary = c(0xFFFFFF), primaryContainer = c(0x1B2A41), onPrimaryContainer = c(0x8291AD),
    secondary = c(0x26695E), onSecondary = c(0xFFFFFF), secondaryContainer = c(0xABECDE), onSecondaryContainer = c(0x2B6D62),
    tertiary = c(0x241100), onTertiary = c(0xFFFFFF), tertiaryContainer = c(0x402200), onTertiaryContainer = c(0xCD7F23),
    error = c(0xBA1A1A), onError = c(0xFFFFFF), errorContainer = c(0xFFDAD5), onErrorContainer = c(0x930009),
    background = c(0xF8F9FF), onBackground = c(0x181C21), surface = c(0xF8F9FF), surfaceDim = c(0xD8DAE1),
    surfaceLowest = c(0xFFFFFF), surfaceLow = c(0xF2F3FA), surfaceContainer = c(0xECEEF5), surfaceHigh = c(0xE6E8EF), surfaceHighest = c(0xE0E2E9),
    onSurface = c(0x181C21), surfaceVariant = c(0xE1E2EA), onSurfaceVariant = c(0x44474D), outline = c(0x75777E), outlineVariant = c(0xC5C6CE),
    inverseSurface = c(0x2D3136), inverseOnSurface = c(0xEFF0F8), inversePrimary = c(0xB8C7E5),
    warning = c(0x8B5000), onWarning = c(0xFFFFFF), warningContainer = c(0xFFDCBE), onWarningContainer = c(0x2D1600),
    success = c(0x006C50), onSuccess = c(0xFFFFFF), successContainer = c(0x85F8CB), onSuccessContainer = c(0x002116),
    dark = false,
)

val DarkRp = RpColors(
    primary = c(0xB8C7E5), onPrimary = c(0x223148), primaryContainer = c(0x1B2A41), onPrimaryContainer = c(0x8291AD),
    secondary = c(0x92D3C5), onSecondary = c(0x003730), secondaryContainer = c(0x045349), onSecondaryContainer = c(0x84C5B7),
    tertiary = c(0xFFB871), onTertiary = c(0x4A2800), tertiaryContainer = c(0x402200), onTertiaryContainer = c(0xCD7F23),
    error = c(0xFFB4AB), onError = c(0x690004), errorContainer = c(0x930009), onErrorContainer = c(0xFFDAD5),
    background = c(0x101418), onBackground = c(0xE0E2E9), surface = c(0x101418), surfaceDim = c(0x101418),
    surfaceLowest = c(0x0B0E13), surfaceLow = c(0x181C21), surfaceContainer = c(0x1C2025), surfaceHigh = c(0x272A2F), surfaceHighest = c(0x32353A),
    onSurface = c(0xE0E2E9), surfaceVariant = c(0x44474D), onSurfaceVariant = c(0xC5C6CE), outline = c(0x8F9097), outlineVariant = c(0x44474D),
    inverseSurface = c(0xE0E2E9), inverseOnSurface = c(0x2D3136), inversePrimary = c(0x505F79),
    warning = c(0xFFB871), onWarning = c(0x4A2800), warningContainer = c(0x6A3C00), onWarningContainer = c(0xFFDCBE),
    success = c(0x67DBB0), onSuccess = c(0x003828), successContainer = c(0x00513B), onSuccessContainer = c(0x85F8CB),
    dark = true,
)

val LocalRp = staticCompositionLocalOf { LightRp }
val rp: RpColors @Composable @ReadOnlyComposable get() = LocalRp.current

// ---------------------------------------------------------------- fonts (bundled in res/font, so every phone looks the same)
@OptIn(ExperimentalTextApi::class)
private fun crimson(w: Int) = Font(R.font.crimson_pro, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
@OptIn(ExperimentalTextApi::class)
private fun roboto(w: Int) = Font(R.font.roboto, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val CrimsonPro = FontFamily(crimson(400), crimson(600), crimson(700))
val Roboto = FontFamily(roboto(400), roboto(500), roboto(700))
val PtMono = FontFamily(Font(R.font.pt_mono, FontWeight.Normal))

object RpT {
    private fun serif(size: Int, line: Int, ls: Float, w: Int = 600) =
        TextStyle(fontFamily = CrimsonPro, fontWeight = FontWeight(w), fontSize = size.sp, lineHeight = line.sp, letterSpacing = ls.sp)
    private fun sans(size: Int, line: Int, ls: Float, w: Int) =
        TextStyle(fontFamily = Roboto, fontWeight = FontWeight(w), fontSize = size.sp, lineHeight = line.sp, letterSpacing = ls.sp, fontFeatureSettings = "tnum")

    val displaySm = serif(36, 44, -0.25f)
    val displaySmMobile = serif(32, 40, -0.25f)
    val headlineLg = serif(32, 40, -0.2f)
    val headlineMd = serif(28, 36, -0.15f)
    val headlineSm = serif(24, 32, 0f)
    val titleLg = sans(22, 28, 0f, 500)
    val titleMd = sans(16, 24, 0.15f, 500)
    val titleSm = sans(14, 20, 0.1f, 500)
    val bodyLg = sans(16, 24, 0.25f, 400)
    val bodyMd = sans(14, 20, 0.25f, 400)
    val bodySm = sans(12, 16, 0.4f, 400)
    val labelLg = sans(14, 20, 0.1f, 500)
    val labelMd = sans(12, 16, 0.5f, 500)
    val labelSm = sans(11, 16, 0.5f, 500)
    val monoSm = TextStyle(fontFamily = PtMono, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp)
    /** Big elapsed-time readout on the trip screen. */
    val timer = TextStyle(fontFamily = PtMono, fontWeight = FontWeight.Normal, fontSize = 52.sp, lineHeight = 60.sp, letterSpacing = (-0.5).sp)
}

object RpShape {
    val sm = RoundedCornerShape(4.dp)
    val default = RoundedCornerShape(8.dp)
    val md = RoundedCornerShape(12.dp)
    val lg = RoundedCornerShape(16.dp)
    val xl = RoundedCornerShape(24.dp)
    val dialog = RoundedCornerShape(28.dp)
    val full = RoundedCornerShape(percent = 50)
}

@Composable
fun RoadPulseTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val r = if (dark) DarkRp else LightRp
    val scheme = if (dark) darkColorScheme(
        primary = r.primary, onPrimary = r.onPrimary, primaryContainer = r.primaryContainer, onPrimaryContainer = r.onPrimaryContainer,
        secondary = r.secondary, onSecondary = r.onSecondary, secondaryContainer = r.secondaryContainer, onSecondaryContainer = r.onSecondaryContainer,
        tertiary = r.tertiary, onTertiary = r.onTertiary, tertiaryContainer = r.tertiaryContainer, onTertiaryContainer = r.onTertiaryContainer,
        error = r.error, onError = r.onError, errorContainer = r.errorContainer, onErrorContainer = r.onErrorContainer,
        background = r.background, onBackground = r.onBackground, surface = r.surface, onSurface = r.onSurface,
        surfaceVariant = r.surfaceVariant, onSurfaceVariant = r.onSurfaceVariant, outline = r.outline, outlineVariant = r.outlineVariant,
        inverseSurface = r.inverseSurface, inverseOnSurface = r.inverseOnSurface, inversePrimary = r.inversePrimary,
        surfaceContainerLowest = r.surfaceLowest, surfaceContainerLow = r.surfaceLow, surfaceContainer = r.surfaceContainer,
        surfaceContainerHigh = r.surfaceHigh, surfaceContainerHighest = r.surfaceHighest,
    ) else lightColorScheme(
        primary = r.primary, onPrimary = r.onPrimary, primaryContainer = r.primaryContainer, onPrimaryContainer = r.onPrimaryContainer,
        secondary = r.secondary, onSecondary = r.onSecondary, secondaryContainer = r.secondaryContainer, onSecondaryContainer = r.onSecondaryContainer,
        tertiary = r.tertiary, onTertiary = r.onTertiary, tertiaryContainer = r.tertiaryContainer, onTertiaryContainer = r.onTertiaryContainer,
        error = r.error, onError = r.onError, errorContainer = r.errorContainer, onErrorContainer = r.onErrorContainer,
        background = r.background, onBackground = r.onBackground, surface = r.surface, onSurface = r.onSurface,
        surfaceVariant = r.surfaceVariant, onSurfaceVariant = r.onSurfaceVariant, outline = r.outline, outlineVariant = r.outlineVariant,
        inverseSurface = r.inverseSurface, inverseOnSurface = r.inverseOnSurface, inversePrimary = r.inversePrimary,
        surfaceContainerLowest = r.surfaceLowest, surfaceContainerLow = r.surfaceLow, surfaceContainer = r.surfaceContainer,
        surfaceContainerHigh = r.surfaceHigh, surfaceContainerHighest = r.surfaceHighest,
    )
    val typography = Typography(
        displaySmall = RpT.displaySm, headlineLarge = RpT.headlineLg, headlineMedium = RpT.headlineMd, headlineSmall = RpT.headlineSm,
        titleLarge = RpT.titleLg, titleMedium = RpT.titleMd, titleSmall = RpT.titleSm,
        bodyLarge = RpT.bodyLg, bodyMedium = RpT.bodyMd, bodySmall = RpT.bodySm,
        labelLarge = RpT.labelLg, labelMedium = RpT.labelMd, labelSmall = RpT.labelSm,
    )
    val shapes = Shapes(extraSmall = RpShape.sm, small = RpShape.default, medium = RpShape.md, large = RpShape.lg, extraLarge = RpShape.xl)
    CompositionLocalProvider(LocalRp provides r) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
    }
}
