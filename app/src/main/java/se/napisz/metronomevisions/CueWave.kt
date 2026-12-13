package se.napisz.metronomevisions

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object CueWave {
    private const val HEADER_BYTES = 44
    const val MAX_BYTES = HEADER_BYTES + CUE_MAX_SAMPLES * Short.SIZE_BYTES

    fun encode(cue: SectionCue): ByteArray {
        val pcmBytes = cue.samples.size * Short.SIZE_BYTES
        val wave = ByteBuffer.allocate(HEADER_BYTES + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        writeHeader(wave, pcmBytes)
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
        val expected = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        writeHeader(expected, pcmBytes)
        if (pcmBytes % Short.SIZE_BYTES != 0 || !bytes.copyOfRange(0, HEADER_BYTES).contentEquals(expected.array())) {
            throw IOException("Invalid cue WAV header")
        }
        pcm.position(HEADER_BYTES)
        val samples = ShortArray(pcmBytes / Short.SIZE_BYTES)
        pcm.asShortBuffer().get(samples)
        return SectionCue.fromPcm(samples)
    }

    private fun writeHeader(wave: ByteBuffer, pcmBytes: Int) {
        wave.put("RIFF".encodeToByteArray()).putInt(36 + pcmBytes)
            .put("WAVEfmt ".encodeToByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(CUE_SAMPLE_RATE)
            .putInt(CUE_SAMPLE_RATE * Short.SIZE_BYTES).putShort(Short.SIZE_BYTES.toShort()).putShort(16)
            .put("data".encodeToByteArray()).putInt(pcmBytes)
    }
}
