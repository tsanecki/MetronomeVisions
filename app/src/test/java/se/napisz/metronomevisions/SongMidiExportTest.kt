package se.napisz.metronomevisions

import javax.sound.midi.MetaMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SongMidiExportTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun exportsSectionMarkersMeterTempoAndPercussion() = runBlocking {
        val sections = listOf(
            SongSection(
                id = "intro",
                name = "Wejście",
                repeats = 2,
                setup = MetronomeSetup(
                    bpm = 120,
                    tempoNote = NoteValue.EIGHTH,
                    noteValue = NoteValue.EIGHTH,
                    rhythm = listOf(Beat.ACCENT, Beat.REGULAR, Beat.REST),
                ),
                looped = true,
            ),
            SongSection(
                id = "verse",
                name = "Zwrotka",
                repeats = 1,
                setup = MetronomeSetup(
                    bpm = 60,
                    tempoNote = NoteValue.HALF,
                    noteValue = NoteValue.HALF,
                    rhythm = listOf(Beat.REGULAR, Beat.REST),
                ),
            ),
        )
        val file = temporary.newFile()
        SongMidiExport.write(MetronomeSong("song", "Utwór", MetronomeSetup(), sections), file)
        val sequence = MidiSystem.getSequence(file)
        val track = sequence.tracks.single()
        val events = List(track.size()) { track.get(it) }
        fun meta(type: Int) = events.mapNotNull { event ->
            val message = event.message as? MetaMessage ?: return@mapNotNull null
            if (message.type == type) event.tick to message.data else null
        }

        assertEquals(480, sequence.resolution)
        assertEquals(3_360L, sequence.tickLength)
        assertEquals(listOf(0L to "Wejście", 1_440L to "Zwrotka"), meta(0x06).map { (tick, name) ->
            tick to name.decodeToString()
        })
        val meters = meta(0x58)
        assertEquals(listOf(0L, 1_440L), meters.map { it.first })
        assertArrayEquals(byteArrayOf(3, 3, 12, 8), meters[0].second)
        assertArrayEquals(byteArrayOf(2, 1, 48, 8), meters[1].second)
        assertEquals(listOf(0L to 1_000_000, 1_440L to 500_000), meta(0x51).map { (tick, data) ->
            tick to data.fold(0) { tempo, value -> (tempo shl 8) or (value.toInt() and 0xff) }
        })
        val notes = events.mapNotNull { event ->
            val message = event.message as? ShortMessage ?: return@mapNotNull null
            if (message.command != ShortMessage.NOTE_ON) return@mapNotNull null
            assertEquals(9, message.channel)
            event.tick to message.data1
        }
        assertEquals(listOf(0L to 34, 240L to 33, 720L to 34, 960L to 33, 1_440L to 33), notes)
    }

    @Test
    fun sectionlessSilentSongStillHas32Bars() = runBlocking {
        val file = temporary.newFile()
        val setup = MetronomeSetup(sound = ClickSound.SILENCE)
        SongMidiExport.write(MetronomeSong("song", "Utwór", setup), file)

        val sequence = MidiSystem.getSequence(file)
        val track = sequence.tracks.single()
        assertEquals(32L * 4 * 480, sequence.tickLength)
        assertEquals(0, (0 until track.size()).count { track.get(it).message is ShortMessage })
    }
}
