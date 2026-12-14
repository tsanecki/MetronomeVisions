package se.napisz.metronomevisions

internal enum class PolyrhythmRatio(val extra: Int, val main: Int) {
    THREE_OVER_TWO(3, 2),
    FOUR_OVER_THREE(4, 3),
    FIVE_OVER_FOUR(5, 4),
    SEVEN_OVER_FOUR(7, 4),
    SEVEN_OVER_EIGHT(7, 8),
    FOUR_OVER_SEVEN(4, 7);

    val label: String get() = "$extra:$main"

    fun fits(mainBeats: Int): Boolean = mainBeats % main == 0
    fun pulsesPerBar(mainBeats: Int): Int = mainBeats / main * extra
    fun firstPulseAtOrAfter(mainIndex: Int): Int = (mainIndex * extra + main - 1) / main
}

internal data class Polyrhythm(
    val ratio: PolyrhythmRatio,
    val rhythm: List<Beat> = defaultBeats(ratio.extra),
    val sound: ClickSound = ClickSound.WOODBLOCK,
    val volume: Int = 65,
) {
    fun beatAt(index: Int): Beat = rhythm[index % ratio.extra]

    fun withRatio(ratio: PolyrhythmRatio): Polyrhythm =
        copy(ratio = ratio, rhythm = List(ratio.extra) { rhythm.getOrNull(it) ?: Beat.REGULAR })
}
