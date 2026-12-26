package com.aurora.audio.bluetooth

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal data class BluetoothAudioOutput(
    val id: Int,
    val name: String,
    val typeLabel: String
)

internal fun isBluetoothAudioOutputType(type: Int): Boolean = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST,
    AudioDeviceInfo.TYPE_HEARING_AID -> true
    else -> false
}

internal fun bluetoothOutputTypeLabel(type: Int): String = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth stereo (A2DP)"
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth hands-free"
    AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE headset"
    AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE speaker"
    AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Bluetooth LE broadcast"
    AudioDeviceInfo.TYPE_HEARING_AID -> "Bluetooth hearing device"
    else -> "Bluetooth audio"
}

@Composable
fun BluetoothAudioRoutePanel(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    var outputs by remember(audioManager) { mutableStateOf(readBluetoothOutputs(audioManager)) }

    DisposableEffect(audioManager) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                outputs = readBluetoothOutputs(audioManager)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                outputs = readBluetoothOutputs(audioManager)
            }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        outputs = readBluetoothOutputs(audioManager)
        onDispose { audioManager.unregisterAudioDeviceCallback(callback) }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF151A24))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "BLUETOOTH AUDIO",
                    color = accentColor,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    if (outputs.isEmpty()) "NOT CONNECTED" else "${outputs.size} AVAILABLE",
                    color = if (outputs.isEmpty()) Color(0xFF9AA3B2) else accentColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (outputs.isEmpty()) {
                Text(
                    "No Bluetooth audio output is currently connected.",
                    color = Color(0xFFB4BBC7),
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                outputs.forEach { output ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(output.name, color = Color.White, style = MaterialTheme.typography.bodyLarge)
                        Text(output.typeLabel, color = Color(0xFF9AA3B2), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                "Pair and select devices in Android Bluetooth settings. Android controls the active audio route; Velora monitors connected outputs and follows the system route.",
                color = Color(0xFF929BAA),
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) {
                Text("OPEN BLUETOOTH SETTINGS", color = accentColor)
            }
        }
    }
}

private fun readBluetoothOutputs(audioManager: AudioManager): List<BluetoothAudioOutput> {
    return audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { isBluetoothAudioOutputType(it.type) }
        .distinctBy { "${it.type}:${it.productName}" }
        .map { device ->
            val productName = try {
                device.productName.toString().trim()
            } catch (_: SecurityException) {
                ""
            }
            BluetoothAudioOutput(
                id = device.id,
                name = productName.takeIf { it.isNotBlank() } ?: bluetoothOutputTypeLabel(device.type),
                typeLabel = bluetoothOutputTypeLabel(device.type)
            )
        }
        .sortedBy { it.name.lowercase() }
}
