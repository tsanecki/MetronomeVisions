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

internal data class MetronomeSetup(
    val bpm: Int = 120,
    val noteValue: NoteValue = NoteValue.QUARTER,
    val rhythm: List<Beat> = defaultBeats(4),
    val tempoNote: NoteValue = NoteValue.QUARTER,
    val sound: ClickSound = ClickSound.MECHANICAL,
    val polyrhythm: Polyrhythm? = null,
) {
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
    )
}
