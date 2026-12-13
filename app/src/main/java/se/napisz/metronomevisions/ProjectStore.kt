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
    fun playbackPlan(): PlaybackPlan {
        val timeline = SectionTimeline(sections)
        val songSettings = setup.audioSettings()
        val sectionSettings = sections.map { it.setup.audioSettings() }
        return object : PlaybackPlan {
            override val songId = id

            override fun settingsAt(barIndex: Long): MetronomeSettings =
                if (sections.isEmpty()) songSettings else sectionSettings[timeline.indexAt(barIndex)]

            override fun nextBarAfter(barIndex: Long): Long = timeline.nextBarAfter(barIndex)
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
            songs.put(
                encodeSetup(song.setup)
                    .put("id", song.id)
                    .put("name", song.name)
                    .put("sections", encodeSections(song.sections)),
            )
        }
        return JSONObject().put("name", project.name).put("songs", songs)
    }

    fun encodeSetup(setup: MetronomeSetup): JSONObject = JSONObject()
        .put("bpm", setup.bpm)
        .put("denominator", setup.noteValue.denominator)
        .put("tempoDenominator", setup.tempoNote.denominator)
        .put("rhythm", JSONArray(setup.rhythm.map { it.name }))
        .put("sound", setup.sound.name)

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
        return MetronomeSetup(bpm, noteValue, rhythm, tempoNote, ClickSound.fromStoredName(item.optString("sound")))
    }

    private fun encodeSections(sections: List<SongSection>): JSONArray {
        val array = JSONArray()
        sections.forEach { section ->
            array.put(
                JSONObject().put("id", section.id).put("name", section.name)
                    .put("repeats", section.repeats ?: 1)
                    .put("looped", section.repeats == null)
                    .put("setup", encodeSetup(section.setup)),
            )
        }
        return array
    }

    private fun decodeSections(items: JSONArray, songSetup: MetronomeSetup): List<SongSection> {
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
            SongSection(id, name, repeats.takeUnless { item.optBoolean("looped") }, setup)
        }
    }

    fun decode(id: String, json: JSONObject): MetronomeProject {
        val items = json.getJSONArray("songs")
        val songIds = mutableSetOf<String>()
        val songs = List(items.length()) { index ->
            val item = items.getJSONObject(index)
            val songId = item.getString("id")
            val name = item.getString("name")
            if (songId.isBlank() || !songIds.add(songId) || name.isBlank()) {
                throw JSONException("Invalid song $index")
            }
            val setup = decodeSetup(item)
            val sections = if (item.has("sections")) {
                decodeSections(item.getJSONArray("sections"), setup)
            } else {
                emptyList()
            }
            MetronomeSong(songId, name, setup, sections)
        }
        val name = json.getString("name")
        if (name.isBlank()) throw JSONException("Project name is empty")
        return MetronomeProject(id, name, songs)
    }
}
