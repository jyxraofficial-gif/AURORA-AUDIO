package com.aurora.audio

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.aurora.audio.metadata.ReplayGainMetadata
import com.aurora.audio.metadata.ReplayGainMode
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import android.content.Intent
import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionError
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.aurora.audio.engine.WalkmanMedia3Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.aurora.audio.widgets.ACTION_REFRESH_WIDGETS
import com.aurora.audio.widgets.VeloraWidgetActionReceiver
import org.json.JSONObject
import java.util.concurrent.Executors

@UnstableApi
class AuroraPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val stopAndCloseCommand by lazy {
        SessionCommand(ACTION_STOP_AND_CLOSE, Bundle.EMPTY)
    }
    private val stopAndCloseButton by lazy {
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_close_24)
            .setDisplayName("Stop & Close")
            .setSessionCommand(stopAndCloseCommand)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
    }
    private val mediaSessionCallback = object : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(stopAndCloseCommand)
                .build()
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(listOf(stopAndCloseButton))
                .build()
            return Futures.immediateFuture(result)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction != ACTION_STOP_AND_CLOSE) {
                return Futures.immediateFuture(
                    SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                )
            }

            val activePlayer = player
            if (activePlayer != null) {
                activePlayer.stop()
                activePlayer.clearMediaItems()
            }
            queuePersistenceExecutor.execute {
                val emptySnapshot = PlaybackQueueSnapshot(
                    tracks = emptyList(),
                    currentIndex = -1,
                    positionMs = 0L,
                    shuffleEnabled = false,
                    repeatMode = Player.REPEAT_MODE_OFF
                )
                playbackPreferences.edit()
                    .putString(PREF_PLAYBACK_QUEUE, PlaybackQueueSnapshotCodec.encode(emptySnapshot))
                    .putBoolean("force_player_open", false)
                    .apply()
            }
            triggerNotificationUpdate()
            return Futures.immediateFuture(
                SessionResult(SessionResult.RESULT_SUCCESS)
            )
        }
    }

    private var player: WalkmanMedia3Player? = null
    private var playbackListener: Player.Listener? = null
    private var persistedMediaItems: List<MediaItem> = emptyList()
    private val timerHandler = Handler(Looper.getMainLooper())
    private var sleepDeadlineMs: Long = 0L
    private val playbackPreferences by lazy { getSharedPreferences("aurora_audio", MODE_PRIVATE) }
    private val queueSaveHandler = Handler(Looper.getMainLooper())
    private val queuePersistenceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Velora-Queue-Persistence")
    }
    // Keep rapid successive decoder/source failures bounded. A track must play
    // continuously for the stability window before the failure streak is cleared.
    private val playbackErrorRecovery = PlaybackErrorRecoveryState()
    private var recoveryPending = false
    private var currentReplayGain = ReplayGainMetadata()
    private var replayGainMode = ReplayGainMode.OFF
    private var pendingReplayGainMode: ReplayGainMode? = null
    private val stablePlaybackRunnable = Runnable {
        playbackErrorRecovery.markStable()
    }

    private fun selectedReplayGainMode(): ReplayGainMode = replayGainMode

    private fun initializePersistedState(activePlayer: WalkmanMedia3Player) {
        queuePersistenceExecutor.execute {
            playbackPreferences.all
            val storedMode = runCatching {
                ReplayGainMode.valueOf(playbackPreferences.getString(PREF_REPLAY_GAIN_MODE, "OFF") ?: "OFF")
            }.getOrDefault(ReplayGainMode.OFF)
            val crashRecoveryPending = playbackPreferences.getBoolean(PREF_CRASH_RECOVERY_PENDING, false)
            if (crashRecoveryPending) {
                playbackPreferences.edit()
                    .remove(PREF_PLAYBACK_QUEUE)
                    .putBoolean(PREF_CRASH_RECOVERY_PENDING, false)
                    .apply()
            }
            queueSaveHandler.post {
                if (player !== activePlayer) return@post
                replayGainMode = pendingReplayGainMode ?: storedMode
                applyReplayGain()
                if (!crashRecoveryPending) restorePlaybackQueue(activePlayer)
                restoreSleepTimer()
            }
        }
    }

    private fun applyReplayGain() {
        player?.setReplayGainMultiplier(
            currentReplayGain.linearGain(selectedReplayGainMode(), peakProtection = true)
        )
    }

    private fun refreshHomeScreenWidgets() {
        sendBroadcast(Intent(this, VeloraWidgetActionReceiver::class.java).apply {
            action = ACTION_REFRESH_WIDGETS
        })
    }

    private fun readReplayGainFromNativeTrack() {
        val metadata = runCatching {
            player?.currentMetadataJson()?.let(::JSONObject)
        }.getOrNull() ?: return
        val keys = mapOf(
            "rg_track_gain" to "REPLAYGAIN_TRACK_GAIN",
            "rg_track_peak" to "REPLAYGAIN_TRACK_PEAK",
            "rg_album_gain" to "REPLAYGAIN_ALBUM_GAIN",
            "rg_album_peak" to "REPLAYGAIN_ALBUM_PEAK"
        )
        val tags = LinkedHashMap<String, String>()
        for ((source, target) in keys) {
            val value = metadata.optString(source).takeIf { it.isNotBlank() && it != "null" }
            if (value != null) tags[target] = value
        }
        currentReplayGain = ReplayGainMetadata.parse(tags)
        applyReplayGain()
    }
    private val queueSaveRunnable = object : Runnable {
        override fun run() {
            persistPlaybackQueue()
            queueSaveHandler.postDelayed(this, QUEUE_SAVE_INTERVAL_MS)
        }
    }
    private val sleepTimerRunnable = Runnable {
        player?.pause()
        clearSleepTimer()
    }

    private fun clearSleepTimer() {
        timerHandler.removeCallbacks(sleepTimerRunnable)
        sleepDeadlineMs = 0L
        queuePersistenceExecutor.execute {
            playbackPreferences.edit().remove(PREF_SLEEP_DEADLINE).apply()
        }
    }

    private fun scheduleSleepTimer(minutes: Int) {
        timerHandler.removeCallbacks(sleepTimerRunnable)
        if (minutes <= 0) {
            clearSleepTimer()
            return
        }
        sleepDeadlineMs = SleepTimerDeadline.afterMinutes(minutes, System.currentTimeMillis())
        val deadline = sleepDeadlineMs
        queuePersistenceExecutor.execute {
            playbackPreferences.edit().putLong(PREF_SLEEP_DEADLINE, deadline).apply()
        }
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

    private fun persistPlaybackQueue(captureQueue: Boolean = false) {
        val activePlayer = player ?: return
        if (captureQueue) {
            persistedMediaItems = (0 until activePlayer.mediaItemCount).map(activePlayer::getMediaItemAt)
        }
        val mediaItems = persistedMediaItems
        val currentIndex = activePlayer.currentMediaItemIndex
        val positionMs = activePlayer.currentPosition.coerceAtLeast(0L)
        val shuffleEnabled = activePlayer.shuffleModeEnabled
        val repeatMode = activePlayer.repeatMode
        val wasPlaying = activePlayer.playWhenReady
        queuePersistenceExecutor.execute {
            val tracks = mediaItems.mapNotNull { item ->
                val uri = item.localConfiguration?.uri?.toString().orEmpty()
                if (uri.isBlank()) return@mapNotNull null
                val metadata = item.mediaMetadata
                PersistedTrack(
                    mediaId = item.mediaId,
                    uri = uri,
                    title = metadata.title?.toString() ?: "Unknown title",
                    artist = metadata.artist?.toString() ?: "Unknown artist",
                    album = metadata.albumTitle?.toString() ?: "Unknown album",
                    artworkUri = metadata.artworkUri?.toString()
                )
            }
            val hasPersistableTracks = tracks.isNotEmpty()
            val snapshot = PlaybackQueueSnapshot(
                tracks = tracks,
                currentIndex = if (hasPersistableTracks) currentIndex else -1,
                positionMs = if (hasPersistableTracks) positionMs else 0L,
                shuffleEnabled = shuffleEnabled,
                repeatMode = repeatMode,
                wasPlaying = wasPlaying
            )
            playbackPreferences.edit()
                .putString(PREF_PLAYBACK_QUEUE, PlaybackQueueSnapshotCodec.encode(snapshot))
                .apply()
        }
    }

    /**
     * Skip source/decoder failures without discarding the user's queue.
     * The recovery is posted because Media3 calls onPlayerError immediately
     * before transitioning the player to STATE_IDLE.
     */
    private fun recoverFromPlaybackError() {
        if (recoveryPending) return
        recoveryPending = true
        queueSaveHandler.post {
            recoveryPending = false
            val activePlayer = player ?: return@post
            val timeline = activePlayer.currentTimeline
            val itemCount = activePlayer.mediaItemCount
            if (itemCount <= 1 || timeline.isEmpty ||
                playbackErrorRecovery.recordFailure(itemCount)
            ) {
                activePlayer.pause()
                persistPlaybackQueue()
                return@post
            }
            val currentIndex = activePlayer.currentMediaItemIndex
            // Ignore repeat-one while recovering, otherwise a failed item can
            // be selected again indefinitely. Keep the user's repeat setting
            // untouched; only the recovery lookup uses repeat-off semantics.
            val nextIndex = if (currentIndex in 0 until timeline.windowCount) {
                timeline.getNextWindowIndex(
                    currentIndex,
                    Player.REPEAT_MODE_OFF,
                    activePlayer.shuffleModeEnabled
                )
            } else {
                C.INDEX_UNSET
            }
            val targetIndex = if (nextIndex != C.INDEX_UNSET && nextIndex != currentIndex) {
                nextIndex
            } else {
                timeline.getFirstWindowIndex(activePlayer.shuffleModeEnabled)
            }

            if (targetIndex == C.INDEX_UNSET || targetIndex == currentIndex) {
                activePlayer.pause()
                persistPlaybackQueue()
                return@post
            }

            activePlayer.seekTo(targetIndex, 0L)
            activePlayer.prepare()
            activePlayer.play()
        }
    }

    private fun restorePlaybackQueue(activePlayer: WalkmanMedia3Player) {
        queuePersistenceExecutor.execute {
            val snapshot = PlaybackQueueSnapshotCodec.decode(
                playbackPreferences.getString(PREF_PLAYBACK_QUEUE, null)
            )
            val mediaItems = snapshot?.tracks?.map { track ->
                MediaItem.Builder()
                    .setMediaId(track.mediaId)
                    .setUri(Uri.parse(track.uri))
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(track.title)
                            .setArtist(track.artist)
                            .setAlbumTitle(track.album)
                            .apply { track.artworkUri?.let { setArtworkUri(Uri.parse(it)) } }
                            .build()
                    )
                    .build()
            }
            queueSaveHandler.post {
                if (player !== activePlayer || activePlayer.mediaItemCount > 0 ||
                    snapshot == null || mediaItems.isNullOrEmpty()
                ) return@post
                activePlayer.setMediaItems(mediaItems, snapshot.currentIndex, snapshot.positionMs)
                activePlayer.shuffleModeEnabled = snapshot.shuffleEnabled
                activePlayer.repeatMode = snapshot.repeatMode.takeIf {
                    it == Player.REPEAT_MODE_OFF || it == Player.REPEAT_MODE_ONE || it == Player.REPEAT_MODE_ALL
                } ?: Player.REPEAT_MODE_OFF
                activePlayer.prepare()
                // Restore the last requested playback state. A paused/stopped snapshot stays paused;
                // an interrupted active session resumes once its restored item is prepared.
                activePlayer.playWhenReady = snapshot.wasPlaying
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SET_SLEEP_TIMER) {
            scheduleSleepTimer(intent.getIntExtra(EXTRA_SLEEP_MINUTES, 0))
        } else if (intent?.action == ACTION_SET_REPLAY_GAIN) {
            val requested = intent.getStringExtra(EXTRA_REPLAY_GAIN_MODE).orEmpty()
            val mode = runCatching { ReplayGainMode.valueOf(requested) }.getOrDefault(ReplayGainMode.OFF)
            pendingReplayGainMode = mode
            replayGainMode = mode
            queuePersistenceExecutor.execute {
                playbackPreferences.edit().putString(PREF_REPLAY_GAIN_MODE, mode.name).apply()
            }
            applyReplayGain()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onCreate() {
        super.onCreate()

        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                queueSaveHandler.removeCallbacks(stablePlaybackRunnable)
                recoverFromPlaybackError()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentReplayGain = ReplayGainMetadata()
                readReplayGainFromNativeTrack()
                persistPlaybackQueue()
                refreshHomeScreenWidgets()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                queueSaveHandler.removeCallbacks(stablePlaybackRunnable)
                if (isPlaying) queueSaveHandler.postDelayed(stablePlaybackRunnable, STABLE_PLAYBACK_RESET_MS)
                persistPlaybackQueue()
                refreshHomeScreenWidgets()
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                persistPlaybackQueue()
            }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                persistPlaybackQueue(captureQueue = true)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) readReplayGainFromNativeTrack()
                persistPlaybackQueue()
                refreshHomeScreenWidgets()
            }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = persistPlaybackQueue()
            override fun onRepeatModeChanged(repeatMode: Int) = persistPlaybackQueue()
        }
        val walkmanPlayer = WalkmanMedia3Player(contentResolver).apply { addListener(listener) }
        playbackListener = listener

        player = walkmanPlayer
        currentReplayGain = ReplayGainMetadata()
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                action = "com.aurora.audio.action.OPEN_PLAYER"
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, walkmanPlayer)
            .setSessionActivity(sessionActivity)
            .setCallback(mediaSessionCallback)
            .setMediaButtonPreferences(listOf(stopAndCloseButton))
            .build()
        initializePersistedState(walkmanPlayer)
        refreshHomeScreenWidgets()
        queueSaveHandler.postDelayed(queueSaveRunnable, QUEUE_SAVE_INTERVAL_MS)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Checkpoint the active queue before Android detaches the task from Recents.
        persistPlaybackQueue()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        queueSaveHandler.removeCallbacks(queueSaveRunnable)
        queueSaveHandler.removeCallbacks(stablePlaybackRunnable)
        persistPlaybackQueue()
        timerHandler.removeCallbacks(sleepTimerRunnable)
        player?.let { activePlayer ->
            playbackListener?.let(activePlayer::removeListener)
        }
        playbackListener = null
        mediaSession?.release()
        mediaSession = null
        player?.release()
        (player as? java.io.Closeable)?.close()
        player = null
        queuePersistenceExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SET_SLEEP_TIMER = "com.aurora.audio.action.SET_SLEEP_TIMER"
        const val ACTION_SET_REPLAY_GAIN = "com.aurora.audio.action.SET_REPLAY_GAIN"
        const val EXTRA_REPLAY_GAIN_MODE = "replay_gain_mode"
        const val ACTION_STOP_AND_CLOSE = "com.aurora.audio.action.STOP_AND_CLOSE"
        const val EXTRA_SLEEP_MINUTES = "sleep_minutes"
        private const val PREF_SLEEP_DEADLINE = "sleep_timer_deadline_ms"
        private const val PREF_REPLAY_GAIN_MODE = "replay_gain_mode"
        private const val PREF_PLAYBACK_QUEUE = "playback_queue_snapshot_v1"
        private const val PREF_CRASH_RECOVERY_PENDING = "crash_recovery_pending"
        private const val QUEUE_SAVE_INTERVAL_MS = 5_000L
        private const val STABLE_PLAYBACK_RESET_MS = 30_000L
    }
}
