package net.vash.ft8cbdroid.usb

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import net.vash.ft8cbdroid.core.radio.*
import net.vash.ft8cbdroid.core.audio.SchedulingException
import net.vash.ft8cbdroid.core.profile.HamlibModelRef
import net.vash.ft8cbdroid.hamlib.NativeRadioReader
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.profile.ProfilesUiState

/** Bound to one open port and profile. Each slot still performs a full radio preflight. */
class AutomaticPtt(val current: () -> Boolean, val slot: ScheduledPtt)

enum class PortPhase { CLOSED, OPENING, OPEN, CLOSING }
data class PortState(val phase: PortPhase = PortPhase.CLOSED, val config: UsbRadioConfig? = null,
    val notice: String? = null, val reading: Boolean = false, val snapshot: RadioSnapshot? = null,
    val changing: Boolean = false)

fun ProfilesUiState.supportsStatus(): Boolean {
    val selected = applied?.radio ?: return false
    return ready && applied.mode == ConnectionMode.USB_CAT && catalog?.version == selected.version &&
        catalog.models.any { it.id == selected.id && it.snapshotSupported }
}

fun UsbDeviceInfo.endpoint(index: Int, profile: ProfilesUiState): UsbRadioConfig? {
    val applied = profile.applied ?: return null
    if (!profile.ready || applied.mode != ConnectionMode.USB_CAT || applied.radio == null ||
        access != UsbAccess.GRANTED || !serialRecognized || index !in 0 until portCount) return null
    return UsbRadioConfig(key, deviceId, vendorId, productId, index, applied.serial)
}

