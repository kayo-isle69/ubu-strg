package com.ubuntufiles.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.ubuntufiles.app.data.ThemeMode

private val UbuntuOrange = Color(0xFFE95420)
private val UbuntuOrangeDark = Color(0xFFFF7A4A)
private val UbuntuAubergine = Color(0xFF77216F)
private val UbuntuAubergineLight = Color(0xFFD89AD2)

private val LightColors = lightColorScheme(
    primary = UbuntuOrange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBD0),
    onPrimaryContainer = Color(0xFF3A0B00),
    secondary = UbuntuAubergine,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFAD7F4),
    onSecondaryContainer = Color(0xFF2E002B),
    tertiary = Color(0xFF0E8420),
    onTertiary = Color.White,
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF1C1B1F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1C1B1F),
    surfaceVariant = Color(0xFFF0ECEB),
    onSurfaceVariant = Color(0xFF514440),
    outline = Color(0xFF83746F),
    error = Color(0xFFC7162B),
)

private val DarkColors = darkColorScheme(
    primary = UbuntuOrangeDark,
    onPrimary = Color(0xFF5D1800),
    primaryContainer = Color(0xFF842600),
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = UbuntuAubergineLight,
    onSecondary = Color(0xFF470C42),
    secondaryContainer = Color(0xFF5F1858),
    onSecondaryContainer = Color(0xFFFAD7F4),
    tertiary = Color(0xFF6DD57A),
    onTertiary = Color(0xFF00390B),
    background = Color(0xFF141214),
    onBackground = Color(0xFFE8E1E4),
    surface = Color(0xFF1C191C),
    onSurface = Color(0xFFE8E1E4),
    surfaceVariant = Color(0xFF2B262A),
    onSurfaceVariant = Color(0xFFD0C3C8),
    outline = Color(0xFF998C91),
    error = Color(0xFFFFB4AB),
)

@Composable
fun UbuntuFilesTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
