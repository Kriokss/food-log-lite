package app.foodlog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/** Every color in the app. Change them here. */
object Palette {
    val background = Color(0xFF0F1211)
    val card = Color(0xFF1A1F1D)
    val raised = Color(0xFF262D2A)
    val text = Color(0xFFE8EDEA)
    val muted = Color(0xFF93A19B)
    val accent = Color(0xFF45D3A5)
    val onAccent = Color(0xFF00382A)
    val carbs = Color(0xFFF2B457)
    val protein = Color(0xFF7DA7FF)
    val fat = Color(0xFFFF8F7A)
    val over = Color(0xFFFF7A6B)
    /** Breakfast, lunch, dinner, snacks. */
    val meals = listOf(Color(0xFFFFD75E), Color(0xFF45D3A5), Color(0xFFA78BFA), Color(0xFFEF4444))
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(
        primary = Palette.accent, onPrimary = Palette.onAccent,
        secondaryContainer = Palette.raised, onSecondaryContainer = Palette.accent,
        background = Palette.background, onBackground = Palette.text,
        surface = Palette.background, onSurface = Palette.text, onSurfaceVariant = Palette.muted,
        surfaceContainerLow = Palette.card, surfaceContainer = Palette.card, surfaceContainerHigh = Palette.card,
        surfaceContainerHighest = Palette.raised, outline = Color(0xFF3D4743), outlineVariant = Palette.raised,
        error = Palette.over,
    ),
) {
    // Line spacing follows the text size, so big titles aren't squashed and small notes aren't spread out.
    // Not set in the theme's typography: text fields crash on relative line heights there.
    ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(lineHeight = 1.35.em), content)
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(20.dp), Palette.card) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), content = content)
    }
