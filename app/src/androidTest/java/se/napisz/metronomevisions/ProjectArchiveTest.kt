package se.napisz.metronomevisions

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
class ProjectArchiveTest {
    private val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    @Test
    fun roundTripPreservesSettingsAndSongOrderWithFreshIds() {
        val project = MetronomeProject(
            id = "source",
            name = "Próba / koncert",
            songs = listOf(
                MetronomeSong(
                    "one",
                    "Wstęp",
                    MetronomeSetup(137, NoteValue.EIGHTH, listOf(Beat.REST, Beat.ACCENT), NoteValue.WHOLE, ClickSound.WOODBLOCK),
                    sections = listOf(
                        SongSection("verse", "Zwrotka", 4, MetronomeSetup()),
                        SongSection("chorus", "Refren", null, MetronomeSetup(
                            95, NoteValue.SIXTEENTH, listOf(Beat.REST, Beat.ACCENT), NoteValue.HALF, ClickSound.BELL,
                        )),
                    ),
                ),
                MetronomeSong("two", "Finał", MetronomeSetup(80, NoteValue.HALF)),
            ),
        )
        val bytes = archive(project)
        ZipInputStream(bytes.inputStream()).use { zip ->
            assertEquals("project.json", zip.nextEntry.name)
        }
        assertEquals("Próba _ koncert.mvpz", ProjectArchive.fileName(project))

        val restored = ProjectArchive.read(bytes.inputStream(), cacheDir)
        assertEquals(project.name, restored.name)
        assertNotEquals(project.id, restored.id)
        assertNotEquals(project.songs.map { it.id }, restored.songs.map { it.id })
        assertEquals(project.songs.map { it.name to it.setup }, restored.songs.map { it.name to it.setup })
        val originalSections = project.songs.first().sections
        val importedSections = restored.songs.first().sections
        assertEquals(originalSections.map { it.name to it.repeats }, importedSections.map { it.name to it.repeats })
        assertEquals(originalSections.map { it.setup }, importedSections.map { it.setup })
        assertNotEquals(originalSections.map { it.id }, importedSections.map { it.id })
        assertEquals(emptyList<SongSection>(), restored.songs.last().sections)
    }

    @Test
    fun oldProjectsKeepTheirOriginalClickRate() {
        val oldSong = MetronomeSong("song", "Dawny utwór", MetronomeSetup(137, NoteValue.EIGHTH))
        val json = ProjectJson.encode(MetronomeProject("old", "Projekt", listOf(oldSong)))
        json.getJSONArray("songs").getJSONObject(0).apply {
            remove("tempoDenominator")
            remove("sections")
            remove("sound")
        }

        val restored = ProjectJson.decode("old", json).songs.single()
        assertEquals(emptyList<SongSection>(), restored.sections)

        assertEquals(NoteValue.EIGHTH, restored.setup.tempoNote)
        assertEquals(ClickSound.MECHANICAL, restored.setup.sound)
        assertEquals(137.0, restored.setup.audioSettings().bpm, 0.0)
    }

    @Test
    fun legacySectionsInheritTheirSongSettings() {
        val setup = MetronomeSetup(137, NoteValue.EIGHTH, listOf(Beat.REST, Beat.ACCENT), NoteValue.HALF, ClickSound.BELL)
        val song = MetronomeSong("song", "Dawny utwór", setup, listOf(SongSection("verse", "Zwrotka", 2, setup)))
        val json = ProjectJson.encode(MetronomeProject("old", "Projekt", listOf(song)))
        json.getJSONArray("songs").getJSONObject(0).getJSONArray("sections").getJSONObject(0).apply {
            remove("setup")
            remove("looped")
        }

        assertEquals(song, ProjectJson.decode("old", json).songs.single())
    }

    @Test
    fun emptyProjectCanBeTransferredAndTruncatedArchiveIsRejected() {
        val project = MetronomeProject("empty", "Projekt bez utworów", emptyList())
        val bytes = archive(project)

        assertEquals(emptyList<MetronomeSong>(), ProjectArchive.read(bytes.inputStream(), cacheDir).songs)
        assertThrows(IOException::class.java) {
            ProjectArchive.read(bytes.copyOf(bytes.size - 22).inputStream(), cacheDir)
        }
    }

    private fun archive(project: MetronomeProject): ByteArray =
        ByteArrayOutputStream().also { ProjectArchive.write(project, it) }.toByteArray()
}
