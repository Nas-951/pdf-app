package com.example.pdfapp.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Identité visuelle Nas PDF PRO : graphite profond et bleu premium.
private val DarkColors = darkColorScheme(
    primary = Color(0xFF4D8DFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF17345F),
    onPrimaryContainer = Color(0xFFDCE8FF),
    secondary = Color(0xFF252D39),
    onSecondary = Color(0xFFF2F5FA),
    tertiary = Color(0xFF78B7D8),
    onTertiary = Color(0xFF071923),
    background = Color(0xFF10151D),
    onBackground = Color(0xFFF1F4F8),
    surface = Color(0xFF171E28),
    onSurface = Color(0xFFF1F4F8),
    surfaceVariant = Color(0xFF202A37),
    onSurfaceVariant = Color(0xFFB7C2D0),
    outline = Color(0xFF465365)
)

@Composable
fun PdfAppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}
