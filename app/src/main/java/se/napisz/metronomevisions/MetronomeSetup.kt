package se.napisz.metronomevisions

internal const val MIN_BPM = 30
internal const val MAX_BPM = 300
internal val BEATS_PER_BAR = 1..16

internal enum class NoteValue(val denominator: Int) {
    WHOLE(1),
    HALF(2),
    QUARTER(4),
    EIGHTH(8),
    SIXTEENTH(16);

    fun next(): NoteValue = entries[(ordinal + 1) % entries.size]

    companion object {
        val meterValues = entries.filter { it != WHOLE }
    }
}

internal enum class Swing(private val first: Int, private val pair: Int, val percent: String) {
    STRAIGHT(1, 2, "50"),
    LIGHT(3, 5, "60"),
    TRIPLET(2, 3, "66,7"),
    SHUFFLE(3, 4, "75");

    // Offset of the second eighth, in units of one straight eighth.
    fun delayAt(index: Int): Double = if (index % 2 == 0) 0.0 else (2 * first - pair).toDouble() / pair
}

internal data class MetronomeSetup(
    val bpm: Int = 120,
    val noteValue: NoteValue = NoteValue.QUARTER,
    val rhythm: List<Beat> = defaultBeats(4),
    val tempoNote: NoteValue = NoteValue.QUARTER,
    val sound: ClickSound = ClickSound.MECHANICAL,
    val polyrhythm: Polyrhythm? = null,
    val swing: Swing = Swing.STRAIGHT,
) {
    val canSwing: Boolean get() = noteValue == NoteValue.EIGHTH && rhythm.size >= 2
    val activeSwing: Swing get() = if (canSwing) swing else Swing.STRAIGHT

    val activePolyrhythm: Polyrhythm?
        get() = polyrhythm?.takeIf { it.ratio.fits(rhythm.size) }

    fun withBeatCount(count: Int): MetronomeSetup {
        val beats = List(count) { rhythm.getOrNull(it) ?: Beat.REGULAR }
        val overlay = polyrhythm?.let { current ->
            if (current.ratio.fits(count)) current
            else PolyrhythmRatio.entries.firstOrNull { it.fits(count) }?.let(current::withRatio)
        }
        return copy(rhythm = beats, polyrhythm = overlay)
    }

    fun audioSettings() = MetronomeSettings(
        bpm = bpm.toDouble() * noteValue.denominator / tempoNote.denominator,
        beats = rhythm,
        sound = sound,
        polyrhythm = activePolyrhythm,
        swing = activeSwing,
    )
}
