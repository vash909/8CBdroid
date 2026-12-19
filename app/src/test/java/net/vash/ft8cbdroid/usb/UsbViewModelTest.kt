package net.vash.ft8cbdroid.usb

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.core.profile.*
import net.vash.ft8cbdroid.core.radio.*
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.core.time.*
import net.vash.ft8cbdroid.profile.ProfilesUiState
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class UsbViewModelTest {
    private val grant = UsbDeviceInfo("second", 9, 1, 2, "Dual", 2, UsbAccess.GRANTED)
    private val profile = OperatingProfile(mode = ConnectionMode.USB_CAT,
        radio = HamlibModelRef(9, "test", "Fixture"), serial = SerialSettings(38400))
    private val profiles = MutableStateFlow(ProfilesUiState(applied = profile, busy = false))
    private val inventory = FakeInventory()
    private val store = ViewModelStore()
    private val opens = mutableListOf<UsbRadioConfig>()
    private var closes = 0
    private val radio = SerialRadioController({
        opens.add(it)
        object : SerialPort {
            override fun read(buffer: ByteArray, timeoutMs: Int): Int = error("Unexpected read")
            override fun write(bytes: ByteArray, timeoutMs: Int) = error("Unexpected write")
            override fun close() { closes++ }
        }
    }, Dispatchers.Unconfined)
    private val factory = viewModelFactory { initializer { UsbViewModel(inventory, radio, profiles) } }
    private val model get() = ViewModelProvider(store, factory)[UsbViewModel::class.java]
    private val endpoint get() = requireNotNull(grant.endpoint(1, profiles.value))
    private fun attach(vararg devices: UsbDeviceInfo) {
        inventory.state.value = UsbInventoryState(true, true, devices.toList())
    }

    @Before fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun cleanup() { store.clear(); Dispatchers.resetMain() }

    @Test fun requiresExplicitActionsAndReleasesInventoryWithOwner() {
        val retained = model
        assertEquals(0, inventory.scans)
        assertNull(inventory.requested)
        retained.refresh()
        assertEquals(1, inventory.scans)
        retained.requestPermission("selected-device")
        assertEquals("selected-device", inventory.requested)
        attach(grant)
        assertTrue(retained.uiState.value.scanned)
        assertSame(retained, model)
        assertTrue(opens.isEmpty())
        retained.open(endpoint)
        assertEquals(PortPhase.OPEN, retained.serial.value.phase)
        store.clear()
        assertEquals(1, inventory.closes)
        assertEquals(1, closes)
    }

    @Test fun exactPortRequiresCurrentGrantAndAppliedSettings() {
        val expected = endpoint
        assertNull(grant.endpoint(2, profiles.value))
        assertNull(grant.endpoint(0, ProfilesUiState(applied = OperatingProfile(), busy = false)))
        for (invalid in listOf(grant.copy(access = UsbAccess.DENIED), grant.copy(deviceId = 12),
            grant.copy(driver = null), grant.copy(portCount = 1), grant.copy(productId = 3))) {
            attach(invalid)
            model.open(expected)
        }
        attach(grant.copy(key = "first", deviceId = 8), grant)
        model.open(expected.copy(settings = SerialSettings()))
        assertTrue(opens.isEmpty())
        model.open(expected)
        model.open(expected)
        assertEquals(listOf(expected), opens)
        assertEquals(38400, opens.single().settings.baud)
        model.closePort()
        assertEquals(1, closes)
    }

    @Test fun detachRevocationAndProfileChangesNeedExplicitReopen() {
        attach(grant)
        model.open(endpoint)
        attach()
        assertEquals(1, closes)
        attach(grant.copy(access = UsbAccess.NOT_REQUESTED))
        model.open(endpoint)
        attach(grant)
        assertEquals(1, opens.size)
        model.open(endpoint)
        attach(grant.copy(access = UsbAccess.DENIED))
        assertEquals(2, closes)
        attach(grant)
        model.open(endpoint)
        profiles.value = profiles.value.copy(revision = 2)
        assertEquals(3, closes)
        assertEquals(PortPhase.CLOSED, model.serial.value.phase)
        assertEquals(3, opens.size)
    }

    @Test fun cancellationAndTimeoutDoNotReopen() = runTest {
        val stalled = object : RadioController by radio {
            override suspend fun connect(config: UsbRadioConfig): BackendResult = awaitCancellation()
        }
        val vm = UsbViewModel(inventory, stalled, profiles)
        attach(grant)
        vm.open(endpoint)
        assertEquals(PortPhase.OPENING, vm.serial.value.phase)
        vm.closePort()
        assertEquals(PortPhase.CLOSED, vm.serial.value.phase)
        vm.open(endpoint)
        advanceTimeBy(10_001)
        assertEquals(PortPhase.CLOSED, vm.serial.value.phase)
        assertTrue(vm.serial.value.notice!!.contains("timed out"))
        assertTrue(opens.isEmpty())
    }

    @Test fun onlyLatestReadCanSubmitOnceAndCancellationClearsDial() = runTest {
        val selected = HamlibModelRef(1049, "test", "FT-710")
        val item = RadioModel(1049, "Yaesu", "FT-710", "test", 1, 4800, 38400, true, true, true, true)
        profiles.value = profiles.value.copy(applied = profile.copy(radio = selected),
            catalog = RadioCatalogSnapshot("test", listOf(item)))
        var changes = 0
        val stalled = object : RadioController by radio {
            override suspend fun readStatus(model: HamlibModelRef) = RadioSnapshot(27265000, "USB", false)
            override suspend fun change(model: HamlibModelRef, before: RadioSnapshot, change: RadioChange): RadioReadback {
                changes++
                awaitCancellation()
            }
        }
        val vm = UsbViewModel(inventory, stalled, profiles)
        attach(grant)
        vm.open(endpoint)
        vm.readStatus()
        val old = requireNotNull(vm.serial.value.snapshot)
        vm.readStatus()
        vm.change(old, RadioChange.Mode.LSB)
        assertEquals(0, changes)
        val current = requireNotNull(vm.serial.value.snapshot)
        vm.change(current, RadioChange.Mode.LSB)
        vm.change(current, RadioChange.Mode.LSB)
        vm.readStatus()
        assertTrue(vm.serial.value.changing)
        assertNull(vm.serial.value.snapshot)
        vm.closePort()
        assertEquals(PortPhase.CLOSED, vm.serial.value.phase)
        assertTrue(vm.serial.value.notice!!.contains("unverified"))
        assertEquals(1, changes)
        assertEquals(1, closes)
    }

    @Test fun automaticBindingRechecksEverySlotAndCannotSurviveCompetingReadsOrReopen() = runTest {
        val selected = HamlibModelRef(1049, "test", "FT-710")
        val item = RadioModel(1049, "Yaesu", "FT-710", "test", 1, 4800, 38400, true, true, true, true)
        profiles.value = profiles.value.copy(applied = profile.copy(radio = selected),
            catalog = RadioCatalogSnapshot("test", listOf(item)))
        var sends = 0
        val controller = object : RadioController by radio {
            override suspend fun readStatus(model: HamlibModelRef) = RadioSnapshot(27265000, "USB", false)
            override fun scheduledPtt(model: HamlibModelRef, before: RadioSnapshot, phase: (PttPhase) -> Unit) =
                ScheduledPtt { _, _, play ->
                    check(model == selected && before == RadioSnapshot(27265000, "USB", false))
                    sends++
                    phase(PttPhase.ACTIVE); play(); phase(PttPhase.IDLE)
                }
        }
        val vm = UsbViewModel(inventory, controller, profiles)
        val time = ClockReading(1000000000, 1800000000000)
        val clock = ReceiveClock(TimeSource { time })
        clock.apply(TimeMeasurement("fixture", time.monotonicNanos, time.unixMillis * 1000000, 1.0, time))
        val plan = planSlot(clock, OutputLatency(1, 0, 0, 0, time.monotonicNanos), 1, SlotPeriod.EVEN)
        attach(grant); vm.open(endpoint)
        assertNull(vm.automaticPtt(27265000))
        vm.readStatus()
        assertNull(vm.automaticPtt(27045000))
        val auto = requireNotNull(vm.automaticPtt(27265000))
        val competing = requireNotNull(vm.manualPtt(27265000))
        repeat(2) {
            assertTrue(auto.current())
            auto.slot.play(plan, clock) { assertFalse(auto.current()) }
            assertNull(vm.manualPtt(27265000))
        }
        assertTrue(runCatching { competing.play(plan, clock) {} }.isFailure)
        vm.readStatus()
        assertFalse(auto.current())
        val old = requireNotNull(vm.automaticPtt(27265000))
        attach(); attach(grant); vm.open(endpoint); vm.readStatus()
        assertFalse(old.current())
        assertTrue(runCatching { old.slot.play(plan, clock) {} }.isFailure)
        assertEquals(2, sends)
        vm.closePort()
    }

    private class FakeInventory : UsbInventory {
        override val state = MutableStateFlow(UsbInventoryState())
        var scans = 0
        var closes = 0
        var requested: String? = null
        override fun refresh() { scans++ }
        override fun requestPermission(key: String) { requested = key }
        override fun cancelRequest() = Unit
        override fun close() { closes++ }
    }
}
