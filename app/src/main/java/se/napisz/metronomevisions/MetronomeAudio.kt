package se.napisz.metronomevisions

import android.content.res.Resources
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val OUTPUT_CHANNELS = 2
private const val PCM_FRAME_BYTES = OUTPUT_CHANNELS * Short.SIZE_BYTES

internal class MetronomeAudio(
    private val audioManager: AudioManager,
    resources: Resources,
    private val userClickStore: UserClickStore,
    initialPolyrhythmSeparation: Int,
) {
    @Volatile
    var polyrhythmSeparation: Int = initialPolyrhythmSeparation

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "MetronomeAudio") }

    private var decodedClicks: Map<ClickSound, DecodedClick> = emptyMap()
    private var preparedClicks: Map<ClickSound, ClickSamples> = emptyMap()
    private var preparedSampleRate = 0
    private var preparedUserClicks: UserClicks? = null

    init {
        // Decode before starting the audio track, while the worker still has normal priority.
        worker.execute {
            userClickStore.load()
            decodedClicks = decodeClickSounds(resources)
        }
    }

    @Volatile
    private var activePlayback: Playback? = null

    private sealed interface Command {
        data class Update(val plan: PlaybackPlan) : Command
        data class Transition(val transition: BarTransition) : Command
    }

    private class Playback(val start: PlaybackStart, initiallyPaused: Boolean) {
        val commands = ConcurrentLinkedQueue<Command>()
        val playedBeat = MutableStateFlow<BeatFrame?>(null)

        @Volatile
        var pauseGate: CountDownLatch? = if (initiallyPaused) CountDownLatch(1) else null
            private set

        fun pause() {
            if (pauseGate == null) pauseGate = CountDownLatch(1)
        }

        fun resume() {
            val gate = pauseGate
            pauseGate = null
            gate?.countDown()
        }

        fun applyCommands(renderer: ClickRenderer) {
            while (true) {
                when (val command = commands.poll() ?: return) {
                    is Command.Update -> renderer.updatePlan(command.plan)
                    is Command.Transition -> renderer.queueTransition(command.transition)
                }
            }
        }
    }

    // Playback controls are called on the main thread.
    fun start(
        start: PlaybackStart,
        initiallyPaused: Boolean = false,
        onFinished: (failed: Boolean) -> Unit,
    ): StateFlow<BeatFrame?> {
        val previous = activePlayback
        val playback = Playback(start, initiallyPaused)
        activePlayback = playback
        previous?.resume()
        worker.execute {
            try {
                if (activePlayback === playback) {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                    play(playback)
                    finish(playback, failed = false, onFinished)
                }
            } catch (error: RuntimeException) {
                Log.e("MetronomeAudio", "Playback failed", error)
                finish(playback, failed = true, onFinished)
            }
        }
        return playback.playedBeat.asStateFlow()
    }

    private fun finish(playback: Playback, failed: Boolean, onFinished: (Boolean) -> Unit) {
        mainHandler.post {
            if (activePlayback === playback) {
                activePlayback = null
                onFinished(failed)
            }
        }
    }

    fun update(plan: PlaybackPlan) {
        activePlayback?.commands?.add(Command.Update(plan))
    }

    fun transitionAtNextBar(destination: PlaybackStart?) {
        activePlayback?.commands?.add(Command.Transition(BarTransition(destination)))
    }

    fun pause() {
        activePlayback?.pause()
    }

    fun resume() {
        activePlayback?.resume()
    }

    fun stop() {
        val playback = activePlayback
        activePlayback = null
        playback?.resume()
    }

    fun close() {
        stop()
        worker.shutdown()
    }

    private fun play(playback: Playback) {
        val sampleRate = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
            ?.toIntOrNull()?.takeIf { it > 0 }
            ?: AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
        val burstFrames = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
            ?.toIntOrNull()?.takeIf { it > 0 } ?: (sampleRate / 200)
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBytes > 0) { "Unsupported output format: ${sampleRate} Hz" }

        val track = createTrack(sampleRate, maxOf(minBytes, burstFrames * PCM_FRAME_BYTES * 4))
        val position = AudioPlaybackPosition(sampleRate)
        try {
            check(track.state == AudioTrack.STATE_INITIALIZED)
            track.setBufferSizeInFrames(maxOf(minBytes / PCM_FRAME_BYTES, burstFrames * 2))

            track.addOnRoutingChangedListener(position, mainHandler)
            val timeline = BeatTimeline()
            val renderer = ClickRenderer(
                track.sampleRate, timeline::enqueue, clicksForRate(track.sampleRate),
                playback.start.barIndex, playback.start.plan, stereo = true,
            )
            val initialFrames = track.bufferSizeInFrames
            val initialBuffer = ShortArray(initialFrames * OUTPUT_CHANNELS)
            val buffer = ShortArray(burstFrames * OUTPUT_CHANNELS)
            if (!awaitResume(playback)) return
            playback.applyCommands(renderer)
            renderer.render(initialBuffer, polyrhythmSeparation)
            val queued = track.write(initialBuffer, 0, initialBuffer.size, AudioTrack.WRITE_NON_BLOCKING)
            check(queued >= 0) { "AudioTrack prefill failed: $queued" }
            if (!awaitResume(playback)) return

            track.play()
            write(track, initialBuffer, queued, playback)
            var writtenFrames = initialFrames.toLong()
            while (activePlayback === playback) {
                if (playback.pauseGate != null) {
                    track.pause()
                    val pausedFrame = position.readHead(track, writtenFrames)
                    timeline.advanceTo(pausedFrame)?.let { playback.playedBeat.value = it }
                    if (!awaitResume(playback)) return
                    position.invalidateTimestamp()
                    track.play()
                }

                val playedFrame = position.read(track, writtenFrames)
                timeline.advanceTo(playedFrame)?.let { playback.playedBeat.value = it }
                if (renderer.endFrame?.let { playedFrame >= it } == true) return

                playback.applyCommands(renderer)
                renderer.render(buffer, polyrhythmSeparation)
                write(track, buffer, 0, playback)
                writtenFrames += burstFrames
            }
        } finally {
            try {
                track.removeOnRoutingChangedListener(position)
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                track.flush()
            } finally {
                track.release()
            }
        }
    }

    private fun awaitResume(playback: Playback): Boolean {
        while (activePlayback === playback) {
            val pauseGate = playback.pauseGate ?: return true
            pauseGate.await()
        }
        return false
    }

    private fun clicksForRate(sampleRate: Int): Map<ClickSound, ClickSamples> {
        val userClicks = userClickStore.clicks.value
        if (preparedSampleRate != sampleRate) {
            preparedClicks = decodedClicks.mapValues { (_, clip) -> clip.prepare(sampleRate) }
            preparedSampleRate = sampleRate
            preparedUserClicks = null
        }
        if (preparedUserClicks !== userClicks) {
            val custom = userClicks.prepare(sampleRate)
            preparedClicks = if (custom == null) preparedClicks - ClickSound.USER
                else preparedClicks + (ClickSound.USER to custom)
            preparedUserClicks = userClicks
        }
        return preparedClicks
    }

    private fun write(track: AudioTrack, buffer: ShortArray, start: Int, playback: Playback) {
        var offset = start
        while (offset < buffer.size && activePlayback === playback) {
            val written = track.write(buffer, offset, buffer.size - offset, AudioTrack.WRITE_BLOCKING)
            check(written > 0) { "AudioTrack write failed: $written" }
            offset += written
        }
    }

    @Suppress("DEPRECATION")
    private fun createTrack(sampleRate: Int, bufferBytes: Int): AudioTrack {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        val builder = AudioTrack.Builder()
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufferBytes)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        } else {
            attributes.setFlags(AudioAttributes.FLAG_LOW_LATENCY)
        }
        return builder.setAudioAttributes(attributes.build()).build()
    }

    private class AudioPlaybackPosition(private val sampleRate: Int) : AudioRouting.OnRoutingChangedListener {
        private val timestamp = AudioTimestamp()
        private val routeChanged = AtomicBoolean(true)
        private var hasTimestamp = false
        private var nextPollNanos = 0L
        private var underruns = 0

        override fun onRoutingChanged(router: AudioRouting) = invalidateTimestamp()

        fun invalidateTimestamp() {
            routeChanged.set(true)
        }

        fun readHead(track: AudioTrack, writtenFrames: Long): Long {
            val head = unwrap(track.playbackHeadPosition.toLong(), writtenFrames)
            return if (head == 0L) -1L else head - 1
        }

        fun read(track: AudioTrack, writtenFrames: Long): Long {
            val now = System.nanoTime()
            val currentUnderruns = track.underrunCount
            if (routeChanged.getAndSet(false) || currentUnderruns != underruns) {
                hasTimestamp = false
                nextPollNanos = now
                underruns = currentUnderruns
            }

            if (now >= nextPollNanos) {
                val lastFrame = timestamp.framePosition
                val hadTimestamp = hasTimestamp
                hasTimestamp = track.getTimestamp(timestamp)
                nextPollNanos = now + when {
                    !hasTimestamp -> 1_000_000_000L
                    hadTimestamp && timestamp.framePosition != lastFrame -> 10_000_000_000L
                    else -> 100_000_000L
                }
            }

            val position = if (hasTimestamp) {
                val elapsedFrames = ((now - timestamp.nanoTime) * (sampleRate / 1_000_000_000.0)).toLong()
                unwrap(timestamp.framePosition, writtenFrames) + elapsedFrames
            } else {
                readHead(track, writtenFrames)
            }
            return minOf(position, writtenFrames - 1)
        }

        // AudioTrack exposes a wrapping 32-bit position. Its distance from the write head
        // is always much smaller than the wrap interval.
        private fun unwrap(frame: Long, writtenFrames: Long): Long =
            writtenFrames + (frame - writtenFrames).toInt()
    }
}
