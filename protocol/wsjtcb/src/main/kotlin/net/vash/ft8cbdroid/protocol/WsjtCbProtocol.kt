package net.vash.ft8cbdroid.protocol

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.time.Instant

/** Qt-compatible UDP wire codec. Unknown types and trailing fields are ignored. */
object WsjtCbProtocol {
    const val MAGIC: Int = 0xadbccbda.toInt()
    const val MAX_SCHEMA = 3
    const val INITIAL_SCHEMA = 2
    const val HEARTBEAT_SECONDS = 15
    const val DEFAULT_LISTEN_PORT = 2237

    enum class Type(val wireValue: Int) {
        HEARTBEAT(0), STATUS(1), DECODE(2), CLEAR(3), REPLY(4), QSO_LOGGED(5),
        CLOSE(6), REPLAY(7), HALT_TX(8), FREE_TEXT(9), WSPR_DECODE(10), LOCATION(11),
        LOGGED_ADIF(12), HIGHLIGHT_CALLSIGN(13), SWITCH_CONFIGURATION(14), CONFIGURE(15),
        ANNOTATION_INFO(16);
    }

    data class Header(val schema: Int, val typeCode: Int, val instanceId: String?, val payloadOffset: Int) {
        val type: Type? get() = Type.entries.firstOrNull { it.wireValue == typeCode }
    }

    /** Unknown message types remain readable; optional trailing fields are left untouched. */
    fun readHeader(datagram: ByteArray): Header {
        require(datagram.size >= 16) { "Truncated WSJT-CB header" }
        val input = ByteBuffer.wrap(datagram).order(ByteOrder.BIG_ENDIAN)
        require(input.int == MAGIC) { "Invalid WSJT-CB magic" }
        val schema = input.int
        require(schema in INITIAL_SCHEMA..MAX_SCHEMA) { "Unsupported schema: $schema" }
        val type = input.int
        val length = input.int
        val id = if (length == -1) null else {
            require(length >= 0 && length <= input.remaining()) { "Invalid instance ID length" }
            val bytes = ByteArray(length)
            input.get(bytes)
            bytes.toString(Charsets.UTF_8)
        }
        return Header(schema, type, id, input.position())
    }

    /** A server reply uses the desktop instance ID discovered in its incoming datagram. */
    fun heartbeat(instanceId: String, schema: Int = INITIAL_SCHEMA): ByteArray =
        message(instanceId, schema, Type.HEARTBEAT) {
            writeInt(MAX_SCHEMA)
            writeUtf8("8CBdroid 0.1.0-dev")
            writeUtf8("lan-decodes")
        }

    fun replay(instanceId: String, schema: Int): ByteArray = message(instanceId, schema, Type.REPLAY)

