package se.napisz.metronomevisions

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private enum class ProjectDialog {
    LOAD_PROJECTS, SELECT_PROJECT_TO_DELETE, SONGS, NEW_PROJECT, RENAME_PROJECT, DELETE_PROJECT,
    NEW_SONG, RENAME_SONG, DELETE_SONG,
}

@Composable
internal fun ProjectControls(
    projects: List<MetronomeProject>,
    project: MetronomeProject?,
    song: MetronomeSong?,
    files: ProjectFileActions,
    onOpenProject: (MetronomeProject?) -> Unit,
    onCreateProject: (String, String) -> Unit,
    onSaveProject: (MetronomeProject) -> Unit,
    onRenameProject: (String) -> Unit,
    onDeleteProject: (MetronomeProject) -> Unit,
    onSelectSong: (MetronomeSong) -> Unit,
    onAddSong: (String) -> Unit,
    onRenameSong: (String) -> Unit,
    onDeleteSong: () -> Unit,
    onOpenSettings: () -> Unit,
    content: @Composable (toolbar: @Composable () -> Unit) -> Unit,
) {
    var dialog by rememberSaveable { mutableStateOf<ProjectDialog?>(null) }
    val closeMenuDescription = stringResource(R.string.close_menu)
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val sortedProjects = projects.sortedBy { it.name.lowercase() }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    fun closeDrawer(afterClose: () -> Unit = {}) {
        drawerScope.launch {
            drawerState.close()
            afterClose()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                drawerState = drawerState,
                modifier = Modifier.fillMaxSize(),
                drawerShape = RectangleShape,
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                drawerTonalElevation = 0.dp,
                windowInsets = WindowInsets.safeDrawing,
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .widthIn(max = 480.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.main_menu),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        IconButton(
                            onClick = { closeDrawer() },
                            modifier = Modifier.semantics {
                                contentDescription = closeMenuDescription
                            },
                        ) {
                            Text(
                                "×",
                                Modifier.clearAndSetSemantics {},
                                style = MaterialTheme.typography.headlineMedium,
                            )
                        }
                    }
                    DrawerSectionTitle(R.string.projects_menu_title)
                    ProjectMenuItem(R.string.new_project) {
                        closeDrawer { dialog = ProjectDialog.NEW_PROJECT }
                    }
                    ProjectMenuItem(R.string.save_project) {
                        closeDrawer {
                            if (project == null) dialog = ProjectDialog.NEW_PROJECT else onSaveProject(project)
                        }

                    }
                    ProjectMenuItem(R.string.load_project) {
                        closeDrawer { dialog = ProjectDialog.LOAD_PROJECTS }
                    }
                    ProjectMenuItem(
                        R.string.delete_project,
                        enabled = projects.isNotEmpty(),
                        contentColor = MaterialTheme.colorScheme.error,
                    ) {
                        closeDrawer {
                            if (project == null) {
                                dialog = ProjectDialog.SELECT_PROJECT_TO_DELETE
                            } else {
                                pendingDeleteId = project.id
                                dialog = ProjectDialog.DELETE_PROJECT
                            }
                        }
                    }
                    if (project != null) {
                        ProjectMenuItem(R.string.rename_project) {
                            closeDrawer { dialog = ProjectDialog.RENAME_PROJECT }
                        }
                        ProjectMenuItem(R.string.close_project) {
                            closeDrawer { onOpenProject(null) }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        ProjectMenuItem(R.string.export_project) {
                            closeDrawer { files.exportProject(project) }
                        }
                        if (song != null) {
                            ProjectMenuItem(R.string.export_song_wav) {
                                closeDrawer { files.exportSongWav(project, song) }
                            }
                            ProjectMenuItem(R.string.export_song_midi) {
                                closeDrawer { files.exportSongMidi(project, song) }
                            }
                            ProjectMenuItem(R.string.export_song_musescore) {
                                closeDrawer { files.exportSongMuseScore(project, song) }
                            }
                        }
                        ProjectMenuItem(R.string.share_project) {
                            closeDrawer { files.shareProject(project) }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    DrawerSectionTitle(R.string.settings_title) { closeDrawer(onOpenSettings) }
                }
            }
        },
    ) {
        Box(
            modifier = if (drawerState.isOpen) {
                Modifier.clearAndSetSemantics { hideFromAccessibility() }
            } else {
                Modifier
            },
        ) {
            content {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { drawerScope.launch { drawerState.open() } }) {
                        Icon(painterResource(R.drawable.ic_menu), contentDescription = stringResource(R.string.main_menu))
                    }
                    Text(
                        text = stringResource(R.string.metronome_title),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                    if (project == null) {
                        Spacer(Modifier.width(48.dp))
                    } else {
                        TextButton(onClick = { dialog = ProjectDialog.SONGS }) {
                            Text(stringResource(R.string.songs))
                        }
                    }
                }
            }
        }
    }

    when (dialog) {
        ProjectDialog.LOAD_PROJECTS -> PickerDialog(
            title = stringResource(R.string.load_project),
            entries = sortedProjects,
            current = project,
            label = { it.name },
            emptyMessage = stringResource(R.string.no_projects),
            onPick = {
                onOpenProject(it)
                dialog = null
            },
            onDismiss = { dialog = null },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    files.importProject()
                }) {
                    Text(stringResource(R.string.import_project))
                }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) }
            },
        )

        ProjectDialog.SELECT_PROJECT_TO_DELETE -> PickerDialog(
            title = stringResource(R.string.delete_project),
            entries = sortedProjects,
            current = null,
            label = { it.name },
            emptyMessage = stringResource(R.string.no_projects),
            onPick = {
                pendingDeleteId = it.id
                dialog = ProjectDialog.DELETE_PROJECT
            },
            onDismiss = { dialog = null },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) }
            },
        )

        ProjectDialog.SONGS -> if (project != null) {
            PickerDialog(
                title = stringResource(R.string.project_songs, project.name),
                entries = project.songs,
                current = song,
                emptyMessage = stringResource(R.string.no_songs),
                label = { it.name },
                onPick = {
                    onSelectSong(it)
                    dialog = null
                },
                onDismiss = { dialog = null },
                confirmButton = {
                    TextButton(onClick = { dialog = ProjectDialog.NEW_SONG }) {
                        Text(stringResource(R.string.new_song))
                    }
                },
                dismissButton = {
                    if (song != null) {
                        TextButton(onClick = { dialog = ProjectDialog.RENAME_SONG }) {
                            Text(stringResource(R.string.rename_song))
                        }
                    }
                },
                extraContent = {
                    if (song != null) {
                        HorizontalDivider()
                        TextButton(onClick = { dialog = ProjectDialog.DELETE_SONG }) {
                            Text(stringResource(R.string.delete_song), color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
        }

        ProjectDialog.NEW_PROJECT -> {
            val defaultSongName = stringResource(R.string.first_song_name)
            var firstSongName by rememberSaveable { mutableStateOf(defaultSongName) }
            NameDialog(
                title = stringResource(R.string.new_project),
                label = stringResource(R.string.project_name),
                confirmLabel = stringResource(R.string.create_project),
                canConfirm = firstSongName.isNotBlank(),
                onDismiss = { dialog = null },
                onConfirm = {
                    onCreateProject(it, firstSongName.trim())
                    dialog = null
                },
                extraField = {
                    OutlinedTextField(
                        value = firstSongName,
                        onValueChange = { firstSongName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.first_song_label)) },
                        singleLine = true,
                    )
                },
            )
        }

        ProjectDialog.RENAME_PROJECT -> if (project != null) {
            NameDialog(
                title = stringResource(R.string.rename_project),
                label = stringResource(R.string.project_name),
                initialName = project.name,
                confirmLabel = stringResource(R.string.save_name),
                onDismiss = { dialog = null },
                onConfirm = {
                    onRenameProject(it)
                    dialog = null
                },
            )
        }

        ProjectDialog.NEW_SONG -> NameDialog(
            title = stringResource(R.string.new_song),
            label = stringResource(R.string.song_name),
            confirmLabel = stringResource(R.string.add_song),
            onDismiss = { dialog = ProjectDialog.SONGS },
            onConfirm = {
                onAddSong(it)
                dialog = null
            },
        )

        ProjectDialog.RENAME_SONG -> if (song != null) {
            NameDialog(
                title = stringResource(R.string.rename_song),
                label = stringResource(R.string.song_name),
                initialName = song.name,
                confirmLabel = stringResource(R.string.save_name),
                onDismiss = { dialog = ProjectDialog.SONGS },
                onConfirm = {
                    onRenameSong(it)
                    dialog = null
                },
            )
        }

        ProjectDialog.DELETE_PROJECT -> sortedProjects.find { it.id == pendingDeleteId }?.let { toDelete ->
            DeleteConfirmation(
                title = stringResource(R.string.delete_project),
                message = stringResource(R.string.confirm_delete_project, toDelete.name),
                onDismiss = {
                    pendingDeleteId = null
                    dialog = if (project == null) ProjectDialog.SELECT_PROJECT_TO_DELETE else null
                },
                onConfirm = {
                    onDeleteProject(toDelete)
                    pendingDeleteId = null
                    dialog = null
                },
            )
        }

        ProjectDialog.DELETE_SONG -> if (song != null) {
            DeleteConfirmation(
                title = stringResource(R.string.delete_song),
                message = stringResource(R.string.confirm_delete_song, song.name),
                onDismiss = { dialog = ProjectDialog.SONGS },
                onConfirm = {
                    onDeleteSong()
                    dialog = null
                },
            )
        }

        null -> Unit
    }
}

@Composable
private fun DrawerSectionTitle(@StringRes label: Int, onClick: (() -> Unit)? = null) {
    val interaction = if (onClick == null) {
        Modifier.semantics { heading() }
    } else {
        Modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp)
    }
    Box(
        modifier = Modifier.fillMaxWidth().then(interaction).padding(vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ProjectMenuItem(
    @StringRes label: Int,
    enabled: Boolean = true,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        Text(
            text = stringResource(label),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun <T> PickerDialog(
    title: String,
    entries: List<T>,
    current: T?,
    label: (T) -> String,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    emptyMessage: String? = null,
    extraContent: @Composable () -> Unit = {},
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (entries.isEmpty() && emptyMessage != null) Text(emptyMessage)
                entries.forEach { entry ->
                    val isCurrent = entry == current
                    Text(
                        text = label(entry),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .background(
                                if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            )
                            .clickable(role = Role.Button) { onPick(entry) }
                            .semantics { selected = isCurrent }
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                extraContent()
            }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

@Composable
private fun DeleteConfirmation(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.confirm_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun NameDialog(
    title: String,
    label: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    initialName: String = "",
    canConfirm: Boolean = true,
    extraField: @Composable () -> Unit = {},
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(label) },
                    singleLine = true,
                )
                extraField()
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim()) }, enabled = canConfirm && name.isNotBlank()) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
