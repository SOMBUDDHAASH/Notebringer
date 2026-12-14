package com.notebringer.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val FallbackLightColorScheme = lightColorScheme(
    primary = InkIndigoPrimary,
    onPrimary = InkIndigoOnPrimary,
    primaryContainer = InkIndigoContainer,
    onPrimaryContainer = InkIndigoOnContainer,
    secondary = InkTealSecondary,
    background = LightBackground,
    surface = LightSurface,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh
)

private val FallbackDarkColorScheme = darkColorScheme(
    primary = InkIndigoDarkPrimary,
    onPrimary = InkIndigoDarkOnPrimary,
    primaryContainer = InkIndigoDarkContainer,
    onPrimaryContainer = InkIndigoDarkOnContainer,
    secondary = InkTealDarkSecondary,
    background = AmoledBlack,
    surface = AmoledBlack,
    surfaceContainerLowest = AmoledSurfaceContainerLowest,
    surfaceContainerLow = AmoledSurfaceContainerLow,
    surfaceContainer = AmoledSurfaceContainer,
    surfaceContainerHigh = AmoledSurfaceContainerHigh,
    surfaceContainerHighest = AmoledSurfaceContainerHighest
)

@Composable
fun NotebringerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    amoledDark: Boolean = true,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val baseScheme: ColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> FallbackDarkColorScheme
        else -> FallbackLightColorScheme
    }

    val finalScheme = if (darkTheme && amoledDark) {
        baseScheme.copy(
            background = AmoledBlack,
            surface = AmoledBlack,
            surfaceContainerLowest = AmoledSurfaceContainerLowest,
            surfaceContainerLow = AmoledSurfaceContainerLow,
            surfaceContainer = AmoledSurfaceContainer,
            surfaceContainerHigh = AmoledSurfaceContainerHigh,
            surfaceContainerHighest = AmoledSurfaceContainerHighest,
            outlineVariant = Color(0xFF282833)
        )
    } else {
        baseScheme
    }

    MaterialTheme(
        colorScheme = finalScheme,
        typography = NotebringerTypography,
        content = content
    )
}
