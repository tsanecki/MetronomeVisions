package se.napisz.metronomevisions

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import org.json.JSONException
import org.json.JSONObject

internal class StandaloneSettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("metronome_standalone", Context.MODE_PRIVATE)

    fun load(): MetronomeSetup {
        val setup = preferences.getString("setup", null) ?: return MetronomeSetup()
        return try {
            ProjectJson.decodeSetup(JSONObject(setup))
        } catch (error: JSONException) {
            Log.w("StandaloneSettings", "Could not read metronome settings", error)
            MetronomeSetup()
        }
    }

    fun save(setup: MetronomeSetup) {
        preferences.edit { putString("setup", ProjectJson.encodeSetup(setup).toString()) }
    }
}
