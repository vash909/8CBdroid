package net.vash.ft8cbdroid.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.vash.ft8cbdroid.audio.CaptureUiState
import net.vash.ft8cbdroid.lan.LanUiState
import net.vash.ft8cbdroid.operate.*
import net.vash.ft8cbdroid.profile.ProfilesUiState
import net.vash.ft8cbdroid.receive.*
import net.vash.ft8cbdroid.settings.StationSettingsUiState
import net.vash.ft8cbdroid.time.TimeUiState

data class ReceivePermissions(val microphone: Boolean = false, val notifications: Boolean = false)

internal fun initialPage(station: StationSettingsUiState, active: Boolean): AppDestination? = when {
    active -> AppDestination.OPERATE
    station.isLoading -> null
    station.saved?.isValid == true -> AppDestination.OPERATE
    else -> AppDestination.GUIDE
}

internal fun routeSummary(source: OperatingSource, capture: CaptureUiState, manual: ManualOperatingState): String {
    if (source == OperatingSource.LAN) return "WSJT-CB LAN · Receive only"
    val input = capture.inputs.find { it.id == capture.selectedId }?.label ?: "Select input"
    return if (manual.available) "$input → ${manual.route.label}" else "$input · TX unavailable"
}

internal fun TimeUiState.clockLabel() = when {
    refreshWarning != null && periodCorrected -> "Time warning · Using last sync"
    periodCorrected -> "UTC synchronized"
    refreshing || loading -> "Synchronizing time…"
    else -> "Time not synchronized"
}

internal fun canStartGuidedRx(profiles: ProfilesUiState, capture: CaptureUiState, lan: LanUiState,
    time: TimeUiState, session: ReceiveSessionState, manual: ManualOperatingState): Boolean =
    profiles.ready && !session.active && !manual.hasTxOperation &&
        if (profiles.receiveLan) lan.canStart else capture.canStart && time.periodCorrected

@Composable
private fun GuideStep(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                color = RadioColors.gold)
            content()
        }
    }
}

