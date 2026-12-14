package se.napisz.metronomevisions

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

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
                        SongSection(
                            "chorus", "Refren", 7,
                            MetronomeSetup(95, NoteValue.SIXTEENTH, listOf(Beat.REST, Beat.ACCENT), NoteValue.HALF, ClickSound.BELL),
                            looped = true,
                        ),
                    ),
                ),
                MetronomeSong("two", "Finał", MetronomeSetup(80, NoteValue.HALF)),
            ),
        )
        val bytes = archive(project)
        val entries = readEntries(bytes)
        assertEquals(setOf("project.json", "songs/1.json", "songs/2.json"), entries.keys)
        val manifest = JSONObject(entries.getValue("project.json").decodeToString())
        assertEquals(2, manifest.getInt("version"))
        assertEquals("songs/1.json", manifest.getJSONArray("songs").getString(0))
        assertEquals("songs/2.json", manifest.getJSONArray("songs").getString(1))
        assertEquals("Próba _ koncert.mvpz", ProjectArchive.fileName(project))

        val restored = ProjectArchive.read(bytes.inputStream(), cacheDir)
        assertEquals(project.name, restored.name)
        assertNotEquals(project.id, restored.id)
        assertNotEquals(project.songs.map { it.id }, restored.songs.map { it.id })
        assertEquals(project.songs.map { it.name to it.setup }, restored.songs.map { it.name to it.setup })
        val originalSections = project.songs.first().sections
        val importedSections = restored.songs.first().sections
        assertEquals(originalSections.map { it.name to it.repeats }, importedSections.map { it.name to it.repeats })
        assertEquals(originalSections.map { it.looped }, importedSections.map { it.looped })
        assertEquals(originalSections.map { it.setup }, importedSections.map { it.setup })
        assertNotEquals(originalSections.map { it.id }, importedSections.map { it.id })
        assertEquals(emptyList<SongSection>(), restored.songs.last().sections)
    }

    @Test
    fun restoredCuePlaysInTheBarBeforeItsSection() {
        val cue = checkNotNull(SectionCue.fromRecording(ShortArray(1_600) { 1_000 }, 1_600))
        val setup = MetronomeSetup(rhythm = listOf(Beat.ACCENT), sound = ClickSound.SILENCE)
        val song = MetronomeSong(
            "song", "Utwór", setup,
            listOf(
                SongSection("first", "Wstęp", 2, setup),
                SongSection("next", "Refren", 1, setup, cue),
            ),
        )
        val project = MetronomeProject("source", "Próba", listOf(song))
        val bytes = archive(project)
        val entries = readEntries(bytes)
        val cuePath = "songs/1/cues/2.wav"
        assertEquals(setOf("project.json", "songs/1.json", cuePath), entries.keys)
        val storedSection = JSONObject(entries.getValue("songs/1.json").decodeToString())
            .getJSONArray("sections").getJSONObject(1)
        assertEquals(cuePath, storedSection.getString("cue"))
        assertFalse(storedSection.has("cuePcm16"))
        assertEquals("RIFF", entries.getValue(cuePath).decodeToString(0, 4))

        val restored = ProjectArchive.read(bytes.inputStream(), cacheDir).songs.single()
        assertEquals(cue.encoded, restored.sections.last().cue?.encoded)

        val audio = ShortArray(48_001)
        ClickRenderer(48_000).render(audio, restored.playbackPlan())

        assertEquals(0, audio[23_999].toInt())
        assertNotEquals(0, audio[24_000].toInt())
        assertEquals(0, audio[48_000].toInt())
    }

    @Test
    fun versionOneArchiveRestoresInlineCue() {
        val cue = SectionCue.fromPcm(shortArrayOf(-12_345, 0, 8_765))
        val setup = MetronomeSetup()
        val song = MetronomeSong("song", "Utwór", setup, listOf(SongSection("verse", "Zwrotka", 1, setup, cue)))
        val project = MetronomeProject("old", "Próba", listOf(song))
        val json = JSONObject().put("version", 1).put("project", ProjectJson.encode(project))
        val bytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("project.json"))
                zip.write(json.toString().encodeToByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        val restored = ProjectArchive.read(bytes.inputStream(), cacheDir)
        assertEquals(cue.encoded, restored.songs.single().sections.single().cue?.encoded)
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

    private fun readEntries(bytes: ByteArray): Map<String, ByteArray> =
        ZipInputStream(bytes.inputStream()).use { zip ->
            buildMap {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    put(entry.name, zip.readBytes())
                }
            }
        }

    private fun archive(project: MetronomeProject): ByteArray =
        ByteArrayOutputStream().also { ProjectArchive.write(project, it) }.toByteArray()
}
