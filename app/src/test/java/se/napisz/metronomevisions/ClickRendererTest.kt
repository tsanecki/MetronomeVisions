package se.napisz.metronomevisions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

class ClickRendererTest {
    @Test
    fun trimsOnlyTheEdgesOfASectionRecording() {
        val samples = ShortArray(1_600)
        samples.fill(1_000, 480, 640)
        samples.fill(-1_000, 960, 1_120)

        val trimmed = checkNotNull(trimCueSilence(samples, samples.size))

        assertTrue(trimmed.contentEquals(samples.copyOfRange(160, 1_440)))
        assertNull(trimCueSilence(ShortArray(1_600), 1_600))
    }

    @Test
    fun baseNoteAndMeterDetermineFractionalClickRate() {
        val setup = MetronomeSetup(bpm = 31, noteValue = NoteValue.HALF, tempoNote = NoteValue.SIXTEENTH)
        val beats = mutableListOf<BeatFrame>()
        val renderer = ClickRenderer(48_000, beats::add)

        renderer.render(ShortArray(750_000), setup.audioSettings())

        assertEquals(3.875, setup.audioSettings().bpm, 0.00001)
        assertEquals(listOf(0L, 743_226L), beats.map { it.frame })
    }

    @Test
    fun fasterTempoRetimesTheRemainingFractionOfTheBeat() {
        val beats = mutableListOf<BeatFrame>()
        val renderer = ClickRenderer(48_000, beats::add)
        val slow = MetronomeSetup(30, NoteValue.HALF, tempoNote = NoteValue.SIXTEENTH)

        renderer.render(ShortArray(48_000), slow.audioSettings())
        renderer.render(ShortArray(24_000), MetronomeSetup().audioSettings())

        assertEquals(listOf(0L, 70_500L), beats.map { it.frame })
    }

    @Test
    fun shortestMeterClicksKeepTheirOwnSpace() {
        val settings = MetronomeSetup(300, NoteValue.SIXTEENTH, tempoNote = NoteValue.WHOLE).audioSettings()
        val beats = mutableListOf<BeatFrame>()
        val output = ShortArray(1_200)
        ClickRenderer(48_000, beats::add).render(output, settings)

        assertEquals(4_800.0, settings.bpm, 0.0)
        assertEquals(listOf(0L, 600L), beats.map { it.frame })
        assertTrue(output.sliceArray(480 until 600).all { it.toInt() == 0 })
    }

    @Test
    fun sampledAccentRaisesPitchByHalfAtTheSameOutputSampleRate() {
        val sampleRate = 48_000
        val source = ShortArray(4_800) { index ->
            (10_000 * sin(2 * PI * 1_000 * index / sampleRate)).roundToInt().toShort()
        }
        val samples = DecodedClick(source, sampleRate).prepare(sampleRate)

        fun risingCrossings(pcm: ShortArray): Int =
            (0 until 479).count { pcm[it] <= 0 && pcm[it + 1] > 0 }

        assertEquals(10, risingCrossings(samples.regular))
        assertEquals(15, risingCrossings(samples.accented))
        assertEquals(0, samples.regular[0].toInt())
        assertEquals(0, samples.accented[0].toInt())
    }

    @Test
    fun samplesFollowLiveSoundSelectionAndPreserveRests() {
        val clicks = mapOf(
            ClickSound.MECHANICAL to ClickSamples(shortArrayOf(100), shortArrayOf(200)),
            ClickSound.BELL to ClickSamples(shortArrayOf(300), shortArrayOf(400)),
        )
        val renderer = ClickRenderer(48_000, clickSounds = clicks)
        val beats = listOf(Beat.ACCENT, Beat.REGULAR, Beat.REST)
        val settings = MetronomeSettings(120.0, beats)
        val buffer = ShortArray(24_000)

        renderer.render(buffer, settings)
        assertEquals(200, buffer[0].toInt())

        renderer.render(buffer, settings.copy(sound = ClickSound.BELL))
        assertEquals(300, buffer[0].toInt())

        renderer.render(buffer, settings.copy(sound = ClickSound.BELL))
        assertTrue(buffer.all { it.toInt() == 0 })
    }

