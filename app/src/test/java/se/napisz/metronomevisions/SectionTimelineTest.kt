package se.napisz.metronomevisions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SectionTimelineTest {
    private val verse = SongSection("verse", "Zwrotka", 2, MetronomeSetup())
    private val chorus = SongSection("chorus", "Refren", 3, MetronomeSetup())
    private val bridge = SongSection("bridge", "Most", 1, MetronomeSetup())

    @Test
    fun upcomingSectionIsOnlyShownOnTheLastBarAndWrapsToTheBeginning() {
        val timeline = SectionTimeline(listOf(verse, chorus, bridge))
        val expected = listOf(
            SectionPosition(verse, null),
            SectionPosition(verse, chorus),
            SectionPosition(chorus, null),
            SectionPosition(chorus, null),
            SectionPosition(chorus, bridge),
            SectionPosition(bridge, verse),
        )

        assertEquals(expected + expected, (0L..11L).map(timeline::positionAt))
    }

    @Test
    fun singleSectionDoesNotAnnounceItselfAndEmptySongsHaveNoSection() {
        val timeline = SectionTimeline(listOf(verse))

        assertEquals(SectionPosition(verse, null), timeline.positionAt(1))
        assertEquals(SectionPosition(verse, null), timeline.positionAt(100))
        assertNull(SectionTimeline(emptyList()).positionAt(0))
    }

    @Test
    fun barOffsetsCanExceedTheMaximumRepeatCountOfOneSection() {
        val longVerse = verse.copy(repeats = Int.MAX_VALUE)
        val timeline = SectionTimeline(listOf(longVerse, chorus))

        assertEquals(SectionPosition(longVerse, chorus), timeline.positionAt(Int.MAX_VALUE.toLong() - 1))
        assertEquals(SectionPosition(chorus, longVerse), timeline.positionAt(Int.MAX_VALUE.toLong() + 2))
    }
}
