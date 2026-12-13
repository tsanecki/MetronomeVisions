package se.napisz.metronomevisions

import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

internal const val CUE_SAMPLE_RATE = 16_000
internal const val CUE_MAX_SECONDS = 5
internal const val CUE_MAX_SAMPLES = CUE_SAMPLE_RATE * CUE_MAX_SECONDS
private const val CUE_MAX_BYTES = CUE_MAX_SAMPLES * Short.SIZE_BYTES

internal class SectionCue private constructor(val encoded: String, val samples: ShortArray) {

    companion object {
        fun fromEncoded(encoded: String): SectionCue {
            require(encoded.length in 4..((CUE_MAX_BYTES + 2) / 3 * 4))
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            require(raw.size in 2..CUE_MAX_BYTES && raw.size % Short.SIZE_BYTES == 0)
            val samples = ShortArray(raw.size / Short.SIZE_BYTES)
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
            return SectionCue(encoded, samples)
        }

        fun fromRecording(samples: ShortArray, size: Int): SectionCue? {
            val trimmed = trimCueSilence(samples, size) ?: return null
            val peak = trimmed.maxOf { abs(it.toInt()) }
            val gain = (25_000f / peak).coerceAtMost(8f)
            for (index in trimmed.indices) trimmed[index] = (trimmed[index] * gain).toInt().toShort()
            return fromPcm(trimmed)
        }

        fun fromPcm(samples: ShortArray): SectionCue {
            require(samples.size in 1..CUE_MAX_SAMPLES)
            val bytes = ByteBuffer.allocate(samples.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(samples)
            return SectionCue(Base64.encodeToString(bytes.array(), Base64.NO_WRAP), samples)
        }
    }
}

internal fun trimCueSilence(samples: ShortArray, size: Int): ShortArray? {
    val windowSize = CUE_SAMPLE_RATE / 100
    var firstVoice = -1
    var lastVoiceEnd = 0
    for (start in 0 until size step windowSize) {
        val end = minOf(start + windowSize, size)
        var magnitude = 0
        for (index in start until end) magnitude += abs(samples[index].toInt())
        if (magnitude / (end - start) >= 180) {
            if (firstVoice == -1) firstVoice = start
            lastVoiceEnd = end
        }
    }
    if (firstVoice == -1) return null

    val start = (firstVoice - windowSize * 2).coerceAtLeast(0)
    val end = (lastVoiceEnd + windowSize * 2).coerceAtMost(size)
    return samples.copyOfRange(start, end)
}
