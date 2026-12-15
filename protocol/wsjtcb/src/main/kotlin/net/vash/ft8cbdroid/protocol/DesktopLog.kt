package net.vash.ft8cbdroid.protocol

import java.util.UUID
import net.vash.ft8cbdroid.core.logbook.*
import net.vash.ft8cbdroid.protocol.WsjtCbProtocol.Message

enum class DesktopEvent(val label: String) { QSO("QSO Logged"), ADIF("Logged ADIF") }

data class DesktopContact(val record: QsoRecord, val sources: Set<DesktopEvent>, val warnings: List<AdifIssue> = emptyList()) {
    /** One identity per station pair, start second and frequency, independent of packet order and UDP port. */
    fun needsReview(log: QsoLogSnapshot, inbox: DesktopInbox): Boolean {
        fun near(other: QsoDetails): Boolean {
            val d = record.details
            return other.ownCall == d.ownCall && other.peerCall == d.peerCall &&
                kotlin.math.abs(other.startedUtcMillis / 1000 - d.startedUtcMillis / 1000) <= 60
        }
        return inbox.contacts.any { it != this && near(it.record.details) } ||
            log.records.any { near(it.details) } || log.pending.any { near(it.details) }
    }

    internal fun combine(other: DesktopContact): DesktopContact? {
        if (record.id != other.record.id) return null
        if (record == other.record) return DesktopContact(record, sources + other.sources)
        if (sources.intersect(other.sources).isNotEmpty()) return null
        val q = if (DesktopEvent.QSO in sources) record else other.record
        val a = if (DesktopEvent.ADIF in sources) record.details else other.record.details
        val d = q.details
        fun clash(x: String, y: String) = x.isNotEmpty() && y.isNotEmpty() && x != y
        if (clash(d.ownGrid, a.ownGrid) || clash(d.peerGrid, a.peerGrid) || clash(d.notes, a.notes) ||
            d.sentReport != null && a.sentReport != null && d.sentReport != a.sentReport ||
            d.receivedReport != null && a.receivedReport != null && d.receivedReport != a.receivedReport ||
            a.endedUtcMillis / 1000 != d.endedUtcMillis / 1000 &&
            (if (DesktopEvent.ADIF in sources) warnings else other.warnings).none { it.endInferred }) return null
        return DesktopContact(q.copy(details = d.copy(
            ownGrid = d.ownGrid.ifEmpty { a.ownGrid }, peerGrid = d.peerGrid.ifEmpty { a.peerGrid },
            sentReport = d.sentReport ?: a.sentReport, receivedReport = d.receivedReport ?: a.receivedReport,
            notes = d.notes.ifEmpty { a.notes })), sources + other.sources)
    }

}

/** Session-only raw variants keep retransmissions idempotent even after two complementary packets combine. */
class DesktopInbox private constructor(private val events: List<DesktopContact>, val rejected: Int, val dropped: Boolean) {
    constructor() : this(emptyList(), 0, false)
    val contacts: List<DesktopContact> = events.groupBy { it.record.id }.values.flatMap { variants ->
        // Never pick a winner when the desktop reports multiple versions of one contact.
        val combined = if (variants.size == 2) variants.first().combine(variants.last()) else null
        if (combined == null) variants else listOf(combined)
    }

    internal fun append(message: Message): DesktopInbox {
        val event = try { contact(message) } catch (_: Exception) {
            return DesktopInbox(events, rejected + 1, dropped)
        }
        if (event in events) return this
        return DesktopInbox((events + event).takeLast(100), rejected, dropped || events.size >= 100)
    }

    private fun contact(message: Message): DesktopContact {
        fun report(value: String?) = value?.trim()?.takeIf { it.isNotEmpty() }?.toInt()
        var warnings = emptyList<AdifIssue>()
        val (details, source) = when (message) {
            is Message.QsoLogged -> {
                require(message.mode.equals("FT8", true))
                QsoDetails(requireNotNull(message.myCall), message.dxCall, requireNotNull(message.timeOn).toEpochMilli(),
                    message.timeOff.toEpochMilli(), message.myGrid.orEmpty(), message.dxGrid.orEmpty(), message.frequencyHz,
                    report(message.reportSent), report(message.reportReceived), message.comments.orEmpty()).normalized() to DesktopEvent.QSO
            }
            is Message.LoggedAdif -> {
                val parsed = Adif.decode(message.text.toByteArray())
                require(parsed.issues.isEmpty())
                warnings = parsed.warnings
                parsed.records.single().details to DesktopEvent.ADIF
            }
            else -> error("Expected a desktop log event.")
        }
        val base = QsoRecord("preview", null, 1, QsoOrigin.WSJT_CB_LAN, details, timeBasis = QsoTimeBasis.IMPORTED_UTC)
        base.validate()
        val id = "lan-" + UUID.nameUUIDFromBytes(base.duplicateKey().toByteArray())
        return DesktopContact(base.copy(id = id), setOf(source), warnings)
    }
}
