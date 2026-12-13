package se.napisz.metronomevisions

import android.content.res.Resources
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class ClickSound(@field:RawRes val resourceId: Int?, @field:StringRes val labelId: Int) {
    MECHANICAL(R.raw.mechanical, R.string.sound_mechanical),
    ELECTRONIC(R.raw.electronic, R.string.sound_electronic),
    STICK_CLICK(R.raw.stick_click, R.string.sound_stick_click),
    WOODBLOCK(R.raw.woodblock, R.string.sound_woodblock),
    CLAVE(R.raw.clave, R.string.sound_clave),
    COWBELL(R.raw.cowbell, R.string.sound_cowbell),
    HIHAT(R.raw.hihat, R.string.sound_hihat),
    BELL(R.raw.bell, R.string.sound_bell),
    SILENCE(null, R.string.sound_silence);

    companion object {
        fun fromStoredName(name: String): ClickSound =
            entries.find { it.name == name } ?: MECHANICAL
    }
}

internal class ClickSamples(val regular: ShortArray, val accented: ShortArray)

internal class DecodedClick(private val pcm: ShortArray, private val sampleRate: Int) {
    fun prepare(outputRate: Int): ClickSamples {
        val peak = pcm.maxOf { abs(it.toInt()) }.coerceAtLeast(1)
        fun resample(volume: Double, pitchMultiplier: Double): ShortArray {
            val step = sampleRate.toDouble() * pitchMultiplier / outputRate
            val frameCount = (pcm.size / step).roundToInt().coerceAtLeast(1)
            val gain = volume * Short.MAX_VALUE / peak
            return ShortArray(frameCount) { index ->
                val position = index * step
                val left = position.toInt().coerceAtMost(pcm.lastIndex)
                val right = (left + 1).coerceAtMost(pcm.lastIndex)
                val sample = pcm[left] + (pcm[right] - pcm[left]) * (position - left)
                (sample * gain).roundToInt().toShort()
            }
        }

        return ClickSamples(
            regular = resample(volume = 0.58, pitchMultiplier = 1.0),
            accented = resample(volume = 0.92, pitchMultiplier = 1.5),
        )
    }
}

internal fun decodeClickSounds(resources: Resources): Map<ClickSound, DecodedClick> = buildMap {
    for (sound in ClickSound.entries) {
        val resourceId = sound.resourceId ?: continue
        try {
            put(sound, decodeClick(resources, resourceId))
        } catch (error: Exception) {
            Log.w("MetronomeAudio", "Could not decode ${sound.name}", error)
        }
    }
}

private fun decodeClick(resources: Resources, @RawRes resourceId: Int): DecodedClick {
    val extractor = MediaExtractor()
    try {
        val asset = checkNotNull(resources.openRawResourceFd(resourceId))
        asset.use {
            extractor.setDataSource(it.fileDescriptor, it.startOffset, it.length)
        }
        val format = extractor.getTrackFormat(0)
        extractor.selectTrack(0)
        val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            return readPcm(decoder, extractor, format)
        } finally {
            decoder.release()
        }
    } finally {
        extractor.release()
    }
}

private fun readPcm(decoder: MediaCodec, extractor: MediaExtractor, inputFormat: MediaFormat): DecodedClick {
    val bytes = ByteArrayOutputStream()
    val info = MediaCodec.BufferInfo()
    var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    var inputEnded = false
    val deadline = SystemClock.elapsedRealtime() + 4_000

    while (true) {
        check(SystemClock.elapsedRealtime() < deadline) { "Timed out decoding click" }
        if (!inputEnded) {
            val input = decoder.dequeueInputBuffer(10_000)
            if (input >= 0) {
                val buffer = checkNotNull(decoder.getInputBuffer(input))
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputEnded = true
                } else {
                    decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }

        val output = decoder.dequeueOutputBuffer(info, 10_000)
        if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val format = decoder.outputFormat
            check(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1) { "Expected a mono click" }
            if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                check(format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
            }
            sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else if (output >= 0) {
            try {
                if (info.size > 0) {
                    val buffer = checkNotNull(decoder.getOutputBuffer(output))
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val chunk = ByteArray(info.size).also { buffer.get(it) }
                    bytes.write(chunk)
                }
            } finally {
                decoder.releaseOutputBuffer(output, false)
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }

    check(bytes.size() > 0 && bytes.size() % Short.SIZE_BYTES == 0) { "Invalid PCM data" }
    val pcm = ShortArray(bytes.size() / Short.SIZE_BYTES)
    ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm)
    return DecodedClick(pcm, sampleRate)
}
