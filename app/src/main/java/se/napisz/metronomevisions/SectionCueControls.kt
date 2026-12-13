package se.napisz.metronomevisions

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout

internal data class SectionCueActions(
    val record: (SongSection) -> Unit,
    val preview: (SongSection) -> Unit,
    val stopPreview: () -> Unit,
    val previewingId: String?,
)

@Composable
internal fun rememberSectionCueActions(
    activity: ComponentActivity,
    song: MetronomeSong,
    onStopMetronome: () -> Unit,
    onSave: (String, SectionCue) -> Unit,
): SectionCueActions {
    val songId = song.id
    val saveRecording by rememberUpdatedState(onSave)
    var recording by remember(songId) { mutableStateOf<SongSection?>(null) }
    var previewing by remember(songId) { mutableStateOf<SongSection?>(null) }
    var permissionSectionId by rememberSaveable(songId) { mutableStateOf<String?>(null) }
    var showRationale by remember(songId) { mutableStateOf(false) }
    var showPermissionSettings by remember(songId) { mutableStateOf(false) }
    val permission = Manifest.permission.RECORD_AUDIO

    fun startRecording(section: SongSection) {
        previewing = null
        onStopMetronome()
        recording = section
    }

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val section = song.sections.find { it.id == permissionSectionId }
        permissionSectionId = null
        if (granted && section != null) {
            startRecording(section)
        } else if (!granted && !activity.shouldShowRequestPermissionRationale(permission)) {
            showPermissionSettings = true
        }
    }

    DisposableEffect(activity, songId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                recording = null
                previewing = null
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    previewing?.let { section ->
        LaunchedEffect(section.id) {
            try {
                withTimeout(8_000) { previewSectionCue(checkNotNull(section.cue)) }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                Toast.makeText(activity, R.string.cue_preview_failed, Toast.LENGTH_SHORT).show()
            } catch (error: CancellationException) {
                throw error
            } catch (_: RuntimeException) {
                Toast.makeText(activity, R.string.cue_preview_failed, Toast.LENGTH_SHORT).show()
            }
            previewing = null
        }
    }

    recording?.let { section ->
        val finish = remember(section.id) { AtomicBoolean(false) }
        var finishing by remember(section.id) { mutableStateOf(false) }
        LaunchedEffect(section.id) {
            val cue = try {
                recordSectionCue(activity, finish::get)
            } catch (error: CancellationException) {
                throw error
            } catch (_: RuntimeException) {
                Toast.makeText(activity, R.string.cue_record_failed, Toast.LENGTH_SHORT).show()
                recording = null
                return@LaunchedEffect
            }
            if (cue != null) saveRecording(section.id, cue)
            else Toast.makeText(activity, R.string.cue_no_voice, Toast.LENGTH_SHORT).show()
            recording = null
        }
        AlertDialog(
            onDismissRequest = { recording = null },
            icon = {
                val recordingColor = MaterialTheme.colorScheme.error
                Box(
                    modifier = Modifier.size(88.dp).background(recordingColor.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_cue_mic),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = recordingColor,
                    )
                }
            },
            title = {
                Text(
                    stringResource(if (finishing) R.string.cue_saving else R.string.cue_recording),
                    textAlign = TextAlign.Center,
                )
            },
            text = {
                Text(
                    stringResource(R.string.cue_record_hint, section.name, CUE_MAX_SECONDS),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                ) {
                    FilledTonalIconButton(
                        onClick = { recording = null },
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_cue_delete), stringResource(R.string.cue_discard))
                    }
                    FilledIconButton(
                        enabled = !finishing,
                        onClick = {
                            finish.set(true)
                            finishing = true
                        },
                        modifier = Modifier.size(56.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Icon(painterResource(R.drawable.ic_stop), stringResource(R.string.cue_save))
                    }
                }
            },
        )
    }

    if (showRationale || showPermissionSettings) {
        AlertDialog(
            onDismissRequest = {
                showRationale = false
                showPermissionSettings = false
                permissionSectionId = null
            },
            title = { Text(stringResource(R.string.cue_mic_permission)) },
            text = { Text(stringResource(R.string.cue_permission_explanation)) },
            confirmButton = {
                if (showRationale) {
                    TextButton(onClick = {
                        showRationale = false
                        request.launch(permission)
                    }) { Text(stringResource(R.string.cue_allow_mic)) }
                } else {
                    TextButton(onClick = {
                        showPermissionSettings = false
                        activity.startActivity(Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", activity.packageName, null),
                        ))
                    }) { Text(stringResource(R.string.settings_title)) }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showRationale = false
                    showPermissionSettings = false
                    permissionSectionId = null
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    return SectionCueActions(
        record = { section ->
            if (ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED) {
                startRecording(section)
            } else {
                permissionSectionId = section.id
                if (activity.shouldShowRequestPermissionRationale(permission)) showRationale = true
                else request.launch(permission)
            }
        },
        preview = { section ->
            if (previewing?.id == section.id) {
                previewing = null
            } else {
                onStopMetronome()
                previewing = section
            }
        },
        stopPreview = { previewing = null },
        previewingId = previewing?.id,
    )
}
