package net.vash.ft8cbdroid.validation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import net.vash.ft8cbdroid.EightCbApp
import net.vash.ft8cbdroid.MainActivity
import net.vash.ft8cbdroid.audio.CapturePhase
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.profile.OperatingProfile
import net.vash.ft8cbdroid.profile.ProfilesUiState
import net.vash.ft8cbdroid.receive.ReceivePhase
import net.vash.ft8cbdroid.settings.StationSettingsUiState
import org.json.JSONObject

/** A configured phone runs the actual receiver first. The blank station fixture never writes preferences. */
class SetupGuidePhoneChecks(private val test: Instrumentation, private val run: String) {
    private fun click(label: String) = PhoneNavigation.click(test, label)
    private fun visible(text: String, node: AccessibilityNodeInfo? = PhoneNavigation.root(test)): Boolean {
        if (node == null) return false
        if (node.isVisibleToUser && node.text?.toString()?.contains(text) == true) return true
        return (0 until node.childCount).any { visible(text, node.getChild(it)) }
    }
    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $label" }
            SystemClock.sleep(120)
        }
    }

    fun run() {
        val context = test.targetContext
        val report = JSONObject().put("run", run)
        val result = Bundle()
        var code = Activity.RESULT_CANCELED
        var activity: MainActivity? = null
        try {
            val current = test.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            activity = current
            val runtime = current.receiveRuntime
            await("returning operator") { visible("PROFILE REFERENCE DIAL") }
            val saved = requireNotNull(runtime.station.uiState.value.saved)
            check(saved.isValid)
            PhoneNavigation.open(test, "Setup guide")
            await("saved station in guide") { visible(saved.callsign) }
            click("Choose audio or LAN")
            await("source settings") { visible("Receive source") }
            click("← Back to guide")
            await("startup time correction") { runtime.time.uiState.value.periodCorrected }
            val manual = runtime.manual
            val speaker = manual.uiState.value.outputs.first { !it.usb }
            click(speaker.label)
            click("Calibrate speaker")
            await("silent calibration") { manual.uiState.value.latency != null && !manual.uiState.value.busy }
            click("Start RX")
            await("live microphone") { runtime.capture.uiState.value.phase == CapturePhase.CAPTURING &&
                runtime.session.uiState.value.phase == ReceivePhase.RUNNING }
            check(runtime.capture.uiState.value.decodeLive && !manual.uiState.value.hasTxOperation)
            click("View received messages")
            click("Enable TX")
            await("manual owner and stop") { manual.uiState.value.armed && visible("Manual TX armed") && visible("Stop TX") }
            click("Settings")
            click("Stop TX")
            await("RX retained") { !manual.uiState.value.hasTxOperation && visible("Stop RX") }
            click("Stop RX")
            await("RX stopped") { !runtime.session.uiState.value.active }
            check(manual.uiState.value.sent.isEmpty())
            report.put("saved_station_calibration_rx_global_stop_no_send", true)

            val station = mutableStateOf(StationSettingsUiState(saved = StationIdentity(), isLoading = false))
            val profiles = mutableStateOf(ProfilesUiState(applied = OperatingProfile(), busy = false))
            test.runOnMainSync {
                current.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                        Box(Modifier.widthIn(max = 320.dp)) {
                            EightCbApp(station.value, profiles = profiles.value,
                                onSourceChange = { profiles.value = profiles.value.copy(receiveLan = it == net.vash.ft8cbdroid.ui.OperatingSource.LAN) },
                                onSaveStation = { station.value = station.value.copy(saved = station.value.draft) })
                        }
                    }
                }
            }
            await("first run") { visible("Your station") }
            test.runOnMainSync { station.value = station.value.copy(draft = StationIdentity("1AT106", "JN45")) }
            click("Save settings")
            PhoneNavigation.scrollToTop(test)
            await("guide remains after save") { visible("1AT106 · JN45") }
            click("Choose audio or LAN")
            click("WSJT-CB LAN")
            click("← Back to guide")
            PhoneNavigation.scrollToTop(test)
            check(profiles.value.receiveLan)
            click("Review logbook")
            PhoneNavigation.scrollToTop(test)
            await("log review") { visible("Logbook") }
            click("← Back to guide")
            PhoneNavigation.scrollToTop(test)
            click("Go to Operate")
            await("guide exit") { visible("Profile:") }
            check(runtime.station.uiState.value.saved == saved && !manual.uiState.value.hasTxOperation)
            report.put("compact_large_text_first_run_lan_logbook", true).put("result", "PASS")
            result.putString("setup_result", "PASS")
            code = Activity.RESULT_OK
        } catch (error: Throwable) {
            report.put("result", "FAIL").put("error", error.toString())
            result.putString("setup_result", report.toString())
            error.printStackTrace()
        } finally {
            activity?.let { test.runOnMainSync { it.receiveRuntime.stop(); it.finish() } }
            File(context.cacheDir, "setup-guide-report.json").writeText(report.toString())
        }
        test.finish(code, result)
    }
}
