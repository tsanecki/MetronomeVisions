package se.napisz.metronomevisions

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class MetronomeSong(
    val id: String,
    val name: String,
    val setup: MetronomeSetup,
    val sections: List<SongSection> = emptyList(),
) {
    fun playbackPlan(finite: Boolean = false, barsWithoutSections: Long = 1L): PlaybackPlan {
        val playbackSections = if (finite) sections.map { it.copy(looped = false) } else sections
        val timeline = SectionTimeline(playbackSections)
        val songSettings = setup.audioSettings()
        val sectionSettings = sections.map { it.setup.audioSettings() }
        val endBar = when {
            !finite -> null
            sections.isEmpty() -> barsWithoutSections
            else -> sections.sumOf { it.repeats.toLong() }
        }
        return object : PlaybackPlan {
            override val songId = id
            override val endBarExclusive = endBar

            override fun settingsAt(barIndex: Long): MetronomeSettings =
                if (sections.isEmpty()) songSettings else sectionSettings[timeline.indexAt(barIndex)]

            override fun nextBarAfter(barIndex: Long): Long = timeline.nextBarAfter(barIndex)

            override fun cueAt(barIndex: Long): ShortArray? =
                if (sections.isEmpty()) null else sections[timeline.indexAt(barIndex)].cue?.samples

            override fun cueBeforeNextSection(barIndex: Long): ShortArray? {
                if (endBar != null && barIndex == endBar - 1) return null
                return timeline.positionAt(barIndex)?.upcoming?.cue?.samples
            }
        }
    }
}

internal data class MetronomeProject(val id: String, val name: String, val songs: List<MetronomeSong>)

internal class ProjectStore(context: Context) {
    private val preferences = context.getSharedPreferences("metronome_projects", Context.MODE_PRIVATE)

    fun load(): List<MetronomeProject> = preferences.all.mapNotNull { (id, value) ->
        val json = value as? String ?: return@mapNotNull null
        try {
            ProjectJson.decode(id, JSONObject(json))
        } catch (error: JSONException) {
            Log.w("ProjectStore", "Could not read project $id", error)
            null
        }
    }

    fun save(project: MetronomeProject) {
        preferences.edit { putString(project.id, ProjectJson.encode(project).toString()) }
    }

    fun delete(id: String) {
        preferences.edit { remove(id) }
    }
}

internal object ProjectJson {
    fun encode(project: MetronomeProject): JSONObject {
        val songs = JSONArray()
        project.songs.forEach { song ->
            songs.put(encodeSong(song))
        }
        return JSONObject().put("name", project.name).put("songs", songs)
    }

    fun encodeSong(song: MetronomeSong, cuePath: ((Int) -> String)? = null): JSONObject =
        encodeSetup(song.setup)
            .put("id", song.id)
            .put("name", song.name)
            .put("sections", encodeSections(song.sections, cuePath))

    fun encodeSetup(setup: MetronomeSetup): JSONObject = JSONObject()
        .put("bpm", setup.bpm)
        .put("denominator", setup.noteValue.denominator)
        .put("tempoDenominator", setup.tempoNote.denominator)
        .put("rhythm", JSONArray(setup.rhythm.map { it.name }))
        .put("sound", setup.sound.name)
        .apply {
            if (setup.swing != Swing.STRAIGHT) put("swing", setup.swing.name)
            setup.activePolyrhythm?.let { overlay ->
                put("polyrhythm", JSONObject()
                    .put("ratio", overlay.ratio.name)
                    .put("rhythm", JSONArray(overlay.rhythm.map { it.name }))
                    .put("sound", overlay.sound.name)
                    .put("volume", overlay.volume))
            }
        }

