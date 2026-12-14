package se.napisz.metronomevisions

import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SongMuseScoreExportTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun exportsTitleWholeBarRestsAndChangesAtSectionBoundaries() = runBlocking {
        val eighths = MetronomeSetup(
            bpm = 120,
            tempoNote = NoteValue.EIGHTH,
            noteValue = NoteValue.EIGHTH,
            rhythm = defaultBeats(3),
        )
        val halves = MetronomeSetup(
            bpm = 75,
            tempoNote = NoteValue.HALF,
            noteValue = NoteValue.HALF,
            rhythm = defaultBeats(2),
        )
        val title = "Wejście <A> & refren"
        val song = MetronomeSong(
            "song", title, MetronomeSetup(),
            listOf(
                SongSection("intro", "Wstęp <A> & B", 2, eighths, looped = true),
                SongSection("verse", "Zwrotka", 1, halves),
                SongSection("outro", "Koniec", 1, halves.copy(bpm = 150, tempoNote = NoteValue.QUARTER)),
            ),
        )

        val score = readScore(song)
        val measures = "/museScore/Score/Staff/Measure"
        assertEquals("2.06", score("/museScore/@version"))
        assertEquals("0", score("count($measures/voice)"))
        assertEquals(title, score("/museScore/Score/metaTag[@name='workTitle']"))
        assertEquals(title, score("/museScore/Score/Staff/VBox/Text/text"))
        assertEquals("4", score("count($measures)"))
        assertEquals("3", score("count($measures/RehearsalMark)"))
        assertEquals("Wstęp <A> & B", score("$measures[1]/RehearsalMark/text"))
        assertEquals("0", score("count($measures[2]/RehearsalMark)"))
        assertEquals("Zwrotka", score("$measures[3]/RehearsalMark/text"))
        assertEquals("Koniec", score("$measures[4]/RehearsalMark/text"))
        assertEquals("4", score("count($measures/Rest[durationType='measure'])"))
        assertEquals("2", score("count($measures/Rest[duration/@z='3' and duration/@n='8'])"))
        assertEquals("2", score("count($measures/Rest[duration/@z='2' and duration/@n='2'])"))
        assertEquals("0", score("count($measures/Chord)"))
        assertEquals("2", score("count($measures/TimeSig)"))
        assertEquals("3", score("$measures[1]/TimeSig/sigN"))
        assertEquals("8", score("$measures[1]/TimeSig/sigD"))
        assertEquals("2", score("$measures[3]/TimeSig/sigN"))
        assertEquals("2", score("$measures[3]/TimeSig/sigD"))
        assertEquals("3", score("count($measures/Tempo)"))
        assertEquals("1.0", score("$measures[1]/Tempo/tempo"))
        assertEquals("unicodeNote8thUp", score("$measures[1]/Tempo/text/sym"))
        assertEquals("2.5", score("$measures[3]/Tempo/tempo"))
        assertEquals("unicodeNoteHalfUp", score("$measures[3]/Tempo/text/sym"))
        assertEquals("2.5", score("$measures[4]/Tempo/tempo"))
        assertEquals("unicodeNoteQuarterUp", score("$measures[4]/Tempo/text/sym"))
    }

    @Test
    fun exports32BarsUsingSongSettingsWhenThereAreNoSections() = runBlocking {
        val score = readScore(MetronomeSong("song", "Utwór", MetronomeSetup()))

        assertEquals("32", score("count(/museScore/Score/Staff/Measure/Rest[duration/@z='4' and duration/@n='4'])"))
        assertEquals("2.0", score("/museScore/Score/Staff/Measure[1]/Tempo/tempo"))
        assertEquals("0", score("count(//RehearsalMark)"))
    }

    private suspend fun readScore(song: MetronomeSong): (String) -> String {
        val file = temporary.newFile()
        SongMuseScoreExport.write(song, file)
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val xpath = XPathFactory.newInstance().newXPath()
        val score = ZipFile(file).use { archive ->
            val manifest = archive.getInputStream(archive.getEntry("META-INF/container.xml")).use { parser.parse(it) }
            val path = xpath.evaluate("/container/rootfiles/rootfile/@full-path", manifest)
            archive.getInputStream(archive.getEntry(path)).use { parser.parse(it) }
        }
        return { xpath.evaluate(it, score) }
    }
}
