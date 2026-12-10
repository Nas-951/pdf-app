package com.example.pdfapp.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Palette sombre avec notre identité Orange 2026
private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF5F21),      // Orange 2026 (Bouton +, accents)
    onPrimary = Color(0xFFFFFFFF),    // Texte blanc sur l'orange
    secondary = Color(0xFF2C2C2C),    // Gris foncé pour les cartes
    onSecondary = Color(0xFFFFFFFF),  // Texte blanc sur les cartes
    tertiary = Color(0xFF539DB6),     // Un bleu doux pour contraster (ou notre ancien orange)
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFF121212),   // Fond noir/gris très foncé
    onBackground = Color(0xFFFFFFFF), // Texte blanc
    surface = Color(0xFF1E1E1E),      // Fond des surfaces
    onSurface = Color(0xFFFFFFFF)
)

@Composable
fun PdfAppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}
