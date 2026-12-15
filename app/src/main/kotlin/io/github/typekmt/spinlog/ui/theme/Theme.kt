package io.github.typekmt.spinlog.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val SpinGreen = Color(0xFF1ED760)
private val SpinDarkBackground = Color(0xFF0E1113)
private val SpinDarkSurface = Color(0xFF171B1E)

private val DarkColorScheme = darkColorScheme(
    primary = SpinGreen,
    onPrimary = Color(0xFF00210B),
    primaryContainer = Color(0xFF005323),
    onPrimaryContainer = Color(0xFF9DF8B3),
    secondary = Color(0xFFB5CCB8),
    background = SpinDarkBackground,
    surface = SpinDarkSurface,
    surfaceVariant = Color(0xFF22282C),
    onBackground = Color(0xFFF1F4F2),
    onSurface = Color(0xFFF1F4F2)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF006D32),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9DF8B3),
    onPrimaryContainer = Color(0xFF00210B)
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
        content = content
    )
}
