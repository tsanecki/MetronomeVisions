package se.napisz.metronomevisions

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PolyrhythmTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val setup = MetronomeSetup(
        polyrhythm = Polyrhythm(PolyrhythmRatio.THREE_OVER_TWO, listOf(Beat.ACCENT, Beat.REST, Beat.REGULAR)),
    )

    @Test
    fun rendererAlignsBothRhythmsAtBarStartAndPublishesIntermediatePulses() {
        val beats = mutableListOf<BeatFrame>()
        val renderer = ClickRenderer(
            48_000,
            onBeat = { beats.add(it) },
            initialPlan = setup.copy(sound = ClickSound.SILENCE).audioSettings(),
        )
        val output = ShortArray(96_001)
        renderer.render(output)

        assertEquals(
            listOf(0L, 24_000L, 48_000L, 72_000L, 96_000L),
            beats.map { it.primaryFrame }.distinct(),
        )
        val overlay = beats.distinctBy { it.barIndex to it.overlayIndex }
        assertEquals(listOf(0L, 16_000L, 32_000L, 48_000L, 64_000L, 80_000L, 96_000L), overlay.map { it.frame })
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 0), overlay.map { it.overlayIndex })
        assertTrue(output.sliceArray(0 until 500).any { it != 0.toShort() })
        assertTrue(output.sliceArray(16_000 until 16_500).all { it == 0.toShort() })
    }

    @Test
    fun rendererPlacesThreePulsesAcrossOneFourFourBar() {
        val beats = mutableListOf<BeatFrame>()
        val fourFour = MetronomeSetup(polyrhythm = Polyrhythm(PolyrhythmRatio.THREE_OVER_FOUR))
        val renderer = ClickRenderer(48_000, onBeat = { beats.add(it) }, initialPlan = fourFour.audioSettings())
        renderer.render(ShortArray(96_001))

        assertEquals(List(5) { it * 24_000L }, beats.map { it.primaryFrame }.distinct())
        val overlay = beats.distinctBy { it.barIndex to it.overlayIndex }
        assertEquals(List(4) { it * 32_000L }, overlay.map { it.frame })
    }

    @Test
    fun rendererPlacesFourPulsesAcrossSevenMainBeats() {
        val beats = mutableListOf<BeatFrame>()
        val seven = setup.copy(
            noteValue = NoteValue.EIGHTH,
            rhythm = defaultBeats(7),
            polyrhythm = Polyrhythm(PolyrhythmRatio.FOUR_OVER_SEVEN),
        )
        val renderer = ClickRenderer(48_000, onBeat = { beats.add(it) }, initialPlan = seven.audioSettings())
        renderer.render(ShortArray(84_000))

        assertEquals(List(7) { it * 12_000L }, beats.map { it.primaryFrame }.distinct())
        assertEquals(List(4) { it * 21_000L }, beats.distinctBy { it.overlayIndex }.map { it.frame })
    }

    @Test
    fun separationCanMoveBothRhythmsFromCenterToOppositeChannels() {
        val sample = shortArrayOf(10_000)
        val clicks = ClickSamples(regular = sample, accented = sample)
        val renderer = ClickRenderer(
            48_000,
            clickSounds = mapOf(ClickSound.MECHANICAL to clicks, ClickSound.WOODBLOCK to clicks),
            initialPlan = setup.audioSettings(),
            stereo = true,
        )
        val output = ShortArray(96_000 * 2)

        renderer.render(output, polyrhythmSeparation = 0)
        assertTrue(output[24_000 * 2] > 0)
        assertEquals(output[24_000 * 2], output[24_000 * 2 + 1])
        assertTrue(output[32_000 * 2] > 0)
        assertEquals(output[32_000 * 2], output[32_000 * 2 + 1])

        renderer.render(output, polyrhythmSeparation = 100)
        assertTrue(output[24_000 * 2] > 0)
        assertEquals(0, output[24_000 * 2 + 1].toInt())
        assertEquals(0, output[32_000 * 2].toInt())
        assertTrue(output[32_000 * 2 + 1] > 0)
    }

    @Test
    fun wavePansBothRhythmsAndCentersBarsWithoutPolyrhythm() = runBlocking {
        val poly = setup.copy(polyrhythm = Polyrhythm(PolyrhythmRatio.THREE_OVER_TWO, volume = 100))
        val plain = setup.copy(polyrhythm = null)
        val song = MetronomeSong(
            "song", "Stereo", plain,
            listOf(SongSection("poly", "Stereo", 1, poly), SongSection("plain", "Środek", 1, plain)),
        )
        val sample = shortArrayOf(10_000)
        val clicks = ClickSamples(regular = sample, accented = sample)
        val file = temporary.newFile()
        SongWaveExport.write(song, mapOf(ClickSound.MECHANICAL to clicks, ClickSound.WOODBLOCK to clicks), file)

        val wave = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val frameBytes = 2 * Short.SIZE_BYTES
        assertEquals(2, wave.getShort(22).toInt())
        assertEquals(frameBytes, wave.getShort(32).toInt())
        assertEquals(192_000 * frameBytes, wave.getInt(40))
        fun channel(frame: Int, channel: Int): Int =
            wave.getShort(PCM_WAVE_HEADER_BYTES + frame * frameBytes + channel * Short.SIZE_BYTES).toInt()

        assertEquals(7500, channel(24_000, 0))
        assertEquals(5250, channel(24_000, 1))
        assertTrue(channel(16_000, 0) in 3849..3850)
        assertEquals(5500, channel(16_000, 1))
        assertEquals(10_000, channel(96_000, 0))
        assertEquals(10_000, channel(96_000, 1))
    }

    @Test
    fun midiExportsSimultaneousPulsesAndSkipsOverlayRests() = runBlocking {
        val song = MetronomeSong("song", "Polirytm", setup)
        val file = temporary.newFile()
        SongMidiExport.write(song, file)

        val track = MidiSystem.getSequence(file).tracks.single()
        val onsets = List(track.size()) { track.get(it) }.filter { it.tick < 1920 }.mapNotNull { event ->
            val message = event.message as? ShortMessage ?: return@mapNotNull null
            if (message.command == ShortMessage.NOTE_ON) event.tick to message.data1 else null
        }
        assertEquals(
            listOf(0L to 34, 0L to 76, 480L to 33, 640L to 77, 960L to 33, 960L to 76, 1440L to 33, 1600L to 77),
            onsets,
        )
    }

    @Test
    fun midiPlacesSevenPulsesAtExactEqualIntervals() = runBlocking {
        val sections = listOf(
            PolyrhythmRatio.SEVEN_OVER_FOUR,
            PolyrhythmRatio.SEVEN_OVER_EIGHT,
            PolyrhythmRatio.FOUR_OVER_SEVEN,
        ).map { ratio ->
            val sectionSetup = setup.copy(
                noteValue = NoteValue.SIXTEENTH,
                rhythm = defaultBeats(ratio.main),
                polyrhythm = Polyrhythm(ratio),
            )
            SongSection(ratio.name, ratio.label, 1, sectionSetup)
        }
        val song = MetronomeSong("song", "Siedem", setup, sections)
        val file = temporary.newFile()
        SongMidiExport.write(song, file)

        val midi = MidiSystem.getSequence(file)
        val track = midi.tracks.single()
        val onsets = List(track.size()) { track.get(it) }.mapNotNull { event ->
            val message = event.message as? ShortMessage ?: return@mapNotNull null
            event.tick.takeIf { message.command == ShortMessage.NOTE_ON && message.data1 in 76..77 }
        }
        assertEquals(3360, midi.resolution)
        assertEquals(
            List(7) { it * 480L } + List(7) { 3360L + it * 960 } + List(4) { 10080L + it * 1470 },
            onsets,
        )
        assertEquals(15960L, midi.tickLength)
    }

    @Test
    fun museScoreWritesTupletsOnSecondStaffAndKeepsRegularBarsAsRests() = runBlocking {
        val song = MetronomeSong(
            "song", "Polirytm", setup,
            listOf(SongSection("poly", "Polirytm", 1, setup), SongSection("plain", "Zwykły", 1, setup.copy(polyrhythm = null))),
        )
        val file = temporary.newFile()
        SongMuseScoreExport.write(song, file)
        val xml = ZipFile(file).use { archive ->
            archive.getInputStream(archive.getEntry("score.mscx")).use {
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it)
            }
        }
        val xpath = XPathFactory.newInstance().newXPath()
        val overlay = "/museScore/Score/Staff[@id='2']/Measure"
        assertEquals("2", xpath.evaluate("count($overlay[1]/Tuplet[@id][normalNotes=2 and actualNotes=3])", xml))
        assertEquals("4", xpath.evaluate("count($overlay[1]/Chord)", xml))
        assertEquals("2", xpath.evaluate("count($overlay[1]/Rest[Tuplet])", xml))
        assertEquals("1", xpath.evaluate("count($overlay[2]/Rest[durationType='measure'])", xml))
    }
}
