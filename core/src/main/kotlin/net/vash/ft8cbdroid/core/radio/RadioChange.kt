package net.vash.ft8cbdroid.core.radio

import java.io.IOException
import net.vash.ft8cbdroid.core.WsjtCbFt8Profile

sealed interface RadioChange {
    val label: String
    fun target(before: RadioSnapshot): RadioSnapshot

    data class Dial(val hz: Long) : RadioChange {
        init { require(hz in WsjtCbFt8Profile.workingFrequenciesHz) }
        override val label get() = "$hz Hz"
        override fun target(before: RadioSnapshot) = before.copy(frequencyHz = hz)
    }

    enum class Mode : RadioChange {
        USB, LSB;
        override val label get() = name
        override fun target(before: RadioSnapshot) = before.copy(mode = name)
    }
}

enum class ChangeStatus { VERIFIED, STALE, MISMATCH }
data class RadioReadback(val status: ChangeStatus, val actual: RadioSnapshot)

/** Explicit model IDs in the pinned Hamlib catalog. No fallback by manufacturer. */
enum class TuningProtocol(private val address: Int = 0) {
    NEWCAT, KENWOOD, IC7100(0x88), IC7300(0x94), IC7610(0x98), IC705(0xa4);

    companion object {
        fun forModel(id: Int): TuningProtocol? = when (id) {
            1034, 1035, 1036, 1037, 1040, 1042, 1044, 1049 -> NEWCAT
            2014, 2028, 2031, 2037 -> KENWOOD
            3070 -> IC7100
            3073 -> IC7300
            3078 -> IC7610
            3085 -> IC705
            else -> null
        }
    }

    // Kenwood MD addresses the current receiver, which need not be VFO A.
    val changesMode get() = this != KENWOOD
    fun permits(change: RadioChange, before: RadioSnapshot) =
        !before.transmitting && (changesMode || change is RadioChange.Dial) && change.target(before) != before

    internal fun command(change: RadioChange, framing: ReadFraming): ByteArray {
        require(changesMode || change is RadioChange.Dial)
        val mode = if (change == RadioChange.Mode.USB) 2 else 1
        if (address == 0) {
            val text = when (change) {
                is RadioChange.Dial -> {
                    val width = if (this == KENWOOD) 11 else framing.digits.also { require(it in 8..9) }
                    "FA" + change.hz.toString().padStart(width, '0') + ";"
                }
                is RadioChange.Mode -> "MD0$mode;"
            }
            return text.toByteArray(Charsets.US_ASCII)
        }
        val payload = when (change) {
            is RadioChange.Dial -> {
                var hz = change.hz
                byteArrayOf(0x25, 0) + ByteArray(5) {
                    val pair = hz % 100
                    hz /= 100
                    ((pair / 10) * 16 + pair % 10).toByte()
                }
            }
            is RadioChange.Mode -> {
                require(framing.filter in 1..3)
                byteArrayOf(0x26, 0, (mode - 1).toByte(), 0, framing.filter.toByte())
            }
        }
        return byteArrayOf(-2, -2, address.toByte(), -32) + payload + 0xfd.toByte()
    }

    internal fun verifyAck(reply: ByteArray) {
        if (!reply.contentEquals(byteArrayOf(-2, -2, -32, address.toByte(), -5, -3)))
            throw IOException("Missing CI-V acknowledgement")
    }

    internal val requiresAck get() = address != 0
}

/** Capture framing only from the same preflight that the native reader validates. */
internal class ReadFraming(private val wire: RadioExchange) : RadioExchange {
    var digits = 0
        private set
    var filter = 0
        private set

    override fun query(command: ByteArray) = wire.query(command).also { reply ->
        if (command.contentEquals("FA;".toByteArray())) digits = reply.size - 3
        if (command.size == 7 && command[4] == 0x26.toByte() && reply.size == 10) filter = reply[8].toInt()
    }
}
