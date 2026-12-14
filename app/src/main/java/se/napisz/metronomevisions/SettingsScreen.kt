package se.napisz.metronomevisions

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    settings: PlaybackSettings,
    userClicks: UserClicks,
    updatingClick: Boolean,
    onImportClick: (UserClickSlot, Uri) -> Unit,
    onRemoveClick: (UserClickSlot) -> Unit,
    onSettingsChange: (PlaybackSettings) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(R.drawable.ic_section_arrow),
                            contentDescription = stringResource(R.string.settings_back),
                            modifier = Modifier.rotate(-90f),
                        )
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.settings_playback),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                TransitionOptions(
                    stringResource(R.string.settings_section_transition),
                    settings.sectionTransition,
                ) { onSettingsChange(settings.copy(sectionTransition = it)) }
                HorizontalDivider()
                TransitionOptions(
                    stringResource(R.string.settings_song_transition),
                    settings.songTransition,
                ) { onSettingsChange(settings.copy(songTransition = it)) }
                HorizontalDivider()
                val separationLabel = stringResource(R.string.settings_polyrhythm_separation)
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(separationLabel, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.settings_percentage, settings.polyrhythmSeparation),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Slider(
                        value = settings.polyrhythmSeparation.toFloat(),
                        onValueChange = { onSettingsChange(settings.copy(polyrhythmSeparation = it.roundToInt())) },
                        valueRange = 0f..100f,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = separationLabel },
                    )
                }
                HorizontalDivider()
                UserClickSettings(userClicks, updatingClick, onImportClick, onRemoveClick)
            }
        }
    }
}

@Composable
private fun TransitionOptions(
    title: String,
    timing: TransitionTiming,
    onSelect: (TransitionTiming) -> Unit,
) {
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 4.dp))
        for (option in TransitionTiming.entries) {
            val label = when (option) {
                TransitionTiming.IMMEDIATE -> R.string.transition_immediate
                TransitionTiming.NEXT_BAR -> R.string.transition_next_bar
            }
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected = option == timing, role = Role.RadioButton, onClick = { onSelect(option) }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected = option == timing, onClick = null)
                Text(stringResource(label))
            }
        }
    }
}
