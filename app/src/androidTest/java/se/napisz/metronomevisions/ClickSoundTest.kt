package se.napisz.metronomevisions

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ClickSoundTest {
    @Test
    fun allBundledSoundsDecodeToDistinctAccentedAndRegularClicks() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val sounds = decodeClickSounds(resources)

        assertEquals(ClickSound.entries.toSet(), sounds.keys)
        val fingerprints = sounds.values.map { sound ->
            val samples = sound.prepare(44_100)
            val regularPeak = samples.regular.maxOf { abs(it.toInt()) }
            assertTrue(regularPeak > 0)
            assertTrue(samples.accented.maxOf { abs(it.toInt()) } > regularPeak)
            assertTrue(samples.regular.size in 3_000..15_000)
            samples.regular.contentHashCode()
        }
        assertEquals(ClickSound.entries.size, fingerprints.toSet().size)
    }
}
