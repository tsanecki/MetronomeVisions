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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val MAX_CLICK_SECONDS = 20
internal val CLICK_SAMPLE_RATES = 8_000..192_000

internal enum class ClickSound(@field:RawRes val resourceId: Int?, @field:StringRes val labelId: Int) {
    MECHANICAL(R.raw.mechanical, R.string.sound_mechanical),
    ELECTRONIC(R.raw.electronic, R.string.sound_electronic),
    STICK_CLICK(R.raw.stick_click, R.string.sound_stick_click),
    WOODBLOCK(R.raw.woodblock, R.string.sound_woodblock),
    CLAVE(R.raw.clave, R.string.sound_clave),
    COWBELL(R.raw.cowbell, R.string.sound_cowbell),
    HIHAT(R.raw.hihat, R.string.sound_hihat),
    BELL(R.raw.bell, R.string.sound_bell),
    SILENCE(null, R.string.sound_silence),
    USER(null, R.string.sound_user);

    companion object {
        fun fromStoredName(name: String): ClickSound =
            entries.find { it.name == name } ?: MECHANICAL
    }
}

internal class ClickSamples(val regular: ShortArray, val accented: ShortArray)

internal class DecodedClick(val pcm: ShortArray, val sampleRate: Int) {
    private val peak = pcm.maxOf { abs(it.toInt()) }.coerceAtLeast(1)

    fun prepare(outputRate: Int): ClickSamples = ClickSamples(
        regular = resample(outputRate, volume = 0.58, pitchMultiplier = 1.0),
        accented = resample(outputRate, volume = 0.92, pitchMultiplier = 1.5),
    )

    fun resample(outputRate: Int, volume: Double, pitchMultiplier: Double): ShortArray {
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
}

internal fun decodeClickSounds(resources: Resources): Map<ClickSound, DecodedClick> = buildMap {
    for (sound in ClickSound.entries) {
        val resourceId = sound.resourceId ?: continue
        try {
            put(sound, decodeResourceClick(resources, resourceId))
        } catch (error: Exception) {
            Log.w("MetronomeAudio", "Could not decode ${sound.name}", error)
        }
    }
}

private fun decodeResourceClick(resources: Resources, @RawRes resourceId: Int): DecodedClick =
    decodeClick {
        checkNotNull(resources.openRawResourceFd(resourceId)).use { asset ->
            setDataSource(asset.fileDescriptor, asset.startOffset, asset.length)
        }
    }

internal fun decodeClick(openSource: MediaExtractor.() -> Unit): DecodedClick {
    val extractor = MediaExtractor()
    try {
        extractor.openSource()
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: error("No audio track")
        val format = extractor.getTrackFormat(track)
        val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
        extractor.selectTrack(track)
        if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
            val pcm = MonoPcm(format)
            val buffer = ByteBuffer.allocateDirect(128 * 1024)
            while (!pcm.isFull) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                pcm.append(buffer, 0, size)
                if (!extractor.advance()) break
            }
            return pcm.finish()
        }

        val decoder = MediaCodec.createDecoderByType(mime)
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            return readPcm(decoder, extractor)
        } finally {
            decoder.release()
        }
    } finally {
        extractor.release()
    }
}

private fun readPcm(decoder: MediaCodec, extractor: MediaExtractor): DecodedClick {
    val info = MediaCodec.BufferInfo()
    var pcm: MonoPcm? = null
    var inputEnded = false
    val deadline = SystemClock.elapsedRealtime() + 8_000

    while (true) {
        check(SystemClock.elapsedRealtime() < deadline) { "Timed out decoding click" }
        if (!inputEnded) {
            val input = decoder.dequeueInputBuffer(10_000)
            if (input >= 0) {
                val buffer = checkNotNull(decoder.getInputBuffer(input))
                buffer.clear()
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
        if (output >= 0) {
            try {
                if (info.size > 0) {
                    val current = pcm ?: MonoPcm(decoder.getOutputFormat(output)).also { pcm = it }
                    current.append(checkNotNull(decoder.getOutputBuffer(output)), info.offset, info.size)
                }
            } finally {
                decoder.releaseOutputBuffer(output, false)
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || pcm?.isFull == true) break
        }
    }
    return checkNotNull(pcm) { "No audio samples" }.finish()
}

private class MonoPcm(format: MediaFormat) {
    private val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).also {
        require(it in CLICK_SAMPLE_RATES)
    }
    private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).also { require(it in 1..8) }
    private val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
        format.getInteger(MediaFormat.KEY_PCM_ENCODING)
    } else {
        AudioFormat.ENCODING_PCM_16BIT
    }
    private val sampleBytes = when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 1
        AudioFormat.ENCODING_PCM_16BIT -> 2
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 4
        else -> error("Unsupported PCM encoding")
    }
    private val samples = ShortArray(sampleRate * MAX_CLICK_SECONDS)
    private var size = 0
    val isFull: Boolean get() = size == samples.size

    fun append(buffer: ByteBuffer, offset: Int, byteCount: Int) {
        val frames = minOf(byteCount / (channels * sampleBytes), samples.size - size)
        val data = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { position(offset) }
        repeat(frames) {
            var sum = 0
            repeat(channels) {
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> ((data.get().toInt() and 0xff) - 128) shl 8
                    AudioFormat.ENCODING_PCM_16BIT -> data.short.toInt()
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                        data.get()
                        val middle = data.get().toInt() and 0xff
                        (data.get().toInt() shl 8) or middle
                    }
                    AudioFormat.ENCODING_PCM_32BIT -> data.int shr 16
                    else -> (data.float.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt()
                }
            }
            samples[size++] = (sum / channels).toShort()
        }
    }

    fun finish(): DecodedClick {
        check(size > 0) { "Invalid PCM data" }
        return DecodedClick(samples.copyOf(size), sampleRate)
    }
}