@Composable
internal fun SetupGuide(
    station: StationSettingsUiState, stationForm: @Composable () -> Unit,
    profiles: ProfilesUiState, capture: CaptureUiState, lan: LanUiState, time: TimeUiState,
    permissions: ReceivePermissions, session: ReceiveSessionState, manual: ManualOperatingState,
    actions: ManualActions, calibrated: Boolean, pending: Int, open: (AppDestination) -> Unit,
    startRx: () -> Unit, openPermissions: () -> Unit,
) {
    val desktop = profiles.receiveLan
    val source = if (desktop) OperatingSource.LAN else OperatingSource.LOCAL
    val idle = !session.active && !manual.hasTxOperation
    Text("Set up FT8 at your own pace. You can listen without a callsign and return here from Settings.")
    TextButton(onClick = { open(AppDestination.OPERATE) }) { Text("Go to Operate") }
    GuideStep("1 · Your station") {
        if (station.isSaved) {
            Text("${station.saved?.callsign} · ${station.saved?.grid}")
            TextButton(onClick = { open(AppDestination.STATION) }) { Text("Edit station") }
        } else stationForm()
    }
    GuideStep("2 · Signal source") {
        Text(routeSummary(source, capture, manual))
        Text(if (desktop) "Use the same network and UDP port as the desktop. LAN cannot send replies."
            else "For phone audio, place the phone near the radio. Configure VOX on the radio. USB audio and CAT are experimental and hardware unverified.")
        if (!idle) Text("Stop the session before changing the setup.")
        OutlinedButton(onClick = { open(AppDestination.AUDIO) }, enabled = idle) { Text("Choose audio or LAN") }
        TextButton(onClick = { open(AppDestination.PROFILES) }, enabled = idle) { Text("Choose operating profile") }
        if (desktop) TextButton(onClick = { open(AppDestination.LAN) }) { Text("Configure WSJT-CB LAN") }
    }
    if (!desktop) {
        GuideStep("3 · Automatic time") {
            Text(time.clockLabel(), color = if (time.periodCorrected && time.refreshWarning == null)
                RadioColors.olive else MaterialTheme.colorScheme.error)
            Text("The app tries NTP or GPS at startup. GPS needs precise location. Local FT8 RX needs a time correction.")
            time.refreshWarning?.let { Text(it) }
            TextButton(onClick = { open(AppDestination.TIME) }) { Text("Check time synchronization") }
        }
        GuideStep("4 · Output calibration") {
            Text("Select an output and measure its delay with silence before replying. Listening alone needs no calibration.")
            if (!manual.available) Text("Match your audio input to the applied local profile to enable TX.")
            else {
                if (manual.outputs.isEmpty()) Text("No matching output connected.")
                manual.outputs.forEach { output ->
                    FilterChip(selected = manual.outputId == output.id, enabled = idle,
                        onClick = { actions.output(output.id) }, label = { Text(output.label) })
                }
                OutlinedButton(onClick = actions.calibrate, enabled = idle && manual.outputId != null) {
                    Text(if (manual.route.usbOutput) "Calibrate USB" else "Calibrate speaker")
                }
                if (calibrated) Text("Output calibrated", color = RadioColors.olive)
                else if (manual.latency != null) Text("Calibrate again before TX.")
                manual.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    GuideStep(if (desktop) "3 · Desktop reception" else "5 · Live reception") {
        Text("Start RX requests missing permissions. Notifications keep Stop available outside the app.")
        Text(if (permissions.notifications) "Notifications allowed" else "Notifications required")
        if (!desktop) Text(if (permissions.microphone) "Microphone allowed" else "Microphone required for local audio")
        if (!permissions.notifications || !desktop && !permissions.microphone)
            TextButton(onClick = openPermissions) { Text("Open Android app settings") }
        if (session.active) Text(operatingSummary(manual, session))
        else {
            if (!desktop && !time.periodCorrected) Text("Wait for time sync or check the time settings.")
            if (!desktop && !capture.canStart) Text("Check the selected audio input.")
            (session.error ?: if (desktop) lan.error else capture.error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = startRx, enabled = canStartGuidedRx(profiles, capture, lan, time, session, manual)) {
                Text("Start RX")
            }
        }
        TextButton(onClick = { open(AppDestination.OPERATE) }) { Text("View received messages") }
    }
    if (!desktop) GuideStep("6 · First reply") {
        if (manual.route.cat) {
            Text("Read RX on the profile dial in USB mode before sending. CAT can key the radio.")
            TextButton(onClick = { open(AppDestination.USB) }) { Text("Check USB / CAT") }
        }
        Text("Save your station and calibrate first. On Operate, tap a fresh CQ and choose Use peer. Review the reply, frequency, level and period before selecting Enable TX and Send one slot.")
        Text("Holding a fresh local decode starts Auto answer and may transmit repeatedly. Use Stop TX to cancel.",
            color = MaterialTheme.colorScheme.error)
    }
    GuideStep(if (desktop) "4 · Log review" else "7 · Log review") {
        Text(if (desktop) "Review desktop log entries in Logbook before importing them."
            else "After an exchange, open Logbook and review the pending contact. Check the callsign, reports and UTC times before saving.")
        if (pending > 0) Text("Pending review · $pending")
        Button(onClick = { open(AppDestination.LOGBOOK) }) { Text("Review logbook") }
    }
}

internal fun ManualOperatingState.calibratedAt(now: Long): Boolean {
    val output = outputs.find { it.id == outputId && it.usb == route.usbOutput } ?: return false
    val measured = latency ?: return false
    return runCatching { measured.validate(now, output.id, output.inventory) }.isSuccess
}

internal fun outputOwnerLabel(manual: ManualOperatingState, preview: Boolean): String = when {
    preview -> "Message tools"
    manual.autoSequence.active -> "AutoSeq"
    manual.phase == ManualPhase.CALIBRATING -> "Calibration"
    manual.phase == ManualPhase.TONE -> "Test tone"
    manual.armed && !manual.busy -> "Manual TX armed"
    manual.hasTxOperation -> "Manual TX"
    else -> "TX off"
}
