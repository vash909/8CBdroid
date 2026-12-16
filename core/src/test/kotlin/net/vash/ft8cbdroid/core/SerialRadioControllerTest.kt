package net.vash.ft8cbdroid.core

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.*
import net.vash.ft8cbdroid.core.profile.*
import org.junit.Assert.*
import org.junit.Test

class SerialRadioControllerTest {
    private val config = UsbRadioConfig("second", 9, 1, 2, 1,
        SerialSettings(19200, 7, 2, SerialParity.EVEN, SerialFlow.RTS_CTS))

    private class Port(vararg parts: String) : SerialPort {
        val chunks = ArrayDeque(parts.toList())
        val budgets = mutableListOf<Int>()
        val writes = mutableListOf<String>()
        var closes = 0
        var now = 0L
        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
            budgets.add(timeoutMs)
            now += 3_000_000L
            val bytes = chunks.removeFirst().toByteArray()
            bytes.copyInto(buffer)
            return bytes.size
        }
        override fun write(bytes: ByteArray, timeoutMs: Int) { writes.add(bytes.decodeToString()) }
        override fun close() { closes++ }
    }

    @Test fun fragmentsShareDeadlineAndNoAutomaticWrites() = runBlocking {
        val port = Port("A", "BC", "D")
        val radio = SerialRadioController({ assertEquals(config, it); port }, Dispatchers.Unconfined) { port.now }
        assertEquals(BackendResult.Success, radio.connect(config))
        assertTrue(radio.connect(config) is BackendResult.Unavailable)
        assertEquals(RadioCapabilities(false, false), radio.capabilities)
        assertTrue(radio.setFrequency(1) is BackendResult.Unavailable)
        assertTrue(radio.setPtt(true) is BackendResult.Unavailable)
        assertEquals("ABCD", radio.readExactly(4, 10).decodeToString())
        assertEquals(listOf(10, 7, 4), port.budgets)
        assertTrue(port.writes.isEmpty())
        radio.write("fixture".toByteArray(), 50)
        assertEquals(listOf("fixture"), port.writes)
        radio.disconnect()
        radio.disconnect()
        assertEquals(1, port.closes)
    }

    @Test fun incompleteAndLateReadsFailClosedWithoutReplayingBytes() = runBlocking {
        for (port in listOf(Port("A", ""), Port("A", "B"))) {
            val radio = SerialRadioController({ port }, Dispatchers.Unconfined) { port.now }
            radio.connect(config)
            assertTrue(runCatching { radio.readExactly(2, 5) }.exceptionOrNull() is SocketTimeoutException)
            assertEquals(1, port.closes)
            assertTrue(runCatching { radio.write(byteArrayOf(1), 50) }.exceptionOrNull() is IOException)
            assertTrue(port.writes.isEmpty())
        }
    }

    @Test fun busyRevokedInvalidAndUnsupportedDoNotLatchConnection() = runBlocking {
        var attempts = 0
        val port = Port()
        val radio = SerialRadioController({
            when (++attempts) {
                1 -> throw IOException()
                2 -> throw SecurityException()
                3 -> throw UnsupportedOperationException()
                else -> port
            }
        }, Dispatchers.Unconfined)
        assertTrue(radio.connect(config.copy(settings = SerialSettings(0))) is BackendResult.Unavailable)
        assertEquals(0, attempts)
        repeat(3) { assertTrue(radio.connect(config) is BackendResult.Unavailable) }
        assertEquals(BackendResult.Success, radio.connect(config))
        assertTrue(runCatching { radio.readExactly(1, 0) }.exceptionOrNull() is IllegalArgumentException)
        radio.disconnect()
        assertEquals(1, port.closes)
    }

    @Test fun cancellationDuringBlockingOpenReleasesLateHandle() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = java.util.concurrent.CountDownLatch(1)
        val port = Port()
        val radio = SerialRadioController({
            entered.complete(Unit)
            check(resume.await(3, java.util.concurrent.TimeUnit.SECONDS))
            port
        })
        val job = launch { radio.connect(config) }
        withTimeout(3000) { entered.await() }
        job.cancel()
        resume.countDown()
        job.join()
        assertEquals(1, port.closes)
        assertTrue(port.writes.isEmpty())
    }
}
