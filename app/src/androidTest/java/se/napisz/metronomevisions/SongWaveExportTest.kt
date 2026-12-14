package se.napisz.metronomevisions

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SongWaveExportTest {
    @Test
    fun rendersTheWrittenLoopCountAndMixesCuesBeforeTheSectionChange() = runBlocking {
        val firstSetup = MetronomeSetup(rhythm = listOf(Beat.ACCENT, Beat.REST), sound = ClickSound.USER)
        val secondSetup = MetronomeSetup(60, rhythm = listOf(Beat.REGULAR), sound = ClickSound.BELL)
        val cue = SectionCue.fromPcm(ShortArray(600) { 5_000 })
        val song = MetronomeSong(
            "song", "Utwór", MetronomeSetup(),
            listOf(
                SongSection("first", "Wstęp", 2, firstSetup, cue = cue, looped = true),
                SongSection("second", "Refren", 1, secondSetup, cue = cue),
            ),
        )
        val project = MetronomeProject("project", "Projekt", listOf(song))
        val clicks = mapOf(
            ClickSound.USER to ClickSamples(shortArrayOf(100), shortArrayOf(2_000)),
            ClickSound.BELL to ClickSamples(shortArrayOf(3_000), shortArrayOf(400)),
        )
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("song-test-", ".wav", cache)

        try {
            SongWaveExport.write(song, clicks, file)
            val bytes = file.readBytes()
            val wave = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun sample(frame: Int) = wave.getShort(PCM_WAVE_HEADER_BYTES + frame * Short.SIZE_BYTES).toInt()

            assertEquals("Projekt - Utwór.wav", SongWaveExport.fileName(project, song))
            assertEquals("RIFF", bytes.decodeToString(0, 4))
            assertEquals(48_000, wave.getInt(24))
            assertEquals(144_000 * Short.SIZE_BYTES, wave.getInt(40))
            assertEquals(PCM_WAVE_HEADER_BYTES + 144_000 * Short.SIZE_BYTES, bytes.size)
            assertEquals(2_000, sample(0))
            assertEquals(0, sample(24_000))
            assertEquals(5_900, sample(48_000))
            assertEquals(5_000, sample(48_001))
            assertEquals(0, sample(72_000))
            assertEquals(3_000, sample(96_000))
        } finally {
            file.delete()
        }
    }
}
