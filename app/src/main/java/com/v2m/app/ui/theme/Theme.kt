package com.v2m.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.sp
import com.v2m.app.domain.ThemeMode

private val TealLight = Color(0xFF00796B)
private val TealLightContainer = Color(0xFFCFF3EC)
private val OnTealLightContainer = Color(0xFF002A24)

private val TealDark = Color(0xFF4DD0BE)
private val TealDarkContainer = Color(0xFF0F4C44)
private val OnTealDarkContainer = Color(0xFFCFF3EC)

private val LightColorScheme = lightColorScheme(
    primary = TealLight,
    onPrimary = Color.White,
    primaryContainer = TealLightContainer,
    onPrimaryContainer = OnTealLightContainer,
    secondary = Color(0xFF4B6360),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE7E5),
    onSecondaryContainer = Color(0xFF1A2C2A),
    background = Color(0xFFF7F9F8),
    onBackground = Color(0xFF161C1B),
    surface = Color(0xFFF7F9F8),
    onSurface = Color(0xFF161C1B),
    surfaceVariant = Color(0xFFE7ECEB),
    onSurfaceVariant = Color(0xFF4A5654),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F5F4),
    surfaceContainer = Color(0xFFECF1F0),
    surfaceContainerHigh = Color(0xFFE5ECEA),
    outline = Color(0xFF788583),
    outlineVariant = Color(0xFFC9D2D0),
    error = Color(0xFFBA1A1A)
)

private val DarkColorScheme = darkColorScheme(
    primary = TealDark,
    onPrimary = Color(0xFF003730),
    primaryContainer = TealDarkContainer,
    onPrimaryContainer = OnTealDarkContainer,
    secondary = Color(0xFFB0CCC8),
    onSecondary = Color(0xFF1D3532),
    secondaryContainer = Color(0xFF2B413E),
    onSecondaryContainer = Color(0xFFD5E9E5),
    background = Color(0xFF0F1413),
    onBackground = Color(0xFFE1E6E5),
    surface = Color(0xFF0F1413),
    onSurface = Color(0xFFE1E6E5),
    surfaceVariant = Color(0xFF252D2C),
    onSurfaceVariant = Color(0xFFA8B4B2),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF161C1B),
    surfaceContainer = Color(0xFF1C2322),
    surfaceContainerHigh = Color(0xFF232B2A),
    outline = Color(0xFF758280),
    outlineVariant = Color(0xFF333D3B),
    error = Color(0xFFFFB4AB)
)

private val V2mTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun V2MTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = when {
        useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = V2mTypography,
        content = content
    )
}
