package net.vash.ft8cbdroid.validation

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import net.vash.ft8cbdroid.audio.*
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.core.logbook.*
import net.vash.ft8cbdroid.core.message.*
import net.vash.ft8cbdroid.core.qso.CbQsoPhase
import net.vash.ft8cbdroid.core.radio.ScheduledPtt
import net.vash.ft8cbdroid.core.recording.*
import net.vash.ft8cbdroid.core.time.*
import net.vash.ft8cbdroid.operate.*

/** Test-only clock and audio endpoints. Both sides use the same pinned desktop wire sequence. */
class ManualReplay(lines: List<String>, private val engine: Ft8Engine, private val worker: CoroutineDispatcher) {
    private val steps = lines.filterNot { it.startsWith("#") || it.isBlank() }.map { it.split('\t') }
    private val payloads = steps.map { Ft8Payload77.fromBits(it[4]) }
    private val routes = listOf(ManualRoute(cat = true), ManualRoute(AudioInputKind.USB, true),
        ManualRoute(AudioInputKind.USB, true, true))

    suspend fun run(): List<QsoCompletion> = withContext(Dispatchers.Main) {
        check(steps.size == 6)
        val results = mutableListOf<QsoCompletion>()
        for (route in routes) {
            exchange(route, caller = false, interrupt = true)
            for (caller in listOf(false, true)) results += requireNotNull(exchange(route, caller, false))
        }
        results
    }

