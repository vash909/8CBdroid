package net.vash.ft8cbdroid.usb

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import net.vash.ft8cbdroid.core.ConnectionMode
import net.vash.ft8cbdroid.core.UsbRadioConfig
import net.vash.ft8cbdroid.profile.ProfilesUiState

@Composable
fun UsbPanel(state: UsbInventoryState, profiles: ProfilesUiState, serial: PortState,
    onRefresh: () -> Unit, onPermission: (String) -> Unit, onCancel: () -> Unit,
    onOpen: (UsbRadioConfig) -> Unit, onClose: () -> Unit, onRead: () -> Unit) {
    val idle = serial.phase == PortPhase.CLOSED
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("USB OTG / CAT", style = MaterialTheme.typography.titleMedium)
            Text("Experimental · hardware unverified", color = MaterialTheme.colorScheme.primary)
            Text("Read-only CAT. No tuning, PTT control or USB audio.")
            val profile = profiles.applied?.takeIf { profiles.ready && it.mode == ConnectionMode.USB_CAT }
            if (profile == null) {
                Text("Apply a USB CAT profile in Operating profiles to enable port selection.")
            } else {
                Text("Applied radio · ${profile.radio?.label} · #${profile.radio?.id}", style = MaterialTheme.typography.titleSmall)
                if (!profiles.supportsStatus()) Text("This model supports serial setup only.")
                val settings = profile.serial
                Text("${profile.name} · ${settings.baud} baud · ${settings.dataBits} data bits · " +
                    "${settings.parity} parity · ${settings.stopBits} stop bits · flow ${settings.flow.name.replace('_', '/')}")
                Text("Opening a port can change adapter control lines. Check your wiring before opening.")
            }
            serial.config?.let { config ->
                Text("Device ${config.deviceId} · port ${config.port + 1}")
                when (serial.phase) {
                    PortPhase.OPENING -> OutlinedButton(onClick = onClose) { Text("Cancel opening") }
                    PortPhase.OPEN -> {
                        Text("Serial port open · radio unverified")
                        if (profiles.supportsStatus()) {
                            Button(onClick = onRead, enabled = !serial.reading) {
                                Text(if (serial.reading) "Reading…" else "Read radio status")
                            }
                            serial.snapshot?.let {
                                Text("Last read · ${it.frequencyHz} Hz · ${it.mode} · ${if (it.transmitting) "TX" else "RX"}")
                                Text("VFO A or selected CI-V VFO. This snapshot does not update automatically.")
                            }
                        }
                        OutlinedButton(onClick = onClose) { Text(if (serial.reading) "Cancel and close" else "Close port") }
                    }
                    PortPhase.CLOSING -> Text("Closing port…")
                    PortPhase.CLOSED -> Unit
                }
            }
            serial.notice?.let { Text(it) }
            if (state.pendingKey != null) OutlinedButton(onClick = onCancel) { Text("Cancel permission request") }
            if (!state.hostAvailable) Text("USB host mode is unavailable on this device.")
            OutlinedButton(onClick = onRefresh, enabled = state.hostAvailable) { Text("Find USB devices") }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            when {
                !state.scanned && state.hostAvailable -> Text("Connect a USB data/OTG adapter and tap Find USB devices.")
                state.devices.isEmpty() && state.hostAvailable -> Text("No USB devices found. Check the OTG adapter, data cable and device power.")
            }
            state.devices.forEach { device ->
                HorizontalDivider()
                Text(String.format(Locale.ROOT, "VID %04X • PID %04X • device %d", device.vendorId, device.productId, device.deviceId))
                Text(device.driver?.let { "$it • ${device.portCount} serial port(s)" }
                    ?: "No supported serial driver. This may be an audio or other USB device.")
                Text(when (device.access) {
                    UsbAccess.NOT_REQUESTED -> "USB access not requested"
                    UsbAccess.REQUESTING -> "Waiting for USB permission…"
                    UsbAccess.GRANTED -> "USB access granted"
                    UsbAccess.DENIED -> "USB access denied. You can request it again."
                })
                if (idle && state.error == null && state.pendingKey == null) {
                    repeat(device.portCount) { index ->
                        device.endpoint(index, profiles)?.let { endpoint ->
                            OutlinedButton(onClick = { onOpen(endpoint) }) {
                                Text("Open device ${device.deviceId} · port ${index + 1}")
                            }
                        }
                    }
                }
                if (device.serialRecognized && device.access != UsbAccess.GRANTED) {
                    OutlinedButton(onClick = { onPermission(device.key) }, enabled = idle && state.pendingKey == null) {
                        Text(if (device.access == UsbAccess.DENIED) "Retry USB permission" else "Request USB permission")
                    }
                }
            }
            Text("A recognized serial chip does not identify the radio or confirm CAT compatibility. Access alone never opens a port.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
