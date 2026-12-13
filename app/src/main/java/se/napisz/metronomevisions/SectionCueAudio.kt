package se.napisz.metronomevisions

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@SuppressLint("MissingPermission")
internal suspend fun recordSectionCue(context: Context, shouldFinish: () -> Boolean): SectionCue? =
    withContext(Dispatchers.IO) {
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED)
        val format = AudioFormat.ENCODING_PCM_16BIT
        val input = AudioFormat.CHANNEL_IN_MONO
        val minimum = AudioRecord.getMinBufferSize(CUE_SAMPLE_RATE, input, format)
        check(minimum > 0) { "Unsupported recording format" }
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, CUE_SAMPLE_RATE, input, format, minimum * 2)
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val samples = ShortArray(CUE_MAX_SAMPLES)
            var length = 0
            while (length < samples.size && !shouldFinish()) {
                ensureActive()
                val count = record.read(samples, length, minOf(CUE_SAMPLE_RATE / 50, samples.size - length))
                check(count > 0) { "Microphone read failed: $count" }
                length += count
            }
            SectionCue.fromRecording(samples, length)
        } finally {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            } finally {
                record.release()
            }
        }
    }

internal suspend fun previewSectionCue(cue: SectionCue) = withContext(Dispatchers.IO) {
    val samples = cue.samples
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setSampleRate(CUE_SAMPLE_RATE).build())
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
        .build()
    try {
        check(track.write(samples, 0, samples.size) == samples.size)
        track.play()
        while (track.playbackHeadPosition < samples.size) delay(20)
    } finally {
        track.release()
    }
}
