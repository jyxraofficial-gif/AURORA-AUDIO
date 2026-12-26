package com.aurora.audio

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackManifestInstrumentedTest {

    @Test
    fun launcherActivityIsRegisteredAndResolvable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        assertNotNull("AURORA must expose a launcher activity", intent)
        assertEquals(MainActivity::class.java.name, intent!!.component?.className)
    }

    @Test
    fun playbackServiceDeclaresMediaPlaybackForegroundType() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val component = ComponentName(context, AuroraPlaybackService::class.java)
        val info = context.packageManager.getServiceInfo(
            component,
            PackageManager.ComponentInfoFlags.of(0)
        )
        assertTrue("Playback service must be exported for Media3 controllers", info.exported)
        assertTrue(
            "Playback service must declare mediaPlayback foreground type",
            (info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0
        )
    }

    @OptIn(UnstableApi::class)
    @Test
    fun mediaControllerConnectsToPlaybackSessionAndExposesCoreCommands() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sessionToken = SessionToken(
            context,
            ComponentName(context, AuroraPlaybackService::class.java)
        )
        val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()

        try {
            val controller = controllerFuture.get(20, TimeUnit.SECONDS)
            instrumentation.runOnMainSync {
                assertTrue(
                    "Playback session must expose play/pause to Android controllers",
                    controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)
                )
                assertTrue(
                    "Playback session must allow Android controllers to change the queue",
                    controller.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                )
            }
        } finally {
            instrumentation.runOnMainSync {
                MediaController.releaseFuture(controllerFuture)
            }
        }
    }

    @OptIn(UnstableApi::class)
    @Test
    fun clearingPlaybackQueuePersistsAnEmptySnapshot() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("aurora_audio", android.content.Context.MODE_PRIVATE)
        val snapshotKey = "playback_queue_snapshot_v1"
        val sessionToken = SessionToken(
            context,
            ComponentName(context, AuroraPlaybackService::class.java)
        )
        val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()

        try {
            val controller = controllerFuture.get(20, TimeUnit.SECONDS)
            instrumentation.runOnMainSync {
                assertTrue(
                    "Playback session must allow queue changes",
                    controller.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                )
                controller.clearMediaItems()
                controller.setMediaItems(
                    listOf(MediaItem.fromUri("https://example.invalid/aurora-queue-test.mp3"))
                )
            }

            val queueWasPersisted = waitUntil(5_000L) {
                PlaybackQueueSnapshotCodec.decode(preferences.getString(snapshotKey, null))
                    ?.tracks?.isNotEmpty() == true
            }
            assertTrue("A non-empty queue should be persisted before clearing", queueWasPersisted)

            instrumentation.runOnMainSync {
                controller.clearMediaItems()
            }

            val emptyQueueWasPersisted = waitUntil(5_000L) {
                val snapshot = PlaybackQueueSnapshotCodec.decode(
                    preferences.getString(snapshotKey, null)
                )
                snapshot != null && snapshot.tracks.isEmpty() &&
                    snapshot.currentIndex == -1 && snapshot.positionMs == 0L
            }
            assertTrue(
                "Clearing the service queue must replace the saved snapshot with an empty queue",
                emptyQueueWasPersisted
            )
        } finally {
            instrumentation.runOnMainSync {
                MediaController.releaseFuture(controllerFuture)
            }
        }
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            android.os.SystemClock.sleep(50)
        }
        return condition()
    }

    @Test
    fun audioReadPermissionIsDeclared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
        )
        val permissions = packageInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(
            "Android 13+ audio permission must be declared",
            "android.permission.READ_MEDIA_AUDIO" in permissions
        )
    }
}
