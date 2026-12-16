package net.vash.ft8cbdroid.protocol

import java.nio.ByteBuffer
import java.time.Instant
import net.vash.ft8cbdroid.core.logbook.Adif
import net.vash.ft8cbdroid.protocol.WsjtCbProtocol.Message
import org.junit.Assert.*
import org.junit.Test

class DesktopLogEventsTest {
    private val packets = DesktopFixtures.logPackets

    @Test fun preservesDesktopFieldsAcrossUtcYearBoundary() {
        for (schema in 2..3) {
            val bytes = packets.getValue("$schema-5")
            val q = WsjtCbProtocol.readMessage(bytes) as Message.QsoLogged
            assertEquals(schema, q.header.schema)
            assertEquals("WSJT-CB", q.header.instanceId)
            assertEquals(Instant.parse("2025-12-31T23:59:15.123Z"), q.timeOn)
            assertEquals(Instant.parse("2026-01-01T00:00:00.123Z"), q.timeOff)
            assertEquals(27_265_000L, q.frequencyHz)
            assertNull(q.dxGrid)
            assertEquals(listOf("26AT101", "FT8", "-07", "+03", "5", "café", "", "OP", "1AT106",
                "JN44", "A", "B", "ES", "SAT", "MODE", "27.266"),
                listOf(q.dxCall, q.mode, q.reportSent, q.reportReceived, q.txPower, q.comments, q.name,
                    q.operatorCall, q.myCall, q.myGrid, q.exchangeSent, q.exchangeReceived,
                    q.propagationMode, q.satellite, q.satelliteMode, q.rxFrequency))
            assertEquals(q, WsjtCbProtocol.readMessage(bytes + byteArrayOf(42)))
        }
    }

    @Test fun loggedAdifPreservesTheDesktopEnvelopeForTheExistingImporter() {
        for (schema in 2..3) {
            val packet = packets.getValue("$schema-12")
            val event = WsjtCbProtocol.readMessage(packet) as Message.LoggedAdif
            assertEquals(schema, event.header.schema)
            assertTrue(event.text.startsWith("\n<adif_ver:5>3.1.0\n<programid:7>WSJT-CB\n<EOH>\n"))
            assertTrue(event.text.endsWith(" <EOR>"))
            val contact = Adif.decode(event.text.toByteArray()).records.single().details
            assertEquals("26AT101", contact.peerCall)
            assertEquals("1AT106", contact.ownCall)
            assertEquals(27_265_000L, contact.dialHz)
            for (size in 23 until packet.size) reject(packet.copyOf(size))
            for (length in listOf(-1, 0, Int.MAX_VALUE)) reject(packet.clone().also { ByteBuffer.wrap(it).putInt(23, length) })
            reject(packet.clone().also { it[27] = -1 })
        }
    }

    @Test fun acceptsOnlyCompleteOptionalFieldsAndUnambiguousTimes() {
        val bytes = packets.getValue("3-5")
        val prefix = 98 // End of the name field, before the second QDateTime.
        val legacy = WsjtCbProtocol.readMessage(bytes.copyOf(prefix)) as Message.QsoLogged
        assertNull(legacy.timeOn)
        assertNull(legacy.myCall)
        for (size in 23 until prefix) reject(bytes.copyOf(size))
        for (size in prefix + 1 until prefix + 13) reject(bytes.copyOf(size))
        reject(bytes.copyOf(bytes.size - 1))
        reject(bytes.clone().also { ByteBuffer.wrap(it).putLong(23, Long.MIN_VALUE) })
        reject(bytes.clone().also { ByteBuffer.wrap(it).putInt(31, 86_400_000) })
        for (spec in listOf(0, 3, 99)) reject(bytes.clone().also { it[35] = spec.toByte() })
        val offset = bytes.copyOfRange(0, 35) + byteArrayOf(2, 0, 0, 14, 16) + bytes.copyOfRange(36, prefix)
        assertEquals(Instant.parse("2025-12-31T23:00:00.123Z"),
            (WsjtCbProtocol.readMessage(offset) as Message.QsoLogged).timeOff)
        reject(offset.copyOf(39))
    }

    private fun reject(bytes: ByteArray) {
        assertThrows(IllegalArgumentException::class.java) { WsjtCbProtocol.readMessage(bytes) }
    }
}
