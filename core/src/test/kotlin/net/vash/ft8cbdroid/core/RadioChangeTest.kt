package net.vash.ft8cbdroid.core

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import net.vash.ft8cbdroid.core.profile.*
import net.vash.ft8cbdroid.core.radio.*
import org.junit.Assert.*
import org.junit.Test

class RadioChangeTest {
    private val ft = HamlibModelRef(1049, "test", "FT-710")
    private val rx = RadioSnapshot(27265000, "USB", false)
    private val dial = RadioChange.Dial(27045000)
    private val lsb = RadioChange.Mode.LSB
    private val config = UsbRadioConfig("test", 1, 1, 1, 0, SerialSettings())
    private val sent = mutableListOf<String>()
    private var closed = false
    private var failWrite = false
    private val port = object : SerialPort {
        override fun write(bytes: ByteArray, timeoutMs: Int) {
            sent.add(bytes.decodeToString())
            if (failWrite) throw IOException()
        }
        override fun read(buffer: ByteArray, timeoutMs: Int): Int = error("Unexpected query")
        override fun close() { closed = true }
    }
    private suspend fun controller(vararg responses: RadioSnapshot): SerialRadioController {
        val queue = ArrayDeque(responses.toList())
        val radio = SerialRadioController({ port }, Dispatchers.Unconfined, RadioReader { _, _ ->
            queue.removeFirstOrNull() ?: throw IOException()
        })
        assertEquals(BackendResult.Success, radio.connect(config))
        return radio
    }

    @Test fun noWritesForUnsupportedInvalidUnchangedOrTransmitting() = runTest {
        val radio = controller()
        assertTrue(runCatching { RadioChange.Dial(1000) }.isFailure)
        for (id in listOf(1, 3081, 9999, 2014, 2028, 2031, 2037)) {
            assertTrue(runCatching { radio.change(ft.copy(id = id), rx, lsb) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertFalse(TuningProtocol.NEWCAT.permits(RadioChange.Mode.USB, rx))
        assertFalse(TuningProtocol.NEWCAT.permits(dial, rx.copy(transmitting = true)))
        assertTrue(sent.isEmpty())
    }

    @Test fun staleDialModeOrTxBlocksWrite() = runTest {
        for (actual in listOf(rx.copy(transmitting = true), rx.copy(mode = "AM"), dial.target(rx))) {
            assertEquals(RadioReadback(ChangeStatus.STALE, actual), controller(actual).change(ft, rx, lsb))
        }
        assertTrue(sent.isEmpty())
    }

    @Test fun verifyAllFieldsAndNeverRetry() = runTest {
        val expected = lsb.target(rx)
        for (actual in listOf(expected, rx, expected.copy(transmitting = true), expected.copy(frequencyHz = 27045000))) {
            sent.clear()
            val result = controller(rx, actual).change(ft, rx, lsb)
            assertEquals(if (actual == expected) ChangeStatus.VERIFIED else ChangeStatus.MISMATCH, result.status)
            assertEquals(actual, result.actual)
            assertEquals(listOf("MD01;"), sent)
        }
    }

    @Test fun lostReplyOrWriteFailureClosesWithoutRetry() = runTest {
        for (fail in listOf(false, true)) {
            closed = false
            failWrite = fail
            sent.clear()
            val radio = controller(rx)
            assertTrue(runCatching { radio.change(ft, rx, lsb) }.exceptionOrNull() is IOException)
            assertTrue(closed)
            assertEquals(listOf("MD01;"), sent)
        }
    }

    @Test fun exactFramesAndAck() {
        val framing = ReadFraming(RadioExchange { cmd ->
            if (cmd.size == 3) "FA27265000;".toByteArray() else byteArrayOf(-2,-2,-32,-108,38,0,1,0,3,-3)
        })
        framing.query("FA;".toByteArray())
        framing.query(byteArrayOf(-2,-2,-108,-32,38,0,-3))
        assertEquals("FA27045000;", TuningProtocol.NEWCAT.command(dial, framing).decodeToString())
        assertEquals("FA00027045000;", TuningProtocol.KENWOOD.command(dial, framing).decodeToString())
        val ic = TuningProtocol.IC7300
        assertArrayEquals(byteArrayOf(-2,-2,-108,-32,37,0,0,0x50,4,0x27,0,-3), ic.command(dial, framing))
        assertArrayEquals(byteArrayOf(-2,-2,-108,-32,38,0,0,0,3,-3), ic.command(lsb, framing))
        ic.verifyAck(byteArrayOf(-2,-2,-32,-108,-5,-3))
        assertThrows(IOException::class.java) { ic.verifyAck(byteArrayOf(-2,-2,-32,-108,-6,-3)) }
        assertThrows(IOException::class.java) { ic.verifyAck(byteArrayOf(-2,-2,-32,-120,-5,-3)) }
    }
}
