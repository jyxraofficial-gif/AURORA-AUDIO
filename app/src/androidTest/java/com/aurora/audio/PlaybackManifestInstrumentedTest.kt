package com.aurora.audio

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import app.wm.nativeplayer.WmActivity
import app.wm.nativeplayer.WmMediaService
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Modifier

@RunWith(AndroidJUnit4::class)
class PlaybackManifestInstrumentedTest {
    @Test
    fun launcherActivityIsWmActivity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)

        assertNotNull("The app must expose its native launcher activity", intent)
        assertEquals(WmActivity::class.java.name, intent!!.component?.className)

        val activity = context.packageManager.getActivityInfo(
            ComponentName(context, WmActivity::class.java),
            0
        )
        assertTrue(activity.exported)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, activity.launchMode)
    }

    @Test
    fun mediaServiceAndReceiverRemainDeclaredForBackgroundPlayback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val service = context.packageManager.getServiceInfo(
            ComponentName(context, WmMediaService::class.java),
            0
        )

        assertTrue("The media session service is private to the app", !service.exported)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertTrue(
                "The media service must declare the playback foreground type",
                (service.foregroundServiceType and
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0
            )
        }
        assertEquals(
            0,
            service.flags and ServiceInfo.FLAG_STOP_WITH_TASK
        )
    }

    @Test
    fun transportCommandsRemainFifoAndRejectUnknownCommands() {
        drainMediaCommands()
        try {
            WmActivity.enqueueMediaCommand("next")
            WmActivity.enqueueMediaCommand("not-a-transport-command")
            WmActivity.enqueueMediaCommand("seek:12500")
            WmActivity.enqueueMediaCommand("prev")

            val next = requireNotNull(WmActivity.pollSequencedMediaCommand())
            val seek = requireNotNull(WmActivity.pollSequencedMediaCommand())
            val prev = requireNotNull(WmActivity.pollSequencedMediaCommand())
            assertEquals("next", next.command)
            assertEquals("seek:12500", seek.command)
            assertEquals("prev", prev.command)
            assertTrue(next.sequence < seek.sequence)
            assertTrue(seek.sequence < prev.sequence)
            assertEquals(null, WmActivity.pollSequencedMediaCommand())
        } finally {
            drainMediaCommands()
        }
    }

    @Test
    fun transportQueueOverflowDropsOldestAndKeepsSequenceMonotonic() {
        drainMediaCommands()
        try {
            val commandCount = WmActivity.MEDIA_COMMAND_CAPACITY + 3
            repeat(commandCount) { index ->
                WmActivity.enqueueMediaCommand("seek:$index")
            }

            var previousSequence = 0L
            repeat(WmActivity.MEDIA_COMMAND_CAPACITY) { index ->
                val command = requireNotNull(WmActivity.pollSequencedMediaCommand())
                assertEquals("seek:${index + 3}", command.command)
                if (index > 0) {
                    assertTrue(previousSequence < command.sequence)
                }
                previousSequence = command.sequence
            }
            assertEquals(null, WmActivity.pollSequencedMediaCommand())
        } finally {
            drainMediaCommands()
        }
    }

    @Test
    fun exitActionStaysSeparateFromTransportStop() {
        drainMediaCommands()
        try {
            WmActivity.enqueueMediaCommand("stop")
            WmActivity.enqueueMediaCommand(WmMediaService.ACTION_KILL)

            assertEquals("stop", requireNotNull(WmActivity.pollSequencedMediaCommand()).command)
            assertNull(WmActivity.pollSequencedMediaCommand())
        } finally {
            drainMediaCommands()
        }
    }

    @Test
    fun nativeActivityMethodDescriptorsRemainCompatible() {
        for (name in listOf(
            "nativeWakeMediaController",
            "nativeStopAmbience",
            "nativeOnResume"
        )) {
            val method = WmActivity::class.java.getDeclaredMethod(name)
            assertTrue("$name must remain native", Modifier.isNative(method.modifiers))
            assertTrue("$name must remain static", Modifier.isStatic(method.modifiers))
            assertEquals(0, method.parameterCount)
            assertEquals(java.lang.Void.TYPE, method.returnType)
        }
    }

    @Test
    fun audioReadPermissionIsDeclared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val permissions = packageInfo.requestedPermissions?.toSet().orEmpty()

        assertTrue(
            "Android 13+ audio permission must be declared",
            "android.permission.READ_MEDIA_AUDIO" in permissions
        )
        assertTrue(
            "USB output negotiation permission must be declared",
            "android.permission.MODIFY_AUDIO_SETTINGS" in permissions
        )
    }

    private fun drainMediaCommands() {
        while (WmActivity.pollSequencedMediaCommand() != null) {
            // Drain lifecycle leftovers so this test can assert FIFO deterministically.
        }
    }
}