    @Test
    fun sectionChangesUseTheNewMeterTempoAndSoundOnTheFirstBeat() {
        val first = MetronomeSetup(rhythm = listOf(Beat.ACCENT, Beat.REST))
        val second = MetronomeSetup(
            noteValue = NoteValue.EIGHTH,
            rhythm = listOf(Beat.REGULAR, Beat.ACCENT, Beat.REST),
            sound = ClickSound.BELL,
        )
        val song = MetronomeSong("song", "Song", MetronomeSetup(), listOf(
            SongSection("first", "First", 1, first),
            SongSection("second", "Second", 1, second),
        ))
        val plan = song.playbackPlan()
        val beats = mutableListOf<BeatFrame>()
        val clicks = mapOf(
            ClickSound.MECHANICAL to ClickSamples(shortArrayOf(100), shortArrayOf(200)),
            ClickSound.BELL to ClickSamples(shortArrayOf(300), shortArrayOf(400)),
        )
        val renderer = ClickRenderer(48_000, beats::add, clicks)
        val samples = List(9) { ShortArray(12_000).also { renderer.render(it, plan) } }

        assertEquals(listOf(0L, 24_000L, 48_000L, 60_000L, 72_000L, 84_000L), beats.map { it.frame })
        assertEquals(listOf(0L, 0L, 1L, 1L, 1L, 2L), beats.map { it.barIndex })
        assertEquals(listOf(0, 1, 0, 1, 2, 0), beats.map { it.index })
        assertEquals(listOf(2, 2, 3, 3, 3, 2), beats.map { it.beatsPerBar })
        assertEquals(listOf(200, 0, 0, 0, 300, 400, 0, 200, 0), samples.map { it[0].toInt() })
    }

    @Test
    fun startingAtTheSecondSectionUsesItsSettingsAndContinuesInSongOrder() {
        val sections = listOf(
            SongSection("first", "First", 2, MetronomeSetup(rhythm = listOf(Beat.REGULAR))),
            SongSection("second", "Second", 1, MetronomeSetup(60, rhythm = listOf(Beat.ACCENT))),
        )
        val song = MetronomeSong("song", "Song", MetronomeSetup(), sections)
        val startBar = SectionTimeline(sections).startBarAt(1)
        val beats = mutableListOf<BeatFrame>()
        ClickRenderer(48_000, beats::add, startBar = startBar)
            .render(ShortArray(72_001), song.playbackPlan())

        assertEquals(
            listOf(
                BeatFrame(0, 0, Beat.ACCENT, 2, 1, song.id),
                BeatFrame(48_000, 0, Beat.REGULAR, 3, 1, song.id),
                BeatFrame(72_000, 0, Beat.REGULAR, 4, 1, song.id),
            ),
            beats,
        )
    }

    @Test
    fun queuedSongChangesOnTheDownbeatAndStartsUsingTheNewMeterAndTempo() {
        val outgoing = MetronomeSong("one", "First", MetronomeSetup(rhythm = defaultBeats(3)))
        val incoming = MetronomeSong("two", "Second", MetronomeSetup(60, rhythm = defaultBeats(2)))
        val beats = mutableListOf<BeatFrame>()
        val renderer = ClickRenderer(48_000, beats::add, initialPlan = outgoing.playbackPlan())

        renderer.render(ShortArray(1_000))
        renderer.queueTransition(BarTransition(PlaybackStart(incoming.playbackPlan())))
        renderer.render(ShortArray(119_001))

        assertEquals(listOf(0L, 24_000L, 48_000L, 72_000L, 120_000L), beats.map { it.frame })
        assertEquals(listOf("one", "one", "one", "two", "two"), beats.map { it.songId })
        assertEquals(listOf(0, 1, 2, 0, 1), beats.map { it.index })
        assertEquals(listOf(3, 3, 3, 2, 2), beats.map { it.beatsPerBar })
    }

