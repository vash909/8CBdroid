package net.vash.ft8cbdroid.logbook

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import net.vash.ft8cbdroid.lan.LanViewModel
import net.vash.ft8cbdroid.protocol.DesktopContact
import net.vash.ft8cbdroid.protocol.LanState

@Composable
fun DesktopLogPanel(connection: LanState, lan: LanViewModel, log: LogbookState, model: LogbookViewModel, available: Boolean) {
    val peer = connection.peer ?: return
    val inbox = connection.inbox
    val source = "${peer.instanceId} · ${peer.address}:${peer.port}"
    Text("WSJT-CB LAN", style = MaterialTheme.typography.titleMedium)
    Text(source)
    if (inbox == null) {
        Text("Only select a trusted desktop. UDP is unauthenticated. New FT8 contacts require review before saving.")
        OutlinedButton({ lan.selectLogSource(peer, true) }) { Text("Select desktop for log") }
        return
    }
    OutlinedButton({ lan.selectLogSource(peer, false) }) { Text("Stop and discard previews") }
    Text("${inbox.contacts.size} previews · ${inbox.rejected} rejected · cleared on disconnect")
    if (inbox.dropped) Text("Showing only the latest 100 distinct events.")
    val before = log.snapshot
    val ready = available && log.workedAvailable && !log.busy
    var selected by remember(inbox, before) { mutableStateOf<DesktopContact?>(null) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
        items(inbox.contacts.asReversed()) { contact ->
            val saved = before.records.find { it.id == contact.record.id }
            val ambiguous = contact.needsReview(before, inbox)
            Column(Modifier.padding(vertical = 8.dp)) {
                ContactSummary(contact)
                when {
                    saved != null -> Text(if (saved == contact.record) "Already imported" else "Saved version kept · desktop data differs")
                    else -> {
                        if (ambiguous) Text("Possible duplicate or conflicting reports", color = MaterialTheme.colorScheme.error)
                        Button({ selected = contact }, enabled = ready) { Text("Review desktop QSO") }
                    }
                }
            }
        }
    }
    selected?.let { contact ->
        val ambiguous = contact.needsReview(before, inbox)
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("Import desktop QSO?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(source)
                    ContactSummary(contact)
                    Text("Check the station, UTC and frequency. The desktop does not verify the radio route.")
                    if (ambiguous) Text("A similar contact exists. Keep this as a separate contact only if correct. " +
                        "For conflicting versions of the same identity, only the first import is kept.")
                }
            },
            confirmButton = {
                Button({
                    if (lan.isCurrent(inbox)) model.importDesktop(before, contact.record, ambiguous)
                    selected = null
                }, enabled = ready) { Text(if (ambiguous) "Keep this version" else "Import contact") }
            },
            dismissButton = { TextButton({ selected = null }) { Text("Cancel") } })
    }
    HorizontalDivider()
}

@Composable
private fun ContactSummary(contact: DesktopContact) {
    val d = contact.record.details
    Text(contact.sources.joinToString(" + ") { it.label }, style = MaterialTheme.typography.labelLarge)
    Text("${d.ownCall} ${d.ownGrid} → ${d.peerCall} ${d.peerGrid}")
    Text("${Instant.ofEpochMilli(d.startedUtcMillis)} → ${Instant.ofEpochMilli(d.endedUtcMillis)}")
    Text("FT8 · ${mhz(d.dialHz)} MHz · sent ${d.sentReport ?: "—"} / received ${d.receivedReport ?: "—"}")
    contact.warnings.forEach { Text(it.message, style = MaterialTheme.typography.bodySmall) }
    if (d.notes.isNotBlank()) Text("Notes: ${d.notes}")
}
