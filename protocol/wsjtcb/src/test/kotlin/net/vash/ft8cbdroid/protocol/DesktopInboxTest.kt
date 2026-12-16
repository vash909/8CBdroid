package net.vash.ft8cbdroid.protocol

import net.vash.ft8cbdroid.core.logbook.*
import net.vash.ft8cbdroid.protocol.WsjtCbProtocol.Message
import org.junit.Assert.*
import org.junit.Test

class DesktopInboxTest {
    private val qso = WsjtCbProtocol.readMessage(DesktopFixtures.logPackets.getValue("2-5")) as Message.QsoLogged
    private val adif = WsjtCbProtocol.readMessage(DesktopFixtures.logPackets.getValue("3-12")) as Message.LoggedAdif

    @Test fun retransmissionsAndComplementaryPacketsGiveOneContactInEitherOrder() {
        val richer = adif.copy(text = adif.text.replace("<EOR>", "<GRIDSQUARE:4>IO91<EOR>"))
        val inbox = DesktopInbox().append(qso).append(richer)
        assertSame(inbox, inbox.append(qso).append(richer))
        val row = inbox.contacts.single()
        assertEquals(row, DesktopInbox().append(richer).append(qso).contacts.single())
        assertEquals(2, row.sources.size)
        assertEquals("IO91", row.record.details.peerGrid)
        assertEquals("café", row.record.details.notes)
        assertEquals(-7, row.record.details.sentReport)
        assertEquals(qso.timeOff.toEpochMilli(), row.record.details.endedUtcMillis)
        assertFalse(row.needsReview(QsoLogSnapshot(), inbox))
    }

    @Test fun replayAfterLocalEditsAndBackupCannotOverwriteOrAddAnotherContact() {
        val original = DesktopInbox().append(qso).contacts.single().record
        val edited = original.copy(version = 2, details = original.details.copy(notes = "Local", dialHz = 27_270_000))
        val restored = LogBackup.decode(LogBackup.encode(QsoLogSnapshot(listOf(edited))))
        val replay = DesktopInbox().append(adif).contacts.single().record
        assertEquals(original.id, replay.id)
        val command = LogMergeCommand(restored, QsoLogSnapshot(listOf(replay)), setOf(replay.id))
        assertThrows(IllegalArgumentException::class.java) { mergeLog(command, restored) }
        assertEquals(edited, restored.records.single())
        val imported = Adif.decode(Adif.encode(listOf(original), AdifBandPolicy.WSJT_CB_11M))
        assertEquals(LogEntryStatus.DUPLICATE, logMergeRows(QsoLogSnapshot(imported.records), command.incoming).single().status)
    }

    @Test fun disagreeingFieldsAndNearbyLocalEntriesRequireReview() {
        val conflict = adif.copy(text = adif.text.replace("<EOR>", "<RST_SENT:3>-11<EOR>"))
        val inbox = DesktopInbox().append(conflict).append(qso)
        assertEquals(2, inbox.contacts.size)
        assertTrue(inbox.contacts.all { it.needsReview(QsoLogSnapshot(), inbox) })
        val single = DesktopInbox().append(qso)
        val row = single.contacts.single()
        val nearby = row.record.copy(id = "local", details = row.record.details.copy(dialHz = 27_266_000))
        assertTrue(row.needsReview(QsoLogSnapshot(listOf(nearby)), single))
        assertTrue(row.needsReview(QsoLogSnapshot(pending = listOf(QsoCompletion("pending", nearby.details, 900))), single))
    }

    @Test fun incompleteOrInvalidEventsFailClosedAndHistoryIsBounded() {
        var inbox = DesktopInbox()
        for (invalid in listOf(qso.copy(myCall = null), qso.copy(mode = "FT4"), qso.copy(timeOn = null),
            qso.copy(reportReceived = "nil"), adif.copy(text = "bad"), adif.copy(text = adif.text + adif.text.substringAfter("<EOH>"))))
            inbox = inbox.append(invalid)
        assertEquals(6, inbox.rejected)
        assertTrue(inbox.contacts.isEmpty())
        repeat(101) { inbox = inbox.append(qso.copy(frequencyHz = qso.frequencyHz + it)) }
        assertTrue(inbox.dropped)
        assertEquals(100, inbox.contacts.size)
    }
}
