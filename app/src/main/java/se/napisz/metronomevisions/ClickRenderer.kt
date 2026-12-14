package se.napisz.metronomevisions

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToLong
import kotlin.math.sin

internal enum class Beat {
    ACCENT,
    REGULAR,
    REST;

    fun next(): Beat = when (this) {
        ACCENT -> REGULAR
        REGULAR -> REST
        REST -> ACCENT
    }
}

internal fun defaultBeats(count: Int): List<Beat> =
    List(count) { index -> if (index == 0) Beat.ACCENT else Beat.REGULAR }

internal fun interface PlaybackPlan {
    val songId: String? get() = null
    val endBarExclusive: Long? get() = null
    fun settingsAt(barIndex: Long): MetronomeSettings
    fun nextBarAfter(barIndex: Long): Long = barIndex + 1
    fun cueAt(barIndex: Long): ShortArray? = null
    fun cueBeforeNextSection(barIndex: Long): ShortArray? = null
}

internal data class PlaybackStart(val plan: PlaybackPlan, val barIndex: Long = 0L)
internal data class BarTransition(val destination: PlaybackStart?)

internal data class MetronomeSettings(
    val bpm: Double,
    val beats: List<Beat>,
    val sound: ClickSound = ClickSound.MECHANICAL,
    val polyrhythm: Polyrhythm? = null,
    val swing: Swing = Swing.STRAIGHT,
) : PlaybackPlan {
    constructor(bpm: Int, beats: List<Beat>) : this(bpm.toDouble(), beats)

    init {
        require(beats.isNotEmpty())
    }

    override fun settingsAt(barIndex: Long): MetronomeSettings = this
}

internal data class BeatFrame(
    val frame: Long,
    val index: Int,
    val beat: Beat,
    val barIndex: Long,
    val beatsPerBar: Int,
    val songId: String? = null,
    val primaryFrame: Long = frame,
    val overlayIndex: Int? = null,
    val overlayBeat: Beat? = null,
    val overlayBeatsPerBar: Int = 0,
)

internal class BeatTimeline {
    private val pending = ArrayDeque<BeatFrame>()

    fun enqueue(beat: BeatFrame) {
        pending.addLast(beat)
    }

    fun advanceTo(frame: Long): BeatFrame? {
        var played: BeatFrame? = null
        while (pending.firstOrNull()?.let { it.frame <= frame } == true) {
            played = pending.removeFirst()
        }
        return played
    }
}

