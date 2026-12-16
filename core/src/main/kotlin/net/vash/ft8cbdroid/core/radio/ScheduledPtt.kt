package net.vash.ft8cbdroid.core.radio

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.vash.ft8cbdroid.core.SerialPort
import net.vash.ft8cbdroid.core.WsjtCbFt8Profile
import net.vash.ft8cbdroid.core.audio.ScheduledSlot
import net.vash.ft8cbdroid.core.audio.SchedulingException
import net.vash.ft8cbdroid.core.time.ReceiveClock

enum class PttPhase { IDLE, WAITING, KEYING, ACTIVE, RELEASING, UNCERTAIN }

fun RadioSnapshot.canKey(modelId: Int) = TuningProtocol.forModel(modelId) == TuningProtocol.NEWCAT &&
    !transmitting && mode == "USB" && frequencyHz in WsjtCbFt8Profile.workingFrequenciesHz

/** A single foreground slot. There is deliberately no public unpaired key-on command. */
fun interface ScheduledPtt {
    suspend fun play(plan: ScheduledSlot, clock: ReceiveClock, playback: suspend () -> Unit)
}

internal class NewCatPtt(private val port: SerialPort, private val nanoTime: () -> Long,
    private val phase: (PttPhase) -> Unit) {
    private val gate = Mutex()
    private var attempted = false

    private suspend fun status(): String {
        val wire = FrameExchange(port, currentCoroutineContext(), nanoTime, frameMillis = 350)
        return try {
            wire.query("TX;".toByteArray()).decodeToString()
        } finally {
            wire.invalidate()
        }
    }

    private suspend fun release() {
        phase(PttPhase.RELEASING)
        try {
            gate.withLock {
                if (attempted) {
                    port.write("TX0;".toByteArray(), 350)
                    delay(50)
                    if (status() != "TX0;") throw SchedulingException("Radio RX not confirmed.")
                }
            }
            phase(PttPhase.IDLE)
        } catch (_: Exception) {
            phase(PttPhase.UNCERTAIN)
            throw SchedulingException("PTT release unconfirmed. Stop TX on the radio and verify RX.")
        }
    }

    /** Run under the port owner's lock on an I/O dispatcher. No native calls while keyed. */
    suspend fun play(plan: ScheduledSlot, clock: ReceiveClock, preflight: suspend () -> Unit,
        playback: suspend () -> Unit) = coroutineScope {
        suspend fun waitUntil(leadMillis: Long) {
            while (true) {
                val left = plan.remaining(clock) / 1_000_000 - leadMillis
                if (left <= 0) return
                delay(minOf(left, 100))
            }
        }
        waitUntil(950)
        if (withTimeoutOrNull(450) { preflight(); true } != true)
            throw SchedulingException("PTT preflight timed out. Read the radio again.")
        waitUntil(600)
        plan.latency.validate(clock.source.read().monotonicNanos, plan.latency.outputId)
        if (plan.remaining(clock) < 450_000_000)
            throw SchedulingException("PTT lead time missed. Queue another slot explicitly.")

        // A sibling releases even if the player is stuck in non-cancellable cleanup.
        // Serialize against a late key write so OFF can never be overtaken by ON.
        val slot = currentCoroutineContext().job
        val watchdog = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                delay(17_000)
                slot.cancel(CancellationException("PTT watchdog expired"))
                throw SchedulingException("PTT watchdog expired. Verify RX before retrying.")
            } finally {
                withContext(NonCancellable) {
                    val alarm = launch {
                        delay(1_200)
                        phase(PttPhase.UNCERTAIN)
                    }
                    try {
                        release()
                    } finally {
                        alarm.cancelAndJoin()
                    }
                }
            }
        }
        try {
            gate.withLock {
                currentCoroutineContext().ensureActive()
                phase(PttPhase.KEYING)
                attempted = true
                port.write("TX1;".toByteArray(), 350)
                delay(50)
                if (status() !in setOf("TX1;", "TX2;", "TX3;"))
                    throw SchedulingException("PTT was not confirmed. Audio cancelled.")
                phase(PttPhase.ACTIVE)
            }
            if (plan.remaining(clock) < 100_000_000)
                throw SchedulingException("PTT confirmation was too late. Audio cancelled.")
            currentCoroutineContext().ensureActive()
            playback()
            delay(100)
        } finally {
            withContext(NonCancellable) { watchdog.cancelAndJoin() }
        }
    }
}
