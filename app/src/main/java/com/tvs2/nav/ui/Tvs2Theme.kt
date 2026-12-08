package com.tvs2.nav.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Semantic status & cluster mirror tokens complementing MaterialTheme.colorScheme.
 * Crisp White + Electric Blue light theme with >= 4.5:1 text contrast.
 */
@Immutable
data class Tvs2StatusColors(
    val positive: Color,
    val positiveContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val bezelBg: Color,
    val bezelBorderIdle: Color,
    val bezelBorderActive: Color,
    val hairline: Color,
    val raiderRed: Color,
    val raiderRedContainer: Color,
    val oemCardBg: Color,
)

private val DefaultStatusColors = Tvs2StatusColors(
    positive = Color(0xFF15803D),
    positiveContainer = Color(0xFFDCFCE7),
    warning = Color(0xFFB45309),
    warningContainer = Color(0xFFFEF3C7),
    bezelBg = Color(0xFFFFFFFF),
    bezelBorderIdle = Color(0xFFCBD5E1),
    bezelBorderActive = Color(0xFF0057FF),
    hairline = Color(0xFFE2E8F0),
    raiderRed = Color(0xFFDC2626),
    raiderRedContainer = Color(0xFFFEE2E2),
    oemCardBg = Color(0xFFF8FAFF),
)

val LocalTvs2StatusColors = staticCompositionLocalOf { DefaultStatusColors }

val Tvs2LightColorScheme = lightColorScheme(
    primary = Color(0xFF0057FF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBE7FF),
    onPrimaryContainer = Color(0xFF001D57),
    secondary = Color(0xFF00A3FF),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF003258),
    tertiary = Color(0xFFE11D48),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0B132B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0B132B),
    surfaceVariant = Color(0xFFF1F5FF),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7FAFF),
    surfaceContainer = Color(0xFFF0F5FF),
    surfaceContainerHigh = Color(0xFFE6EEFF),
    surfaceContainerHighest = Color(0xFFD8E4FF),
    outline = Color(0xFF94A3B8),
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

val Tvs2Typography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

object Tvs2ThemeTokens {
    val status: Tvs2StatusColors
        @Composable get() = LocalTvs2StatusColors.current
}

@Composable
fun Tvs2Theme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTvs2StatusColors provides DefaultStatusColors) {
        MaterialTheme(
            colorScheme = Tvs2LightColorScheme,
            typography = Tvs2Typography,
            content = content,
        )
    }
}
