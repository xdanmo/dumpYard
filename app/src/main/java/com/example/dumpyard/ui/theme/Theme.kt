package com.example.dumpyard.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DumpYardDarkScheme = darkColorScheme(
    primary = Ivory,
    onPrimary = Obsidian,
    secondary = Phosphor,
    onSecondary = Obsidian,
    tertiary = PhosphorDim,
    background = Obsidian,
    onBackground = Ivory,
    surface = SurfaceDark,
    onSurface = Ivory,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = MutedSage,
    outline = BorderHairline,
    error = ErrorCoral,
    onError = Obsidian,
)

@Composable
fun DumpYardTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = DumpYardDarkScheme,
        typography = Typography,
        content = content,
    )
}
