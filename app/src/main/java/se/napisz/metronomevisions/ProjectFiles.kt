package se.napisz.metronomevisions

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProjectFileProvider : FileProvider()

internal data class ProjectFileActions(
    val importProject: () -> Unit,
    val exportProject: (MetronomeProject) -> Unit,
    val shareProject: (MetronomeProject) -> Unit,
    val exportSongWav: (MetronomeProject, MetronomeSong) -> Unit,
    val exportSongMidi: (MetronomeProject, MetronomeSong) -> Unit,
    val exportSongMuseScore: (MetronomeProject, MetronomeSong) -> Unit,
)

@Composable
internal fun rememberProjectFileActions(
    findProject: (String) -> MetronomeProject?,
    userClickStore: UserClickStore,
    polyrhythmSeparation: Int,
    onImported: (MetronomeProject) -> Unit,
): ProjectFileActions {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val shareTitle = stringResource(R.string.share_project)
    val scope = rememberCoroutineScope()
    var pendingExportId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSongProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSongId by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun notify(@StringRes message: Int) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun <T> transfer(@StringRes failure: Int, work: suspend () -> T, onResult: (T) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                onResult(withContext(Dispatchers.IO) { work() })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("ProjectFiles", "Project file operation failed", error)
                notify(failure)
            } finally {
                busy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            transfer(R.string.project_import_failed, work = {
                val input = resolver.openInputStream(uri) ?: throw IOException("Cannot read document")
                input.use { ProjectArchive.read(it, context.cacheDir) }
            }) { project ->
                onImported(project)
                notify(R.string.project_imported)
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val project = pendingExportId?.let(findProject)
        pendingExportId = null
        if (uri != null) {
            if (project == null) {
                notify(R.string.project_export_failed)
            } else {
                transfer(R.string.project_export_failed, work = {
                    val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write document")
                    ProjectArchive.write(project, output)
                }) { notify(R.string.project_exported) }
            }
        }
    }

    fun takeSongForExport(): MetronomeSong? {
        val songId = pendingSongId
        val song = pendingSongProjectId?.let(findProject)?.songs?.find { it.id == songId }
        pendingSongProjectId = null
        pendingSongId = null
        return song
    }

    suspend fun exportSongDocument(uri: Uri, extension: String, write: suspend (File) -> Unit) {
        val temporary = File.createTempFile("song-export-", ".$extension", context.cacheDir)
        try {
            write(temporary)
            val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write document")
            output.use { stream -> temporary.inputStream().use { it.copyTo(stream) } }
        } finally {
            temporary.delete()
        }
    }

    val wavLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        val song = takeSongForExport()
        if (uri != null) {
            if (song == null) {
                notify(R.string.song_wav_failed)
            } else {
                val custom = userClickStore.clicks.value
                notify(R.string.song_wav_exporting)
                transfer(R.string.song_wav_failed, work = {
                    val clicks = buildMap {
                        decodeClickSounds(context.applicationContext.resources).forEach { (sound, clip) ->
                            put(sound, clip.prepare(SongWaveExport.SAMPLE_RATE))
                        }
                        custom.prepare(SongWaveExport.SAMPLE_RATE)?.let { put(ClickSound.USER, it) }
                    }
                    exportSongDocument(uri, "wav") {
                        SongWaveExport.write(song, clicks, it, polyrhythmSeparation)
                    }
                }) { notify(R.string.song_wav_exported) }
            }
        }
    }

    // Android can append .rtx for audio/midi. Keep the explicit .mid file name.
    val midiLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val song = takeSongForExport()
        if (uri != null) {
            if (song == null) {
                notify(R.string.song_midi_failed)
            } else {
                notify(R.string.song_midi_exporting)
                transfer(R.string.song_midi_failed, work = {
                    exportSongDocument(uri, "mid") { SongMidiExport.write(song, it) }
                }) { notify(R.string.song_midi_exported) }
            }
        }
    }

    val museScoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val song = takeSongForExport()
        if (uri != null) {
            if (song == null) {
                notify(R.string.song_musescore_failed)
            } else {
                transfer(R.string.song_musescore_failed, work = {
                    exportSongDocument(uri, "mscz") { SongMuseScoreExport.write(song, it) }
                }) { notify(R.string.song_musescore_exported) }
            }
        }
    }

    return ProjectFileActions(
        exportSongWav = { project, song ->
            if (!busy) {
                pendingSongProjectId = project.id
                pendingSongId = song.id
                wavLauncher.launch(SongWaveExport.fileName(project, song))
            }
        },
        exportSongMidi = { project, song ->
            if (!busy) {
                pendingSongProjectId = project.id
                pendingSongId = song.id
                midiLauncher.launch(SongMidiExport.fileName(project, song))
            }
        },
        exportSongMuseScore = { project, song ->
            if (!busy) {
                pendingSongProjectId = project.id
                pendingSongId = song.id
                museScoreLauncher.launch(SongMuseScoreExport.fileName(project, song))
            }
        },
        importProject = { if (!busy) importLauncher.launch(arrayOf("*/*")) },
        exportProject = { project ->
            if (!busy) {
                pendingExportId = project.id
                exportLauncher.launch(ProjectArchive.fileName(project))
            }
        },
        shareProject = { project ->
            transfer(R.string.project_share_failed, work = {
                val directory = File(context.cacheDir, "project_exports/${UUID.randomUUID()}")
                if (!directory.mkdirs()) throw IOException("Cannot create export directory")
                val file = File(directory, ProjectArchive.fileName(project))
                try {
                    ProjectArchive.write(project, file.outputStream())
                    FileProvider.getUriForFile(context, "${context.packageName}.project-files", file)
                } catch (error: Exception) {
                    file.delete()
                    directory.delete()
                    throw error
                }
            }) { uri: Uri ->
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("MVPZ", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(sendIntent, shareTitle))
            }
        },
    )
}
