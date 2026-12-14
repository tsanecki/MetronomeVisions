package se.napisz.metronomevisions

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class MetronomePlayback(
    val beats: StateFlow<BeatFrame?>,
    val startBar: Long,
    val projectId: String?,
    val initialSongId: String?,
)

internal data class MetronomeTransport(
    val playback: MetronomePlayback? = null,
    val isPaused: Boolean = false,
    val playbackError: Boolean = false,
    val rewindAt: Long = 0L,
)

internal class MetronomePlaybackService : Service() {
    inner class LocalBinder : Binder() {
        val service: MetronomePlaybackService get() = this@MetronomePlaybackService
    }

    private val binder = LocalBinder()
    private val transport = MutableStateFlow(MetronomeTransport())
    val state = transport.asStateFlow()

    private lateinit var audio: MetronomeAudio
    private lateinit var session: MediaSession
    private lateinit var audioManager: AudioManager
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var appIntent: PendingIntent
    private var foreground = false
    private var focused = false
    private var focusRequest: AudioFocusRequest? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change < 0 && transport.value.playback != null) stop()
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:metronome")
        audio = MetronomeAudio(
            audioManager,
            resources,
            (application as MetronomeApplication).userClickStore,
            PlaybackSettingsStore(this).load().polyrhythmSeparation,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.playback_notification_channel), NotificationManager.IMPORTANCE_LOW)
                    .apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC },
            )
        }

        appIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession(this, "Metronome").apply {
            setSessionActivity(appIntent)
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, getString(R.string.app_name)).build())
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onStop() = stop(rewind = true)
                override fun onCustomAction(action: String, extras: Bundle?) {
                    if (action == ACTION_STOP) stop(rewind = true)
                }
            })
        }
    }

    override fun onBind(intent: Intent): Binder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> resume()
            ACTION_PAUSE -> pause()
            ACTION_STOP -> stop(rewind = true)
        }
        if (!foreground) stopSelf(startId)
        return START_NOT_STICKY
    }

    fun play(start: PlaybackStart, projectId: String?, initiallyPaused: Boolean = false) {
        try {
            val wasForeground = foreground
            if (!wasForeground) {
                ContextCompat.startForegroundService(this, Intent(this, MetronomePlaybackService::class.java))
                session.isActive = true
                publishState(initiallyPaused)
                foreground = true
            }
            if (!focused) focused = requestFocus() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!focused) {
                stop(failed = true)
                return
            }
            setAwake(!initiallyPaused)
            val beats = audio.start(start, initiallyPaused) { failed -> stop(failed = failed) }
            transport.value = transport.value.copy(
                playback = MetronomePlayback(beats, start.barIndex, projectId, start.plan.songId),
                isPaused = initiallyPaused,
                playbackError = false,
            )
            if (wasForeground) publishState(initiallyPaused)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not start metronome playback", error)
            stop(failed = true)
        }
    }

    fun pause() {
        val current = transport.value
        if (current.playback == null || current.isPaused) return
        audio.pause()
        setAwake(false)
        transport.value = current.copy(isPaused = true)
        publishState(paused = true)
    }

    fun resume() {
        val current = transport.value
        if (current.playback == null || !current.isPaused) return
        setAwake(true)
        audio.resume()
        transport.value = current.copy(isPaused = false)
        publishState(paused = false)
    }

    fun stop(rewind: Boolean = false, failed: Boolean = false) {
        val current = transport.value
        releasePlayback()
        transport.value = MetronomeTransport(
            playbackError = failed,
            rewindAt = if (rewind && current.playback != null) SystemClock.elapsedRealtimeNanos() else current.rewindAt,
        )
        session.isActive = false
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        stopSelf()
    }

    fun setPolyrhythmSeparation(percent: Int) {
        audio.polyrhythmSeparation = percent
    }

    fun clearError() {
        transport.value = transport.value.copy(playbackError = false)
    }

    fun update(plan: PlaybackPlan) = audio.update(plan)
    fun transitionAtNextBar(destination: PlaybackStart?) = audio.transitionAtNextBar(destination)

    private fun releasePlayback() {
        audio.stop()
        setAwake(false)
        if (focused) {
            focused = false
            abandonFocus()
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun setAwake(awake: Boolean) {
        if (awake && !wakeLock.isHeld) wakeLock.acquire()
        if (!awake && wakeLock.isHeld) wakeLock.release()
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = request
        return audioManager.requestAudioFocus(request)
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let(audioManager::abandonAudioFocusRequest)
            focusRequest = null
        } else {
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    private fun publishState(paused: Boolean) {
        showSessionState(paused)
        val controls = notification(paused)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, controls, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, controls)
        }
    }

    private fun showSessionState(paused: Boolean) {
        val builder = PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
            .setState(
                if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                if (paused) 0f else 1f,
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Modern media cards use PlaybackState, including this Stop button.
            builder.addCustomAction(ACTION_STOP, getString(R.string.stop_metronome), R.drawable.ic_stop)
        }
        session.setPlaybackState(builder.build())
    }

    @Suppress("DEPRECATION")
    private fun notification(paused: Boolean): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(getString(R.string.app_name))
            .setContentIntent(appIntent)
            .setSmallIcon(R.drawable.ic_metronome_notification)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .addAction(
                action(
                    if (paused) R.drawable.ic_play else R.drawable.ic_pause,
                    if (paused) R.string.resume_metronome else R.string.pause_metronome,
                    if (paused) ACTION_PLAY else ACTION_PAUSE,
                ),
            )
            .addAction(action(R.drawable.ic_stop, R.string.stop_metronome, ACTION_STOP))
            .build()
    }

    private fun action(icon: Int, label: Int, action: String): Notification.Action =
        Notification.Action.Builder(
            Icon.createWithResource(this, icon),
            getString(label),
            PendingIntent.getService(
                this, 0, Intent(this, MetronomePlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
            ),
        ).build()

    override fun onDestroy() {
        releasePlayback()
        audio.close()
        session.release()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "MetronomePlayback"
        const val CHANNEL_ID = "metronome-playback"
        const val NOTIFICATION_ID = 101
        const val ACTION_PLAY = "se.napisz.metronomevisions.PLAY"
        const val ACTION_PAUSE = "se.napisz.metronomevisions.PAUSE"
        const val ACTION_STOP = "se.napisz.metronomevisions.STOP"
    }
}
