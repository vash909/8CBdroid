package net.vash.ft8cbdroid.core

import java.io.Closeable
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.vash.ft8cbdroid.core.profile.SerialSettings
import net.vash.ft8cbdroid.core.profile.HamlibModelRef
import net.vash.ft8cbdroid.core.radio.*

/** A single attachment, never a saved adapter preference. Port indices are zero-based. */
data class UsbRadioConfig(
    val path: String, val deviceId: Int, val vendorId: Int, val productId: Int,
    val port: Int, val settings: SerialSettings,
)

interface SerialPort : Closeable {
    fun read(buffer: ByteArray, timeoutMs: Int): Int
    fun write(bytes: ByteArray, timeoutMs: Int)
}

fun interface SerialConnector {
    /** Open and configure the exact endpoint or release all acquired resources before throwing. */
    fun open(config: UsbRadioConfig): SerialPort
}

/** One owner serializes open, full status transactions, byte transfers and close. */
class SerialRadioController(
    private val connector: SerialConnector,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val reader: RadioReader? = null,
    private val nanoTime: () -> Long = System::nanoTime,
) : RadioController {
    private val lock = Mutex()
    private var port: SerialPort? = null

    override fun scheduledPtt(model: HamlibModelRef, before: RadioSnapshot, phase: (PttPhase) -> Unit) =
        ScheduledPtt { plan, clock, playback ->
            require(before.canKey(model.id))
            transfer(4500) { active ->
                NewCatPtt(active, nanoTime, phase).play(plan, clock, preflight = {
                    val exchange = FrameExchange(active, currentCoroutineContext(), nanoTime)
                    try {
                        check(requireNotNull(reader).read(model, exchange) == before) { "Radio changed" }
                    } finally {
                        exchange.invalidate()
                    }
                }, playback)
            }
        }

    override suspend fun connect(config: UsbRadioConfig): BackendResult = lock.withLock {
        if (port != null) return@withLock BackendResult.Unavailable("Close the current serial port first.")
        try {
            config.settings.validate()
            require(config.port >= 0 && config.path.isNotBlank())
            // Assign inside the worker so prompt cancellation on dispatcher return cannot lose a handle.
            withContext(io) { port = connector.open(config) }
            currentCoroutineContext().ensureActive()
            BackendResult.Success
        } catch (e: CancellationException) {
            release()
            throw e
        } catch (e: Exception) {
            release()
            BackendResult.Unavailable(when (e) {
                is SecurityException -> "USB access lost. Request permission again."
                is UnsupportedOperationException, is IllegalArgumentException -> "Unsupported serial settings. Check the applied profile."
                else -> "Port busy, detached or unavailable. Check the cable and try again."
            })
        }
    }

    override suspend fun readStatus(model: HamlibModelRef): RadioSnapshot = transfer(4500) { active ->
        val exchange = FrameExchange(active, currentCoroutineContext(), nanoTime)
        try {
            requireNotNull(reader).read(model, exchange)
        } finally {
            exchange.invalidate()
        }
    }

    override suspend fun change(model: HamlibModelRef, before: RadioSnapshot, change: RadioChange): RadioReadback {
        val protocol = requireNotNull(TuningProtocol.forModel(model.id))
        require(protocol.permits(change, before))
        return transfer(4500) { active ->
            val context = currentCoroutineContext()
            val exchange = FrameExchange(active, context, nanoTime)
            try {
                val framing = ReadFraming(exchange)
                val current = requireNotNull(reader).read(model, framing)
                if (current != before) return@transfer RadioReadback(ChangeStatus.STALE, current)
                val command = protocol.command(change, framing)
                context.ensureActive()
                if (protocol.requiresAck) protocol.verifyAck(exchange.query(command))
                else active.write(command, 900)
            } finally {
                exchange.invalidate()
            }

            // Give the radio time to settle. Never retry a write, even on a lost response.
            delay(100)
            val readback = FrameExchange(active, context, nanoTime)
            try {
                val actual = requireNotNull(reader).read(model, readback)
                val status = if (actual == change.target(before)) ChangeStatus.VERIFIED else ChangeStatus.MISMATCH
                RadioReadback(status, actual)
            } finally {
                readback.invalidate()
            }
        }
    }

    /** A single deadline covers all fragments. A zero-byte driver result means timeout. */
    suspend fun readExactly(size: Int, timeoutMs: Int): ByteArray = transfer(timeoutMs) { active ->
        require(size in 1..4096)
        val start = nanoTime()
        val result = ByteArray(size)
        var offset = 0
        while (offset < size) {
            currentCoroutineContext().ensureActive()
            val remaining = timeoutMs - (nanoTime() - start) / 1_000_000L
            if (remaining <= 0) throw SocketTimeoutException()
            val chunk = ByteArray(size - offset)
            val count = active.read(chunk, remaining.toInt())
            if (count == 0 || nanoTime() - start > timeoutMs * 1_000_000L) throw SocketTimeoutException()
            if (count !in 1..chunk.size) throw IOException("Invalid serial read count")
            chunk.copyInto(result, offset, 0, count)
            offset += count
        }
        result
    }

    suspend fun write(bytes: ByteArray, timeoutMs: Int) = transfer(timeoutMs) { active ->
        require(bytes.size in 1..4096)
        active.write(bytes, timeoutMs)
    }

    private suspend fun <T> transfer(timeoutMs: Int, operation: suspend (SerialPort) -> T): T = lock.withLock {
        require(timeoutMs in 1..5000)
        val active = port ?: throw IOException("Serial port closed")
        try {
            withContext(io) { operation(active) }
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    private suspend fun release() {
        val active = port ?: return
        port = null
        withContext(NonCancellable + io) {
            try { active.close() } catch (_: IOException) { /* Already detached. */ }
        }
    }

    override suspend fun disconnect() = lock.withLock { release() }
}
