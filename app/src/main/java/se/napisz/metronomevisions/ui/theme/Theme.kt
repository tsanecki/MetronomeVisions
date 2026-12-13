package se.napisz.metronomevisions.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import se.napisz.metronomevisions.R

private fun cyberTempoColors(background: Color) = darkColorScheme(
    primary = NeonMint,
    onPrimary = background,
    secondary = GraphiteSlate,
    onSecondary = StarlightText,
    secondaryContainer = GraphiteSlate,
    onSecondaryContainer = StarlightText,
    tertiary = HotCoral,
    onTertiary = background,
    background = background,
    onBackground = StarlightText,
    surface = MidnightSurface,
    onSurface = StarlightText,
    onSurfaceVariant = StarlightText.copy(alpha = 0.75f),
    surfaceTint = Color.Transparent,
    surfaceContainer = MidnightSurface,
    error = HotCoral,
    onError = background,
)

@Composable
fun MetronomeVisionsTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = cyberTempoColors(colorResource(R.color.cyber_tempo_background)),
        typography = Typography,
        content = content,
    )
}
