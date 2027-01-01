package com.aurora.audio.engine

import android.content.ContentResolver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.aurora.audio.dsp.AuroraDspRuntime
import com.aurora.audio.dsp.AuroraDspSettings
import com.aurora.audio.dsp.DspConfig
import java.io.Closeable
import kotlin.random.Random

@UnstableApi
/**
 * Media3 Player facade backed exclusively by OpenWalkman's Rust decoder and Android AAudio.
 * MediaSession continues to own Android notification, Bluetooth and controller integration.
 */
class WalkmanMedia3Player(
    private val resolver: ContentResolver,
    looper: Looper = Looper.getMainLooper(),
    private val dspSettings: AuroraDspSettings = AuroraDspRuntime.settings
) : SimpleBasePlayer(looper), Closeable {

    private val handler = Handler(looper)
    private val playlist = mutableListOf<MediaItem>()
    private var currentIndex = C.INDEX_UNSET
    private var native: OpenWalkmanNative? = null
    private var basePositionMs = 0L
    private var playWhenReadyValue = false
    private var playbackStateValue = Player.STATE_IDLE
    private var repeatModeValue = Player.REPEAT_MODE_OFF
    private var shuffleEnabledValue = false
    private var released = false
    private var lastError: androidx.media3.common.PlaybackException? = null
    private var shuffleBag = mutableListOf<Int>()
    private var replayGainMultiplier = 1f
    private var lastNativeDspConfig: DspConfig? = null

    private fun syncNativeDsp() {
        val active = native ?: return
        val config = dspSettings.snapshot()
        if (config != lastNativeDspConfig) {
            nativeCall(Unit) { active.setDspConfig(config) }
            if (native === active) lastNativeDspConfig = config
        }
    }

    private inline fun <T> nativeCall(fallback: T, action: () -> T): T {
        return try {
            action()
        } catch (error: Throwable) {
            fail(error)
            fallback
        }
    }

    fun setReplayGainMultiplier(multiplier: Float) {
        replayGainMultiplier = if (multiplier.isFinite()) multiplier.coerceIn(0f, 16f) else 1f
        nativeCall(Unit) { native?.setGain(replayGainMultiplier) }
    }

    fun currentMetadataJson(): String? = nativeCall(null) { native?.metadataJson() }

    private val ticker = object : Runnable {
        override fun run() {
            if (released) return
            val active = native
            if (active != null) {
                syncNativeDsp()
                nativeCall(Unit) { basePositionMs = active.positionMs() }
                if (native === active && nativeCall(false) { active.isEnded() }) {
                    advanceAtEnd()
                }
                invalidateState()
            }
            if (playWhenReadyValue && playbackStateValue == Player.STATE_READY) {
                handler.postDelayed(this, POSITION_UPDATE_MS)
            }
        }
    }

    override fun getState(): State {
        val data = playlist.mapIndexed { index, item ->
            MediaItemData.Builder(index)
                .setMediaItem(item)
                .setIsSeekable(true)
                .setDurationUs(C.TIME_UNSET)
                .build()
        }
        val state = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_GET_TIMELINE,
                        Player.COMMAND_GET_MEDIA_ITEMS_METADATA,
                        Player.COMMAND_GET_METADATA,
                        Player.COMMAND_GET_AUDIO_ATTRIBUTES,
                        Player.COMMAND_GET_VOLUME,
                        Player.COMMAND_GET_DEVICE_VOLUME,
                        Player.COMMAND_GET_TEXT,
                        Player.COMMAND_GET_TRACKS
                    )
                    .addAll(
                        Player.COMMAND_PLAY_PAUSE,
                        Player.COMMAND_PREPARE,
                        Player.COMMAND_STOP,
                        Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                        Player.COMMAND_SEEK_BACK,
                        Player.COMMAND_SEEK_FORWARD,
                        Player.COMMAND_SET_REPEAT_MODE,
                        Player.COMMAND_SET_SHUFFLE_MODE,
                        Player.COMMAND_SET_MEDIA_ITEM,
                        Player.COMMAND_CHANGE_MEDIA_ITEMS,
                        Player.COMMAND_RELEASE
                    )
                    .build()
            )
            .setPlaylist(data)
            .setCurrentMediaItemIndex(currentIndex)
            .setPlayWhenReady(playWhenReadyValue, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (playlist.isEmpty()) Player.STATE_IDLE else playbackStateValue)
            .setRepeatMode(repeatModeValue)
            .setShuffleModeEnabled(shuffleEnabledValue)
            .setPlayerError(lastError)
            .setSeekBackIncrementMs(SEEK_INCREMENT_MS)
            .setSeekForwardIncrementMs(SEEK_INCREMENT_MS)
            .setContentPositionMs(
                if (playWhenReadyValue && playbackStateValue == Player.STATE_READY) {
                    PositionSupplier.getExtrapolating(basePositionMs, 1f)
                } else {
                    PositionSupplier.getConstant(basePositionMs)
                }
            )
        return state.build()
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<*> {
        closeNative()
        playlist.clear()
        playlist.addAll(mediaItems)
        currentIndex = if (playlist.isEmpty()) C.INDEX_UNSET else startIndex.takeIf { it in playlist.indices } ?: 0
        basePositionMs = startPositionMs.takeIf { it >= 0L } ?: 0L
        playbackStateValue = if (playlist.isEmpty()) Player.STATE_IDLE else Player.STATE_BUFFERING
        lastError = null
        shuffleBag.clear()
        if (currentIndex != C.INDEX_UNSET) openCurrent(basePositionMs)
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        val insertAt = index.coerceIn(0, playlist.size)
        playlist.addAll(insertAt, mediaItems)
        if (currentIndex == C.INDEX_UNSET && playlist.isNotEmpty()) currentIndex = 0
        else if (currentIndex >= insertAt) currentIndex += mediaItems.size
        shuffleBag.clear()
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        val currentItem = playlist.getOrNull(currentIndex)
        val moving = playlist.subList(fromIndex, toIndex).toList()
        repeat(toIndex - fromIndex) { playlist.removeAt(fromIndex) }
        val destination = newIndex.coerceIn(0, playlist.size)
        playlist.addAll(destination, moving)
        val current = playlist.indexOfFirst { it === currentItem }
        if (current >= 0) currentIndex = current
        shuffleBag.clear()
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val oldIndex = currentIndex
        val removesCurrent = oldIndex in fromIndex until toIndex
        repeat(toIndex - fromIndex) { playlist.removeAt(fromIndex) }
        when {
            playlist.isEmpty() -> {
                closeNative()
                currentIndex = C.INDEX_UNSET
                basePositionMs = 0L
                playbackStateValue = Player.STATE_IDLE
            }
            removesCurrent -> {
                currentIndex = fromIndex.coerceAtMost(playlist.lastIndex)
                openCurrent(0L)
            }
            oldIndex >= toIndex -> currentIndex -= (toIndex - fromIndex)
        }
        shuffleBag.clear()
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: List<MediaItem>
    ): ListenableFuture<*> {
        val wasCurrent = currentIndex in fromIndex until toIndex
        repeat(toIndex - fromIndex) { playlist.removeAt(fromIndex) }
        playlist.addAll(fromIndex, mediaItems)
        if (wasCurrent) {
            closeNative()
            currentIndex = if (playlist.isEmpty()) C.INDEX_UNSET else fromIndex.coerceAtMost(playlist.lastIndex)
            if (currentIndex != C.INDEX_UNSET) openCurrent(0L)
        } else if (currentIndex >= toIndex) {
            currentIndex += mediaItems.size - (toIndex - fromIndex)
        }
        shuffleBag.clear()
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        playWhenReadyValue = playWhenReady
        if (playWhenReady) {
            runCatching { syncNativeDsp() }.onFailure { fail(it) }
            if (playlist.isNotEmpty() && native == null) openCurrent(basePositionMs)
            if (playbackStateValue == Player.STATE_ENDED && native != null) {
                nativeCall(Unit) { native?.seekTo(0L) }
                basePositionMs = 0L
                playbackStateValue = Player.STATE_READY
            }
            nativeCall(Unit) { native?.play() }
            if (native != null) playbackStateValue = Player.STATE_READY
            scheduleTicker()
        } else {
            nativeCall(Unit) { native?.pause() }
            handler.removeCallbacks(ticker)
        }
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        if (playlist.isNotEmpty() && native == null) openCurrent(basePositionMs)
        playbackStateValue = if (native == null) Player.STATE_IDLE else Player.STATE_READY
        if (playWhenReadyValue) nativeCall(Unit) { native?.play() }
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (mediaItemIndex == C.INDEX_UNSET || playlist.isEmpty()) return Futures.immediateVoidFuture()
        val target = mediaItemIndex.coerceIn(playlist.indices)
        lastError = null
        if (target != currentIndex) {
            currentIndex = target
            basePositionMs = positionMs.takeIf { it >= 0L } ?: 0L
            openCurrent(basePositionMs)
            if (playWhenReadyValue) nativeCall(Unit) { native?.play() }
        } else {
            basePositionMs = positionMs.takeIf { it >= 0L } ?: 0L
            nativeCall(Unit) { native?.seekTo(basePositionMs) }
            if (playWhenReadyValue) nativeCall(Unit) { native?.play() }
        }
        if (native != null) playbackStateValue = Player.STATE_READY
        else if (lastError == null) playbackStateValue = Player.STATE_IDLE
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        repeatModeValue = repeatMode
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        shuffleEnabledValue = shuffleModeEnabled
        shuffleBag.clear()
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        playWhenReadyValue = false
        nativeCall(Unit) { native?.pause() }
        closeNative()
        basePositionMs = 0L
        playbackStateValue = Player.STATE_IDLE
        handler.removeCallbacks(ticker)
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        releaseNativePlayer()
        return Futures.immediateVoidFuture()
    }

    private fun currentMediaIdSnapshot(): String? = playlist.getOrNull(currentIndex)?.mediaId

    private fun openCurrent(positionMs: Long) {
        closeNative()
        val item = playlist.getOrNull(currentIndex) ?: run {
            playbackStateValue = Player.STATE_IDLE
            return
        }
        val uri = item.localConfiguration?.uri
        if (uri == null) {
            fail(IllegalArgumentException("Media item has no local URI"))
            return
        }
        playbackStateValue = Player.STATE_BUFFERING
        try {
            native = OpenWalkmanNative.open(resolver, uri)
            lastNativeDspConfig = null
            native?.setGain(replayGainMultiplier)
            syncNativeDsp()
            if (native == null) return
            if (positionMs > 0L) native?.seekTo(positionMs)
            basePositionMs = positionMs.coerceAtLeast(0L)
            playbackStateValue = Player.STATE_READY
            lastError = null
            if (playWhenReadyValue) native?.play()
            scheduleTicker()
        } catch (error: Throwable) {
            fail(error)
        }
    }

    private fun fail(error: Throwable) {
        closeNative(reportCloseErrors = false)
        playWhenReadyValue = false
        playbackStateValue = Player.STATE_IDLE
        lastError = androidx.media3.common.PlaybackException(
            error.message ?: "OpenWalkman playback failed",
            error,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED
        )
        handler.removeCallbacks(ticker)
        invalidateState()
    }

    private fun advanceAtEnd() {
        if (playlist.isEmpty() || currentIndex == C.INDEX_UNSET) return
        if (repeatModeValue == Player.REPEAT_MODE_ONE) {
            nativeCall(Unit) { native?.seekTo(0L) }
            basePositionMs = 0L
            nativeCall(Unit) { native?.play() }
            return
        }
        val next = nextIndex()
        if (next == C.INDEX_UNSET) {
            playWhenReadyValue = false
            nativeCall(Unit) { native?.pause() }
            playbackStateValue = Player.STATE_ENDED
            handler.removeCallbacks(ticker)
            invalidateState()
        } else {
            currentIndex = next
            basePositionMs = 0L
            openCurrent(0L)
            if (playWhenReadyValue) nativeCall(Unit) { native?.play() }
            invalidateState()
        }
    }

    private fun nextIndex(): Int {
        if (playlist.size <= 1) {
            return if (repeatModeValue == Player.REPEAT_MODE_ALL && playlist.isNotEmpty()) currentIndex else C.INDEX_UNSET
        }
        if (shuffleEnabledValue) {
            if (shuffleBag.isEmpty()) {
                shuffleBag = playlist.indices.filter { it != currentIndex }.shuffled(Random.Default).toMutableList()
            }
            return shuffleBag.removeAt(0)
        }
        if (currentIndex < playlist.lastIndex) return currentIndex + 1
        return if (repeatModeValue == Player.REPEAT_MODE_ALL) 0 else C.INDEX_UNSET
    }

    private fun scheduleTicker() {
        handler.removeCallbacks(ticker)
        if (playWhenReadyValue && native != null) handler.postDelayed(ticker, POSITION_UPDATE_MS)
    }

    private fun closeNative(reportCloseErrors: Boolean = true) {
        handler.removeCallbacks(ticker)
        val closing = native
        native = null
        lastNativeDspConfig = null
        if (closing != null) {
            try {
                closing.close()
            } catch (error: Throwable) {
                if (reportCloseErrors) fail(error)
            }
        }
    }

    private fun releaseNativePlayer() {
        if (released) return
        released = true
        playWhenReadyValue = false
        closeNative()
        playlist.clear()
        currentIndex = C.INDEX_UNSET
        playbackStateValue = Player.STATE_IDLE
    }

    override fun close() {
        releaseNativePlayer()
    }

    private companion object {
        const val POSITION_UPDATE_MS = 200L
        const val SEEK_INCREMENT_MS = 10_000L
    }
}
