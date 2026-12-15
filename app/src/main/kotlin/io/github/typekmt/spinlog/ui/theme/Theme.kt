package io.github.typekmt.spinlog.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SpinGreen = Color(0xFF1ED760)
private val SpinMint = Color(0xFF83F2A8)
private val SpinAmber = Color(0xFFFFB86C)
private val SpinDarkBackground = Color(0xFF0C1012)
private val SpinDarkSurface = Color(0xFF13181B)

private val DarkColorScheme = darkColorScheme(
    primary = SpinGreen,
    onPrimary = Color(0xFF00210B),
    primaryContainer = Color(0xFF064E23),
    onPrimaryContainer = Color(0xFFA7F9BE),
    secondary = SpinMint,
    onSecondary = Color(0xFF042913),
    secondaryContainer = Color(0xFF1A3A26),
    onSecondaryContainer = Color(0xFFC5FAD6),
    tertiary = SpinAmber,
    onTertiary = Color(0xFF331B00),
    tertiaryContainer = Color(0xFF4F3010),
    onTertiaryContainer = Color(0xFFFFDFC0),
    background = SpinDarkBackground,
    onBackground = Color(0xFFF1F5F2),
    surface = SpinDarkSurface,
    onSurface = Color(0xFFF1F5F2),
    surfaceVariant = Color(0xFF1E2529),
    onSurfaceVariant = Color(0xFFAAB5AF),
    surfaceContainerLowest = Color(0xFF090C0E),
    surfaceContainerLow = Color(0xFF13181B),
    surfaceContainer = Color(0xFF192024),
    surfaceContainerHigh = Color(0xFF21292E),
    surfaceContainerHighest = Color(0xFF2B343A),
    outline = Color(0xFF3C4742),
    outlineVariant = Color(0xFF27302C)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF006D32),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9DF8B3),
    onPrimaryContainer = Color(0xFF00210B),
    secondary = Color(0xFF2E6B47),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFF6DA),
    onSecondaryContainer = Color(0xFF082D18),
    tertiary = Color(0xFF995400),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDFC0),
    onTertiaryContainer = Color(0xFF331B00),
    background = Color(0xFFF5F8F6),
    surface = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEEF3F0),
    surfaceContainer = Color(0xFFE6EEEA),
    surfaceContainerHigh = Color(0xFFDBE6E0)
)

private val SpinLogTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.Black,
        fontSize = 38.sp,
        lineHeight = 44.sp,
        letterSpacing = (-0.8).sp
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    )
)

private val SpinLogShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun SpinLogTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val useDark = darkTheme || isSystemInDarkTheme()
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SpinLogTypography,
        shapes = SpinLogShapes,
        content = content
    )
}
