package se.napisz.metronomevisions

import android.app.Application

class MetronomeApplication : Application() {
    internal val userClickStore by lazy { UserClickStore(this) }
}
