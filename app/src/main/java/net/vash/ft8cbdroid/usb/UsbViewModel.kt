package net.vash.ft8cbdroid.usb

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import net.vash.ft8cbdroid.core.radio.RadioSnapshot
import net.vash.ft8cbdroid.hamlib.NativeRadioReader
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.profile.ProfilesUiState

enum class PortPhase { CLOSED, OPENING, OPEN, CLOSING }
data class PortState(val phase: PortPhase = PortPhase.CLOSED, val config: UsbRadioConfig? = null,
    val notice: String? = null, val reading: Boolean = false, val snapshot: RadioSnapshot? = null)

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

    private var requests: Channel<Unit>? = null

    fun readStatus() {
        val current = port.value
        if (current.phase != PortPhase.OPEN || current.reading || !profiles.value.supportsStatus()) return
        port.value = current.copy(reading = true, snapshot = null)
        requests?.trySend(Unit)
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
                        if (valid()) {
                            val channel = Channel<Unit>(1)
                            requests = channel
                            port.value = PortState(PortPhase.OPEN, config)
                            for (request in channel) {
                                refresh()
                                if (!valid() || !profile.supportsStatus()) break
                                val selected = requireNotNull(profile.applied?.radio)
                                val result = try {
                                    withTimeout(5000) { radio.readStatus(selected) }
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
                                port.value = PortState(PortPhase.OPEN, config, snapshot = result)
                            }
                        }
                        reason = "Device or profile changed. Select a port again."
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
                port.value = PortState(notice = port.value.notice ?: reason)
            }
        }
        session?.start()
    }

    fun closePort() = stop("Serial session stopped.")

    private fun stop(reason: String) {
        val active = session ?: return
        port.value = port.value.copy(phase = PortPhase.CLOSING, notice = reason)
        active.cancel()
    }

    override fun onCleared() {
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
