package com.aurora.audio

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.aurora.audio.dsp.AuroraDspRuntime
import com.aurora.audio.dsp.AuroraRenderersFactory

@UnstableApi
class AuroraPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private val timerHandler = Handler(Looper.getMainLooper())
    private var sleepDeadlineMs: Long = 0L
    private val sleepTimerRunnable = Runnable {
        player?.pause()
        clearSleepTimer()
    }

    private fun clearSleepTimer() {
        timerHandler.removeCallbacks(sleepTimerRunnable)
        sleepDeadlineMs = 0L
        getSharedPreferences("aurora_audio", MODE_PRIVATE)
            .edit().remove(PREF_SLEEP_DEADLINE).apply()
    }

    private fun scheduleSleepTimer(minutes: Int) {
        timerHandler.removeCallbacks(sleepTimerRunnable)
        if (minutes <= 0) {
            clearSleepTimer()
            return
        }
        sleepDeadlineMs = SleepTimerDeadline.afterMinutes(minutes, System.currentTimeMillis())
        getSharedPreferences("aurora_audio", MODE_PRIVATE)
            .edit().putLong(PREF_SLEEP_DEADLINE, sleepDeadlineMs).apply()
        timerHandler.postDelayed(sleepTimerRunnable, minutes * 60_000L)
    }

    private fun restoreSleepTimer() {
        val savedDeadline = getSharedPreferences("aurora_audio", MODE_PRIVATE)
            .getLong(PREF_SLEEP_DEADLINE, 0L)
        val remaining = SleepTimerDeadline.remainingMillis(savedDeadline, System.currentTimeMillis())
        if (remaining > 0L) {
            sleepDeadlineMs = savedDeadline
            timerHandler.postDelayed(sleepTimerRunnable, remaining)
        } else if (savedDeadline != 0L) {
            clearSleepTimer()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SET_SLEEP_TIMER) {
            scheduleSleepTimer(intent.getIntExtra(EXTRA_SLEEP_MINUTES, 0))
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onCreate() {
        super.onCreate()

        val exoPlayer = ExoPlayer.Builder(
            this,
            AuroraRenderersFactory(this, AuroraDspRuntime.processor)
        ).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_LOCAL)
            addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    AuroraDspRuntime.audioSessionId = audioSessionId
                }
            })
        }

        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
        restoreSleepTimer()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        timerHandler.removeCallbacks(sleepTimerRunnable)
        AuroraDspRuntime.audioSessionId = 0
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SET_SLEEP_TIMER = "com.aurora.audio.action.SET_SLEEP_TIMER"
        const val EXTRA_SLEEP_MINUTES = "sleep_minutes"
        private const val PREF_SLEEP_DEADLINE = "sleep_timer_deadline_ms"
    }
}
