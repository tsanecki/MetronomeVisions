package se.napisz.metronomevisions

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object CueWave {
    private const val HEADER_BYTES = PCM_WAVE_HEADER_BYTES
    const val MAX_BYTES = HEADER_BYTES + CUE_MAX_SAMPLES * Short.SIZE_BYTES

    fun encode(cue: SectionCue): ByteArray {
        val pcmBytes = cue.samples.size * Short.SIZE_BYTES
        val wave = ByteBuffer.allocate(HEADER_BYTES + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        wave.put(pcmWaveHeader(CUE_SAMPLE_RATE, pcmBytes.toLong()))
        wave.asShortBuffer().put(cue.samples)
        return wave.array()
    }

    fun decode(bytes: ByteArray): SectionCue {
        if (bytes.size !in (HEADER_BYTES + Short.SIZE_BYTES)..MAX_BYTES) {
            throw IOException("Invalid cue length")
        }
        val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        // MVPZ stores a single mono 16-bit PCM chunk without WAV metadata.
        val pcmBytes = bytes.size - HEADER_BYTES
        val expected = pcmWaveHeader(CUE_SAMPLE_RATE, pcmBytes.toLong())
        if (pcmBytes % Short.SIZE_BYTES != 0 || !bytes.copyOfRange(0, HEADER_BYTES).contentEquals(expected)) {
            throw IOException("Invalid cue WAV header")
        }
        pcm.position(HEADER_BYTES)
        val samples = ShortArray(pcmBytes / Short.SIZE_BYTES)
        pcm.asShortBuffer().get(samples)
        return SectionCue.fromPcm(samples)
    }

}

internal const val PCM_WAVE_HEADER_BYTES = 44
internal const val MAX_PCM_WAVE_DATA_BYTES = 0xffff_ffffL - (PCM_WAVE_HEADER_BYTES - 8)

internal fun pcmWaveHeader(sampleRate: Int, pcmBytes: Long, channels: Int = 1): ByteArray {
    require(channels in 1..2)
    val frameBytes = channels * Short.SIZE_BYTES
    require(pcmBytes in 0..MAX_PCM_WAVE_DATA_BYTES && pcmBytes % frameBytes == 0L)
    return ByteBuffer.allocate(PCM_WAVE_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".encodeToByteArray()).putInt((PCM_WAVE_HEADER_BYTES - 8 + pcmBytes).toInt())
        .put("WAVEfmt ".encodeToByteArray()).putInt(16)
        .putShort(1).putShort(channels.toShort()).putInt(sampleRate)
        .putInt(sampleRate * frameBytes).putShort(frameBytes.toShort()).putShort(16)
        .put("data".encodeToByteArray()).putInt(pcmBytes.toInt())
        .array()
}
