package se.napisz.metronomevisions

import java.util.zip.ZipFile
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SwingTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val fiveEighths = MetronomeSetup(noteValue = NoteValue.EIGHTH, rhythm = defaultBeats(5))

    @Test
    fun delaysEverySecondEighthWithoutMovingTheNextBar() {
        val offsets = listOf(12_000L, 14_400L, 16_000L, 18_000L)
        for ((swing, second) in Swing.entries.zip(offsets)) {
            val beats = mutableListOf<BeatFrame>()
            val renderer = ClickRenderer(
                48_000,
                onBeat = { beats.add(it) },
                initialPlan = fiveEighths.copy(swing = swing).audioSettings(),
            )
            repeat(60) { renderer.render(ShortArray(1001)) }

            assertEquals(listOf(0L, second, 24_000L, 24_000L + second, 48_000L, 60_000L), beats.map { it.frame })
        }
        assertEquals(Swing.STRAIGHT, fiveEighths.copy(noteValue = NoteValue.QUARTER, swing = Swing.SHUFFLE).audioSettings().swing)
    }

    @Test
    fun overlayKeepsStraightTimingDuringShuffle() {
        val setup = fiveEighths.copy(
            rhythm = defaultBeats(4),
            swing = Swing.SHUFFLE,
            polyrhythm = Polyrhythm(PolyrhythmRatio.THREE_OVER_TWO),
        )
        val beats = mutableListOf<BeatFrame>()
        val renderer = ClickRenderer(48_000, onBeat = { beats.add(it) }, initialPlan = setup.audioSettings())
        repeat(48) { renderer.render(ShortArray(1000)) }

        assertEquals(listOf(0L, 18_000L, 24_000L, 42_000L), beats.map { it.primaryFrame }.distinct())
        assertEquals(List(6) { it * 8_000L }, beats.distinctBy { it.overlayIndex }.map { it.frame })
    }

    @Test
    fun midiExportsExactTripletTimingAndRetainsBarLength() = runBlocking {
        val setup = fiveEighths.copy(swing = Swing.TRIPLET)
        val song = MetronomeSong("song", "Swing", setup, listOf(SongSection("section", "Swing", 1, setup)))
        val file = temporary.newFile()
        SongMidiExport.write(song, file)

        val midi = MidiSystem.getSequence(file)
        val track = midi.tracks.single()
        val onsets = List(track.size()) { track.get(it) }.mapNotNull { event ->
            val message = event.message as? ShortMessage ?: return@mapNotNull null
            event.tick.takeIf { message.command == ShortMessage.NOTE_ON }
        }
        assertEquals(listOf(0L, 320L, 480L, 800L, 960L), onsets)
        assertEquals(1200L, midi.tickLength)
    }

    @Test
    fun museScoreMarksSwingAndReturnToStraight() = runBlocking {
        val song = MetronomeSong("song", "Swing", fiveEighths, listOf(
            SongSection("swing", "Swing", 2, fiveEighths.copy(swing = Swing.TRIPLET)),
            SongSection("straight", "Równo", 1, fiveEighths),
        ))
        val file = temporary.newFile()
        SongMuseScoreExport.write(song, file)
        val xml = ZipFile(file).use { archive ->
            archive.getInputStream(archive.getEntry("score.mscx")).use {
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it)
            }
        }
        val xpath = XPathFactory.newInstance().newXPath()
        val bars = "/museScore/Score/Staff/Measure"
        assertEquals("Swing 66,7%", xpath.evaluate("$bars[1]/StaffText/text", xml))
        assertEquals("", xpath.evaluate("$bars[2]/StaffText/text", xml))
        assertEquals("Straight", xpath.evaluate("$bars[3]/StaffText/text", xml))
    }
}
