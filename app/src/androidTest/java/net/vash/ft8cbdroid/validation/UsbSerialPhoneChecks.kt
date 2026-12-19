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
import net.vash.ft8cbdroid.core.message.EncodingMode
import net.vash.ft8cbdroid.core.radio.PttPhase
import net.vash.ft8cbdroid.core.time.*
import net.vash.ft8cbdroid.message.CatSlotButton
import net.vash.ft8cbdroid.message.WaveformViewModel
import net.vash.ft8cbdroid.message.WaveformExporter
import net.vash.ft8cbdroid.audio.AndroidAudioPreview
import net.vash.ft8cbdroid.audio.CapturePhase
import net.vash.ft8cbdroid.audio.CaptureUiState
import net.vash.ft8cbdroid.dsp.NativeFt8Engine
import net.vash.ft8cbdroid.hamlib.NativeRadioReader
import net.vash.ft8cbdroid.radio.HamlibViewModel
import net.vash.ft8cbdroid.core.radio.RadioSnapshot
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.operate.*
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
            test.runOnMainSync { actual = current.receiveRuntime.usb }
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
                lateinit var waveform: WaveformViewModel
                val clock = ReceiveClock(TimeSource {
                    ClockReading(SystemClock.elapsedRealtimeNanos(), System.currentTimeMillis())
                })
                fun syncFixture() {
                    val now = clock.source.read()
                    val boundary = (now.unixMillis / 30000 + 1) * 30000
                    clock.apply(TimeMeasurement("test", now.monotonicNanos, (boundary - 8000) * 1000000, 1.0, now))
                }
                test.runOnMainSync {
                    val factory = viewModelFactory { initializer { UsbViewModel(inventory, controller, profiles) } }
                    model = ViewModelProvider(current, factory)["usb-fixture", UsbViewModel::class.java]
                    val audio = viewModelFactory { initializer {
                        WaveformViewModel(NativeFt8Engine(), WaveformExporter { _, _ -> },
                            preview = AndroidAudioPreview(context), clock = clock)
                    } }
                    waveform = ViewModelProvider(current, audio)["ptt-fixture", WaveformViewModel::class.java]
                    waveform.selectOutput(waveform.uiState.value.outputs.first().id)
                    waveform.previewGain("1")
                    waveform.generate("CQ 1AT106", EncodingMode.AUTOMATIC)
                    current.setContent {
                        MaterialTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                UsbPanel(model.uiState.collectAsState().value, profiles.collectAsState().value, model.serial.collectAsState().value,
                                    model::refresh, model::requestPermission, model::cancelPermission, model::open, model::closePort, model::readStatus, model::change, model.ptt.collectAsState().value)
                                val wave = waveform.uiState.collectAsState().value
                                model.serial.collectAsState().value.snapshot?.let { before ->
                                    CatSlotButton("FT-710", before, wave.canPlay && wave.latency != null) {
                                        waveform.queueSlot(model.scheduledPtt(it))
                                    }
                                }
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
                    click("Read radio status")
                    status()
                    await("waveform") { waveform.uiState.value.summary != null && model.serial.value.snapshot != null }
                    test.runOnMainSync { waveform.measureLatency() }
                    await("speaker calibration") { !waveform.uiState.value.isPlaying }
                    check(waveform.uiState.value.latency != null) { waveform.uiState.value.error.orEmpty() }
                    click("Queue with CAT PTT…")
                    click("Cancel")
                    check(model.ptt.value == PttPhase.IDLE && peer.getInputStream().available() == 0)
                    fun key(manual: ManualOperatingViewModel? = null) {
                        if (manual == null) {
                            click("Queue with CAT PTT…")
                            syncFixture()
                            click("Transmit one slot")
                        } else test.runOnMainSync {
                            syncFixture()
                            check(model.manualPtt(27045000) == null)
                            manual.enableTx(requireNotNull(model.manualPtt(profile.referenceFrequencyHz)))
                            check(manual.uiState.value.armed) { manual.uiState.value.error.orEmpty() }
                            manual.send()
                        }
                        await("PTT queued") { model.ptt.value == PttPhase.WAITING }
                        peer.soTimeout = 10000
                        status()
                        answer("TX1;", "")
                        answer("TX;", "TX1;")
                        await("PTT active") { model.ptt.value == PttPhase.ACTIVE }
                    }
                    key()
                    peer.soTimeout = 19000
                    answer("TX0;", "")
                    answer("TX;", "TX0;")
                    await("complete slot") { !waveform.uiState.value.isPlaying }
                    val wave = waveform.uiState.value
                    check(wave.error == null && (wave.playback?.playedFrames ?: 0) >= 180000) { wave.error.orEmpty() }
                    check(model.ptt.value == PttPhase.IDLE && model.serial.value.snapshot == null)
                    report.put("ptt_speaker_frames", wave.playback?.playedFrames)
                    click("Read radio status")
                    status()
                    await("read for manual slot") { model.serial.value.snapshot != null }
                    // Real Android speaker and NewCAT loopback. RX ownership is simulated.
                    var receiving = true
                    val coordinator = PhoneAudioCoordinator(object : PhoneAudioReceiver {
                        override fun blockStarts(blocked: Boolean) = Unit
                        override suspend fun pause(): () -> Boolean {
                            check(receiving)
                            receiving = false
                            return { receiving = true; true }
                        }
                    })
                    val rx = MutableStateFlow(CaptureUiState(
                        inputs = listOf(AudioInput(1, "Phone", AudioInputKind.PHONE)), selectedId = 1,
                        phase = CapturePhase.CAPTURING, decodeLive = true, earlyWindows = true, receiveRun = 1))
                    lateinit var manual: ManualOperatingViewModel
                    test.runOnMainSync {
                        val factory = viewModelFactory { initializer {
                            ManualOperatingViewModel(NativeFt8Engine(), AndroidAudioPreview(context, allowUsb = true),
                                coordinator, clock, { receiving }, reception = rx,
                                prepareAutomaticReceive = {
                                    rx.value = rx.value.copy(receiveTimeRevision = clock.revision,
                                        receiveStartedUtcMillis = clock.snapshot().at(clock.source.read().monotonicNanos) / 1_000_000)
                                    kotlinx.coroutines.yield()
                                }, automaticPtt = model::automaticPtt)
                        } }
                        manual = ViewModelProvider(current, factory)["manual-cat", ManualOperatingViewModel::class.java]
                        manual.context(StationIdentity("1AT106", "JN45"), true, profile.referenceFrequencyHz, 1,
                            requireNotNull(ManualRoute.from(profile)))
                        manual.level("1")
                        manual.output(manual.uiState.value.outputs.first().id)
                        manual.calibrate()
                    }
                    await("manual calibration") { !manual.uiState.value.busy }
                    key(manual)
                    peer.soTimeout = 19000
                    answer("TX0;", "")
                    answer("TX;", "TX0;")
                    await("manual recovery") { !manual.uiState.value.busy }
                    val result = manual.uiState.value
                    check(result.error == null && receiving && !result.armed) { result.error.orEmpty() }
                    check(result.sent.single().route.cat && result.sent.single().frames >= 180000)
                    check(model.manualPtt(profile.referenceFrequencyHz) == null)
                    report.put("manual_cat_frames", result.sent.single().frames)
                    click("Read radio status")
                    status()
                    await("read for AutoSeq") { model.serial.value.snapshot != null }
                    test.runOnMainSync { syncFixture(); manual.startAutomatic(true) }
                    fun expectAutomaticKey() {
                        peer.soTimeout = 36000
                        status()
                        answer("TX1;", "")
                        answer("TX;", "TX1;")
                        await("automatic PTT active") { model.ptt.value == PttPhase.ACTIVE }
                    }
                    expectAutomaticKey()
                    answer("TX0;", "")
                    answer("TX;", "TX0;")
                    await("automatic recovery") {
                        !manual.uiState.value.busy && manual.uiState.value.autoSequence.cqTransmissions == 1
                    }
                    val first = manual.uiState.value
                    check(first.sent.first().frames >= 161280 && receiving && first.autoSequence.active)
                    report.put("automatic_cat_frames", first.sent.first().frames)
                    val next = requireNotNull(first.autoSequence.nextTxUtcMillis)
                    rx.value = rx.value.copy(receiveRun = 2, receiveStartedUtcMillis = next - 16000,
                        live = LiveReceiveState(lastSlotUtcMillis = next - 15000))
                    expectAutomaticKey()
                    test.runOnMainSync { manual.stop() }
                    answer("TX0;", "")
                    answer("TX;", "TX1;")
                    await("unconfirmed release") { model.ptt.value == PttPhase.UNCERTAIN && model.serial.value.phase == PortPhase.CLOSED }
                    await("automatic Stop") { !manual.uiState.value.hasTxOperation }
                    check(manual.uiState.value.sent.size == 2)
                    report.put("automatic_second_preflight_stop", true)
                    check(peer.getInputStream().read() == -1)
                }
                click(open)
                await("recovery port") { model.serial.value.phase == PortPhase.OPEN }
                server.accept().use { peer ->
                    peer.soTimeout = 3000
                    check(model.ptt.value == PttPhase.UNCERTAIN)
                    click("Read radio status")
                    for ((query, reply) in listOf("ID;" to "ID0800;", "FA;" to "FA027265000;",
                        "MD0;" to "MD02;", "SH0;" to "SH0016;", "TX;" to "TX0;")) {
                        query.forEach { check(peer.getInputStream().read() == it.code) }
                        peer.getOutputStream().write(reply.toByteArray())
                    }
                    await("verified recovery") { model.ptt.value == PttPhase.IDLE && model.serial.value.snapshot != null }
                    report.put("ptt_stop_uncertain_manual_recovery", true)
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
                check(attempts == 5 && model.serial.value.phase == PortPhase.CLOSED)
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
