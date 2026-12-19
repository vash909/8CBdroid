package net.vash.ft8cbdroid.operate

import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import net.vash.ft8cbdroid.receive.OperatingSession
import net.vash.ft8cbdroid.receive.ReceiveSession
import net.vash.ft8cbdroid.receive.ReceiveSource
import net.vash.ft8cbdroid.audio.CaptureUiState
import net.vash.ft8cbdroid.audio.CapturePhase
import net.vash.ft8cbdroid.core.qso.CbQsoPhase
import net.vash.ft8cbdroid.core.recording.*
import java.time.Instant
import kotlinx.coroutines.test.*
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.core.profile.*
import net.vash.ft8cbdroid.core.radio.ScheduledPtt
import net.vash.ft8cbdroid.usb.AutomaticPtt
import net.vash.ft8cbdroid.core.message.*
import net.vash.ft8cbdroid.core.time.*
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class ManualOperatingViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val stores = mutableListOf<ViewModelStore>()
    private val source = TimeSource { ClockReading(10_000_000_000L + scheduler.currentTime * 1_000_000, 1_800_000_000_000L + scheduler.currentTime) }
    private val clock = ReceiveClock(source)
    private var receiving = true
    private var recoveries = 0
    private var pauseMillis = 0L
    private var recoverInput: (() -> Unit)? = null
    private val coordinator = PhoneAudioCoordinator(object : PhoneAudioReceiver {
        override fun blockStarts(blocked: Boolean) {}
        override suspend fun pause(): (() -> Boolean)? {
            val wasReceiving = receiving; receiving = false
            delay(pauseMillis)
            return if (wasReceiving) { { if (recoverInput == null) receiving = true else recoverInput?.invoke(); recoveries++; true } } else null
        }
    })
    private class Engine : Ft8Engine {
        var encoded = mutableListOf<Pair<Ft8Payload77, Float>>()
        var encodeMillis = 0L
        var wait: CompletableDeferred<Unit>? = null
        override suspend fun decode(slot: Ft8PcmSlot, profile: Ft8DecodeProfile) = error("No self decoding")
        override suspend fun encode(payload: Ft8Payload77, audioFrequencyHz: Float, peakAmplitude: Float): Ft8PcmSlot {
            encoded += payload to audioFrequencyHz
            delay(encodeMillis)
            wait?.await()
            return Ft8PcmSlot.fromSamples(FloatArray(180000))
        }
    }
    private inner class Player : ScheduledAudioPreview {
        override val outputs = MutableStateFlow(listOf(PreviewOutput(3, "Speaker")))
        var slots = 0; var tones = 0; var fail = false
        var settings: PreviewSettings? = null
        var lastPlan: ScheduledSlot? = null
        override suspend fun measureLatency(outputId: Int) = OutputLatency(outputId, 0, 80_000_000, 1_000_000, source.read().monotonicNanos)
        override suspend fun play(slot: Ft8PcmSlot, outputId: Int, settings: PreviewSettings, update: (PreviewReport) -> Unit) = error("Manual FT8 must use UTC")
        override suspend fun testTone(outputId: Int, frequencyHz: Float, peakAmplitude: Float) { tones++; delay(2200) }
        override suspend fun playScheduled(slot: Ft8PcmSlot, outputId: Int, settings: PreviewSettings, plan: ScheduledSlot,
            clock: ReceiveClock, update: (PreviewReport) -> Unit) {
            slots++; lastPlan = plan; this.settings = settings
            while (plan.remaining(clock) > 0) delay(5)
            repeat(1500) {
                plan.validate(clock)
                if (fail) throw PreviewException("Audio focus interrupted.")
                update(PreviewReport("Speaker", 12000, 180000, it * 120L, 2.0, plan.utcMillis)); delay(10)
            }
            update(PreviewReport("Speaker", 12000, 180000, 180000, 2.0, plan.utcMillis))
        }
        override suspend fun playWaveform(slot: Ft8PcmSlot, outputId: Int, plan: ScheduledSlot, clock: ReceiveClock, update: (PreviewReport) -> Unit) {
            slots++; lastPlan = plan
            while (plan.remaining(clock) > 0) delay(5)
            repeat(1344) {
                plan.validate(clock)
                if (fail) throw PreviewException("Audio focus interrupted.")
                update(PreviewReport("Speaker", 12000, 161280, it * 120L, 2.0, plan.utcMillis)); delay(10)
            }
            update(PreviewReport("Speaker", 12000, 161280, 161280, 2.0, plan.utcMillis))
        }
        override fun close() {}
    }
    private var automaticCat: AutomaticPtt? = null
    private fun model(engine: Engine = Engine(), player: Player = Player(), prepare: suspend () -> Unit = {}, rx: Flow<CaptureUiState> = emptyFlow(), recovery: suspend () -> Unit = {}, completion: (net.vash.ft8cbdroid.core.logbook.QsoCompletion) -> Unit = {}, authorize: (ManualPhase) -> Unit = {}, automaticPreparation: suspend () -> Unit = {}): ManualOperatingViewModel {
        val store = ViewModelStore().also(stores::add)
        return ViewModelProvider(store, viewModelFactory { initializer {
            ManualOperatingViewModel(engine, player, coordinator, clock, { receiving }, prepare, dispatcher, rx, prepareAutomaticReceive = automaticPreparation, awaitAutomaticRecovery = recovery, completedQso = completion, automaticPtt = { automaticCat }, authorizeOutput = authorize)
        } })[ManualOperatingViewModel::class.java]
    }
    private fun sync() { val r = source.read(); clock.apply(TimeMeasurement("NTP/test", r.monotonicNanos, r.unixMillis * 1_000_000, 1.0, r)) }
    private suspend fun TestScope.ready(vm: ManualOperatingViewModel) {
        runCurrent(); vm.context(StationIdentity("1AT106", "JN45"), true, 27_265_000, 1)
        vm.output(3); vm.calibrate(); advanceTimeBy(501); runCurrent()
        assertNotNull(vm.uiState.value.latency)
    }
    @Before fun before() { Dispatchers.setMain(dispatcher); sync() }
    @After fun after() { stores.forEach { it.clear() }; Dispatchers.resetMain() }
    @Test fun anImmediateObserverCannotRevokeTheArmWhileItBecomesOutput() = runTest(dispatcher) {
        val owner = ReceiveSession()
        owner.running(requireNotNull(owner.request(ReceiveSource.MICROPHONE)))
        val permit = OperatingSession()
        val vm = model(authorize = { permit.authorize(owner.uiState.value, true) {} })
        ready(vm)
        backgroundScope.launch(UnconfinedTestDispatcher(scheduler)) {
            vm.uiState.collect { if (!it.busy && !it.armed && !it.autoSequence.active) permit.clear() }
        }
        vm.enableTx(); runCurrent()
        assertTrue(permit.authorized(owner.uiState.value))
        vm.send()
        assertTrue(vm.uiState.value.busy)
        assertTrue("Arm-to-output transition must retain its service authorization", permit.authorized(owner.uiState.value))
        vm.stop(); runCurrent()
        assertFalse(permit.authorized(owner.uiState.value))
    }
    @Test fun deniedServicePromotionCannotArmStartAutomationOrGenerateAudio() = runTest(dispatcher) {
        val player = Player(); val engine = Engine()
        val vm = model(engine, player, authorize = { phase ->
            check(phase == ManualPhase.CALIBRATING) { "Service unavailable" }
        })
        ready(vm)
        vm.enableTx(); vm.send(); vm.startAutomatic(true); runCurrent()
        assertFalse(vm.uiState.value.armed); assertFalse(vm.uiState.value.autoSequence.active)
        assertEquals(0, player.slots); assertTrue(engine.encoded.isEmpty())
        assertEquals("Service unavailable", vm.uiState.value.error)
    }
    @Test fun manualArmExpiresOnTheMonotonicDeadlineWithoutPlayingAnything() = runTest(dispatcher) {
        val player = Player(); val vm = model(player = player); ready(vm)
        vm.enableTx(); runCurrent(); advanceTimeBy(119_000); runCurrent()
        assertTrue(vm.uiState.value.armed)
        advanceTimeBy(1_100); runCurrent()
        assertFalse(vm.uiState.value.armed); assertEquals(0, player.slots)
        assertTrue(vm.uiState.value.notice.orEmpty().contains("arm timed out"))
    }
    @Test fun hungGenerationIsCancelledByTheOutputWatchdogWithoutRecordingSentOrRecovering() = runTest(dispatcher) {
        val engine = Engine().apply { wait = CompletableDeferred() }; val vm = model(engine = engine); ready(vm)
        val before = recoveries
        vm.enableTx(); vm.send(); runCurrent()
        advanceTimeBy(ManualOperatingViewModel.OUTPUT_TIMEOUT_MILLIS + 1); runCurrent()
        assertFalse(vm.uiState.value.busy); assertFalse(vm.uiState.value.armed)
        assertTrue(vm.uiState.value.sent.isEmpty()); assertEquals(before, recoveries)
        assertTrue(vm.uiState.value.error.orEmpty().contains("timed out"))
    }
    @Test fun hungAutomaticPreparationHasAMonotonicSessionDeadlineAndNeverRearms() = runTest(dispatcher) {
        val vm = model(automaticPreparation = { awaitCancellation() }); ready(vm)
        vm.startAutomatic(true); runCurrent(); assertTrue(vm.uiState.value.autoSequence.active)
        advanceTimeBy(ManualOperatingViewModel.AUTO_TIMEOUT_MILLIS + 1); runCurrent()
        assertFalse(vm.uiState.value.autoSequence.active); assertFalse(vm.uiState.value.armed)
        assertTrue(vm.uiState.value.autoSequence.reason.contains("watchdog"))
    }
    @Test fun explicitEnableAndSendFreezeOnePayloadAndRecordOnlyACompleteSlotWithoutRepeating() = runTest(dispatcher) {
        val engine = Engine(); val player = Player(); val vm = model(engine, player); ready(vm)
        vm.send(); runCurrent(); assertEquals(0, player.slots)
        vm.period(SlotPeriod.ODD)
        vm.enableTx(); assertTrue(vm.uiState.value.armed); assertEquals(0, player.slots)
        vm.send(); vm.send(); runCurrent()
        assertFalse(receiving); assertEquals(1, player.slots); assertTrue(vm.uiState.value.sent.isEmpty())
        advanceTimeBy(60000); runCurrent()
        assertFalse(vm.uiState.value.armed); assertFalse(vm.uiState.value.busy); assertTrue(receiving)
        val sent = vm.uiState.value.sent.single()
        assertEquals("CQ 1AT106", sent.text); assertEquals(27_265_000L, sent.referenceDialHz)
        assertEquals(15_000L, sent.utcMillis % 30_000)
        assertEquals((CbMessageCodec.pack(sent.text) as PackResult.Encoded).payload, engine.encoded.single().first)
        assertEquals(1, player.slots); vm.send(); advanceTimeBy(60000); assertEquals(1, player.slots)
    }
    @Test fun selectingACompletePeerSuggestsReplyReportAndOppositePeriodWithoutEnablingTx() = runTest(dispatcher) {
        val vm = model(); ready(vm)
        vm.selectPeer(ManualPeer("26AT101", 1250, -12, SlotPeriod.ODD))
        assertEquals("<26AT101> 1AT106", vm.uiState.value.text)
        assertEquals("1250", vm.uiState.value.frequency); assertEquals(SlotPeriod.ODD, vm.uiState.value.period)
        assertFalse(vm.uiState.value.armed)
        vm.choose(ManualMessage.REPORT); assertEquals("26AT101 -12", vm.uiState.value.text)
        vm.choose(ManualMessage.ROGER); assertEquals("26AT101 R-12", vm.uiState.value.text)
        vm.choose(ManualMessage.RR73); assertEquals("26AT101 RR73", vm.uiState.value.text)
    }
    @Test fun everyRelevantEditDisarmsAndCancelsAQueuedSnapshotWithoutAddingSent() = runTest(dispatcher) {
        val edits: List<(ManualOperatingViewModel) -> Unit> = listOf(
            { it.peer("26AT101") }, { it.report("-12") }, { it.frequency("1200") }, { it.level("20") },
            { it.period(SlotPeriod.ODD) }, { it.choose(ManualMessage.CUSTOM) }, { it.custom("HELLO") },
            { it.freeText(true) }, { it.acceptChanges(true) }, { it.output(null) }, { it.stop() })
        for (edit in edits) {
            receiving = true; sync()
            val p = Player(); val vm = model(player = p); ready(vm)
            vm.enableTx(); vm.send(); runCurrent(); val before = recoveries
            edit(vm); runCurrent(); advanceTimeBy(60000); runCurrent()
            assertFalse(vm.uiState.value.armed); assertFalse(vm.uiState.value.busy)
            assertTrue(vm.uiState.value.sent.isEmpty()); assertEquals(before, recoveries)
        }
    }
    @Test fun incompleteStationWrongSourceMissingReceiveStaleLatencyAndClockResetCannotArm() = runTest(dispatcher) {
        val p = Player(); val vm = model(player = p); ready(vm)
        receiving = false; vm.enableTx(); assertFalse(vm.uiState.value.armed)
        receiving = true; clock.reset(); vm.enableTx(); assertFalse(vm.uiState.value.armed)
        sync(); advanceTimeBy(1200001); vm.enableTx(); assertFalse(vm.uiState.value.armed)
        vm.context(StationIdentity("1AT106", "JN45"), false, 27_265_000, 2); assertFalse(vm.uiState.value.canArm)
        vm.context(StationIdentity("K1ABC", "JN45"), true, 27_265_000, 3); assertFalse(vm.uiState.value.canArm)
        vm.peer("123ABCDEFGHIJKLMNO"); assertEquals("123ABCDEFGHIJKLMNO", vm.uiState.value.peer)
        assertNotNull(vm.uiState.value.validation) // An oversized identity must not silently become a different peer.
        assertEquals(0, p.slots)
    }
    @Test fun lossyCustomTextNeedsFreshConsentAndUnsupportedInputNeverEncodes() = runTest(dispatcher) {
        val vm = model(); ready(vm)
        vm.custom("<1AT106> 26AT101 R-10"); assertNotNull(vm.uiState.value.validation)
        vm.acceptChanges(true); vm.enableTx(); assertTrue(vm.uiState.value.armed)
        vm.custom("<...> 26AT101"); assertFalse(vm.uiState.value.acceptChanges); assertFalse(vm.uiState.value.canArm)
        assertFalse(vm.uiState.value.armed)
    }
    @Test fun clockChangesDuringGenerationRejectTheOldIntentAndExplicitRetryIsRequired() = runTest(dispatcher) {
        val engine = Engine().apply { wait = CompletableDeferred() }; val p = Player(); val vm = model(engine, p); ready(vm)
        vm.enableTx(); vm.send(); runCurrent(); sync(); engine.wait!!.complete(Unit); runCurrent()
        assertEquals(0, p.slots); assertNotNull(vm.uiState.value.error); assertFalse(vm.uiState.value.armed)
    }
    @Test fun actualBackendErrorsPreparationTimeoutProfileAndNewProcessCannotRearm() = runTest(dispatcher) {
        val p = Player().apply { fail = true }; val vm = model(player = p); ready(vm)
        vm.enableTx(); vm.send(); advanceTimeBy(60000); runCurrent()
        assertNotNull(vm.uiState.value.error); assertFalse(vm.uiState.value.armed); assertTrue(vm.uiState.value.sent.isEmpty())
        receiving = true; sync()
        val waiting = model(prepare = { awaitCancellation() }); runCurrent()
        waiting.context(StationIdentity("1AT106", "JN45"), true, 27_265_000, 1); waiting.output(3)
        waiting.calibrate(); advanceTimeBy(15001); runCurrent(); assertNotNull(waiting.uiState.value.error)
        vm.stopForProfile(); assertNull(vm.uiState.value.outputId); assertNull(vm.uiState.value.latency)
        val fresh = model(); runCurrent(); assertFalse(fresh.uiState.value.armed); assertTrue(fresh.uiState.value.sent.isEmpty())
    }
    @Test fun boundedToneIsExplicitDisarmsAndNeverAddsASentFt8Message() = runTest(dispatcher) {
        val p = Player(); val vm = model(player = p); ready(vm)
        vm.enableTx(); vm.testTone(); runCurrent(); assertFalse(vm.uiState.value.armed)
        advanceTimeBy(3000); runCurrent()
        assertEquals(1, p.tones); assertTrue(vm.uiState.value.sent.isEmpty()); assertTrue(receiving)
    }

    private fun liveInput(run: Long = 1) = CaptureUiState(inputs = listOf(AudioInput(1, "Phone", AudioInputKind.PHONE)),
        selectedId = 1, phase = CapturePhase.CAPTURING, decodeLive = true, receiveRun = run,
        receiveStartedUtcMillis = 1_800_000_000_000L, receiveTimeRevision = clock.revision)
    private fun decoded(text: String, slot: Long): LiveDecodeRow {
        val encoded = CbMessageCodec.pack(text) as PackResult.Encoded
        val session = CbMessageSession("1AT106")
        session.learnCall("26AT101"); session.learnCall("161XZ085"); session.commitPending()
        return LiveDecodeRow(RecordedDecode(Ft8DecodedFrame(encoded.payload, .5f, 1500f, 10, -12f), session.unpack(encoded.payload),
            Instant.ofEpochMilli(slot), Instant.ofEpochMilli(slot + 500), 0f, setOf(RecordedDecodeFlag.CRC_LDPC_VALID)), "NTP/test", 1.0)
    }
    private fun automaticInput() = liveInput().copy(earlyWindows = true)
    private suspend fun TestScope.at(ms: Long) { advanceTimeBy(ms - scheduler.currentTime); runCurrent() }
    private val phoneCat = ManualRoute(cat = true)
    private val usbVox = ManualRoute(AudioInputKind.USB, true)
    private val usbCat = usbVox.copy(cat = true)
    private var keys = 0
    private var releases = 0
    private var attached = true
    private suspend fun TestScope.prepareRoute(route: ManualRoute, vm: ManualOperatingViewModel, player: Player,
        rx: MutableStateFlow<CaptureUiState>) {
        val id = if (route.usbOutput) -4 else 3
        player.outputs.value = listOf(PreviewOutput(id, "Fixture", route.usbOutput))
        rx.value = rx.value.copy(inputs = listOf(AudioInput(1, "Fixture", route.input)))
        automaticCat = AutomaticPtt({ attached }, ScheduledPtt { _, _, play ->
            check(!receiving && route.cat && attached)
            keys++
            try { play() } finally { releases++ }
        })
        runCurrent()
        vm.context(StationIdentity("1AT106", "JN45"), true, 27_265_000, 1, route)
        vm.output(id); vm.calibrate(); advanceTimeBy(501); runCurrent()
        assertTrue(vm.uiState.value.canArm)
    }

    @Test fun twentyRealOutputConfirmationsContinuePastTenMinuteTimeAgeAndStopWithTheCounter() = twentyCalls(ManualRoute())
    @Test fun twentyCallsWithPhoneCat() = twentyCalls(phoneCat)
    @Test fun twentyCallsWithUsbVox() = twentyCalls(usbVox)
    @Test fun twentyCallsWithUsbCat() = twentyCalls(usbCat)
    private fun twentyCalls(route: ManualRoute) = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player(); val vm = model(player = player, rx = rx)
        prepareRoute(route, vm, player, rx); vm.startAutomatic(true); runCurrent()
        for (index in 1..20) {
            val target = index * 30_000L
            at(target - 1700)
            if (index > 1) {
                rx.value = rx.value.copy(receiveRun = index.toLong(), receiveStartedUtcMillis = 1_800_000_000_000L + target - 16_000,
                    live = LiveReceiveState(lastSlotUtcMillis = 1_800_000_000_000L + target - 15_000))
                runCurrent()
            }
            at(target + 14_000)
            assertEquals(index, vm.uiState.value.autoSequence.cqTransmissions)
            assertEquals(index, player.slots)
        }
        assertFalse(vm.uiState.value.autoSequence.active); assertFalse(vm.uiState.value.armed)
        assertEquals(20, vm.uiState.value.sent.size); assertTrue(vm.uiState.value.autoSequence.reason.contains("20 calls"))
        assertNotNull(clock.snapshot()); assertNull(vm.uiState.value.error)
        assertEquals(if (route.cat) 20 else 0, keys)
        assertEquals(keys, releases)
        assertTrue(vm.uiState.value.sent.all { it.route == route })
    }
    @Test fun heldFreshDecodeSelectsSenderAndStartsTheNextOppositePeriodWithoutAnotherEnable() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player(); val vm = model(player = player, rx = rx)
        ready(vm); at(13_550)
        val row = decoded("CQ 26AT101", 1_800_000_000_000L).copy(capturedSamples = 162000)
        rx.value = rx.value.copy(live = LiveReceiveState(rows = listOf(row), lastSlotUtcMillis = 1_800_000_000_000L)); runCurrent()
        assertTrue(vm.answerDecode(row)); runCurrent()
        assertEquals("26AT101", vm.uiState.value.peer)
        assertEquals("1500", vm.uiState.value.frequency); assertEquals(SlotPeriod.ODD, vm.uiState.value.period)
        assertTrue(vm.uiState.value.autoSequence.active)
        assertFalse(vm.answerDecode(row)) // Holding twice must not interrupt or duplicate an active exchange.
        at(29_000)
        assertEquals(1_800_000_015_000L, vm.uiState.value.sent.single().utcMillis)
        assertEquals("<26AT101> 1AT106", vm.uiState.value.sent.single().text)
        assertEquals(1, player.slots)
        vm.stop(); at(70_000)
        assertFalse(vm.uiState.value.autoSequence.active); assertFalse(vm.uiState.value.armed); assertEquals(1, player.slots)
    }
    @Test fun heldDecodeCannotUseHistoryAnotherRunUnresolvedIdentityOrUnsupportedMetadata() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player(); val vm = model(player = player, rx = rx)
        ready(vm); at(30_100)
        val fresh = decoded("CQ 26AT101", 1_800_000_015_000L)
        val old = decoded("CQ 26AT101", 1_799_999_970_000L)
        val bad = fresh.copy(decode = fresh.decode.copy(flags = emptySet()))
        for ((input, row) in listOf(
            rx.value.copy(live = LiveReceiveState(rows = listOf(old))) to old,
            rx.value.copy(live = LiveReceiveState(rows = emptyList())) to fresh,
            rx.value.copy(receiveStartedUtcMillis = 1_800_000_030_000L, live = LiveReceiveState(rows = listOf(fresh))) to fresh,
            rx.value.copy(live = LiveReceiveState(rows = listOf(bad))) to bad,
            rx.value.copy(phase = CapturePhase.IDLE, live = LiveReceiveState(rows = listOf(fresh))) to fresh,
            rx.value.copy(receiveTimeRevision = clock.revision - 1, live = LiveReceiveState(rows = listOf(fresh))) to fresh)) {
            rx.value = input; runCurrent(); assertFalse(vm.answerDecode(row)); runCurrent()
            assertFalse(vm.uiState.value.autoSequence.active); assertFalse(vm.uiState.value.armed)
            assertNotNull(vm.uiState.value.error)
        }
        assertEquals(0, player.slots)
    }
    @Test fun heldDecodeStillRequiresTheSpeakerTimeAndServiceInterlocks() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player()
        val vm = model(player = player, rx = rx, authorize = { phase -> check(phase == ManualPhase.CALIBRATING) { "Service unavailable" } })
        ready(vm); at(15_100)
        val row = decoded("CQ 26AT101", 1_800_000_000_000L)
        rx.value = rx.value.copy(live = LiveReceiveState(rows = listOf(row))); runCurrent()
        assertFalse(vm.answerDecode(row)); assertEquals("Service unavailable", vm.uiState.value.error)
        vm.output(null); assertFalse(vm.answerDecode(row)); assertNotNull(vm.uiState.value.validation)
        clock.reset(); assertFalse(vm.answerDecode(row))
        assertEquals(0, player.slots); assertFalse(vm.uiState.value.autoSequence.active); assertFalse(vm.uiState.value.armed)
    }
    @Test fun heldDecodeWithLatePreparationStopsInsteadOfMovingOrStartingTheResponseLate() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player()
        val vm = model(player = player, rx = rx, automaticPreparation = { delay(2000) })
        ready(vm); at(13_550)
        val row = decoded("CQ 26AT101", 1_800_000_000_000L).copy(capturedSamples = 162000)
        rx.value = rx.value.copy(live = LiveReceiveState(rows = listOf(row))); runCurrent()
        assertTrue(vm.answerDecode(row)); at(20_000)
        assertFalse(vm.uiState.value.autoSequence.active); assertFalse(vm.uiState.value.armed)
        assertTrue(vm.uiState.value.notice.orEmpty().contains("deadline")); assertEquals(0, player.slots)
    }
    @Test fun automaticOutputWaitsForRealRecoveryAndStopCancelsThatWaitWithoutRearming() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player()
        val vm = model(player = player, rx = rx, recovery = { rx.first { it.phase == CapturePhase.CAPTURING } })
        ready(vm)
        recoverInput = {
            rx.value = rx.value.copy(phase = CapturePhase.STARTING)
            launch { delay(500); receiving = true; rx.value = rx.value.copy(phase = CapturePhase.CAPTURING) }
        }
        vm.startAutomatic(true); runCurrent(); at(43_700)
        assertTrue(vm.uiState.value.busy); assertTrue(vm.uiState.value.autoSequence.active)
        at(44_200)
        assertFalse(vm.uiState.value.busy); assertTrue(vm.uiState.value.autoSequence.active)
        assertNull(vm.uiState.value.error); assertEquals(1, vm.uiState.value.sent.size)
        at(58_700)
        rx.value = rx.value.copy(live = LiveReceiveState(lastSlotUtcMillis = 1_800_000_045_000))
        runCurrent(); at(73_700)
        assertTrue(vm.uiState.value.busy)
        vm.stop(); runCurrent(); at(75_000)
        assertFalse(vm.uiState.value.busy); assertFalse(vm.uiState.value.autoSequence.active)
        assertFalse(vm.uiState.value.armed); assertEquals(2, vm.uiState.value.sent.size)
        at(110_000); assertEquals(2, player.slots)
    }
    @Test fun immediateResponseReservesTimeForActualInputCleanupAndWaveformGeneration() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player()
        val engine = Engine().also { it.encodeMillis = 100 }
        val vm = model(engine, player, rx = rx); ready(vm)
        pauseMillis = 350
        vm.startAutomatic(true); runCurrent()
        at(44_000); assertEquals(1, vm.uiState.value.sent.size)
        at(58_700)
        rx.value = rx.value.copy(receiveRun = 2, receiveStartedUtcMillis = 1_800_000_044_000,
            live = LiveReceiveState(lastSlotUtcMillis = 1_800_000_045_000,
                rows = listOf(decoded("<1AT106> 26AT101", 1_800_000_045_000).copy(capturedSamples = 162000))))
        runCurrent(); at(74_000)
        assertNull(vm.uiState.value.error)
        assertEquals("26AT101 -12", vm.uiState.value.sent.first().text)
        assertEquals(1_800_000_060_000, vm.uiState.value.sent.first().utcMillis)
        vm.stop()
    }
    @Test fun automaticCallingConsumesEarlyQualifiedRepliesAndConfirmsOnlyActualWaveforms() = calling(ManualRoute())
    @Test fun callingWithPhoneCat() = calling(phoneCat)
    @Test fun callingWithUsbVox() = calling(usbVox)
    @Test fun callingWithUsbCat() = calling(usbCat)
    private fun calling(route: ManualRoute) = runTest(dispatcher) {
        val logged = mutableListOf<net.vash.ft8cbdroid.core.logbook.QsoCompletion>()
        val rx = MutableStateFlow(automaticInput()); val player = Player(); val vm = model(player = player, rx = rx, completion = logged::add)
        prepareRoute(route, vm, player, rx); vm.startAutomatic(true); runCurrent(); assertTrue(vm.uiState.value.autoSequence.active)
        at(44_000); assertEquals("CQ 1AT106", vm.uiState.value.sent.single().text)
        suspend fun incoming(time: Long, slot: Long, text: String, run: Long) {
            at(time)
            rx.value = rx.value.copy(receiveRun = run, receiveStartedUtcMillis = 1_800_000_000_000L + slot - 1000,
                live = LiveReceiveState(lastSlotUtcMillis = 1_800_000_000_000L + slot,
                    rows = listOf(decoded(text, 1_800_000_000_000L + slot).copy(capturedSamples = 162000))))
            runCurrent()
        }
        incoming(59_200, 45_000, "<1AT106> 26AT101", 2)
        at(74_000); assertEquals("26AT101 -12", vm.uiState.value.sent.first().text)
        incoming(89_200, 75_000, "1AT106 R-07", 3)
        at(104_000); assertEquals("26AT101 RR73", vm.uiState.value.sent.first().text)
        incoming(119_200, 105_000, "1AT106 73", 4)
        assertEquals(CbQsoPhase.COMPLETE, vm.uiState.value.qso?.phase)
        at(119_240)
        assertFalse(vm.uiState.value.autoSequence.active); assertTrue(vm.uiState.value.autoSequence.completed)
        assertEquals(3, vm.uiState.value.sent.size); assertTrue(vm.uiState.value.sent.all { it.frames == 161280L })
        assertFalse(vm.uiState.value.armed); at(180_000); assertEquals(3, player.slots)
        assertEquals(1, logged.size); assertEquals(1_800_000_030_000L, logged.single().details.startedUtcMillis)
        assertEquals(1_800_000_120_000L, logged.single().details.endedUtcMillis)
        assertEquals(-12, logged.single().details.sentReport); assertEquals(-7, logged.single().details.receivedReport)
        assertEquals(if (route.cat) 3 else 0, keys)
        assertEquals(keys, releases)
        assertTrue(vm.uiState.value.sent.all { it.route == route })
    }
    @Test fun automaticStopEditsClockLossAndBackendFailureCannotRepeatOrRearm() = runTest(dispatcher) {
        for (change in listOf<(ManualOperatingViewModel) -> Unit>({ it.stop() }, { it.frequency("1200") }, { clock.reset() })) {
            receiving = true; sync()
            val rx = MutableStateFlow(automaticInput().copy(receiveTimeRevision = clock.revision,
                receiveStartedUtcMillis = source.read().unixMillis))
            val logged = mutableListOf<net.vash.ft8cbdroid.core.logbook.QsoCompletion>()
            val player = Player(); val vm = model(player = player, rx = rx, completion = logged::add); ready(vm); vm.startAutomatic(true); runCurrent()
            repeat(2000) { if (vm.uiState.value.busy) return@repeat; advanceTimeBy(20); runCurrent() }
            assertTrue(vm.uiState.value.busy)
            change(vm); runCurrent(); advanceTimeBy(60_000); runCurrent()
            assertFalse(vm.uiState.value.autoSequence.active); assertFalse(vm.uiState.value.armed); assertTrue(vm.uiState.value.sent.isEmpty()); assertTrue(logged.isEmpty())
        }
    }
    @Test fun automaticAnswerCompletesAfterTheConfirmed73AndNeverRestartsCalling() = answering(ManualRoute())
    @Test fun answeringWithPhoneCat() = answering(phoneCat)
    @Test fun answeringWithUsbVox() = answering(usbVox)
    @Test fun answeringWithUsbCat() = answering(usbCat)
    private fun answering(route: ManualRoute) = runTest(dispatcher) {
        val logged = mutableListOf<net.vash.ft8cbdroid.core.logbook.QsoCompletion>()
        val rx = MutableStateFlow(automaticInput()); val player = Player(); val vm = model(player = player, rx = rx, completion = logged::add)
        prepareRoute(route, vm, player, rx); at(13_550)
        val cq = decoded("CQ 26AT101", 1_800_000_000_000L).copy(capturedSamples = 162000)
        rx.value = rx.value.copy(live = LiveReceiveState(rows = listOf(cq))); runCurrent()
        assertTrue(vm.answerDecode(cq)); runCurrent()
        at(29_000); assertEquals("<26AT101> 1AT106", vm.uiState.value.sent.single().text)
        at(44_200)
        rx.value = rx.value.copy(receiveRun = 2, receiveStartedUtcMillis = 1_800_000_029_000,
            live = LiveReceiveState(lastSlotUtcMillis = 1_800_000_030_000,
                rows = listOf(decoded("1AT106 -07", 1_800_000_030_000).copy(capturedSamples = 162000))))
        runCurrent(); at(59_000); assertEquals("26AT101 R-12", vm.uiState.value.sent.first().text)
        at(74_200)
        rx.value = rx.value.copy(receiveRun = 3, receiveStartedUtcMillis = 1_800_000_059_000,
            live = LiveReceiveState(lastSlotUtcMillis = 1_800_000_060_000,
                rows = listOf(decoded("1AT106 RR73", 1_800_000_060_000).copy(capturedSamples = 162000))))
        runCurrent(); at(89_000)
        assertEquals("26AT101 73", vm.uiState.value.sent.first().text)
        assertEquals(CbQsoPhase.COMPLETE, vm.uiState.value.qso?.phase)
        assertTrue(vm.uiState.value.autoSequence.completed); assertFalse(vm.uiState.value.autoSequence.active)
        assertFalse(vm.uiState.value.armed); at(150_000); assertEquals(3, player.slots)
        assertEquals(1, logged.size); assertEquals(1_800_000_015_000L, logged.single().details.startedUtcMillis)
        assertEquals(1_800_000_090_000L, logged.single().details.endedUtcMillis)
        assertEquals(1500, logged.single().txAudioHz); assertEquals(27_265_000L, logged.single().details.dialHz)
        vm.resetQso(); vm.stop(); runCurrent(); assertEquals(1, logged.size)
        assertEquals(if (route.cat) 3 else 0, keys)
        assertEquals(keys, releases)
        assertTrue(vm.uiState.value.sent.all { it.route == route })
    }
    @Test fun qualifiedLiveReportSuggestsRReportWithoutChangingOrArmingManualTx() = runTest(dispatcher) {
        val rx = MutableStateFlow(liveInput()); val player = Player(); val vm = model(player = player, rx = rx)
        ready(vm); vm.selectPeer(ManualPeer("26AT101", 1500, -12, SlotPeriod.EVEN)); vm.enableTx(); vm.send()
        advanceTimeBy(60_000); runCurrent()
        assertTrue(vm.uiState.value.qso?.replySent == true)
        val oldText = vm.uiState.value.text
        advanceTimeBy(16_000); rx.value = rx.value.copy(live = LiveReceiveState(rows = listOf(decoded("1AT106 -07", 1_800_000_060_000))))
        runCurrent()
        val value = vm.uiState.value
        assertEquals(-7, value.qso?.receivedReport); assertEquals(ManualMessage.ROGER, value.suggestion?.kind)
        assertEquals(oldText, value.text); assertEquals(ManualMessage.REPLY, value.choice); assertFalse(value.armed)
        assertEquals(1, player.slots)
        vm.useSuggestion(); runCurrent()
        assertEquals("26AT101 R-12", vm.uiState.value.text); assertFalse(vm.uiState.value.armed)
        assertEquals(1, player.slots)
        vm.resetQso(); runCurrent()
        assertEquals(CbQsoPhase.IDLE, vm.uiState.value.qso?.phase); assertNull(vm.uiState.value.suggestion)
    }
    @Test fun livePartnerReplyingElsewhereDisarmsAndAbortsWithoutChangingPeer() = runTest(dispatcher) {
        val rx = MutableStateFlow(liveInput()); val player = Player(); val vm = model(player = player, rx = rx)
        ready(vm); vm.selectPeer(ManualPeer("26AT101", 1500, -12, SlotPeriod.EVEN)); vm.enableTx(); vm.send()
        advanceTimeBy(60_000); runCurrent(); vm.enableTx(); assertTrue(vm.uiState.value.armed)
        advanceTimeBy(16_000); rx.value = rx.value.copy(live = LiveReceiveState(rows = listOf(decoded("<161XZ085> 26AT101", 1_800_000_060_000))))
        runCurrent()
        assertEquals(CbQsoPhase.ABORTED, vm.uiState.value.qso?.phase); assertFalse(vm.uiState.value.armed)
        assertEquals("26AT101", vm.uiState.value.peer); assertNull(vm.uiState.value.suggestion)
        assertEquals(1, player.slots)
    }
    @Test fun receiverEndClockResetAndSourceChangeDiscardSuggestionsWithoutSilentRecovery() = runTest(dispatcher) {
        val rx = MutableStateFlow(liveInput()); val vm = model(rx = rx); ready(vm)
        vm.selectPeer(ManualPeer("26AT101", 1500, -12, SlotPeriod.EVEN)); runCurrent()
        assertNotNull(vm.uiState.value.suggestion)
        rx.value = rx.value.copy(phase = CapturePhase.IDLE); runCurrent()
        assertEquals(CbQsoPhase.ABORTED, vm.uiState.value.qso?.phase); assertNull(vm.uiState.value.suggestion)
        rx.value = liveInput(2); runCurrent()
        assertEquals(CbQsoPhase.ABORTED, vm.uiState.value.qso?.phase)
        vm.selectPeer(ManualPeer("26AT101", 1500, -12, SlotPeriod.EVEN)); runCurrent()
        assertNotNull(vm.uiState.value.suggestion)
        clock.reset(); rx.value = rx.value.copy(live = LiveReceiveState(decodedSlots = 1)); runCurrent()
        assertEquals(CbQsoPhase.ABORTED, vm.uiState.value.qso?.phase); assertNull(vm.uiState.value.suggestion)
        vm.context(StationIdentity("1AT106", "JN45"), false, 27_265_000, 2)
        assertNull(vm.uiState.value.qso); assertFalse(vm.uiState.value.armed)
    }

    @Test fun clockResetDuringOwnOutputPauseInvalidatesQsoAndItsPendingTicket() = runTest(dispatcher) {
        val rx = MutableStateFlow(liveInput()); val engine = Engine().also { it.wait = CompletableDeferred() }
        val vm = model(engine = engine, rx = rx); ready(vm)
        vm.selectPeer(ManualPeer("26AT101", 1500, -12, SlotPeriod.EVEN)); runCurrent()
        vm.enableTx(); vm.send(); runCurrent()
        assertTrue(vm.uiState.value.busy); assertNotNull(vm.uiState.value.qso?.pending)
        clock.reset(); rx.value = rx.value.copy(outputBusy = true); runCurrent()
        assertEquals(CbQsoPhase.ABORTED, vm.uiState.value.qso?.phase); assertNull(vm.uiState.value.qso?.pending)
        assertNull(vm.uiState.value.suggestion)
        vm.stop(); runCurrent(); assertTrue(vm.uiState.value.sent.isEmpty())
    }
    @Test fun profileRoutesKeepAudioIndependentOfKeying() {
        val usb = ProfileAudioRoute.USB
        val profile = OperatingProfile(audioInput = usb, audioOutput = usb)
        assertEquals(ManualRoute(AudioInputKind.USB, true), ManualRoute.from(profile))
        assertEquals(ManualRoute(cat = true), ManualRoute.from(OperatingProfile(mode = ConnectionMode.USB_CAT)))
        assertNull(ManualRoute.from(profile.copy(mode = ConnectionMode.WSJT_CB_LAN)))
        assertNull(ManualRoute.from(profile.copy(audioOutput = ProfileAudioRoute.WIRED)))
        assertNull(ManualRoute.from(profile.copy(audioInput = ProfileAudioRoute.WIRED)))
    }

    private suspend fun TestScope.hardware(player: Player, route: ManualRoute): ManualOperatingViewModel {
        player.outputs.value += PreviewOutput(-4, "USB", usb = true)
        val vm = model(player = player)
        runCurrent()
        vm.context(StationIdentity("1AT106", "JN45"), true, 27_265_000, 2, route)
        val id = if (route.usbOutput) -4 else 3
        vm.output(if (route.usbOutput) 3 else -4)
        assertNull(vm.uiState.value.outputId)
        vm.output(id); vm.calibrate(); advanceTimeBy(501); runCurrent()
        assertTrue(vm.uiState.value.canArm)
        vm.startAutomatic(true); vm.testTone(); runCurrent()
        assertFalse(vm.uiState.value.autoSequence.active)
        assertEquals(0, player.tones)
        return vm
    }

    @Test fun manualUsbVoxNeverKeysAndReopensOnlyAfterCompleteAudio() = runTest(dispatcher) {
        val player = Player()
        val route = ManualRoute(AudioInputKind.USB, true)
        val vm = hardware(player, route)
        vm.enableTx(ScheduledPtt { _, _, _ -> error("Unexpected key") })
        assertFalse(vm.uiState.value.armed)
        vm.enableTx(); vm.send(); runCurrent()
        assertFalse(receiving)
        advanceUntilIdle()
        assertTrue(receiving)
        assertEquals(-4, player.lastPlan?.latency?.outputId)
        assertEquals(route, vm.uiState.value.sent.single().route)
        assertFalse(vm.uiState.value.armed)
    }

    @Test fun catRequiresOneExplicitPermitAndReleaseBeforeCommit() = runTest(dispatcher) {
        for (route in listOf(ManualRoute(cat = true), ManualRoute(AudioInputKind.USB, true, true))) {
            val player = Player()
            val vm = hardware(player, route)
            vm.enableTx(); vm.send(); runCurrent()
            assertFalse(vm.uiState.value.armed)
            assertEquals(0, player.slots)
            var released = false
            vm.enableTx(ScheduledPtt { _, _, play ->
                assertFalse(receiving)
                play()
                assertFalse(receiving)
                assertTrue(vm.uiState.value.sent.isEmpty())
                released = true
            })
            assertEquals(0, player.slots)
            vm.send(); advanceUntilIdle()
            assertTrue(released && receiving)
            assertEquals(route, vm.uiState.value.sent.single().route)
            assertEquals(27_265_000L, vm.uiState.value.sent.single().referenceDialHz)
            vm.enableTx()
            assertFalse(vm.uiState.value.armed)
        }
    }

    @Test fun failedReleaseNeverCommitsOrResumes() = runTest(dispatcher) {
        val vm = hardware(Player(), ManualRoute(cat = true))
        vm.enableTx(ScheduledPtt { _, _, play -> play(); throw SchedulingException("RX uncertain") })
        vm.send(); advanceUntilIdle()
        assertEquals("RX uncertain", vm.uiState.value.error)
        assertFalse(receiving)
        assertTrue(vm.uiState.value.sent.isEmpty())
    }

    @Test fun catLossBetweenSlotsStopsAndReconnectNeverRestarts() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player(); val vm = model(player = player, rx = rx)
        prepareRoute(usbCat, vm, player, rx)
        vm.startAutomatic(true); at(44_000)
        assertEquals(1, releases)
        attached = false; advanceTimeBy(100); runCurrent()
        assertFalse(vm.uiState.value.autoSequence.active)
        attached = true; advanceTimeBy(60_000); runCurrent()
        assertEquals(1, keys); assertFalse(vm.uiState.value.armed)
    }

    @Test fun competingBenchStopJoinsCatReleaseAndDiscardsIncompleteOutput() = runTest(dispatcher) {
        val rx = MutableStateFlow(automaticInput()); val player = Player(); val vm = model(player = player, rx = rx)
        prepareRoute(usbCat, vm, player, rx)
        vm.startAutomatic(true); at(31_000)
        assertEquals(1, keys); assertEquals(0, releases)
        vm.stopAndJoin("Bench output selected.")
        assertEquals(1, releases)
        assertFalse(vm.uiState.value.hasTxOperation)
        assertTrue(vm.uiState.value.sent.isEmpty())
        assertFalse(receiving)
    }

    @Test fun usbDetachCancelsKeyingAndNeverSelectsTheSpeaker() = runTest(dispatcher) {
        val player = Player()
        val vm = hardware(player, ManualRoute(AudioInputKind.USB, true, true))
        var released = false
        vm.enableTx(ScheduledPtt { _, _, play -> try { play() } finally { released = true } })
        vm.send(); runCurrent()
        player.outputs.value = player.outputs.value.filterNot { it.usb }
        advanceUntilIdle()
        assertTrue(released)
        assertFalse(receiving)
        assertTrue(vm.uiState.value.sent.isEmpty())
        assertNull(vm.uiState.value.latency)
        assertNull(vm.uiState.value.outputId)
    }
}