    @Test
    fun loopKeepsItsBarUntilAQueuedExitAtTheNextDownbeat() {
        val setup = MetronomeSetup(rhythm = defaultBeats(2))
        val sections = listOf(
            SongSection("loop", "Loop", 7, setup, looped = true),
            SongSection("next", "Next", 2, setup.copy(rhythm = listOf(Beat.REST))),
        )
        val song = MetronomeSong("song", "Song", setup, sections)
        val beats = mutableListOf<BeatFrame>()
        val plan = song.playbackPlan()
        val renderer = ClickRenderer(48_000, beats::add, initialPlan = plan)

        renderer.render(ShortArray(72_001))
        renderer.queueTransition(BarTransition(PlaybackStart(plan, SectionTimeline(sections).startBarAt(1))))
        renderer.render(ShortArray(24_000))

        assertEquals(listOf(0L, 24_000L, 48_000L, 72_000L, 96_000L), beats.map { it.frame })
        assertEquals(listOf(0L, 0L, 0L, 0L, 1L), beats.map { it.barIndex })
        assertEquals(listOf(0, 1, 0, 1, 0), beats.map { it.index })
        assertEquals(Beat.REST, beats.last().beat)
    }

    @Test
    fun scheduledStopFinishesTheBarWithoutPlayingAnotherDownbeat() {
        val beats = mutableListOf<BeatFrame>()
        val settings = MetronomeSettings(120, defaultBeats(2))
        val renderer = ClickRenderer(48_000, beats::add, initialPlan = settings)
        val output = ShortArray(48_000) { 1 }

        renderer.render(ShortArray(100))
        renderer.queueTransition(BarTransition(null))
        renderer.render(output)

        assertEquals(listOf(0L, 24_000L), beats.map { it.frame })
        assertEquals(48_000L, renderer.endFrame)
        assertTrue(output.takeLast(100).all { it.toInt() == 0 })
    }

    @Test
    fun silenceSuppressesTheSampleTailAndKeepsAccentAndBeatTiming() {
        val samples = ClickSamples(ShortArray(1_200) { 100 }, ShortArray(1_200) { 200 })
        val beats = mutableListOf<BeatFrame>()
        val renderer = ClickRenderer(48_000, beats::add, mapOf(ClickSound.MECHANICAL to samples))
        val settings = MetronomeSettings(120, listOf(Beat.ACCENT, Beat.REGULAR, Beat.ACCENT))
        val firstSamples = ShortArray(100)
        val mutedSamples = ShortArray(60_000)

        renderer.render(firstSamples, settings)
        renderer.render(mutedSamples, settings.copy(sound = ClickSound.SILENCE))

        assertEquals(200, firstSamples.first().toInt())
        assertTrue(mutedSamples.all { it.toInt() == 0 })
        assertEquals(listOf(0L, 24_000L, 48_000L), beats.map { it.frame })
        assertEquals(listOf(Beat.ACCENT, Beat.REGULAR, Beat.ACCENT), beats.map { it.beat })
    }

    @Test
    fun longSampleFadesBeforeTheNextBeat() {
        val sample = ShortArray(1_200) { 1_000 }
        val renderer = ClickRenderer(
            48_000,
            clickSounds = mapOf(ClickSound.MECHANICAL to ClickSamples(sample, sample)),
        )
        val output = ShortArray(1_200)
        renderer.render(output, MetronomeSettings(4_800, listOf(Beat.REGULAR)))

        assertEquals(1_000, output[0].toInt())
        assertTrue(output[500].toInt() in 1..999)
        assertEquals(0, output[599].toInt())
        assertEquals(1_000, output[600].toInt())
    }