    private fun message(
        instanceId: String,
        schema: Int,
        type: Type,
        payload: DataOutputStream.() -> Unit = {},
    ): ByteArray {
        require(schema in INITIAL_SCHEMA..MAX_SCHEMA)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(schema)
            output.writeInt(type.wireValue)
            output.writeUtf8(instanceId)
            output.payload()
        }
        return bytes.toByteArray()
    }

    private fun DataOutputStream.writeUtf8(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    sealed interface Message {
        val header: Header
        data class Heartbeat(
            override val header: Header,
            val maximumSchema: Int,
            val version: String,
            val revision: String,
        ) : Message
        data class Status(override val header: Header, val status: DesktopStatus) : Message
        data class Decode(override val header: Header, val decode: LanDecode) : Message
        data class QsoLogged(
            override val header: Header,
            val timeOff: Instant,
            val dxCall: String,
            val dxGrid: String?,
            val frequencyHz: Long,
            val mode: String,
            val reportSent: String?,
            val reportReceived: String?,
            val txPower: String?,
            val comments: String?,
            val name: String?,
            val timeOn: Instant?,
            val operatorCall: String?,
            val myCall: String?,
            val myGrid: String?,
            val exchangeSent: String?,
            val exchangeReceived: String?,
            val propagationMode: String?,
            val satellite: String?,
            val satelliteMode: String?,
            val rxFrequency: String?,
        ) : Message
        data class LoggedAdif(override val header: Header, val text: String) : Message
        data class Clear(override val header: Header) : Message
        data class Close(override val header: Header) : Message
        data class Unsupported(override val header: Header) : Message
    }

    fun readMessage(datagram: ByteArray): Message {
        val header = readHeader(datagram)
        val input = WireReader(ByteBuffer.wrap(datagram).order(ByteOrder.BIG_ENDIAN).apply {
            position(header.payloadOffset)
        })
        return when (header.type) {
            Type.HEARTBEAT -> {
                val maximum = if (input.remaining == 0) INITIAL_SCHEMA else {
                    input.uint32().also { require(it >= INITIAL_SCHEMA) }.coerceAtMost(MAX_SCHEMA.toLong()).toInt()
                }
                Message.Heartbeat(header, maximum, input.optionalString(), input.optionalString())
            }
            Type.STATUS -> Message.Status(header, DesktopStatus(
                dialFrequencyHz = input.frequency(),
                mode = input.string().orEmpty(),
                dxCall = input.string().orEmpty(),
                report = input.string().orEmpty(),
                txMode = input.string().orEmpty(),
                txEnabled = input.boolean(),
                transmitting = input.boolean(),
                decoding = input.boolean(),
            ))
            Type.DECODE -> Message.Decode(header, LanDecode(
                isNew = input.boolean(),
                utcMillisOfDay = input.time(),
                snr = input.int32(),
                deltaTimeSeconds = input.double(),
                deltaFrequencyHz = input.uint32(),
                mode = input.string().orEmpty(),
                message = input.string().orEmpty(),
                lowConfidence = input.optionalBoolean(),
                offAir = input.optionalBoolean(),
            ))
            Type.QSO_LOGGED -> input.qsoLogged(header)
            Type.LOGGED_ADIF -> Message.LoggedAdif(header, input.requiredText())
            Type.CLEAR -> Message.Clear(header)
            Type.CLOSE -> Message.Close(header)
            else -> Message.Unsupported(header)
        }
    }

    private class WireReader(private val input: ByteBuffer) {
        val remaining: Int get() = input.remaining()
        fun uint32(): Long {
            require(remaining >= 4) { "Truncated integer" }
            return input.int.toLong() and 0xffffffffL
        }
        fun frequency(): Long {
            require(remaining >= 8) { "Truncated frequency" }
            return input.long.also { require(it >= 0) { "Frequency exceeds supported range" } }
        }
        fun int32(): Int {
            require(remaining >= 4) { "Truncated signed integer" }
            return input.int
        }
        fun double(): Double {
            require(remaining >= 8) { "Truncated floating-point value" }
            return input.double.also { require(it.isFinite()) { "Non-finite delta time" } }
        }
        fun time(): Long? {
            val value = uint32()
            if (value == 0xffffffffL) return null // Invalid QTime sentinel, distinct from midnight.
            require(value < 86_400_000L) { "Invalid UTC time of day" }
            return value
        }
        fun boolean(): Boolean {
            require(remaining >= 1) { "Truncated boolean" }
            return when (input.get().toInt()) {
                0 -> false
                1 -> true
                else -> throw IllegalArgumentException("Invalid Qt boolean")
            }
        }
        fun string(strict: Boolean = false): String? {
            val length = uint32()
            if (length == 0xffffffffL) return null
            require(length <= remaining.toLong()) { "Invalid string length" }
            val bytes = ByteArray(length.toInt()).also(input::get)
            if (!strict) return bytes.toString(Charsets.UTF_8)
            return try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (error: CharacterCodingException) {
                throw IllegalArgumentException("Invalid UTF-8 field", error)
            }
        }
        fun requiredText(): String = requireNotNull(string(strict = true)).also {
            require(it.isNotBlank()) { "Missing desktop log field" }
        }

        // Both Qt_5_2 and Qt_5_4 serialize Julian day, milliseconds of day and time spec.
        private fun dateTime(): Instant {
            require(remaining >= 13) { "Truncated QDateTime" }
            val day = input.long
            require(day in 1_721_426L..5_373_484L) { "Date outside years 1–9999" }
            val millis = requireNotNull(time()) { "Missing log time" }
            val offsetSeconds = when (input.get().toInt()) {
                1 -> 0 // UTC
                2 -> int32().also { require(it in -50_400..50_400) { "Invalid UTC offset" } }
                else -> throw IllegalArgumentException("Expected UTC or a fixed UTC offset")
            }
            return Instant.ofEpochMilli((day - 2_440_588L) * 86_400_000L + millis - offsetSeconds * 1000L)
        }

        private fun trailingText(): String? = if (remaining == 0) null else string(strict = true)

        fun qsoLogged(header: Header): Message.QsoLogged {
            val off = dateTime()
            return Message.QsoLogged(
                header = header, timeOff = off, dxCall = requiredText(), dxGrid = string(strict = true),
                frequencyHz = frequency().also { require(it > 0) }, mode = requiredText(),
                reportSent = string(strict = true), reportReceived = string(strict = true), txPower = string(strict = true),
                comments = string(strict = true), name = string(strict = true),
                timeOn = if (remaining == 0) null else dateTime().also { require(it <= off) },
                operatorCall = trailingText(), myCall = trailingText(), myGrid = trailingText(),
                exchangeSent = trailingText(), exchangeReceived = trailingText(),
                propagationMode = trailingText(), satellite = trailingText(),
                satelliteMode = trailingText(), rxFrequency = trailingText(),
            )
        }

        fun optionalString(): String = if (remaining == 0) "" else string().orEmpty()
        fun optionalBoolean(): Boolean = if (remaining == 0) false else boolean()
    }
}

/** Phone listens here; the desktop sends to the phone and uses an ephemeral source port. */
data class LanSettings(
    val listenPort: Int = WsjtCbProtocol.DEFAULT_LISTEN_PORT,
    val expectedDesktopAddress: String = "",
) {
    init {
        require(listenPort in 1..65535) { "Port must be between 1 and 65535" }
        require(isDesktopAddressValid(expectedDesktopAddress)) { "Enter a valid desktop IPv4 address" }
    }

    companion object {
        fun isDesktopAddressValid(address: String): Boolean = address.isEmpty() ||
            (address.split('.').size == 4 && address.split('.').all { part ->
                part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } &&
                    part.toInt() in 0..255
            })
    }
}

interface WsjtCbBridge : java.io.Closeable {
    val state: kotlinx.coroutines.flow.StateFlow<LanState>
    suspend fun listen(settings: LanSettings): net.vash.ft8cbdroid.core.BackendResult
    suspend fun stop()
    suspend fun requestReplay(): net.vash.ft8cbdroid.core.BackendResult
    fun clearDecodes()
    fun selectLogSource(peer: DesktopPeer, enabled: Boolean)
}
