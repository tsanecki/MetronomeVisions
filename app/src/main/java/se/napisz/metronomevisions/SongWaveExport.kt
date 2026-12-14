package se.napisz.metronomevisions

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

internal object SongWaveExport {
    const val SAMPLE_RATE = 48_000
    fun fileName(project: MetronomeProject, song: MetronomeSong): String =
        songExportFileName(project, song, "wav")

    suspend fun write(
        song: MetronomeSong,
        clicks: Map<ClickSound, ClickSamples>,
        output: File,
        polyrhythmSeparation: Int = DEFAULT_POLYRHYTHM_SEPARATION,
    ) = withContext(Dispatchers.IO) {
        val stereo = if (song.sections.isEmpty()) song.setup.activePolyrhythm != null
            else song.sections.any { it.setup.activePolyrhythm != null }
        val channels = if (stereo) 2 else 1
        val frameBytes = channels * Short.SIZE_BYTES
        val blockFrames = 4_096
        val expectedFrames = if (song.sections.isEmpty()) {
            framesPerBar(song.setup) * DEFAULT_SONG_EXPORT_BARS
        } else {
            song.sections.sumOf { framesPerBar(it.setup) * it.repeats }
        }
        if (expectedFrames.roundToLong() > MAX_PCM_WAVE_DATA_BYTES / frameBytes) {
            throw IOException("Song is too long for a WAV file")
        }

        val plan = song.playbackPlan(finite = true, barsWithoutSections = DEFAULT_SONG_EXPORT_BARS)
        val renderer = ClickRenderer(SAMPLE_RATE, clickSounds = clicks, initialPlan = plan, stereo = stereo)
        val buffer = ShortArray(blockFrames * channels)
        val pcm = ByteBuffer.allocate(buffer.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        RandomAccessFile(output, "rw").use { file ->
            file.setLength(0)
            file.seek(PCM_WAVE_HEADER_BYTES.toLong())
            var writtenFrames = 0L
            while (renderer.endFrame == null) {
                ensureActive()
                renderer.render(buffer, polyrhythmSeparation)
                val frames = renderer.endFrame?.let { (it - writtenFrames).toInt() } ?: blockFrames
                pcm.asShortBuffer().put(buffer, 0, frames * channels)
                file.write(pcm.array(), 0, frames * frameBytes)
                writtenFrames += frames
            }
            file.seek(0)
            file.write(pcmWaveHeader(SAMPLE_RATE, writtenFrames * frameBytes, channels))
        }
    }

    private fun framesPerBar(setup: MetronomeSetup): Double {
        val settings = setup.audioSettings()
        return SAMPLE_RATE * 60.0 / settings.bpm * settings.beats.size
    }
}