    fun decodeSetup(item: JSONObject): MetronomeSetup {
        val beats = item.getJSONArray("rhythm")
        val bpm = item.getInt("bpm")
        val denominator = item.getInt("denominator")
        val noteValue = NoteValue.meterValues.find { it.denominator == denominator }
        // Older projects treated the note at the meter denominator as one BPM unit.
        val tempoDenominator = item.optInt("tempoDenominator", denominator)
        val tempoNote = NoteValue.entries.find { it.denominator == tempoDenominator }
        if (beats.length() !in BEATS_PER_BAR || bpm !in MIN_BPM..MAX_BPM || noteValue == null || tempoNote == null) {
            throw JSONException("Invalid metronome settings")
        }
        val rhythm = List(beats.length()) { position ->
            val beat = beats.getString(position)
            Beat.entries.find { it.name == beat } ?: throw JSONException("Invalid beat $position")
        }
        return MetronomeSetup(
            bpm, noteValue, rhythm, tempoNote, ClickSound.fromStoredName(item.optString("sound")),
            decodePolyrhythm(item.optJSONObject("polyrhythm"), rhythm.size),
            Swing.entries.find { it.name == item.optString("swing") } ?: Swing.STRAIGHT,
        )
    }

    private fun decodePolyrhythm(item: JSONObject?, mainBeats: Int): Polyrhythm? {
        if (item == null) return null
        val ratio = PolyrhythmRatio.entries.find { it.name == item.optString("ratio") && it.fits(mainBeats) }
            ?: return null
        val defaults = defaultBeats(ratio.extra)
        val beats = item.optJSONArray("rhythm")
        val rhythm = List(ratio.extra) { index ->
            Beat.entries.find { it.name == beats?.optString(index) } ?: defaults[index]
        }
        return Polyrhythm(
            ratio, rhythm,
            if (item.has("sound")) ClickSound.fromStoredName(item.optString("sound")) else ClickSound.WOODBLOCK,
            item.optInt("volume", 65).coerceIn(0, 100),
        )
    }

    private fun encodeSections(sections: List<SongSection>, cuePath: ((Int) -> String)?): JSONArray {
        val array = JSONArray()
        sections.forEachIndexed { index, section ->
            val item = JSONObject().put("id", section.id).put("name", section.name)
                .put("repeats", section.repeats)
                .put("looped", section.looped)
                .put("setup", encodeSetup(section.setup))
            section.cue?.let { cue ->
                if (cuePath == null) item.put("cuePcm16", cue.encoded)
                else item.put("cue", cuePath(index))
            }
            array.put(item)
        }
        return array
    }

    private fun decodeSections(
        items: JSONArray,
        songSetup: MetronomeSetup,
        readCue: (JSONObject) -> SectionCue?,
    ): List<SongSection> {
        val ids = mutableSetOf<String>()
        return List(items.length()) { index ->
            val item = items.getJSONObject(index)
            val id = item.getString("id")
            val name = item.getString("name")
            val repeats = item.getInt("repeats")
            if (id.isBlank() || !ids.add(id) || name.isBlank() || repeats < 1) {
                throw JSONException("Invalid section $index")
            }
            val setup = if (item.has("setup")) decodeSetup(item.getJSONObject("setup")) else songSetup
            val cue = readCue(item)
            SongSection(id, name, repeats, setup, cue, looped = item.optBoolean("looped"))
        }
    }

    fun decodeSong(item: JSONObject, readCue: (JSONObject) -> SectionCue? = ::readInlineCue): MetronomeSong {
        val songId = item.getString("id")
        val name = item.getString("name")
        if (songId.isBlank() || name.isBlank()) throw JSONException("Invalid song")
        val setup = decodeSetup(item)
        val sections = if (item.has("sections")) {
            decodeSections(item.getJSONArray("sections"), setup, readCue)
        } else {
            emptyList()
        }
        return MetronomeSong(songId, name, setup, sections)
    }

    private fun readInlineCue(item: JSONObject): SectionCue? {
        if (!item.has("cuePcm16")) return null
        return try {
            SectionCue.fromEncoded(item.getString("cuePcm16"))
        } catch (_: IllegalArgumentException) {
            throw JSONException("Invalid section recording")
        }
    }

    fun decode(id: String, json: JSONObject): MetronomeProject {
        val items = json.getJSONArray("songs")
        val songs = List(items.length()) { index -> decodeSong(items.getJSONObject(index)) }
        return project(id, json.getString("name"), songs)
    }

    fun project(id: String, name: String, songs: List<MetronomeSong>): MetronomeProject {
        if (name.isBlank()) throw JSONException("Project name is empty")
        if (songs.map { it.id }.toSet().size != songs.size) throw JSONException("Duplicate song ID")
        return MetronomeProject(id, name, songs)
    }
}
