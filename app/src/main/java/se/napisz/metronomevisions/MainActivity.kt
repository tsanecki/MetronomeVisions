package se.napisz.metronomevisions

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import se.napisz.metronomevisions.ui.theme.MetronomeVisionsTheme
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import android.graphics.Color as AndroidColor

private val MeterDropdownWidth = 88.dp

private data class MetronomePlayback(val beats: StateFlow<BeatFrame?>, val startBar: Long)

private val SectionSetupSaver = Saver<MetronomeSetup?, String>(
    save = { it?.let(ProjectJson::encodeSetup)?.toString() },
    restore = { ProjectJson.decodeSetup(JSONObject(it)) },
)

class MainActivity : ComponentActivity() {
    private lateinit var audioManager: AudioManager
    private lateinit var metronomeAudio: MetronomeAudio
    private var playback by mutableStateOf<MetronomePlayback?>(null)
    private val hasPlayback: Boolean get() = playback != null
    private var isPaused by mutableStateOf(false)
    private var playbackError by mutableStateOf(false)
    private var hasAudioFocus = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change < 0 && hasPlayback) stopPlayback()
    }
    private val focusRequest by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
        } else {
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(getColor(R.color.cyber_tempo_background)),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        audioManager = getSystemService(AudioManager::class.java)
        val userClickStore = UserClickStore(this)
        metronomeAudio = MetronomeAudio(audioManager, resources, userClickStore)
        volumeControlStream = AudioManager.STREAM_MUSIC
        val projectStore = ProjectStore(this)
        val standaloneStore = StandaloneSettingsStore(this)
        val playbackSettingsStore = PlaybackSettingsStore(this)
        setContent {
            val userClicks by userClickStore.clicks.collectAsState()
            var updatingClick by remember { mutableStateOf(false) }
            var playbackSettings by remember { mutableStateOf(playbackSettingsStore.load()) }
            var showSettings by rememberSaveable { mutableStateOf(false) }
            var standalone by remember { mutableStateOf(standaloneStore.load()) }
            var projects by remember { mutableStateOf(projectStore.load()) }
            var projectId by rememberSaveable { mutableStateOf<String?>(null) }
            var songId by rememberSaveable { mutableStateOf<String?>(null) }

            val project = projects.find { it.id == projectId }
            val activePlayback = playback
            val audiblePosition = activePlayback?.let { playing ->
                key(playing) {
                    val beat = playing.beats.collectAsState()
                    val position by remember(beat) {
                        derivedStateOf { beat.value?.let { it.songId to it.barIndex } }
                    }
                    position
                }
            }
            val audibleSongId = audiblePosition?.first
            val audibleBar = audiblePosition?.second
            LaunchedEffect(audibleSongId) {
                if (audibleSongId != null && playback === activePlayback) songId = audibleSongId
            }
            val currentSongId = audibleSongId ?: songId
            val songIndex = project?.songs?.indexOfFirst { it.id == currentSongId }?.coerceAtLeast(0) ?: 0
            val song = project?.songs?.getOrNull(songIndex)
            val sections = song?.sections.orEmpty()
            var editingSectionId by rememberSaveable(projectId, song?.id) {
                mutableStateOf(sections.firstOrNull()?.id)
            }
            val timeline = remember(sections) { SectionTimeline(sections) }
            val playingPosition = activePlayback?.let { timeline.positionAt(audibleBar ?: it.startBar) }
            val section = playingPosition?.current ?: sections.find { it.id == editingSectionId }
            val sectionIndex = sections.indexOfFirst { it.id == section?.id }
            val setup = section?.setup ?: sections.firstOrNull()?.setup ?: song?.setup ?: standalone
            val sectionPager = rememberPagerState { if (song == null) 1 else 2 }
            val canOpenSections = song != null
            var showSectionsHint by rememberSaveable(projectId) { mutableStateOf(projectId != null) }
            LaunchedEffect(projectId, canOpenSections, sectionPager.currentPage) {
                if (showSectionsHint && canOpenSections) {
                    if (sectionPager.currentPage == 0) delay(4_000)
                    showSectionsHint = false
                }
            }
            val scope = rememberCoroutineScope()
            var addingSectionFrom by rememberSaveable(song?.id, stateSaver = SectionSetupSaver) {
                mutableStateOf<MetronomeSetup?>(null)
            }

            fun updateUserClick(errorMessage: Int, update: () -> Unit) {
                if (updatingClick) return
                updatingClick = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { update() }
                        stopPlayback()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        Toast.makeText(this@MainActivity, errorMessage, Toast.LENGTH_SHORT).show()
                    } finally {
                        updatingClick = false
                    }
                }
            }

            fun showMetronome() {
                scope.launch { sectionPager.animateScrollToPage(0) }
            }

            fun saveProject(updated: MetronomeProject) {
                projectStore.save(updated)
                val index = projects.indexOfFirst { it.id == updated.id }
                projects = if (index == -1) {
                    projects + updated
                } else {
                    projects.toMutableList().apply { set(index, updated) }
                }
            }

            fun openProject(selected: MetronomeProject?) {
                if (projectId == selected?.id) return
                stopPlayback()
                playbackError = false
                projectId = selected?.id
                songId = selected?.songs?.firstOrNull()?.id
            }

            fun transitionTo(destination: PlaybackStart?, timing: TransitionTiming) {
                when {
                    isPaused && destination != null -> play(destination.plan, destination.barIndex, initiallyPaused = true)
                    timing == TransitionTiming.NEXT_BAR -> metronomeAudio.transitionAtNextBar(destination)
                    destination == null -> stopPlayback()
                    else -> play(destination.plan, destination.barIndex)
                }
            }

            fun selectSong(selected: MetronomeSong, timing: TransitionTiming = playbackSettings.songTransition) {
                if (currentSongId == selected.id) return
                playbackError = false
                if (!hasPlayback || isPaused || timing == TransitionTiming.IMMEDIATE) songId = selected.id
                if (hasPlayback) transitionTo(PlaybackStart(selected.playbackPlan()), timing)
            }

            fun replaceSong(selected: MetronomeSong) {
                checkNotNull(project)
                saveProject(project.copy(songs = project.songs.map {
                    if (it.id == selected.id) selected else it
                }))
            }

            fun selectSection(selected: SongSection, start: Boolean) {
                val currentSong = checkNotNull(song)
                val startBar = timeline.startBarAt(sections.indexOf(selected))
                when {
                    isPaused && start -> play(currentSong.playbackPlan(), startBar)
                    hasPlayback -> {
                        playbackError = false
                        transitionTo(PlaybackStart(currentSong.playbackPlan(), startBar), playbackSettings.sectionTransition)
                    }
                    start -> startPlayback(currentSong.playbackPlan(), startBar)
                }
            }

            fun endLoop() {
                val currentSong = checkNotNull(song)
                val destination = if (sections.size > 1) {
                    val nextIndex = (sectionIndex + 1) % sections.size
                    PlaybackStart(currentSong.playbackPlan(), timeline.startBarAt(nextIndex))
                } else {
                    null
                }
                transitionTo(destination, playbackSettings.sectionTransition)
            }

            fun updateSections(updated: List<SongSection>) {
                val updatedSong = checkNotNull(song).copy(sections = updated)
                replaceSong(updatedSong)
                if (!hasPlayback) return

                val sameStructure = sections.size == updated.size && sections.indices.all {
                    sections[it].id == updated[it].id && sections[it].repeats == updated[it].repeats
                }
                if (!sameStructure) {
                    val index = updated.indexOfFirst { it.id == section?.id }
                    play(updatedSong.playbackPlan(), SectionTimeline(updated).startBarAt(index), initiallyPaused = isPaused)
                } else {
                    metronomeAudio.update(updatedSong.playbackPlan())
                }
            }

            fun updateSetup(updated: MetronomeSetup) {
                if (updated == setup) return
                if (song != null) {
                    val updatedSong = if (section == null) {
                        if (sections.isNotEmpty()) return
                        song.copy(setup = updated)
                    } else {
                        song.copy(sections = sections.map {
                            if (it.id == section.id) it.copy(setup = updated) else it
                        })
                    }
                    replaceSong(updatedSong)
                    if (hasPlayback) metronomeAudio.update(updatedSong.playbackPlan())
                } else {
                    standalone = updated
                    standaloneStore.save(updated)
                    if (hasPlayback) metronomeAudio.update(updated.audioSettings())
                }
            }

            val files = rememberProjectFileActions(
                findProject = { id -> projects.find { it.id == id } },
                onImported = { imported ->
                    saveProject(imported)
                    openProject(imported)
                },
            )

            MetronomeVisionsTheme {
                if (showSettings) {
                    SettingsScreen(
                        settings = playbackSettings,
                        userClicks = userClicks,
                        updatingClick = updatingClick,
                        onImportClick = { slot, uri ->
                            updateUserClick(R.string.user_sound_import_failed) { userClickStore.importClick(slot, uri) }
                        },
                        onRemoveClick = { slot ->
                            updateUserClick(R.string.user_sound_remove_failed) { userClickStore.remove(slot) }
                        },
                        onSettingsChange = {
                            playbackSettings = it
                            playbackSettingsStore.save(it)
                        },
                        onBack = { showSettings = false },
                    )
                    return@MetronomeVisionsTheme
                }
                ProjectControls(
                    projects = projects,
                    project = project,
                    song = song,
                    files = files,
                    onOpenProject = ::openProject,
                    onCreateProject = { name, firstSongName ->
                        val firstSong = MetronomeSong(UUID.randomUUID().toString(), firstSongName, setup)
                        val created = MetronomeProject(UUID.randomUUID().toString(), name, listOf(firstSong))
                        saveProject(created)
                        openProject(created)
                    },
                    onSaveProject = {
                        saveProject(it)
                        Toast.makeText(this, R.string.project_saved, Toast.LENGTH_SHORT).show()
                    },
                    onRenameProject = { name -> project?.let { saveProject(it.copy(name = name)) } },
                    onDeleteProject = { deleted ->
                        if (projectId == deleted.id) openProject(null)
                        projectStore.delete(deleted.id)
                        projects = projects.filterNot { it.id == deleted.id }
                    },
                    onSelectSong = { selectSong(it) },
                    onAddSong = { name ->
                        if (project != null) {
                            val added = MetronomeSong(UUID.randomUUID().toString(), name, MetronomeSetup())
                            saveProject(project.copy(songs = project.songs + added))
                            selectSong(added, TransitionTiming.IMMEDIATE)
                        }
                    },
                    onRenameSong = { name -> song?.let { replaceSong(it.copy(name = name)) } },
                    onDeleteSong = {
                        if (project != null && song != null) {
                            val remaining = project.songs.filterNot { it.id == song.id }
                            saveProject(project.copy(songs = remaining))
                            if (remaining.isEmpty()) {
                                songId = null
                                stopPlayback()
                                playbackError = false
                            } else {
                                selectSong(remaining[songIndex.coerceAtMost(remaining.lastIndex)], TransitionTiming.IMMEDIATE)
                            }
                        }
                    },
                    onOpenSettings = { showSettings = true },
                ) { toolbar ->
                    HorizontalPager(state = sectionPager, modifier = Modifier.fillMaxSize()) { page ->
                        if (page == 1 && song != null) {
                            SectionManagerScreen(
                                song = song,
                                activity = this@MainActivity,
                                backEnabled = sectionPager.currentPage == 1,
                                onBack = ::showMetronome,
                                onAdd = { addingSectionFrom = setup },
                                onSectionsChange = ::updateSections,
                                onStopMetronome = ::stopPlayback,
                                onPlaySection = { selected ->
                                    selectSection(selected, start = true)
                                    showMetronome()
                                },
                                onEditMetronome = { sectionId ->
                                    stopPlayback()
                                    editingSectionId = sectionId
                                    showMetronome()
                                },
                            )
                        } else {
                            MetronomeScreen(
                                setup = setup,
                                songName = song?.name,
                                showSectionsHint = showSectionsHint && canOpenSections,
                                firstSectionName = sections.firstOrNull()?.name,
                                editingSectionName = section?.name,
                                playingSection = playingPosition?.current,
                                upcomingSection = if (playingPosition != null && sections.size > 1) {
                                    sections[(sectionIndex + 1) % sections.size]
                                } else {
                                    null
                                },
                                flashUpcomingSection = playingPosition?.upcoming != null && audibleBar != null && !isPaused,
                                onPreviousSection = sections.getOrNull(sectionIndex - 1)?.let { previous ->
                                    { selectSection(previous, start = false) }
                                },
                                onNextSection = sections.getOrNull(sectionIndex + 1)?.let { next ->
                                    { selectSection(next, start = false) }
                                },
                                onFinishSectionEdit = { editingSectionId = null },
                                onEndLoop = if (!isPaused && section != null && hasPlayback && section.repeats == null) {
                                    ::endLoop
                                } else {
                                    null
                                },
                                projectName = project?.name,
                                isPaused = isPaused,
                                onStopProject = if (song != null && hasPlayback) {
                                    {
                                        songId = song.id
                                        editingSectionId = null
                                        stopPlayback()
                                    }
                                } else {
                                    null
                                },
                                playback = activePlayback?.beats,
                                playbackError = playbackError,
                                projectControls = toolbar,
                                onBpmChange = { updateSetup(setup.copy(bpm = it)) },
                                onTempoNoteChange = { updateSetup(setup.copy(tempoNote = it)) },
                                onSoundChange = { updateSetup(setup.copy(sound = it)) },
                                userSoundAvailable = userClicks.available,
                                onBeatsPerBarChange = { count ->
                                    updateSetup(setup.copy(rhythm = List(count) { setup.rhythm.getOrNull(it) ?: Beat.REGULAR }))
                                },
                                onBeatClick = { position ->
                                    updateSetup(setup.copy(rhythm = setup.rhythm.mapIndexed { index, beat ->
                                        if (index == position) beat.next() else beat
                                    }))
                                },
                                onNoteValueChange = { updateSetup(setup.copy(noteValue = it)) },
                                onPreviousSong = project?.songs?.getOrNull(songIndex - 1)?.let { previous ->
                                    { selectSong(previous) }
                                },
                                onNextSong = project?.songs?.getOrNull(songIndex + 1)?.let { next ->
                                    { selectSong(next) }
                                },
                                onPlaybackToggle = {
                                    when {
                                        isPaused -> resumePlayback()
                                        hasPlayback && song != null -> pausePlayback()
                                        hasPlayback -> stopPlayback()
                                        else -> startPlayback(
                                            song?.playbackPlan() ?: setup.audioSettings(),
                                            timeline.startBarAt(sectionIndex),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
                val newSectionSetup = addingSectionFrom
                if (newSectionSetup != null && song != null) {
                    SectionEditorDialog(
                        onDismiss = { addingSectionFrom = null },
                        onSave = { name, repeats ->
                            val section = SongSection(UUID.randomUUID().toString(), name, repeats, newSectionSetup)
                            updateSections(song.sections + section)
                            addingSectionFrom = null
                        },
                    )
                }
            }
        }
    }

    private fun startPlayback(plan: PlaybackPlan, startBar: Long) {
        hasAudioFocus = requestFocus() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        playbackError = !hasAudioFocus
        if (!hasAudioFocus) return

        play(plan, startBar)
    }

    private fun play(plan: PlaybackPlan, startBar: Long = 0L, initiallyPaused: Boolean = false) {
        val beats = metronomeAudio.start(PlaybackStart(plan, startBar), initiallyPaused) { failed ->
            stopPlayback()
            playbackError = failed
        }
        isPaused = initiallyPaused
        playback = MetronomePlayback(beats, startBar)
    }

    private fun pausePlayback() {
        metronomeAudio.pause()
        isPaused = true
    }

    private fun resumePlayback() {
        metronomeAudio.resume()
        isPaused = false
    }

    private fun stopPlayback() {
        metronomeAudio.stop()
        playback = null
        isPaused = false
        if (hasAudioFocus) {
            hasAudioFocus = false
            abandonFocus()
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.requestAudioFocus(checkNotNull(focusRequest))
        } else {
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.abandonAudioFocusRequest(checkNotNull(focusRequest))
        } else {
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    override fun onStop() {
        stopPlayback()
        super.onStop()
    }

    override fun onDestroy() {
        metronomeAudio.close()
        super.onDestroy()
    }
}

@Composable
private fun MetronomeScreen(
    setup: MetronomeSetup,
    songName: String? = null,
    showSectionsHint: Boolean = false,
    firstSectionName: String? = null,
    editingSectionName: String? = null,
    playingSection: SongSection? = null,
    upcomingSection: SongSection? = null,
    flashUpcomingSection: Boolean = false,
    onPreviousSection: (() -> Unit)? = null,
    onNextSection: (() -> Unit)? = null,
    onEndLoop: (() -> Unit)? = null,
    onFinishSectionEdit: () -> Unit = {},
    projectName: String? = null,
    playback: StateFlow<BeatFrame?>?,
    isPaused: Boolean = false,
    onStopProject: (() -> Unit)? = null,
    playbackError: Boolean,
    projectControls: (@Composable () -> Unit)? = null,
    onBpmChange: (Int) -> Unit,
    onTempoNoteChange: (NoteValue) -> Unit,
    onSoundChange: (ClickSound) -> Unit,
    userSoundAvailable: Boolean = false,
    onBeatsPerBarChange: (Int) -> Unit,
    onBeatClick: (Int) -> Unit,
    onNoteValueChange: (NoteValue) -> Unit,
    onPreviousSong: (() -> Unit)? = null,
    onNextSong: (() -> Unit)? = null,
    onPlaybackToggle: () -> Unit,
) {
    val isPlaying = playback != null
    val emptyProject = projectName != null && songName == null
    val (transportIcon, transportLabel) = when {
        isPaused -> R.drawable.ic_play to R.string.resume_metronome
        onStopProject != null -> R.drawable.ic_pause to R.string.pause_metronome
        isPlaying -> R.drawable.ic_stop to R.string.stop_metronome
        else -> R.drawable.ic_play to R.string.start_metronome
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (playbackError) {
                        Text(stringResource(R.string.audio_error), color = MaterialTheme.colorScheme.error)
                    }
                    AnimatedVisibility(visible = showSectionsHint) {
                        SectionsSwipeHint()
                    }
                    if (onEndLoop != null) {
                        FilledTonalButton(
                            onClick = onEndLoop,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        ) {
                            Text(stringResource(R.string.end_loop))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (songName != null) {
                            SongNavigationButton("‹", stringResource(R.string.previous_song), onPreviousSong)
                        }
                        val transportDescription = stringResource(transportLabel)
                        Button(
                            onClick = onPlaybackToggle,
                            enabled = !emptyProject,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp)
                                .semantics { contentDescription = transportDescription },
                        ) {
                            Icon(
                                painter = painterResource(transportIcon),
                                contentDescription = null,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        if (onStopProject != null) {
                            val stopDescription = stringResource(R.string.stop_metronome)
                            FilledTonalButton(
                                onClick = onStopProject,
                                modifier = Modifier.weight(1f).heightIn(min = 56.dp)
                                    .semantics { contentDescription = stopDescription },
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_stop),
                                    contentDescription = null,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                        if (songName != null) {
                            SongNavigationButton("›", stringResource(R.string.next_song), onNextSong)
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (projectControls == null) {
                        Text(stringResource(R.string.metronome_title), style = MaterialTheme.typography.headlineMedium)
                    } else {
                        projectControls()
                    }
                    projectName?.let {
                        Text(it, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    }
                }
                if (emptyProject) {
                    Text(
                        stringResource(R.string.no_songs),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    return@Column
                }
                if (!isPlaying && firstSectionName != null && editingSectionName == null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        songName?.let {
                            Text(it, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                        }
                        Text(
                            firstSectionName,
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                        )
                    }
                    return@Column
                }
                if (!isPlaying && editingSectionName != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.editing_section_metronome, editingSectionName),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                        )
                        TextButton(onClick = onFinishSectionEdit) {
                            Text(stringResource(R.string.finish_section_edit))
                        }
                    }
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    TempoControl(
                        setup.bpm,
                        setup.tempoNote,
                        setup.sound,
                        onBpmChange,
                        onTempoNoteChange,
                        onSoundChange,
                        userSoundAvailable,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                if (playback == null) {
                    songName?.let {
                        Text(it, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    }
                    MeterControl(setup.rhythm.size, setup.noteValue, onBeatsPerBarChange, onNoteValueChange)
                    RhythmStaff(setup.rhythm, setup.noteValue, onBeatClick)
                } else {
                    key(playback) {
                        val playedBeat by playback.collectAsState()
                        songName?.let {
                            SongPlaybackHeading(
                                it,
                                playingSection,
                                upcomingSection,
                                flashUpcomingSection,
                                onPreviousSection,
                                onNextSection,
                            )
                        }
                        MetronomeRing(playedBeat?.beatsPerBar ?: setup.rhythm.size, playedBeat)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionsSwipeHint() {
    val arrowsOffset by rememberInfiniteTransition(label = "Section swipe hint").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
        label = "Arrow offset",
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "<<<",
            modifier = Modifier
                .graphicsLayer { translationX = -6.dp.toPx() * arrowsOffset }
                .clearAndSetSemantics {},
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(R.string.sections_swipe_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun SongNavigationButton(arrow: String, description: String, onClick: (() -> Unit)?) {
    FilledTonalButton(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        modifier = Modifier.size(56.dp).semantics { contentDescription = description },
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(arrow, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
private fun TempoControl(
    bpm: Int,
    tempoNote: NoteValue,
    sound: ClickSound,
    onBpmChange: (Int) -> Unit,
    onTempoNoteChange: (NoteValue) -> Unit,
    onSoundChange: (ClickSound) -> Unit,
    userSoundAvailable: Boolean,
    modifier: Modifier = Modifier,
) {
    val decreaseLabel = stringResource(R.string.decrease_bpm)
    val increaseLabel = stringResource(R.string.increase_bpm)
    val tempoLabel = stringResource(R.string.tempo)
    val tempoNoteName = stringResource(
        when (tempoNote) {
            NoteValue.WHOLE -> R.string.note_whole_name
            NoteValue.HALF -> R.string.note_half_name
            NoteValue.QUARTER -> R.string.note_quarter_name
            NoteValue.EIGHTH -> R.string.note_eighth_name
            NoteValue.SIXTEENTH -> R.string.note_sixteenth_name
        },
    )
    val tempoNoteLabel = stringResource(R.string.tempo_note, tempoNoteName)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { onTempoNoteChange(tempoNote.next()) },
                modifier = Modifier.semantics { contentDescription = tempoNoteLabel },
            ) {
                TempoNoteGlyph(tempoNote)
            }
            Text("=", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.bpm_value, bpm), style = MaterialTheme.typography.headlineLarge)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = { onBpmChange(bpm - 1) },
                enabled = bpm > MIN_BPM,
                modifier = Modifier.size(48.dp).semantics { contentDescription = decreaseLabel },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("−", Modifier.clearAndSetSemantics {})
            }
            Slider(
                value = bpm.toFloat(),
                onValueChange = { onBpmChange(it.roundToInt()) },
                valueRange = MIN_BPM.toFloat()..MAX_BPM.toFloat(),
                colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.secondary),
                modifier = Modifier.weight(1f).semantics { contentDescription = tempoLabel },
            )
            FilledTonalButton(
                onClick = { onBpmChange(bpm + 1) },
                enabled = bpm < MAX_BPM,
                modifier = Modifier.size(48.dp).semantics { contentDescription = increaseLabel },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("+", Modifier.clearAndSetSemantics {})
            }
            ClickSoundPicker(sound, userSoundAvailable, onSoundChange)
        }
    }
}

@Composable
private fun MeterControl(
    beatsPerBar: Int,
    noteValue: NoteValue,
    onBeatsPerBarChange: (Int) -> Unit,
    onNoteValueChange: (NoteValue) -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MeterDropdown(
            description = stringResource(R.string.beats_per_bar, beatsPerBar),
            options = BEATS_PER_BAR,
            value = beatsPerBar,
            optionNumber = { it },
            onSelect = onBeatsPerBarChange,
        )
        HorizontalDivider(
            modifier = Modifier.width(56.dp),
            thickness = 2.dp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MeterDropdown(
            description = stringResource(R.string.note_value, noteValue.denominator),
            options = NoteValue.meterValues,
            value = noteValue,
            optionNumber = { it.denominator },
            onSelect = onNoteValueChange,
        )
    }
}

@Composable
private fun <T> MeterDropdown(
    description: String,
    options: Iterable<T>,
    value: T,
    optionNumber: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(modifier = Modifier.width(MeterDropdownWidth)) {
        FilledTonalButton(
            onClick = { expanded = true },
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = description },
        ) {
            Text(
                text = optionNumber(value).toString(),
                modifier = Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.titleMedium,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(MeterDropdownWidth),
            containerColor = colors.surface,
        ) {
            options.forEach { option ->
                val isSelected = option == value
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optionNumber(option).toString(),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                    },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                    modifier = Modifier
                        .background(if (isSelected) colors.secondary else Color.Transparent)
                        .semantics { selected = isSelected },
                )
            }
        }
    }
}

@Preview
@Composable
private fun MetronomePreview() {
    MetronomeVisionsTheme {
        MetronomeScreen(
            setup = MetronomeSetup(),
            playback = null,
            playbackError = false,
            onBpmChange = {},
            onTempoNoteChange = {},
            onSoundChange = {},
            onBeatsPerBarChange = {},
            onBeatClick = {},
            onNoteValueChange = {},
            onPlaybackToggle = {},
        )
    }
}