class UsbViewModel(private val inventory: UsbInventory, private val radio: RadioController,
    private val profiles: StateFlow<ProfilesUiState>) : ViewModel() {
    val uiState = inventory.state
    private val port = MutableStateFlow(PortState())
    val serial = port.asStateFlow()
    private var session: Job? = null

    private val keying = MutableStateFlow(PttPhase.IDLE)
    val ptt = keying.asStateFlow()
    private var pttJob: Job? = null
    private var recoveryModel: HamlibModelRef? = null

    fun manualPtt(dialHz: Long): ScheduledPtt? = checkedRead(dialHz)?.let(::scheduledPtt)

    private fun checkedRead(dialHz: Long): RadioSnapshot? {
        val profile = profiles.value.applied ?: return null
        val model = profile.radio ?: return null
        val read = port.value.snapshot ?: return null
        if (!profiles.value.supportsStatus() || !read.canKey(model.id) || read.frequencyHz != dialHz ||
            profile.referenceFrequencyHz != dialHz || keying.value != PttPhase.IDLE) return null
        return read
    }

    fun automaticPtt(dialHz: Long): AutomaticPtt? {
        val before = checkedRead(dialHz) ?: return null
        return bindPtt(before, repeat = true).takeIf { it.current() }
    }

    /** Bench and manual sends consume one read. AutoSeq retains only its own post-release state. */
    fun scheduledPtt(before: RadioSnapshot): ScheduledPtt = bindPtt(before, repeat = false).slot

    private fun bindPtt(before: RadioSnapshot, repeat: Boolean): AutomaticPtt {
        val owner = session
        val applied = profiles.value
        var expected: PortState? = port.value.takeIf { it.snapshot === before }
        fun current(): Boolean = owner != null && owner.isActive && session === owner &&
            profiles.value.revision == applied.revision && profiles.value.applied == applied.applied &&
            port.value === expected && port.value.phase == PortPhase.OPEN && !port.value.reading &&
            pttJob == null && keying.value == PttPhase.IDLE
        return AutomaticPtt(::current, ScheduledPtt { plan, clock, playback ->
            refresh()
            val selected = applied.applied?.radio
            val ready = port.value
            val config = ready.config
            val devices = uiState.value
            if (!current() || selected == null || !profiles.value.supportsStatus() || !before.canKey(selected.id) ||
                config == null || devices.error != null || !devices.hostAvailable || devices.pendingKey != null ||
                devices.devices.none { it.endpoint(config.port, applied) == config })
                throw SchedulingException("CAT session changed. Read the radio again before queueing PTT.")
            pttJob = currentCoroutineContext().job
            expected = null
            port.value = ready.copy(snapshot = null, notice = null)
            keying.value = PttPhase.WAITING
            try {
                radio.scheduledPtt(selected, before) { keying.value = it }.play(plan, clock, playback)
                currentCoroutineContext().ensureActive()
                check(keying.value == PttPhase.IDLE) { "PTT release unconfirmed." }
                port.value = port.value.copy(notice = "PTT released. Read status before another manual slot.")
                if (repeat) expected = port.value
            } catch (e: Exception) {
                if (session === owner) stop("CAT slot ended. Reopen and read the radio before another attempt.", cancelSlot = false)
                if (e is CancellationException || e is SchedulingException) throw e
                throw SchedulingException("CAT slot failed. Check the radio, reopen the port and read status.")
            } finally {
                pttJob = null
                if (keying.value == PttPhase.UNCERTAIN) recoveryModel = selected
                else keying.value = PttPhase.IDLE
            }
        })
    }

    private data class Request(val before: RadioSnapshot? = null, val change: RadioChange? = null)
    private var requests: Channel<Request>? = null

    fun readStatus() = submit(Request())

    fun change(before: RadioSnapshot, change: RadioChange) {
        val model = profiles.value.applied?.radio ?: return
        if (recoveryModel != null || before !== port.value.snapshot || TuningProtocol.forModel(model.id)?.permits(change, before) != true) return
        submit(Request(before, change))
    }

    private fun submit(request: Request) {
        val current = port.value
        if (pttJob != null || current.phase != PortPhase.OPEN || current.reading || !profiles.value.supportsStatus()) return
        port.value = current.copy(reading = true, snapshot = null, notice = null, changing = request.change != null)
        requests?.trySend(request)
    }

    private suspend fun execute(config: UsbRadioConfig, selected: HamlibModelRef, request: Request): PortState {
        val change = request.change
        return if (change == null) {
            val snapshot = withTimeout(5000) { radio.readStatus(selected) }
            PortState(PortPhase.OPEN, config, snapshot = snapshot)
        } else {
            val result = withTimeout(11_000) {
                radio.change(selected, requireNotNull(request.before), change)
            }
            val actual = result.actual
            val reading = "${actual.frequencyHz} Hz · ${actual.mode} · ${if (actual.transmitting) "TX" else "RX"}"
            when (result.status) {
                ChangeStatus.VERIFIED -> PortState(PortPhase.OPEN, config,
                    "Verified ${change.label}.", snapshot = actual)
                ChangeStatus.STALE -> PortState(PortPhase.OPEN, config,
                    "Radio changed. Nothing sent. Found $reading. Read again.")
                ChangeStatus.MISMATCH -> PortState(PortPhase.OPEN, config,
                    "Readback mismatch. Requested ${change.label}, found $reading. Read again.")
            }
        }
    }

    fun refresh() = inventory.refresh()
    fun requestPermission(key: String) {
        if (session == null) inventory.requestPermission(key)
    }
    fun cancelPermission() = inventory.cancelRequest()

    fun open(config: UsbRadioConfig) {
        if (session != null) return
        refresh()
        val profile = profiles.value
        fun valid(): Boolean {
            val state = uiState.value
            val current = profiles.value
            return state.hostAvailable && state.error == null && state.pendingKey == null &&
                current.revision == profile.revision && current.applied == profile.applied &&
                state.devices.any { it.endpoint(config.port, current) == config }
        }
        if (!valid()) {
            port.value = PortState(notice = "Device or profile changed. Check access and select a port again.")
            return
        }
        port.value = PortState(PortPhase.OPENING, config)
        session = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var reason = "Serial port closed."
            val monitor = launch {
                combine(uiState, profiles) { _, _ -> valid() }.first { !it }
                stop("Device, permission or profile changed. Select a port again.")
            }
            try {
                when (val result = withTimeout(10_000) { radio.connect(config) }) {
                    is BackendResult.Unavailable -> reason = result.reason
                    BackendResult.Success -> {
                        ensureActive()
                        reason = "Device or profile changed. Select a port again."
                        if (valid()) {
                            val channel = Channel<Request>(1)
                            requests = channel
                            port.value = PortState(PortPhase.OPEN, config)
                            for (request in channel) {
                                refresh()
                                if (!valid() || !profiles.value.supportsStatus()) break
                                val selected = requireNotNull(profile.applied?.radio)
                                val result = try {
                                    execute(config, selected, request)
                                } catch (e: TimeoutCancellationException) {
                                    reason = "Radio read timed out. Check the model and serial settings, then reopen."
                                    return@launch
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    reason = "Radio read failed. Verify the model, cable and serial settings, then reopen."
                                    return@launch
                                }
                                ensureActive()
                                if (!valid()) break
                                if (recoveryModel == selected && request.change == null && result.snapshot?.transmitting == false) {
                                    recoveryModel = null
                                    keying.value = PttPhase.IDLE
                                }
                                port.value = result
                            }
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                reason = "Opening timed out. Check the adapter and try again."
            } finally {
                requests?.close()
                requests = null
                monitor.cancel()
                port.value = port.value.copy(phase = PortPhase.CLOSING)
                withContext(NonCancellable) { radio.disconnect() }
                session = null
                val ending = port.value
                val notice = if (ending.changing) {
                    "Change unverified. Check the radio before reopening."
                } else ending.notice ?: reason
                port.value = PortState(notice = notice)
            }
        }
        session?.start()
    }

    fun closePort() = stop("Serial session stopped.")

    private fun stop(reason: String, cancelSlot: Boolean = true) {
        val active = session ?: return
        port.value = port.value.copy(phase = PortPhase.CLOSING, notice = reason)
        if (cancelSlot) pttJob?.cancel()
        active.cancel()
    }

    override fun onCleared() {
        pttJob?.cancel()
        session?.cancel()
        inventory.close()
    }

    companion object {
        fun factory(context: Context, profiles: StateFlow<ProfilesUiState>) = viewModelFactory {
            initializer {
                val inventory = AndroidUsbInventory(context)
                val model = UsbViewModel(inventory, SerialRadioController(AndroidSerialConnector(context), reader = NativeRadioReader), profiles)
                inventory.onDetach = { path ->
                    if (model.serial.value.config?.path == path) model.stop("USB device detached. Select a port again.")
                }
                model
            }
        }
    }
}
