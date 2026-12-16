package net.vash.ft8cbdroid.core

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.*
import net.vash.ft8cbdroid.core.profile.*
import net.vash.ft8cbdroid.core.radio.*
import org.junit.Assert.*
import org.junit.Test

class RadioSnapshotTest {
    private val config = UsbRadioConfig("test", 4, 1, 2, 0, SerialSettings())
    private val choice = HamlibModelRef(1049, "test", "FT-710")
    private val snapshot = RadioSnapshot(27265000, "USB", false)
    private class Port(vararg parts: ByteArray) : SerialPort {
        val chunks = ArrayDeque(parts.toList())
        val writes = mutableListOf<ByteArray>()
        var closes = 0
        var now = 0L
        var delay = 1L
        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
            now += delay * 1_000_000L
            val bytes = chunks.removeFirstOrNull() ?: return 0
            bytes.copyInto(buffer)
            return bytes.size
        }
        override fun write(bytes: ByteArray, timeoutMs: Int) { writes += bytes.copyOf() }
        override fun close() { closes++ }
    }

    private fun radio(port: Port, reader: RadioReader) =
        SerialRadioController({ port }, Dispatchers.Unconfined, reader) { port.now }

    @Test fun fragmentsAndLateQueriesCannotCrossSessions() = runBlocking {
        val port = Port("FA0".toByteArray(), "27265000;".toByteArray())
        lateinit var retained: RadioExchange
        val radio = radio(port) { model, wire ->
            retained = wire
            assertEquals(choice, model)
            assertEquals("FA027265000;", wire.query("FA;".toByteArray()).decodeToString())
            snapshot
        }
        radio.connect(config)
        assertTrue(port.writes.isEmpty())
        assertEquals(snapshot, radio.readStatus(choice))
        radio.disconnect()
        radio.connect(config)
        assertThrows(IllegalStateException::class.java) { retained.query("FA;".toByteArray()) }
        assertEquals(1, port.writes.size)
        radio.disconnect()
        assertEquals(2, port.closes)
    }

    @Test fun binaryEchoAndReplyCanShareOneTransfer() = runBlocking {
        val cmd = byteArrayOf(-2, -2, -108, -32, 3, -3)
        val reply = byteArrayOf(-2, -2, -32, -108, 3, 0, 80, 38, 39, 0, -3)
        for (port in listOf(Port(cmd + reply), Port(reply), Port(cmd, reply))) {
            val controller = radio(port) { _, wire ->
                assertArrayEquals(reply, wire.query(cmd))
                snapshot
            }
            controller.connect(config)
            assertEquals(snapshot, controller.readStatus(choice))
            controller.disconnect()
        }
    }

    @Test fun truncatedTrailingOverlongAndLateFramesCloseThePort() = runBlocking {
        for (port in listOf(Port("FA".toByteArray()), Port("FA0;TX;".toByteArray()),
            Port(ByteArray(128), byteArrayOf(59)), Port("FA0;".toByteArray()).apply { delay = 901 })) {
            val radio = radio(port) { _, wire -> wire.query("FA;".toByteArray()); snapshot }
            radio.connect(config)
            assertTrue(runCatching { radio.readStatus(choice) }.exceptionOrNull() is IOException)
            assertEquals(1, port.closes)
            assertTrue(runCatching { radio.readStatus(choice) }.isFailure)
            assertEquals(1, port.writes.size)
        }
    }

    @Test fun oneDeadlineAcrossAllQueries() = runBlocking {
        val port = Port(*Array(8) { "FA0;".toByteArray() }).apply { delay = 800 }
        val radio = radio(port) { _, wire -> repeat(8) { wire.query("FA;".toByteArray()) }; snapshot }
        radio.connect(config)
        assertTrue(runCatching { radio.readStatus(choice) }.exceptionOrNull() is SocketTimeoutException)
        assertEquals(6, port.writes.size)
        assertEquals(1, port.closes)
    }
}