internal class ClickRenderer(
    private val sampleRate: Int,
    private val onBeat: ((BeatFrame) -> Unit)? = null,
    private val clickSounds: Map<ClickSound, ClickSamples> = emptyMap(),
    startBar: Long = 0L,
    initialPlan: PlaybackPlan? = null,
    private val stereo: Boolean = false,
) {
    private val channels = if (stereo) 2 else 1
    private val regularClick = createClick(frequency = 1050.0, amplitude = 0.48, durationMs = 18)
    private val accentedClick = createClick(frequency = 1650.0, amplitude = 0.72, durationMs = 18)
    private val shortRegularClick = createClick(frequency = 1050.0, amplitude = 0.48, durationMs = 10)
    private val shortAccentedClick = createClick(frequency = 1650.0, amplitude = 0.72, durationMs = 10)
    private val silence = ShortArray(0)
    private var click = silence
    private var clickOffset = 0
    private var clickFrames = 0
    private var clickFadeFrames = 0
    private val fadeLength = (sampleRate / 250).coerceAtLeast(1)
    private var frame = 0L
    private var nextBeat = 0.0
    private var nextBeatFrame = 0L
    private var overlay: Polyrhythm? = null
    private var overlayBarStart = 0.0
    private var scheduledBeatDelay = 0.0
    private var nextOverlayIndex = 0
    private var overlayLimit = 0
    private var nextOverlayFrame = Long.MAX_VALUE
    private var overlayClick = silence
    private var overlayOffset = 0
    private var overlayFrames = 0
    private var overlayGain = 0.0
    private var playedBeat: BeatFrame? = null
    private val regularOverlay = createClick(frequency = 2200.0, amplitude = 0.52, durationMs = 14)
    private val accentOverlay = createClick(frequency = 3100.0, amplitude = 0.75, durationMs = 14)
    private var scheduledFramesPerBeat = 0.0
    private var beatInBar = 0
    private var barIndex = startBar
    private var soundingBarIndex = startBar
    private var beatsPerBar = 0
    private var plan = initialPlan
    private var pendingTransition: BarTransition? = null
    private var cueSamples: ShortArray? = null
    private var cueOffset = 0.0
    private var cueStep = 0.0
    private val naturalCueStep = CUE_SAMPLE_RATE.toDouble() / sampleRate
    var endFrame: Long? = null
        private set

    fun updatePlan(updated: PlaybackPlan) {
        if (plan == null || plan?.songId == updated.songId) plan = updated
        val destination = pendingTransition?.destination
        if (destination != null && destination.plan.songId == updated.songId) {
            pendingTransition = BarTransition(destination.copy(plan = updated))
        }
    }

    fun queueTransition(transition: BarTransition) {
        pendingTransition = transition
        val beatsAfterNext = if (beatInBar == 0) 0 else beatsPerBar - beatInBar
        val framesLeft = nextBeat - frame + (beatsAfterNext - scheduledBeatDelay) * scheduledFramesPerBeat
        if (framesLeft >= 1.0) {
            val destination = transition.destination
            val cue = destination?.plan?.cueAt(destination.barIndex)
            if (cue !== cueSamples) beginCue(cue, framesLeft)
        }
    }

    fun render(output: ShortArray, plan: PlaybackPlan) {
        updatePlan(plan)
        render(output)
    }

    fun render(output: ShortArray, polyrhythmSeparation: Int = DEFAULT_POLYRHYTHM_SEPARATION) {
        if (endFrame != null) {
            output.fill(0)
            return
        }
        val farChannelGain = (100 - polyrhythmSeparation.coerceIn(0, 100)) / 100.0
        // The last beat of a section keeps its full duration up to the next onset.
        val soundingSettings = checkNotNull(plan).settingsAt(soundingBarIndex)
        if (soundingSettings.sound == ClickSound.SILENCE) clickOffset = clickFrames
        val framesPerBeat = sampleRate * 60.0 / soundingSettings.bpm
        if (framesPerBeat != scheduledFramesPerBeat && frame < nextBeatFrame) {
            // Keep the current position within the beat when the tempo changes.
            val scale = framesPerBeat / scheduledFramesPerBeat
            nextBeat = frame + (nextBeat - frame) * scale
            overlayBarStart = frame + (overlayBarStart - frame) * scale
            nextBeatFrame = nextBeat.roundToLong()
            limitClick(nextBeatFrame - frame)
        }
        scheduledFramesPerBeat = framesPerBeat
        updateOverlayFrame()
        for (index in output.indices step channels) {
            val mainOnset = frame == nextBeatFrame
            if (mainOnset) {
                val transition = pendingTransition
                if (beatInBar == 0 && transition != null) {
                    pendingTransition = null
                    val destination = transition.destination
                    if (destination == null) {
                        endFrame = frame
                        output.fill(0, index)
                        return
                    }
                    plan = destination.plan
                    barIndex = destination.barIndex
                }
                val currentPlan = checkNotNull(plan)
                if (beatInBar == 0 && currentPlan.endBarExclusive?.let { barIndex >= it } == true) {
                    endFrame = frame
                    output.fill(0, index)
                    return
                }
                val settings = currentPlan.settingsAt(barIndex)
                val beats = settings.beats
                scheduledFramesPerBeat = sampleRate * 60.0 / settings.bpm
                val samples = clickSounds[settings.sound]
                    ?: clickSounds[ClickSound.MECHANICAL].takeIf { settings.sound == ClickSound.USER }
                if (beatsPerBar != beats.size) {
                    if (beatInBar != 0) barIndex++
                    beatsPerBar = beats.size
                    beatInBar = 0
                    scheduledBeatDelay = 0.0
                }
                if (beatInBar == 0) {
                    beginCue(currentPlan.cueBeforeNextSection(barIndex), scheduledFramesPerBeat * beatsPerBar)
                }
                val beat = beats[beatInBar]
                soundingBarIndex = barIndex
                val activeOverlay = settings.polyrhythm?.takeIf { it.ratio.fits(beatsPerBar) }
                val ratio = activeOverlay?.ratio
                val beatPosition = beatInBar + scheduledBeatDelay
                overlayBarStart = nextBeat - beatPosition * scheduledFramesPerBeat
                if (beatInBar == 0 || ratio != overlay?.ratio) {
                    nextOverlayIndex = ratio?.let { ceil(beatPosition * it.extra / it.main).toInt() } ?: 0
                    overlayLimit = ratio?.pulsesPerBar(beatsPerBar) ?: 0
                }
                if (activeOverlay != overlay) {
                    overlay = activeOverlay
                    overlayOffset = overlayFrames
                    overlayGain = (activeOverlay?.takeUnless { it.sound == ClickSound.SILENCE }?.volume ?: 0) / 100.0
                }

                val nextIndex = (beatInBar + 1) % beatsPerBar
                val nextDelay = settings.swing.delayAt(nextIndex)
                val framesToNext = (1 + nextDelay - scheduledBeatDelay) * scheduledFramesPerBeat
                val useShortClick = framesToNext < regularClick.size
                if (onBeat != null) {
                    val previousOverlay = playedBeat?.takeIf { beatInBar != 0 && activeOverlay != null }
                    playedBeat = BeatFrame(
                        frame, beatInBar, beat, barIndex, beatsPerBar, currentPlan.songId,
                        overlayIndex = previousOverlay?.overlayIndex,
                        overlayBeat = previousOverlay?.overlayBeat,
                        overlayBeatsPerBar = ratio?.pulsesPerBar(beatsPerBar) ?: 0,
                    )
                }
                click = when {
                    settings.sound == ClickSound.SILENCE || beat == Beat.REST -> silence
                    beat == Beat.ACCENT -> samples?.accented ?: if (useShortClick) shortAccentedClick else accentedClick
                    else -> samples?.regular ?: if (useShortClick) shortRegularClick else regularClick
                }
                clickOffset = 0
                beatInBar = nextIndex
                if (beatInBar == 0) barIndex = currentPlan.nextBarAfter(barIndex)

                // Carry fractional frames so rounding never accumulates into tempo drift.
                scheduledBeatDelay = nextDelay
                nextBeat += framesToNext
                nextBeatFrame = nextBeat.roundToLong()
                limitClick(nextBeatFrame - frame)
                updateOverlayFrame()
            }
            val overlayOnset = frame >= nextOverlayFrame
            if (overlayOnset) startOverlayClick()
            if (mainOnset || overlayOnset) playedBeat?.let { onBeat?.invoke(it) }

            val main = nextSample()
            val primary = if (overlayGain > 0) main * 0.75 else main.toDouble()
            val secondary = nextOverlaySample() * 0.55
            if (stereo && overlay != null) {
                writeFrame(
                    output, index,
                    pcm(primary + secondary * farChannelGain),
                    pcm(primary * farChannelGain + secondary),
                )
            } else {
                val centered = pcm(primary + secondary)
                writeFrame(output, index, centered, centered)
            }
            frame++
        }
    }

    private fun updateOverlayFrame() {
        val ratio = overlay?.ratio
        nextOverlayFrame = if (ratio == null || nextOverlayIndex >= overlayLimit) Long.MAX_VALUE else {
            // The overlay follows the straight bar grid even when the primary eighths swing.
            val offset = nextOverlayIndex.toDouble() * ratio.main / ratio.extra
            (overlayBarStart + offset * scheduledFramesPerBeat).roundToLong()
        }
    }

    private fun startOverlayClick() {
        val rhythm = checkNotNull(overlay)
        val index = nextOverlayIndex++
        val beat = rhythm.beatAt(index)
        val samples = clickSounds[rhythm.sound]
            ?: clickSounds[ClickSound.MECHANICAL].takeIf { rhythm.sound == ClickSound.USER }
        overlayClick = when {
            beat == Beat.REST || rhythm.sound == ClickSound.SILENCE || rhythm.volume == 0 -> silence
            beat == Beat.ACCENT -> samples?.accented ?: accentOverlay
            else -> samples?.regular ?: regularOverlay
        }
        overlayOffset = 0
        val ratio = rhythm.ratio
        val nextFrame = (nextOverlayFrame + scheduledFramesPerBeat * ratio.main / ratio.extra).roundToLong()
        overlayFrames = minOf(overlayClick.size.toLong(), (nextFrame - frame).coerceAtLeast(0)).toInt()
        playedBeat = playedBeat?.copy(frame = frame, overlayIndex = index, overlayBeat = beat)
        updateOverlayFrame()
    }

    private fun nextOverlaySample(): Double {
        val remaining = overlayFrames - overlayOffset
        if (remaining <= 0) return 0.0
        val fade = if (overlayFrames < overlayClick.size) minOf(fadeLength, overlayFrames) else 0
        val gain = if (remaining <= fade) overlayGain * (remaining - 1) / fade else overlayGain
        return overlayClick[overlayOffset++] * gain
    }

    private fun beginCue(samples: ShortArray?, framesAvailable: Double) {
        cueSamples = samples
        cueOffset = 0.0
        cueStep = maxOf(naturalCueStep, (samples?.size ?: 0) / framesAvailable)
    }

    private fun writeFrame(output: ShortArray, index: Int, left: Short, right: Short) {
        val samples = cueSamples
        val offset = cueOffset.toInt()
        if (samples != null && offset < samples.size) {
            val next = minOf(offset + 1, samples.lastIndex)
            val voice = samples[offset] + (samples[next] - samples[offset]) * (cueOffset - offset)
            cueOffset += cueStep
            output[index] = pcm(voice + left * 0.45)
            if (stereo) output[index + 1] = pcm(voice + right * 0.45)
        } else {
            output[index] = left
            if (stereo) output[index + 1] = right
        }
    }

    private fun pcm(sample: Double): Short =
        sample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

    private fun limitClick(remainingFrames: Long) {
        clickFrames = minOf(click.size.toLong(), clickOffset + remainingFrames).toInt()
        clickFadeFrames = if (clickFrames < click.size) {
            minOf(fadeLength, (clickFrames - clickOffset).coerceAtLeast(0))
        } else {
            0
        }
    }

    private fun nextSample(): Short {
        if (clickOffset >= clickFrames) return 0
        val index = clickOffset++
        val sample = click[index]
        return if (index >= clickFrames - clickFadeFrames) {
            (sample * (clickFrames - index - 1) / clickFadeFrames).toShort()
        } else {
            sample
        }
    }

    private fun createClick(frequency: Double, amplitude: Double, durationMs: Int): ShortArray {
        val clickFrames = sampleRate * durationMs / 1000
        return ShortArray(clickFrames) { index ->
            val progress = index.toDouble() / (clickFrames - 1)
            val envelope = exp(-7 * progress) * (1 - progress)
            val wave = sin(2 * PI * frequency * index / sampleRate)
            (Short.MAX_VALUE * amplitude * envelope * wave).toInt().toShort()
        }
    }
}