    @Test
    fun fractionalTempoKeepsBeatPositionsAcrossAudioBuffers() {
        val sampleRate = 48_000
        val bpm = 137
        val renderer = ClickRenderer(sampleRate)
        val settings = MetronomeSettings(bpm, defaultBeats(4))
        val buffer = ShortArray(193)
        val onsets = mutableListOf<Long>()
        val framesPerBeat = sampleRate * 60.0 / bpm
        val beatCount = 128
        var frame = 0L
        var lastSound = -sampleRate.toLong()

        while (frame < (beatCount - 0.5) * framesPerBeat) {
            renderer.render(buffer, settings)
            for (sample in buffer) {
                if (sample.toInt() != 0) {
                    if (frame - lastSound > sampleRate / 20) onsets.add(frame)
                    lastSound = frame
                }
                frame++
            }
        }

        // Each sine click has an intentional zero at its first sample.
        assertEquals(List(beatCount) { (it * framesPerBeat).roundToLong() + 1 }, onsets)
    }

    @Test
    fun customRhythmRepeatsWithSilentRestsAndAccentsInPlace() {
        val sampleRate = 48_000
        val renderer = ClickRenderer(sampleRate)
        val settings = MetronomeSettings(120, listOf(Beat.REST, Beat.ACCENT, Beat.REGULAR))
        val buffer = ShortArray(sampleRate / 2)
        val peaks = List(7) {
            renderer.render(buffer, settings)
            buffer.maxOf { abs(it.toInt()) }
        }

        assertTrue(peaks[1] > peaks[2])
        assertTrue(peaks[2] > 0)
        assertEquals(listOf(0, peaks[1], peaks[2], 0, peaks[1], peaks[2], 0), peaks)
    }

    @Test
    fun editingTheRhythmKeepsTheCurrentPositionInTheBar() {
        val sampleRate = 48_000
        val renderer = ClickRenderer(sampleRate)
        val buffer = ShortArray(sampleRate / 2)
        renderer.render(buffer, MetronomeSettings(120, defaultBeats(3)))

        renderer.render(buffer, MetronomeSettings(120, listOf(Beat.ACCENT, Beat.REST, Beat.REGULAR)))

        assertTrue(buffer.all { it.toInt() == 0 })
    }

    @Test
    fun visualizationFollowsRenderedFramesThroughRestsAndTempoChanges() {
        val timeline = BeatTimeline()
        val renderer = ClickRenderer(48_000, timeline::enqueue)
        val beats = listOf(Beat.ACCENT, Beat.REST, Beat.REGULAR)
        renderer.render(ShortArray(24_000), MetronomeSettings(120, beats))
        renderer.render(ShortArray(48_000), MetronomeSettings(240, beats))

        assertNull(timeline.advanceTo(-1))
        assertEquals(BeatFrame(0, 0, Beat.ACCENT, barIndex = 0, beatsPerBar = 3), timeline.advanceTo(0))
        assertNull(timeline.advanceTo(23_999))
        assertEquals(BeatFrame(24_000, 1, Beat.REST, barIndex = 0, beatsPerBar = 3), timeline.advanceTo(24_000))
        assertEquals(BeatFrame(36_000, 2, Beat.REGULAR, barIndex = 0, beatsPerBar = 3), timeline.advanceTo(36_000))
        assertEquals(BeatFrame(60_000, 1, Beat.REST, barIndex = 1, beatsPerBar = 3), timeline.advanceTo(60_000))
        assertNull(timeline.advanceTo(60_000))
    }

    @Test
    fun firstBeatOfEachBarHasTheAccent() {
        val sampleRate = 48_000
        val renderer = ClickRenderer(sampleRate)
        val settings = MetronomeSettings(bpm = 120, beats = defaultBeats(3))
        val buffer = ShortArray(sampleRate / 2)
        val peaks = List(7) {
            renderer.render(buffer, settings)
            buffer.maxOf { abs(it.toInt()) }
        }

        assertTrue(peaks[0] > peaks[1])
        assertEquals(listOf(peaks[0], peaks[1], peaks[1], peaks[0], peaks[1], peaks[1], peaks[0]), peaks)
    }
}
