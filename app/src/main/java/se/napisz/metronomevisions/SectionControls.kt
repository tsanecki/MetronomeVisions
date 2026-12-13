package se.napisz.metronomevisions

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SectionManagerScreen(
    song: MetronomeSong,
    activity: ComponentActivity,
    backEnabled: Boolean,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onSectionsChange: (List<SongSection>) -> Unit,
    onEditMetronome: (String) -> Unit,
    onPlaySection: (SongSection) -> Unit,
    onStopMetronome: () -> Unit,
) {
    var editingId by rememberSaveable(song.id) { mutableStateOf<String?>(null) }
    val sections = song.sections
    val cues = rememberSectionCueActions(activity, song, onStopMetronome) { id, cue ->
        onSectionsChange(sections.map { if (it.id == id) it.copy(cue = cue) else it })
    }

    fun moveSection(from: Int, to: Int) {
        if (to !in sections.indices) return
        val updated = sections.toMutableList()
        updated.add(to, updated.removeAt(from))
        onSectionsChange(updated)
    }

    BackHandler(enabled = backEnabled, onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.sections))
                        Text(
                            song.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(R.drawable.ic_section_arrow),
                            contentDescription = stringResource(R.string.section_editor_back),
                            modifier = Modifier.rotate(-90f),
                        )
                    }
                },
                actions = { AddSectionButton(onAdd) },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (sections.isEmpty()) {
                    item {
                        Text(stringResource(R.string.no_sections), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(sections, key = { _, section -> section.id }) { index, section ->
                    SectionRow(
                        section = section,
                        canMoveUp = index > 0,
                        canMoveDown = index < sections.lastIndex,
                        onMoveUp = { moveSection(index, index - 1) },
                        onMoveDown = { moveSection(index, index + 1) },
                        onEdit = { editingId = section.id },
                        onEditMetronome = {
                            cues.stopPreview()
                            onEditMetronome(section.id)
                        },
                        onPlay = {
                            cues.stopPreview()
                            onPlaySection(section)
                        },
                        onRecordCue = { cues.record(section) },
                        onPreviewCue = { cues.preview(section) },
                        isPreviewingCue = cues.previewingId == section.id,
                        onDeleteCue = {
                            if (cues.previewingId == section.id) cues.stopPreview()
                            onSectionsChange(sections.map { if (it.id == section.id) it.copy(cue = null) else it })
                        },
                    )
                }
            }
        }
    }

    sections.find { it.id == editingId }?.let { section ->
        SectionEditorDialog(
            section = section,
            onDismiss = { editingId = null },
            onSave = { name, repeats ->
                onSectionsChange(sections.map {
                    if (it.id == section.id) it.copy(name = name, repeats = repeats) else it
                })
                editingId = null
            },
        )
    }
}

@Composable
private fun AddSectionButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            painterResource(R.drawable.ic_section_add),
            contentDescription = stringResource(R.string.add_section),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun SectionRow(
    section: SongSection,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
    onEditMetronome: () -> Unit,
    onPlay: () -> Unit,
    onRecordCue: () -> Unit,
    onPreviewCue: () -> Unit,
    isPreviewingCue: Boolean,
    onDeleteCue: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(onClickLabel = stringResource(R.string.play_section), role = Role.Button, onClick = onPlay),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = section.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = section.repeats?.let { stringResource(R.string.section_bars, it) }
                        ?: stringResource(R.string.looped_section),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                Icon(
                    painterResource(R.drawable.ic_section_arrow),
                    contentDescription = stringResource(R.string.move_section_up, section.name),
                )
            }
            IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                Icon(
                    painterResource(R.drawable.ic_section_arrow),
                    contentDescription = stringResource(R.string.move_section_down, section.name),
                    modifier = Modifier.rotate(180f),
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    painterResource(R.drawable.ic_section_edit),
                    contentDescription = stringResource(R.string.edit_named_section, section.name),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onEditMetronome, modifier = Modifier.weight(1f, fill = false)) {
                Text(stringResource(R.string.edit_section_metronome))
            }
            if (section.cue == null) {
                IconButton(onClick = onRecordCue) {
                    Icon(
                        painterResource(R.drawable.ic_cue_mic),
                        stringResource(R.string.cue_record, section.name),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                Row {
                    IconButton(onClick = onPreviewCue) {
                        Icon(
                            painterResource(if (isPreviewingCue) R.drawable.ic_stop else R.drawable.ic_play),
                            stringResource(if (isPreviewingCue) R.string.cue_preview_stop else R.string.cue_preview, section.name),
                        )
                    }
                    IconButton(onClick = onDeleteCue) {
                        Icon(
                            painterResource(R.drawable.ic_cue_delete),
                            stringResource(R.string.cue_delete, section.name),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionEditorDialog(
    section: SongSection? = null,
    onDismiss: () -> Unit,
    onSave: (String, Int?) -> Unit,
) {
    var name by rememberSaveable(section?.id) { mutableStateOf(section?.name.orEmpty()) }
    var repeats by rememberSaveable(section?.id) { mutableStateOf((section?.repeats ?: 1).toString()) }
    var looped by rememberSaveable(section?.id) { mutableStateOf(section != null && section.repeats == null) }
    val count = repeats.trim().toIntOrNull()?.takeIf { it > 0 }
    val invalidCount = repeats.isNotBlank() && count == null
    val canSave = name.isNotBlank() && (looped || count != null)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (section == null) R.string.add_section else R.string.edit_section)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.section_name)) },
                    singleLine = true,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = looped, role = Role.Switch, onValueChange = { looped = it }),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.loop_section))
                    Switch(checked = looped, onCheckedChange = null)
                }
                if (!looped) {
                    OutlinedTextField(
                        value = repeats,
                        onValueChange = { repeats = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.section_repeat_count)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = invalidCount,
                        supportingText = if (invalidCount) {
                            { Text(stringResource(R.string.section_repeat_count_error)) }
                        } else {
                            null
                        },
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), if (looped) null else count) },
                enabled = canSave,
            ) { Text(stringResource(R.string.save_section)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
