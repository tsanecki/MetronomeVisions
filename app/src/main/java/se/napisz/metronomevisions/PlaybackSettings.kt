package se.napisz.metronomevisions

import android.content.Context
import androidx.core.content.edit

internal const val DEFAULT_POLYRHYTHM_SEPARATION = 30

internal enum class TransitionTiming {
    IMMEDIATE,
    NEXT_BAR,
}

internal data class PlaybackSettings(
    val sectionTransition: TransitionTiming = TransitionTiming.IMMEDIATE,
    val songTransition: TransitionTiming = TransitionTiming.IMMEDIATE,
    val polyrhythmSeparation: Int = DEFAULT_POLYRHYTHM_SEPARATION,
)

internal class PlaybackSettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("metronome_playback", Context.MODE_PRIVATE)

    fun load(): PlaybackSettings = PlaybackSettings(
        sectionTransition = loadTiming("section_transition"),
        songTransition = loadTiming("song_transition"),
        polyrhythmSeparation = preferences.getInt("polyrhythm_separation", DEFAULT_POLYRHYTHM_SEPARATION)
            .coerceIn(0, 100),
    )

    fun save(settings: PlaybackSettings) {
        preferences.edit {
            putString("section_transition", settings.sectionTransition.name)
            putString("song_transition", settings.songTransition.name)
            putInt("polyrhythm_separation", settings.polyrhythmSeparation)
        }
    }

    private fun loadTiming(key: String): TransitionTiming {
        val value = preferences.getString(key, null)
        return TransitionTiming.entries.firstOrNull { it.name == value } ?: TransitionTiming.IMMEDIATE
    }
}
