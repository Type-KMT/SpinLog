package io.github.typekmt.spinlog.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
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

// The listening archive uses ink, paper and a warm bookmark, not Spotify brand colors.
private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF86D5C3),
    onPrimary = Color(0xFF07352F),
    primaryContainer = Color(0xFF204E49),
    onPrimaryContainer = Color(0xFFE1FAEE),
    secondary = Color(0xFFACC7D9),
    onSecondary = Color(0xFF16333F),
    secondaryContainer = Color(0xFF2E4752),
    onSecondaryContainer = Color(0xFFDCEBF2),
    tertiary = Color(0xFFFFE48C),
    onTertiary = Color(0xFF392D04),
    tertiaryContainer = Color(0xFF58471D),
    onTertiaryContainer = Color(0xFFFFEDAD),
    background = Color(0xFF101D21),
    onBackground = Color(0xFFF6F3E8),
    surface = Color(0xFF101D21),
    onSurface = Color(0xFFF6F3E8),
    surfaceVariant = Color(0xFF293C42),
    onSurfaceVariant = Color(0xFFC0CDD0),
    surfaceContainerLowest = Color(0xFF0B181B),
    surfaceContainerLow = Color(0xFF17282D),
    surfaceContainer = Color(0xFF203238),
    surfaceContainerHigh = Color(0xFF293C42),
    surfaceContainerHighest = Color(0xFF344850),
    outline = Color(0xFF9AAEB2),
    outlineVariant = Color(0xFF526770),
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF075B50),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFECE2),
    onPrimaryContainer = Color(0xFF06362F),
    secondary = Color(0xFF315F73),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9EAF1),
    onSecondaryContainer = Color(0xFF193846),
    tertiary = Color(0xFF735514),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE48C),
    onTertiaryContainer = Color(0xFF392D04),
    background = Color(0xFFF7F6F0),
    onBackground = Color(0xFF142B30),
    surface = Color(0xFFF7F6F0),
    onSurface = Color(0xFF142B30),
    surfaceVariant = Color(0xFFE7EBE6),
    onSurfaceVariant = Color(0xFF3C5357),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBFAF4),
    surfaceContainer = Color(0xFFEFEFE8),
    surfaceContainerHigh = Color(0xFFE6EAE5),
    surfaceContainerHighest = Color(0xFFDBE4DF),
    outline = Color(0xFF637B7D),
    outlineVariant = Color(0xFFB8C9C6),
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
        fontSize = 18.sp,
        lineHeight = 25.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpinLogTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val useDark = darkTheme
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = SpinLogTypography,
        shapes = SpinLogShapes,
        content = content
    )
}
