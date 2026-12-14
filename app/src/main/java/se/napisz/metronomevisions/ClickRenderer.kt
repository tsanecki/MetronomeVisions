package se.napisz.metronomevisions

import kotlin.math.PI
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
) {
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
        val framesLeft = nextBeat - frame + beatsAfterNext * scheduledFramesPerBeat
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

    fun render(output: ShortArray) {
        if (endFrame != null) {
            output.fill(0)
            return
        }
        // The last beat of a section keeps its full duration up to the next onset.
        val soundingSettings = checkNotNull(plan).settingsAt(soundingBarIndex)
        if (soundingSettings.sound == ClickSound.SILENCE) clickOffset = clickFrames
        val framesPerBeat = sampleRate * 60.0 / soundingSettings.bpm
        if (framesPerBeat != scheduledFramesPerBeat && frame < nextBeatFrame) {
            // Keep the current position within the beat when the tempo changes.
            nextBeat = frame + (nextBeat - frame) * framesPerBeat / scheduledFramesPerBeat
            nextBeatFrame = nextBeat.roundToLong()
            limitClick(nextBeatFrame - frame)
        }
        scheduledFramesPerBeat = framesPerBeat
        for (index in output.indices) {
            if (frame == nextBeatFrame) {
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
                val useShortClick = scheduledFramesPerBeat < regularClick.size
                val samples = clickSounds[settings.sound]
                    ?: clickSounds[ClickSound.MECHANICAL].takeIf { settings.sound == ClickSound.USER }
                if (beatsPerBar != beats.size) {
                    if (beatInBar != 0) barIndex++
                    beatsPerBar = beats.size
                    beatInBar = 0
                }
                if (beatInBar == 0) {
                    beginCue(currentPlan.cueBeforeNextSection(barIndex), scheduledFramesPerBeat * beatsPerBar)
                }
                val beat = beats[beatInBar]
                soundingBarIndex = barIndex
                onBeat?.invoke(BeatFrame(frame, beatInBar, beat, barIndex, beatsPerBar, currentPlan.songId))
                click = when {
                    settings.sound == ClickSound.SILENCE || beat == Beat.REST -> silence
                    beat == Beat.ACCENT -> samples?.accented ?: if (useShortClick) shortAccentedClick else accentedClick
                    else -> samples?.regular ?: if (useShortClick) shortRegularClick else regularClick
                }
                clickOffset = 0
                beatInBar = (beatInBar + 1) % beatsPerBar
                if (beatInBar == 0) barIndex = currentPlan.nextBarAfter(barIndex)

                // Carry fractional frames so rounding never accumulates into tempo drift.
                nextBeat += scheduledFramesPerBeat
                nextBeatFrame = nextBeat.roundToLong()
                limitClick(nextBeatFrame - frame)
            }
            output[index] = mixCue(nextSample())
            frame++
        }
    }

    private fun beginCue(samples: ShortArray?, framesAvailable: Double) {
        cueSamples = samples
        cueOffset = 0.0
        cueStep = maxOf(naturalCueStep, (samples?.size ?: 0) / framesAvailable)
    }

    private fun mixCue(click: Short): Short {
        val samples = cueSamples ?: return click
        val left = cueOffset.toInt()
        if (left >= samples.size) return click
        val right = minOf(left + 1, samples.lastIndex)
        val voice = samples[left] + (samples[right] - samples[left]) * (cueOffset - left)
        cueOffset += cueStep
        return (voice + click * 0.45).toInt()
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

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
