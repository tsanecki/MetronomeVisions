package se.napisz.metronomevisions

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Rect
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.StringRes
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class ProjectWorkflowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = instrumentation.targetContext
    private val projectName = "Próba ${UUID.randomUUID().toString().take(6)}"

    private lateinit var originalStandalone: MetronomeSetup
    private lateinit var originalPlaybackSettings: PlaybackSettings

    @Before
    fun resetStandaloneSettings() {
        val store = StandaloneSettingsStore(context)
        originalStandalone = store.load()
        store.save(MetronomeSetup())
        val playbackStore = PlaybackSettingsStore(context)
        originalPlaybackSettings = playbackStore.load()
        playbackStore.save(PlaybackSettings())
    }

    @After
    fun removeTestProject() {
        val store = ProjectStore(context)
        store.load().find { it.name == projectName }?.let { store.delete(it.id) }
        StandaloneSettingsStore(context).save(originalStandalone)
        PlaybackSettingsStore(context).save(originalPlaybackSettings)
    }

    @Test
    fun namedSongsKeepTheirOwnSettingsWhenSwitchingAndReopeningAProject() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitNode(str(R.string.main_menu))
            awaitAbsent(str(R.string.songs))
            tap(str(R.string.main_menu))
            tap(str(R.string.new_project))
            setText(0, projectName)
            setText(1, "Intro")
            tap(str(R.string.create_project))

            awaitNode(projectName)
            awaitNode("Intro")
            tap(str(R.string.tempo_note, str(R.string.note_quarter_name)))
            awaitNode(str(R.string.tempo_note, str(R.string.note_eighth_name)))
            tap(str(R.string.increase_bpm))
            awaitNode(str(R.string.bpm_value, 121))
            tap(str(R.string.note_value, 4))
            tap("8")
            awaitNode(str(R.string.note_value, 8))
            tap(str(R.string.rhythm_beat_position, 1))
            tap(str(R.string.main_menu))
            tap(str(R.string.save_project))

            tap(str(R.string.songs))
            tap(str(R.string.new_song))
            setText(0, "Finał")
            tap(str(R.string.add_song))
            awaitNode("Finał")
            awaitNode(str(R.string.bpm_value, 120))

            tap(str(R.string.previous_song))
            awaitNode("Intro")
            awaitNode(str(R.string.bpm_value, 121))

            tap(str(R.string.start_metronome))
            awaitNode(str(R.string.metronome_visualization))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val beatPrefix = str(R.string.visualization_beat, 0, 0).substringBefore("0")
                await("numer uderzenia") {
                    findNode(str(R.string.metronome_visualization))?.stateDescription?.takeIf {
                        it.toString().startsWith(beatPrefix)
                    }
                }
            }
            tap(str(R.string.next_song))
            awaitNode("Finał")
            awaitNode(str(R.string.metronome_visualization))
            tap(str(R.string.stop_metronome))
            awaitNode(str(R.string.start_metronome))

            tap(str(R.string.main_menu))
            tap(str(R.string.close_project))
            awaitAbsent(str(R.string.songs))
            awaitNode(str(R.string.bpm_value, 120))

            tap(str(R.string.main_menu))
            tap(str(R.string.load_project))
            tap(projectName)
            awaitNode("Intro")
            awaitNode(str(R.string.bpm_value, 121))
            awaitNode(str(R.string.note_value, 8))
            awaitNode(str(R.string.tempo_note, str(R.string.note_eighth_name)))
        }

        val project = ProjectStore(context).load().single { it.name == projectName }
        assertEquals(listOf("Intro", "Finał"), project.songs.map { it.name })
        assertEquals(
            MetronomeSetup(121, NoteValue.EIGHTH, List(4) { Beat.REGULAR }, NoteValue.EIGHTH),
            project.songs.first().setup,
        )
        assertEquals(MetronomeSetup(), project.songs.last().setup)
    }

    @Test
    fun deletionRequiresConfirmationAndAllowsAnEmptyProject() {
        ActivityScenario.launch(MainActivity::class.java).use {
            tap(str(R.string.main_menu))
            tap(str(R.string.new_project))
            setText(0, projectName)
            setText(1, "Do usunięcia")
            tap(str(R.string.create_project))
            awaitNode("Do usunięcia")

            tap(str(R.string.songs))
            tap(str(R.string.delete_song))
            tap(str(R.string.cancel))
            awaitNode("Do usunięcia")
            tap(str(R.string.delete_song))
            tap(str(R.string.confirm_delete))
            awaitNode(str(R.string.no_songs))
            val store = ProjectStore(context)
            assertTrue(store.load().single { it.name == projectName }.songs.isEmpty())

            tap(str(R.string.main_menu))
            tap(str(R.string.delete_project))
            tap(str(R.string.cancel))
            awaitNode(projectName)
            tap(str(R.string.main_menu))
            tap(str(R.string.delete_project))
            tap(str(R.string.confirm_delete))
            awaitAbsent(str(R.string.songs))
            assertTrue(store.load().none { it.name == projectName })
        }
    }

    @Test
    fun sectionsCanBeCreatedReorderedEditedAndPlayed() {
        val store = ProjectStore(context)
        val song = MetronomeSong(UUID.randomUUID().toString(), "Próba sekcji", MetronomeSetup())
        store.save(MetronomeProject(UUID.randomUUID().toString(), projectName, listOf(song)))

        ActivityScenario.launch(MainActivity::class.java).use {
            tap(str(R.string.main_menu))
            tap(str(R.string.load_project))
            tap(projectName)
            awaitNode(song.name)
            tap(str(R.string.increase_bpm))
            awaitNode(str(R.string.bpm_value, 121))
            tap(str(R.string.click_sound, str(R.string.sound_mechanical)))
            tap(str(R.string.sound_bell))
            awaitNode(str(R.string.click_sound, str(R.string.sound_bell)))
            tap(str(R.string.rhythm_beat_position, 1))
            awaitAbsent(str(R.string.sections))
            awaitAbsent(str(R.string.add_section))
            swipeSections(open = true)
            awaitNode(str(R.string.section_editor_back))

            clickSectionAction(str(R.string.add_section))
            setText(0, "Zwrotka")
            setText(1, "2")
            tap(str(R.string.save_section))

            awaitNode("Zwrotka")
            tap(str(R.string.edit_section_metronome))
            awaitNode(str(R.string.editing_section_metronome, "Zwrotka"))
            awaitNode(str(R.string.bpm_value, 121))
            awaitNode(str(R.string.click_sound, str(R.string.sound_bell)))
            tap(str(R.string.increase_bpm))
            awaitNode(str(R.string.bpm_value, 122))
            tap(str(R.string.note_value, 4))
            tap("8")
            awaitNode(str(R.string.note_value, 8))
            tap(str(R.string.finish_section_edit))
            awaitAbsent(str(R.string.bpm_value, 122))
            awaitAbsent(str(R.string.note_value, 4))
            swipeSections(open = true)
            awaitNode(str(R.string.section_editor_back))
            clickSectionAction(str(R.string.add_section))
            setText(0, "Refren")
            setText(1, "1")
            tap(str(R.string.save_section))
            clickSectionAction(str(R.string.move_section_up, "Refren"))
            await("Refren na początku listy") {
                store.load().find { it.name == projectName }?.songs?.single()?.sections?.firstOrNull()
                    ?.takeIf { it.name == "Refren" }
            }
            clickSectionAction(str(R.string.edit_named_section, "Refren"))
            setText(0, "Most")
            setText(1, "2")
            tap(str(R.string.save_section))
            awaitNode("Most")

            swipeSections(open = false)
            awaitAbsent(str(R.string.section_editor_back))
            awaitAbsent(str(R.string.beats_per_bar, 4))
            tap(str(R.string.start_metronome))
            awaitNode("Most")
            awaitNode(str(R.string.bpm_value, 122))
            awaitNode(str(R.string.upcoming_section, "Zwrotka"))
            awaitNode("Zwrotka")
            awaitNode(str(R.string.bpm_value, 122))
            tap(str(R.string.stop_metronome))
        }

        val saved = store.load().single { it.name == projectName }.songs.single()
        assertEquals(listOf("Most" to 2, "Zwrotka" to 2), saved.sections.map { it.name to it.repeats })
        val initialSetup = MetronomeSetup(bpm = 121, rhythm = List(4) { Beat.REGULAR }, sound = ClickSound.BELL)
        assertEquals(initialSetup, saved.setup)
        assertEquals(
            List(2) { initialSetup.copy(bpm = 122, noteValue = NoteValue.EIGHTH) },
            saved.sections.map { it.setup },
        )
    }

    @Test
    fun tappingASectionStartsItAndTheMainScreenCanStepBetweenSections() {
        val setup = MetronomeSetup()
        val song = MetronomeSong(
            "song", "Przejścia", setup,
            listOf(
                SongSection("intro", "Wstęp", 30, setup.copy(bpm = 90)),
                SongSection("chorus", "Refren", 30, setup.copy(bpm = 140)),
            ),
        )
        ProjectStore(context).save(MetronomeProject(UUID.randomUUID().toString(), projectName, listOf(song)))

        ActivityScenario.launch(MainActivity::class.java).use {
            tap(str(R.string.main_menu))
            tap(str(R.string.load_project))
            tap(projectName)
            awaitNode(song.name)
            swipeSections(open = true)
            awaitNode(str(R.string.section_editor_back))
            clickSectionAction("Refren")
            awaitNode(str(R.string.stop_metronome))
            awaitNode(str(R.string.bpm_value, 140))
            clickSectionAction(str(R.string.previous_section))
            awaitNode("Wstęp")
            awaitNode(str(R.string.bpm_value, 90))
            clickSectionAction(str(R.string.next_section))
            awaitNode("Refren")
            awaitNode(str(R.string.bpm_value, 140))
            tap(str(R.string.stop_metronome))
        }
    }

    @Test
    fun projectPauseKeepsTheBeatAndStopRestartsTheSongFromTheFirstSection() {
        val setup = MetronomeSetup(sound = ClickSound.SILENCE)
        val song = MetronomeSong(
            "song", "Próba pauzy", setup,
            listOf(
                SongSection("intro", "Wstęp", 30, setup.copy(bpm = 90)),
                SongSection("chorus", "Refren", 30, setup.copy(bpm = 60)),
            ),
        )
        ProjectStore(context).save(MetronomeProject(UUID.randomUUID().toString(), projectName, listOf(song)))

        ActivityScenario.launch(MainActivity::class.java).use {
            tap(str(R.string.main_menu))
            tap(str(R.string.load_project))
            tap(projectName)
            awaitNode(song.name)
            swipeSections(open = true)
            awaitNode(str(R.string.section_editor_back))
            clickSectionAction("Refren")
            awaitNode(str(R.string.bpm_value, 60))
            awaitNode(str(R.string.stop_metronome))

            clickSectionAction(str(R.string.pause_metronome))
            awaitNode(str(R.string.resume_metronome))
            awaitNode("Refren")
            val pausedBeat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val beat = await("uderzenie podczas pauzy") {
                    findNode(str(R.string.metronome_visualization))?.stateDescription?.toString()
                }
                SystemClock.sleep(1_200)
                assertEquals(beat, awaitNode(str(R.string.metronome_visualization)).stateDescription?.toString())
                beat
            } else {
                null
            }

            clickSectionAction(str(R.string.resume_metronome))
            awaitNode(str(R.string.pause_metronome))
            awaitNode("Refren")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                await("kolejne uderzenie po wznowieniu") {
                    findNode(str(R.string.metronome_visualization))?.stateDescription?.toString()
                        ?.takeIf { it != pausedBeat }
                }
            }

            clickSectionAction(str(R.string.pause_metronome))
            awaitNode(str(R.string.resume_metronome))
            clickSectionAction(str(R.string.stop_metronome))
            clickSectionAction(str(R.string.start_metronome))
            awaitNode("Wstęp")
            awaitNode(str(R.string.bpm_value, 90))
            clickSectionAction(str(R.string.stop_metronome))
        }
    }

    @Test
    fun settingsCanScheduleSongChangesAndAnEditedLoopCanEndOnTheNextBar() {
        val setup = MetronomeSetup(60, rhythm = defaultBeats(2), sound = ClickSound.SILENCE)
        val firstSong = MetronomeSong(
            "first", "Utwór pętli", setup,
            listOf(
                SongSection("loop", "Zapętlona", 1, setup),
                SongSection("next", "Po pętli", 30, setup.copy(bpm = 100)),
            ),
        )
        val secondSong = MetronomeSong("second", "Finał", setup.copy(bpm = 80))
        val store = ProjectStore(context)
        store.save(MetronomeProject(UUID.randomUUID().toString(), projectName, listOf(firstSong, secondSong)))

        ActivityScenario.launch(MainActivity::class.java).use {
            tap(str(R.string.main_menu))
            clickSectionAction(str(R.string.settings_title))
            awaitNode(str(R.string.settings_playback))
            val nextBarLabel = str(R.string.transition_next_bar)
            repeat(2) { index ->
                val option = await("opcja $nextBarLabel w grupie $index") {
                    nodes(automation.rootInActiveWindow).filter { it.text?.toString() == nextBarLabel }.elementAtOrNull(index)
                }
                clickControl(option)
            }
            clickSectionAction(str(R.string.settings_back))
            assertEquals(
                PlaybackSettings(TransitionTiming.NEXT_BAR, TransitionTiming.NEXT_BAR),
                PlaybackSettingsStore(context).load(),
            )

            tap(str(R.string.main_menu))
            tap(str(R.string.load_project))
            tap(projectName)
            awaitNode(firstSong.name)
            swipeSections(open = true)
            awaitNode(str(R.string.section_editor_back))
            clickSectionAction(str(R.string.edit_named_section, "Zapętlona"))
            clickSectionAction(str(R.string.loop_section))
            setText(1, "7")
            clickSectionAction(str(R.string.save_section))
            awaitNode(str(R.string.looped_section))
            clickSectionAction("Zapętlona")

            awaitNode(str(R.string.end_loop))
            clickSectionAction(str(R.string.end_loop))
            awaitNode("Po pętli")
            awaitNode(str(R.string.bpm_value, 100))
            clickSectionAction(str(R.string.next_song))
            awaitNode(secondSong.name)
            awaitNode(str(R.string.bpm_value, 80))
            clickSectionAction(str(R.string.previous_song))
            awaitNode(str(R.string.end_loop))
            clickSectionAction(str(R.string.stop_metronome))
        }

        val saved = store.load().single { it.name == projectName }
        val loop = saved.songs.first().sections.first()
        assertTrue(loop.looped)
        assertEquals(7, loop.repeats)
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun systemMediaControlsCanPauseResumeAndStopWhileTheScreenIsOff() {
        StandaloneSettingsStore(context).save(MetronomeSetup(sound = ClickSound.SILENCE))
        val boundService = AtomicReference<MetronomePlaybackService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                boundService.set((binder as MetronomePlaybackService.LocalBinder).service)
            }

            override fun onServiceDisconnected(name: ComponentName) {
                boundService.set(null)
            }
        }
        assertTrue(context.bindService(
            Intent(context, MetronomePlaybackService::class.java), connection, Context.BIND_AUTO_CREATE,
        ))
        val power = context.getSystemService(PowerManager::class.java)
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                val service = await("usługa metronomu") { boundService.get() }
                clickSectionAction(str(R.string.start_metronome))
                val playing = await("odtwarzanie") { service.state.value.playback }
                await("pierwsze uderzenie") { playing.beats.value }
                automation.adoptShellPermissionIdentity("android.permission.MEDIA_CONTENT_CONTROL")
                try {
                    val sessions = context.getSystemService(MediaSessionManager::class.java)
                    val controller = await("sesja multimedialna metronomu") {
                        sessions.getActiveSessions(null).find { it.packageName == context.packageName }
                    }
                    val state = await("stan odtwarzania sesji") { controller.playbackState }
                    assertEquals(PlaybackState.STATE_PLAYING, state.state)
                    assertTrue(state.actions and PlaybackState.ACTION_STOP != 0L)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        assertTrue(state.customActions.any { it.action == "se.napisz.metronomevisions.STOP" })
                    }

                    runDeviceCommand("input keyevent KEYCODE_SLEEP")
                    await("wyłączony ekran") { true.takeIf { !power.isInteractive } }
                    val initialFrame = checkNotNull(playing.beats.value).frame
                    await("kolejne uderzenie przy wyłączonym ekranie") {
                        playing.beats.value?.takeIf { beat -> beat.frame > initialFrame }
                    }

                    controller.transportControls.pause()
                    await("pauza z poziomu systemu") { true.takeIf { service.state.value.isPaused } }
                    SystemClock.sleep(250)
                    val pausedFrame = checkNotNull(playing.beats.value).frame
                    SystemClock.sleep(600)
                    assertEquals(pausedFrame, playing.beats.value?.frame)
                    controller.transportControls.play()
                    await("wznowienie z poziomu systemu") {
                        playing.beats.value?.takeIf { beat -> beat.frame > pausedFrame }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        controller.transportControls.sendCustomAction("se.napisz.metronomevisions.STOP", null)
                    } else {
                        controller.transportControls.stop()
                    }
                    await("zatrzymanie z poziomu systemu") { true.takeIf { service.state.value.playback == null } }
                } finally {
                    automation.dropShellPermissionIdentity()
                    runDeviceCommand("input keyevent KEYCODE_WAKEUP")
                    runDeviceCommand("wm dismiss-keyguard")
                    instrumentation.runOnMainSync { service.stop() }
                }
            }
        } finally {
            context.unbindService(connection)
        }
    }

    private fun runDeviceCommand(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
    }

    @Test
    fun chosenSoundCanChangeDuringPlaybackAndReturnsOnReopen() {
        ActivityScenario.launch(MainActivity::class.java).use {
            tap(str(R.string.click_sound, str(R.string.sound_mechanical)))
            tap(str(R.string.sound_bell))
            awaitNode(str(R.string.click_sound, str(R.string.sound_bell)))
            tap(str(R.string.increase_bpm))
            awaitNode(str(R.string.bpm_value, 121))
            tap(str(R.string.start_metronome))
            awaitNode(str(R.string.metronome_visualization))
            tap(str(R.string.click_sound, str(R.string.sound_bell)))
            tap(str(R.string.sound_silence))
            awaitNode(str(R.string.click_sound, str(R.string.sound_silence)))
            awaitNode(str(R.string.metronome_visualization))
            tap(str(R.string.stop_metronome))
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            awaitNode(str(R.string.click_sound, str(R.string.sound_silence)))
            awaitNode(str(R.string.bpm_value, 121))
        }

        val setup = StandaloneSettingsStore(context).load()
        assertEquals(ClickSound.SILENCE, setup.sound)
        assertEquals(121, setup.bpm)
    }

    private fun str(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun swipeSections(open: Boolean) {
        val bounds = Rect().also(checkNotNull(automation.rootInActiveWindow)::getBoundsInScreen)
        val left = bounds.left + bounds.width() / 6
        val right = bounds.right - bounds.width() / 6
        val y = bounds.top + bounds.height() * 3 / 4
        val (from, to) = if (open) right to left else left to right
        val command = automation.executeShellCommand("input swipe $from $y $to $y 350")
        ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
    }

    private fun clickSectionAction(label: String) = clickControl(awaitNode(label))

    private fun clickControl(node: AccessibilityNodeInfo) {
        val button = generateSequence(node) { it.parent }.first { it.isClickable }
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun tap(label: String) {
        val node = awaitNode(label)
        val bounds = Rect().also(node::getBoundsInScreen)
        val downTime = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0,
            )
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                assertTrue(automation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
    }

    private fun setText(index: Int, text: String) {
        val argument = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        await("field $index with text $text") {
            val field = nodes(automation.rootInActiveWindow).filter { it.isEditable }.elementAtOrNull(index)
                ?: return@await null
            if (field.text?.toString() == text) return@await true

            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, argument)
            null
        }
    }

    private fun awaitNode(label: String): AccessibilityNodeInfo = await(label) { findNode(label) }

    private fun awaitAbsent(label: String) {
        await("screen without $label") { true.takeIf { findNode(label) == null } }
    }

    private fun findNode(label: String): AccessibilityNodeInfo? =
        nodes(automation.rootInActiveWindow).firstOrNull {
            it.text?.toString() == label || it.contentDescription?.toString() == label
        }

    private fun nodes(root: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (root != null) {
            yield(root)
            repeat(root.childCount) { yieldAll(nodes(root.getChild(it))) }
        }
    }

    private fun <T> await(label: String, get: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + 8_000
        do {
            get()?.let { return it }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        error("Timed out waiting for $label")
    }
}
