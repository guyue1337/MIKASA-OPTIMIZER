package com.mikasa.optimizer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Extended Windows palette. Material's ColorScheme cannot carry every token
 * used by the desktop CSS (panel gradients, HUD lines, sakura accents), so the
 * full token set is exposed through a CompositionLocal.
 */
@Immutable
data class MikasaPalette(
    val isDark: Boolean,
    val bg0: Color,
    val bg1: Color,
    val bg2: Color,
    val panel: Color,
    val panel2: Color,
    val panelSolid: Color,
    val line: Color,
    val lineStrong: Color,
    val text0: Color,
    val text1: Color,
    val text2: Color,
    val text3: Color,
    val blue: Color,
    val blueBright: Color,
    val violet: Color,
    val cyan: Color,
    val green: Color,
    val amber: Color,
    val red: Color,
    val pink: Color,
)

private val DarkPalette = MikasaPalette(
    isDark = true,
    bg0 = WinBg0,
    bg1 = WinBg1,
    bg2 = WinBg2,
    panel = WinPanel,
    panel2 = WinPanel2,
    panelSolid = DeepNavy,
    line = WinLine,
    lineStrong = WinLineStrong,
    text0 = WinText0,
    text1 = WinText1,
    text2 = WinText2,
    text3 = WinText3,
    blue = WinBlue,
    blueBright = WinBlueBright,
    violet = WinViolet,
    cyan = SoftCyan,
    green = Mint,
    amber = WarningOrange,
    red = ErrorRose,
    pink = WinPink,
)

private val LightPalette = MikasaPalette(
    isDark = false,
    bg0 = LightBg0,
    bg1 = LightBg1,
    bg2 = LightBg2,
    panel = Color(0xD6FFFFFF),
    panel2 = Color(0xEBF7FAFF),
    panelSolid = Color.White,
    line = LightLine,
    lineStrong = LightLineStrong,
    text0 = LightText0,
    text1 = LightText1,
    text2 = LightText2,
    text3 = LightText3,
    blue = LightPrimary,
    blueBright = WinBlue,
    violet = Color(0xFF7A5CF0),
    cyan = Color(0xFF0E9BB5),
    green = Color(0xFF1F9D63),
    amber = Color(0xFFB7791F),
    red = Color(0xFFC2384E),
    pink = Color(0xFFD6538F),
)

val LocalMikasaPalette = staticCompositionLocalOf { DarkPalette }

object Mikasa {
    val palette: MikasaPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalMikasaPalette.current
}

private val DarkColors = darkColorScheme(
    primary = WinBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0x2E6D8CFF),
    onPrimaryContainer = WinText0,
    secondary = SoftCyan,
    onSecondary = WinBg0,
    secondaryContainer = Color(0x2443D9FF),
    onSecondaryContainer = Color(0xFFC8F4FF),
    tertiary = WinViolet,
    onTertiary = Color.White,
    tertiaryContainer = Color(0x269B5CFF),
    onTertiaryContainer = Color(0xFFE3D4FF),
    background = WinBg0,
    onBackground = WinText0,
    surface = WinBg2,
    onSurface = WinText0,
    surfaceVariant = ElevatedNavy,
    onSurfaceVariant = WinText2,
    outline = WinLineStrong,
    outlineVariant = WinLine,
    error = ErrorRose,
    onError = Color.White,
    errorContainer = Color(0x24F87171),
    onErrorContainer = Color(0xFFFCA5A5),
    surfaceContainer = Color(0xFF0A1120),
    surfaceContainerHigh = Color(0xFF0E172B),
    surfaceContainerHighest = Color(0xFF121D35),
    surfaceContainerLow = Color(0xFF080E1C),
    surfaceContainerLowest = Color(0xFF050A14),
)

private val LightColors = lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4EAFF),
    onPrimaryContainer = Color(0xFF22347A),
    secondary = Color(0xFF0E7C93),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDF6FA),
    onSecondaryContainer = Color(0xFF0B5A6B),
    tertiary = Color(0xFF7A5CF0),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE6FF),
    onTertiaryContainer = Color(0xFF3C2A8A),
    background = LightBg0,
    onBackground = LightText0,
    surface = LightBg2,
    onSurface = LightText0,
    surfaceVariant = LightBg1,
    onSurfaceVariant = LightText2,
    outline = LightLineStrong,
    outlineVariant = LightLine,
    error = Color(0xFFC2384E),
    onError = Color.White,
    surfaceContainer = Color(0xFFF3F7FE),
    surfaceContainerHigh = Color(0xFFF7FAFF),
    surfaceContainerHighest = Color.White,
    surfaceContainerLow = Color(0xFFEDF2FA),
    surfaceContainerLowest = Color.White,
)

private val MikasaTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.4.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.3.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = 0.35.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.2.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.15.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.25.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.3.sp,
    ),
)

private val MikasaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

@Composable
fun MikasaTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    CompositionLocalProvider(LocalMikasaPalette provides palette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = MikasaTypography,
            shapes = MikasaShapes,
            content = content,
        )
    }
}
