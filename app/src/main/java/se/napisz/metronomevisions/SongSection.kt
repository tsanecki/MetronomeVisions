package se.napisz.metronomevisions

internal data class SongSection(
    val id: String,
    val name: String,
    val repeats: Int?,
    val setup: MetronomeSetup,
    val cue: SectionCue? = null,
) {
    init {
        require(repeats == null || repeats > 0)
    }
}

internal data class SectionPosition(val current: SongSection, val upcoming: SongSection?)

internal class SectionTimeline(private val sections: List<SongSection>) {
    private val endBars = sections.runningFold(0L) { total, section -> total + (section.repeats ?: 1) }
        .drop(1).toLongArray()

    fun startBarAt(sectionIndex: Int): Long = endBars.getOrElse(sectionIndex - 1) { 0L }

    private fun findBar(barIndex: Long): Int = endBars.binarySearch(barIndex % endBars.last() + 1)

    fun indexAt(barIndex: Long): Int {
        val match = findBar(barIndex)
        return if (match >= 0) match else -match - 1
    }

    fun nextBarAfter(barIndex: Long): Long =
        if (sections.isNotEmpty() && sections[indexAt(barIndex)].repeats == null) barIndex else barIndex + 1

    fun positionAt(barIndex: Long): SectionPosition? {
        if (sections.isEmpty()) return null
        val match = findBar(barIndex)
        val index = if (match >= 0) match else -match - 1
        val upcoming = if (match >= 0 && sections[index].repeats != null && sections.size > 1) {
            sections[(index + 1) % sections.size]
        } else {
            null
        }
        return SectionPosition(sections[index], upcoming)
    }
}
