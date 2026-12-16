package net.vash.ft8cbdroid.core.radio

import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive
import net.vash.ft8cbdroid.core.SerialPort
import net.vash.ft8cbdroid.core.profile.HamlibModelRef

data class RadioSnapshot(val frequencyHz: Long, val mode: String, val transmitting: Boolean) {
    init { require(frequencyHz in 1..9_999_999_999 && mode.isNotBlank()) }
}

fun interface RadioReader {
    fun read(model: HamlibModelRef, wire: RadioExchange): RadioSnapshot
}

fun interface RadioExchange {
    fun query(command: ByteArray): ByteArray
}

/** One bounded exchange at a time, synchronously on the controller's I/O worker. */
internal class FrameExchange(private val port: SerialPort, private val context: CoroutineContext,
    private val now: () -> Long, private val frameMillis: Int = 900) : RadioExchange {
    private val owner = Thread.currentThread()
    private val started = now()
    private var valid = true
    private var remaining = 12

    fun invalidate() { valid = false }

    override fun query(command: ByteArray): ByteArray {
        check(Thread.currentThread() === owner && valid && remaining-- > 0)
        require(command.size in 1..16)
        val begin = now()
        fun timeout(): Int {
            context.ensureActive()
            val time = now()
            val left = minOf(4500 - (time - started) / 1_000_000, frameMillis - (time - begin) / 1_000_000)
            if (left <= 0) throw SocketTimeoutException()
            return left.toInt()
        }
        val binary = command.first() == 0xfe.toByte()
        val end = if (binary) 0xfd.toByte() else ';'.code.toByte()
        require(command.last() == end)
        port.write(command, timeout())
        val frame = ByteArray(128)
        val chunk = ByteArray(128)
        var used = 0
        var echo = false
        while (true) {
            val count = port.read(chunk, timeout())
            timeout()
            if (count !in 1..chunk.size) throw IOException("Missing serial response")
            for (index in 0 until count) {
                if (used == frame.size) throw IOException("Serial frame too long")
                frame[used++] = chunk[index]
                if (chunk[index] != end) continue
                val response = frame.copyOf(used)
                if (binary && !echo && response.contentEquals(command)) {
                    echo = true
                    used = 0
                    continue
                }
                if (index != count - 1) throw IOException("Unexpected trailing serial data")
                return response
            }
        }
    }
}
