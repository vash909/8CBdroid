package net.vash.ft8cbdroid.validation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import net.vash.ft8cbdroid.MainActivity
import net.vash.ft8cbdroid.hamlib.NativeRadioReader
import net.vash.ft8cbdroid.radio.HamlibViewModel
import net.vash.ft8cbdroid.core.radio.RadioSnapshot
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.core.profile.*
import net.vash.ft8cbdroid.profile.ProfilesUiState
import net.vash.ft8cbdroid.usb.*
import org.json.JSONObject

/** Test APK only. The serial driver is replaced with a phone-local socket pair. */
class UsbSerialPhoneChecks(private val test: Instrumentation, private val run: String) {
    private val device = UsbDeviceInfo("second", 9, 1, 2, "Fixture", 2)
    private val inventory = object : UsbInventory {
        override val state = MutableStateFlow(UsbInventoryState(true, true, listOf(device)))
        override fun refresh() = Unit
        override fun requestPermission(key: String) {
            check(key == device.key)
            state.value = state.value.copy(pendingKey = key, devices = listOf(device.copy(access = UsbAccess.REQUESTING)))
        }
        override fun cancelRequest() { access(UsbAccess.NOT_REQUESTED) }
        fun access(value: UsbAccess) {
            state.value = UsbInventoryState(true, true, listOf(device.copy(access = value)))
        }
        override fun close() = Unit
    }
    private fun click(label: String) = PhoneNavigation.click(test, label)
    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $label" }
            SystemClock.sleep(50)
        }
    }

    fun run() {
        val report = JSONObject().put("run", run).put("physical_usb", false)
        val context = test.targetContext
        var activity: MainActivity? = null
        try {
            val current = test.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            activity = current
            click("Settings")
            click("USB / CAT")
            click("Find USB devices")
            lateinit var actual: UsbViewModel
            test.runOnMainSync { actual = ViewModelProvider(current)[UsbViewModel::class.java] }
            await("Android inventory") { actual.uiState.value.scanned }
            check(actual.uiState.value.error == null && actual.serial.value.phase == PortPhase.CLOSED)
            report.put("android_inventory", true)
            val profileOwner = current.receiveRuntime.profiles
            await("profiles") { profileOwner.uiState.value.ready }
            val original = profileOwner.uiState.value
            lateinit var hamlib: HamlibViewModel
            test.runOnMainSync { hamlib = ViewModelProvider(current)[HamlibViewModel::class.java] }
            click("Load Hamlib models")
            await("catalog") { hamlib.uiState.value.catalog != null }
            val catalog = requireNotNull(hamlib.uiState.value.catalog)
            check(catalog.models.count { it.snapshotSupported } == 17)
            test.runOnMainSync { hamlib.query("FT-710") }
            click("Yaesu FT-710 · #1049")
            click("Use FT-710 in ${original.draft!!.value.name}")
            val choice = profileOwner.uiState.value
            check(choice.saved == original.saved && choice.applied == original.applied)
            val selected = requireNotNull(choice.draft?.value?.radio)
            check(selected.id == 1049 && selected.version == catalog.version)
            test.runOnMainSync { profileOwner.discard() }
            report.put("explicit_model_draft_only", true)
            val settings = SerialSettings(19200)
            val profile = OperatingProfile(mode = ConnectionMode.USB_CAT,
                radio = selected, serial = settings)
            val profiles = MutableStateFlow(ProfilesUiState(applied = profile, busy = false, catalog = catalog))
            val local = InetAddress.getLoopbackAddress()
            ServerSocket(0, 1, local).use { server ->
                server.soTimeout = 3000
                var attempts = 0
                val controller = SerialRadioController({ config ->
                    check(config == UsbRadioConfig("second", 9, 1, 2, 1, settings))
                    if (++attempts == 1) throw IOException("Fixture busy")
                    val socket = Socket(local, server.localPort)
                    object : SerialPort {
                        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
                            socket.soTimeout = timeoutMs
                            return socket.getInputStream().read(buffer, 0, minOf(2, buffer.size))
                        }
                        override fun write(bytes: ByteArray, timeoutMs: Int) = socket.getOutputStream().write(bytes)
                        override fun close() = socket.close()
                    }
                }, reader = NativeRadioReader)
                lateinit var model: UsbViewModel
                test.runOnMainSync {
                    val factory = viewModelFactory { initializer { UsbViewModel(inventory, controller, profiles) } }
                    model = ViewModelProvider(current, factory)["usb-fixture", UsbViewModel::class.java]
                    current.setContent {
                        MaterialTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                UsbPanel(model.uiState.collectAsState().value, profiles.collectAsState().value, model.serial.collectAsState().value,
                                    model::refresh, model::requestPermission, model::cancelPermission, model::open, model::closePort, model::readStatus, model::change)
                            }
                        }
                    }
                }
                click("Request USB permission")
                click("Cancel permission request")
                check(inventory.state.value.pendingKey == null)
                click("Request USB permission")
                inventory.access(UsbAccess.DENIED)
                click("Retry USB permission")
                inventory.access(UsbAccess.GRANTED)
                check(attempts == 0)
                val open = "Open device 9 · port 2"
                click(open)
                await("busy") { model.serial.value.notice?.contains("busy") == true }
                click(open)
                await("open") { model.serial.value.phase == PortPhase.OPEN }
                server.accept().use { peer ->
                    peer.soTimeout = 2000
                    runBlocking {
                        controller.write(byteArrayOf(1, 2), 1000)
                        check(peer.getInputStream().read() == 1 && peer.getInputStream().read() == 2)
                        peer.getOutputStream().write(byteArrayOf(3, 4, 5))
                        check(controller.readExactly(3, 1000).contentEquals(byteArrayOf(3, 4, 5)))
                    }
                    click("Read radio status")
                    fun answer(query: String, reply: String) {
                        query.forEach { check(peer.getInputStream().read() == it.code) }
                        peer.getOutputStream().write(reply.toByteArray())
                    }
                    fun status(hz: String = "027265000", mode: String = "2", tx: Boolean = false) {
                        answer("ID;", "ID0800;")
                        answer("FA;", "FA$hz;")
                        answer("MD0;", "MD0$mode;")
                        answer("SH0;", "SH0016;")
                        answer("TX;", if (tx) "TX1;" else "TX0;")
                    }
                    status()
                    await("FT-710 snapshot") { model.serial.value.snapshot == RadioSnapshot(27265000, "USB", false) }
                    report.put("ft710_jni_fragmented_read", true)
                    click("Set 27045000 Hz")
                    status()
                    answer("FA027045000;", "")
                    status("027045000")
                    await("verified dial") { model.serial.value.snapshot == RadioSnapshot(27045000, "USB", false) }
                    click("Set LSB")
                    status("027045000")
                    answer("MD01;", "")
                    status("027045000", "1")
                    await("verified mode") { model.serial.value.snapshot == RadioSnapshot(27045000, "LSB", false) }
                    click("Set USB")
                    status("027045000", "1")
                    answer("MD02;", "")
                    status("027045000", "1")
                    await("mismatch") { model.serial.value.notice?.contains("mismatch") == true }
                    check(model.serial.value.snapshot == null)
                    click("Read radio status")
                    status()
                    await("recovered") { model.serial.value.snapshot != null }
                    click("Set LSB")
                    status(tx = true)
                    await("TX interlock") { model.serial.value.notice?.contains("Nothing sent") == true }
                    check(model.serial.value.snapshot == null)
                    report.put("dial_mode_readback_mismatch_tx_guard", true)
                    click("Close port")
                    await("close") { model.serial.value.phase == PortPhase.CLOSED }
                    check(peer.getInputStream().read() == -1)
                }
                click(open)
                await("reopen") { model.serial.value.phase == PortPhase.OPEN }
                server.accept().use { peer ->
                    peer.soTimeout = 2000
                    click("Read radio status")
                    "ID;".forEach { check(peer.getInputStream().read() == it.code) }
                    inventory.state.value = UsbInventoryState(true, true)
                    await("detach") { model.serial.value.phase == PortPhase.CLOSED }
                    check(model.serial.value.snapshot == null)
                    check(peer.getInputStream().read() == -1)
                }
                inventory.access(UsbAccess.GRANTED)
                click(open)
                await("reopen after detach") { model.serial.value.phase == PortPhase.OPEN }
                server.accept().use { peer ->
                    peer.soTimeout = 2000
                    click("Read radio status")
                    "ID;".forEach { check(peer.getInputStream().read() == it.code) }
                    peer.getOutputStream().write("ID0570;".toByteArray())
                    await("mismatched radio") { model.serial.value.phase == PortPhase.CLOSED }
                    check(model.serial.value.snapshot == null && peer.getInputStream().read() == -1)
                }
                report.put("detach_and_wrong_identity_fail_closed", true)
                inventory.access(UsbAccess.NOT_REQUESTED)
                click("Request USB permission")
                check(attempts == 4 && model.serial.value.phase == PortPhase.CLOSED)
                report.put("permission_busy_retry_loopback_close_detach", true)
            }
            report.put("result", "PASS")
        } catch (e: Throwable) {
            report.put("result", "FAIL").put("error", e.toString())
        } finally {
            test.runOnMainSync { activity?.finish() }
            File(context.cacheDir, "usb-serial-report.json").writeText(report.toString())
        }
        test.finish(if (report.optString("result") == "PASS") Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
    }
}
