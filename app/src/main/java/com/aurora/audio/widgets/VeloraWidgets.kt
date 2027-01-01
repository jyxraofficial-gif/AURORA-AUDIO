package com.aurora.audio.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.aurora.audio.AuroraPlaybackService
import com.aurora.audio.MainActivity
import app.wm.nativeplayer.R

private const val TAG = "VeloraWidgets"
private const val ACTION_PREVIOUS = "com.aurora.audio.widget.PREVIOUS"
private const val ACTION_TOGGLE = "com.aurora.audio.widget.TOGGLE"
private const val ACTION_NEXT = "com.aurora.audio.widget.NEXT"
const val ACTION_REFRESH_WIDGETS = "com.aurora.audio.widget.REFRESH"

private data class WidgetSpec(val layout: Int, val cassette: Boolean)

private fun spec(cassette: Boolean) = if (cassette)
    WidgetSpec(R.layout.widget_velora_cassette, true)
else WidgetSpec(R.layout.widget_velora_standard, false)

@OptIn(markerClass = [UnstableApi::class])
private fun controller(context: Context) = MediaController.Builder(
    context.applicationContext,
    SessionToken(context.applicationContext, ComponentName(context, AuroraPlaybackService::class.java))
).buildAsync()

private fun actionPendingIntent(context: Context, action: String, request: Int): PendingIntent {
    val intent = Intent(context, VeloraWidgetActionReceiver::class.java).setAction(action)
    return PendingIntent.getBroadcast(
        context, request, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

@OptIn(markerClass = [UnstableApi::class])
private fun render(context: Context, manager: AppWidgetManager, ids: IntArray, cassette: Boolean) {
    if (ids.isEmpty()) return
    val layout = spec(cassette).layout
    val views = RemoteViews(context.packageName, layout)
    val open = PendingIntent.getActivity(
        context, if (cassette) 82 else 81,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    views.setOnClickPendingIntent(R.id.widget_root, open)
    views.setOnClickPendingIntent(R.id.widget_previous, actionPendingIntent(context, ACTION_PREVIOUS, if (cassette) 12 else 2))
    views.setOnClickPendingIntent(R.id.widget_toggle, actionPendingIntent(context, ACTION_TOGGLE, if (cassette) 13 else 3))
    views.setOnClickPendingIntent(R.id.widget_next, actionPendingIntent(context, ACTION_NEXT, if (cassette) 14 else 4))
    views.setTextViewText(R.id.widget_title, "Velora")
    views.setTextViewText(R.id.widget_artist, "Open player to start listening")
    views.setTextViewText(R.id.widget_toggle, "▶")
    ids.forEach { manager.updateAppWidget(it, views) }

    val future = controller(context)
    future.addListener({
        try {
            val player = future.get()
            val item = player.currentMediaItem
            views.setTextViewText(
                R.id.widget_title,
                item?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Nothing playing"
            )
            views.setTextViewText(
                R.id.widget_artist,
                item?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Choose music in Velora"
            )
            val playing = player.isPlaying
            views.setTextViewText(R.id.widget_toggle, if (playing) "Ⅱ" else "▶")
            if (cassette) {
                // Adapted from OpenWalkman's WmCassetteWidget ViewFlipper pattern:
                // animate original Velora reel frames only while Media3 reports active playback.
                views.setViewVisibility(
                    R.id.widget_left_reel_spin,
                    if (playing) android.view.View.VISIBLE else android.view.View.GONE
                )
                views.setViewVisibility(
                    R.id.widget_right_reel_spin,
                    if (playing) android.view.View.VISIBLE else android.view.View.GONE
                )
                views.setViewVisibility(
                    R.id.widget_left_reel_idle,
                    if (playing) android.view.View.GONE else android.view.View.VISIBLE
                )
                views.setViewVisibility(
                    R.id.widget_right_reel_idle,
                    if (playing) android.view.View.GONE else android.view.View.VISIBLE
                )
            }
            val artworkUri = item?.mediaMetadata?.artworkUri
            if (artworkUri != null) {
                views.setImageViewUri(R.id.widget_artwork, artworkUri)
                views.setViewVisibility(R.id.widget_artwork, android.view.View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_artwork, android.view.View.GONE)
            }
            ids.forEach { manager.updateAppWidget(it, views) }
            MediaController.releaseFuture(future)
        } catch (error: Exception) {
            Log.e(TAG, "Failed to update playback widget", error)
            MediaController.releaseFuture(future)
        }
    }, ContextCompat.getMainExecutor(context))
}

abstract class VeloraBaseWidget : AppWidgetProvider() {
    protected abstract val cassette: Boolean

    @OptIn(markerClass = [UnstableApi::class])
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids, cassette)
    }
}

class VeloraStandardWidget : VeloraBaseWidget() {
    override val cassette = false
}

class VeloraCassetteWidget : VeloraBaseWidget() {
    override val cassette = true
}

@OptIn(markerClass = [UnstableApi::class])
class VeloraWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val manager = AppWidgetManager.getInstance(context)
        if (action == ACTION_REFRESH_WIDGETS) {
            val standard = manager.getAppWidgetIds(ComponentName(context, VeloraStandardWidget::class.java))
            val cassette = manager.getAppWidgetIds(ComponentName(context, VeloraCassetteWidget::class.java))
            render(context, manager, standard, false)
            render(context, manager, cassette, true)
            return
        }
        if (action != ACTION_PREVIOUS && action != ACTION_TOGGLE && action != ACTION_NEXT) return
        val pending = goAsync()
        val future = controller(context)
        future.addListener({
            try {
                val player = future.get()
                when (action) {
                    ACTION_PREVIOUS -> player.seekToPreviousMediaItem()
                    ACTION_TOGGLE -> if (player.isPlaying) player.pause() else player.play()
                    ACTION_NEXT -> player.seekToNextMediaItem()
                }
            } catch (error: Exception) {
                Log.e(TAG, "Failed to handle widget playback action: $action", error)
            } finally {
                MediaController.releaseFuture(future)
                pending.finish()
                val standard = manager.getAppWidgetIds(ComponentName(context, VeloraStandardWidget::class.java))
                val cassette = manager.getAppWidgetIds(ComponentName(context, VeloraCassetteWidget::class.java))
                render(context, manager, standard, false)
                render(context, manager, cassette, true)
            }
        }, ContextCompat.getMainExecutor(context))
    }
}
