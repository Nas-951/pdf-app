package com.example.pdfapp.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF539DB6),
    onPrimary = Color.White,
    secondary = Color(0xFFB19DC5),
    onSecondary = Color.White,
    tertiary = Color(0xFFFF5F21),
    onTertiary = Color.White,
    background = Color(0xFFEDE4D5),
    onBackground = Color(0xFF163C32),
    surface = Color(0xFFFFFBF5),
    onSurface = Color(0xFF163C32)
)

@Composable
fun PdfAppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        content = content
    )
}
