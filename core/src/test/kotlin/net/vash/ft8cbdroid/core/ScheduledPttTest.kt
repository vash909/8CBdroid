package net.vash.ft8cbdroid.core

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.core.profile.*
import net.vash.ft8cbdroid.core.radio.*
import net.vash.ft8cbdroid.core.time.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduledPttTest {
    private val ft = HamlibModelRef(1049, "test", "FT-710")
    private val rx = RadioSnapshot(27265000, "USB", false)
    private val scheduler = TestCoroutineScheduler()
    private val io = StandardTestDispatcher(scheduler)
    private val clock = ReceiveClock(TimeSource {
        ClockReading(scheduler.currentTime * 1_000_000, 1800000000000 + scheduler.currentTime)
    }).apply {
        val now = source.read()
        apply(TimeMeasurement("test", 0, now.unixMillis * 1_000_000, 1.0, now))
    }
    private val plan = ScheduledSlot(1800000003000, 3_000_000_000, 3_000_000_000, clock.snapshot(),
        OutputLatency(1, 0, 0, 0, 0))
    private var actual = rx
    private var fail: String? = null
    private var keyed = false
    private val writes = mutableListOf<String>()
    private val phases = mutableListOf<PttPhase>()
    private val port = object : SerialPort {
        override fun write(bytes: ByteArray, timeoutMs: Int) {
            val command = bytes.decodeToString()
            writes += command
            if (command == "TX1;") keyed = true
            if (fail == command) throw IOException()
            if (command == "TX0;") keyed = false
        }
        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
            val reply = if (keyed && fail != "confirm" || !keyed && fail == "release") "TX1;" else "TX0;"
            reply.toByteArray().copyInto(buffer)
            return 4
        }
        override fun close() { writes += "close" }
    }
    private suspend fun play(block: suspend () -> Unit) {
        val controller = SerialRadioController({ port }, io, RadioReader { _, _ ->
            actual
        })
        controller.connect(UsbRadioConfig("test", 1, 1, 1, 0, SerialSettings()))
        controller.scheduledPtt(ft, rx) { phases += it }.play(plan, clock, block)
    }

    @Test fun onlyExplicitNewCatUsbPresetsInRx() {
        assertTrue(rx.canKey(1049))
        assertFalse(rx.canKey(2014))
        assertFalse(rx.canKey(3073))
        assertFalse(rx.copy(mode = "LSB").canKey(1049))
        assertFalse(rx.copy(frequencyHz = 27000000).canKey(1049))
        assertFalse(rx.copy(transmitting = true).canKey(1049))
    }

    @Test fun leadTailAndExactlyOneRelease() = runTest(io) {
        play {
            assertEquals(2450L, currentTime)
            assertTrue(keyed)
            delay(15550)
        }
        assertEquals(18150L, currentTime)
        assertEquals(listOf("TX1;", "TX;", "TX0;", "TX;"), writes)
        assertEquals(PttPhase.IDLE, phases.last())
    }

    @Test fun changedRadioNeverKeys() = runTest(io) {
        actual = rx.copy(transmitting = true)
        assertTrue(runCatching { play { fail() } }.isFailure)
        assertEquals(listOf("close"), writes)
    }

    @Test fun cancelledDuringKeyOnReleases() = runTest(io) {
        val task = launch { play { fail() } }
        advanceTimeBy(2420)
        task.cancelAndJoin()
        assertEquals(listOf("TX1;", "TX0;", "TX;", "close"), writes)
        assertFalse(keyed)
    }

    @Test fun ambiguousKeyWriteStillReleases() = runTest(io) {
        fail = "TX1;"
        assertTrue(runCatching { play { fail() } }.isFailure)
        assertEquals(listOf("TX1;", "TX0;", "TX;", "close"), writes)
    }

    @Test fun failedConfirmationSuppressesAudio() = runTest(io) {
        fail = "confirm"
        assertTrue(runCatching { play { fail() } }.exceptionOrNull() is SchedulingException)
        assertFalse(keyed)
    }

    @Test fun playbackErrorReleasesImmediately() = runTest(io) {
        assertTrue(runCatching { play { throw IOException() } }.exceptionOrNull() is IOException)
        assertFalse(keyed)
        assertEquals(2500L, currentTime)
    }

    @Test fun mismatchOnReleaseIsNotSuccess() = runTest(io) {
        fail = "release"
        assertTrue(runCatching { play {} }.isFailure)
        assertEquals(PttPhase.UNCERTAIN, phases.last())
        assertEquals("close", writes.last())
    }

    @Test fun missingReleaseOnStopIsReported() = runTest(io) {
        fail = "TX0;"
        val task = launch { runCatching { play { awaitCancellation() } } }
        advanceTimeBy(3000)
        task.cancelAndJoin()
        assertEquals(PttPhase.UNCERTAIN, phases.last())
    }

    @Test fun watchdogReleasesWhilePlaybackIsStillStalled() = runTest(io) {
        val task = async { runCatching { play { withContext(NonCancellable) { delay(30000) } } } }
        advanceTimeBy(20000)
        assertFalse(task.isCompleted)
        assertFalse(keyed)
        assertTrue(task.await().isFailure)
        assertEquals(1, writes.count { it == "TX0;" })
    }

    @Test fun stalledPreflightCannotKeyLate() = runTest(io) {
        val ptt = NewCatPtt(port, System::nanoTime) { phases += it }
        val error = runCatching {
            ptt.play(plan, clock, preflight = { withContext(NonCancellable) { delay(3000) } }) { fail() }
        }.exceptionOrNull()
        assertTrue(error is SchedulingException)
        assertTrue(writes.isEmpty())
    }

    @Test fun clockChangeBeforeKeyCancelsTheSlot() = runTest(io) {
        val task = async { runCatching { play { fail() } } }
        advanceTimeBy(2100)
        clock.reset()
        assertTrue(task.await().isFailure)
        assertEquals(listOf("close"), writes)
    }

    @Test fun stopBeforeLeadNeverKeys() = runTest(io) {
        val task = launch { play { fail() } }
        advanceTimeBy(500)
        task.cancelAndJoin()
        assertFalse(writes.contains("TX1;"))
    }
}
