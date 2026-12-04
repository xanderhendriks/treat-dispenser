package com.nxsolutions.treatdispenser.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Slate = Color(0xFF3F5B7C)
private val SlateLight = Color(0xFFA8C0DC)

private val LightColors = lightColorScheme(primary = Slate)
private val DarkColors = darkColorScheme(primary = SlateLight)

@Composable
fun DispenserTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
