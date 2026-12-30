package io.github.sehwan03.mediatranscriber.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Windows 앱(theme.rs)과 같은 색 */
object C {
    val Bg = Color(0xFF14161B)
    val Card = Color(0xFF1F232B)
    val Input = Color(0xFF1A1D24)
    val Border = Color(0xFF2E3440)
    val Text = Color(0xFFE8EBF1)
    val Dim = Color(0xFF9AA3B3)
    val Faint = Color(0xFF6B7484)
    val Accent = Color(0xFF3B82F6)
    val AccentLight = Color(0xFF5293F8)
    val Danger = Color(0xFFF87171)
    val Button = Color(0xFF2A303B)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(
        primary = C.Accent, onPrimary = Color.White, background = C.Bg, onBackground = C.Text, surface = C.Bg, onSurface = C.Text,
        onSurfaceVariant = C.Dim, surfaceContainerHigh = C.Card, outline = C.Border, error = C.Danger,
        secondaryContainer = C.Button, onSecondaryContainer = C.Text,
    ),
    content = content,
)