    private suspend fun exchange(route: ManualRoute, caller: Boolean, interrupt: Boolean): QsoCompletion? {
        val own = if (caller) "1AT106" else "26AT101"
        val peer = if (caller) "26AT101" else "1AT106"
        val epoch = 1_800_000_000_000L
        var now = epoch
        val clock = ReceiveClock(TimeSource { ClockReading((now - epoch + 1000) * 1_000_000, now) })
        val anchor = clock.source.read()
        clock.apply(TimeMeasurement("fixture", anchor.monotonicNanos, epoch * 1_000_000, 1.0, anchor))
        val input = AudioInput(7, "Fixture", route.input)
        var run = 0L
        fun capturing() = CaptureUiState(inputs = listOf(input), selectedId = input.id,
            phase = CapturePhase.CAPTURING, decodeLive = true, receiveRun = ++run,
            receiveStartedUtcMillis = now, receiveTimeRevision = clock.revision)
        val rx = MutableStateFlow(capturing())
        var keyed = false
        var startsBlocked = false
        val coordinator = PhoneAudioCoordinator(object : PhoneAudioReceiver {
            override fun blockStarts(blocked: Boolean) { startsBlocked = blocked }
            override suspend fun pause(): () -> Boolean {
                check(startsBlocked && rx.value.phase == CapturePhase.CAPTURING)
                rx.value = rx.value.copy(outputBusy = true, phase = CapturePhase.IDLE, live = LiveReceiveState())
                return {
                    check(!startsBlocked && !keyed)
                    now += 500
                    rx.value = capturing()
                    true
                }
            }
        })
        val output = PreviewOutput(if (route.usbOutput) -3 else 3, "Fixture", route.usbOutput)
        val stopping = CompletableDeferred<Unit>()
        var step = 0
        val player = object : ScheduledAudioPreview {
            override val outputs = MutableStateFlow(listOf(output))
            override fun close() = Unit
            override suspend fun measureLatency(outputId: Int) =
                OutputLatency(outputId, 0, 60_000_000, 0, clock.source.read().monotonicNanos)
            override suspend fun play(slot: Ft8PcmSlot, outputId: Int, settings: PreviewSettings,
                update: (PreviewReport) -> Unit) = error("Unexpected preview")
            override suspend fun playScheduled(slot: Ft8PcmSlot, outputId: Int, settings: PreviewSettings,
                plan: ScheduledSlot, clock: ReceiveClock, update: (PreviewReport) -> Unit) {
                check(outputId == output.id && keyed == route.cat && startsBlocked && rx.value.phase == CapturePhase.IDLE)
                check(withContext(worker) { engine.decode(slot) }.frames.any { it.payload == payloads[step] })
                now = plan.utcMillis + 15_000
                if (interrupt && step == 5) {
                    stopping.complete(Unit)
                    awaitCancellation()
                }
                update(PreviewReport(output.label, 12000, 180000, 180000, 0.0, plan.utcMillis))
            }
        }
        val completed = mutableListOf<QsoCompletion>()
        val store = ViewModelStore()
        val factory = viewModelFactory { initializer {
            ManualOperatingViewModel(engine, player, coordinator, clock, { rx.value.phase == CapturePhase.CAPTURING },
                worker = worker, reception = rx, completedQso = completed::add)
        } }
        val vm = ViewModelProvider(store, factory)[ManualOperatingViewModel::class.java]
        val state = vm.uiState
        val session = CbMessageSession(own)
        session.learnCall(peer)
        session.commitPending()
        try {
            vm.context(StationIdentity(own, "JN45"), true, 27_265_000, 1, route)
            vm.output(output.id)
            vm.calibrate()
            state.first { !it.busy }
            check(state.value.canArm)
            for (i in steps.indices) {
                step = i
                val tx = (steps[i][1] == "local") == caller
                if (tx) {
                    if (i > 1) vm.useSuggestion()
                    check(state.value.choice.name == steps[i][2]) { "Step $i missing suggestion: ${state.value.qso}" }
                    val ptt = ScheduledPtt { _, _, play ->
                        check(startsBlocked && !keyed)
                        keyed = true
                        try { play() } finally { keyed = false }
                    }
                    vm.enableTx(if (route.cat) ptt else null)
                    check(state.value.armed) { state.value.error.orEmpty() }
                    vm.send()
                    if (interrupt && i == 5) {
                        stopping.await()
                        vm.stop()
                        state.first { !it.busy }
                        check(!keyed && !startsBlocked && !state.value.armed && state.value.sent.size == 2)
                        check(rx.value.phase == CapturePhase.IDLE && completed.isEmpty())
                        return null
                    }
                    state.first { !it.busy }
                    check(state.value.error == null && !state.value.armed && !startsBlocked && !keyed) { state.value.error.orEmpty() }
                    check(state.value.sent.first().payload == payloads[i] && state.value.sent.first().route == route)
                    check(rx.value.phase == CapturePhase.CAPTURING && rx.value.live.rows.isEmpty())
                } else {
                    val slot = (now + 14999) / 15000 * 15000
                    val frame = withContext(worker) {
                        engine.decode(engine.encode(payloads[i], 1500f)).frames.first { it.payload == payloads[i] }
                    }
                    now = slot + 15_500
                    val utc = Instant.ofEpochMilli(slot)
                    val row = LiveDecodeRow(RecordedDecode(frame.copy(estimatedSnrDb = -12f), session.unpack(frame.payload),
                        utc, utc.plusMillis(500), 0f, setOf(RecordedDecodeFlag.CRC_LDPC_VALID)), "fixture", 1.0)
                    rx.value = rx.value.copy(live = LiveReceiveState(lastSlotUtcMillis = slot, rows = listOf(row, row)))
                    if (i == 0) vm.selectPeer(ManualPeer(peer, 1500, -12, SlotPeriod.ODD))
                }
                val phase = CbQsoPhase.valueOf(steps[i][if (caller) 5 else 6])
                state.first { it.qso?.phase == phase }
                if (i < 5) check(completed.isEmpty())
            }
            val sent = state.value.sent
            check(sent.size == 3 && sent.all { it.frames == 180000L })
            val entry = completed.single()
            check(entry.txAudioHz == 1500 && entry.details.dialHz == 27_265_000L)
            check(entry.details.ownCall == own && entry.details.peerCall == peer)
            check(entry.details.sentReport == -12 && entry.details.receivedReport == -12)
            check(entry.details.startedUtcMillis == sent.last().utcMillis)
            check(entry.details.endedUtcMillis == if (caller) now - 500 else sent.first().utcMillis + 15000)
            return entry
        } finally { store.clear() }
    }
}

fun verifyReplayAdif(records: List<QsoRecord>) {
    for (policy in AdifBandPolicy.entries) {
        val bytes = Adif.encode(records, policy)
        val tags = Regex("<([A-Z0-9_]+)[:>]").findAll(bytes.toString(Charsets.US_ASCII))
            .map { it.groupValues[1] }.toSet()
        val expected = setOf("ADIF_VER", "PROGRAMID", "EOH", "CALL", "STATION_CALLSIGN", "MODE",
            "QSO_DATE", "TIME_ON", "QSO_DATE_OFF", "TIME_OFF", "FREQ", "MY_GRIDSQUARE",
            "RST_SENT", "RST_RCVD", "EOR")
        check(tags == if (policy == AdifBandPolicy.WSJT_CB_11M) expected + "BAND" else expected)
        val decoded = Adif.decode(bytes)
        check(decoded.issues.isEmpty() && decoded.records.map { it.details } == records.map { it.details })
    }
}
