package se.napisz.metronomevisions

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SongPlaybackHeading(
    songName: String,
    section: SongSection?,
    upcoming: SongSection?,
    flashUpcoming: Boolean,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(songName, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (section != null) {
            SectionNavigation(section.name, onPrevious, onNext)
            if (upcoming != null) {
                key(upcoming.id) { UpcomingSection(upcoming, flashUpcoming) }
            }
        }
    }
}

@Composable
internal fun SectionNavigation(title: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionStepButton(stringResource(R.string.previous_section), onPrevious, rotation = 180f)
        Text(
            text = title,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        SectionStepButton(stringResource(R.string.next_section), onNext)
    }
}

@Composable
private fun SectionStepButton(label: String, onClick: (() -> Unit)?, rotation: Float = 0f) {
    IconButton(onClick = { onClick?.invoke() }, enabled = onClick != null) {
        Icon(painterResource(R.drawable.ic_section_next), label, Modifier.rotate(rotation))
    }
}

@Composable
private fun UpcomingSection(section: SongSection, flash: Boolean) {
    val pulse = if (flash) {
        rememberInfiniteTransition(label = "Next section").animateFloat(
            initialValue = 1f,
            targetValue = 0.15f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "Next section opacity",
        )
    } else {
        null
    }
    Text(
        text = stringResource(R.string.upcoming_section, section.name),
        modifier = Modifier.graphicsLayer { alpha = pulse?.value ?: 1f },
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
