package net.vash.ft8cbdroid.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.vash.ft8cbdroid.core.chat.*

fun reportIntent(report: ChatReport): Intent {
    val target = "mailto:${ChatReport.ADDRESS}?subject=${Uri.encode(report.subject)}&body=${Uri.encode(report.body)}"
    return Intent(Intent.ACTION_SENDTO, Uri.parse(target))
}

fun openReport(context: Context, report: ChatReport): Boolean = try {
    context.startActivity(reportIntent(report))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

@Composable
fun ChatSafetyControls(state: ChatState, model: ChatViewModel) {
    var rules by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    val prefs = state.preferences
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ rules = true }) { Text(if (prefs?.accepted == true) "Chat rules" else "Review chat rules") }
        TextButton({ manage = true }) { Text("Muted & blocked") }
    }
    state.storageError?.let {
        Text(it, color = MaterialTheme.colorScheme.error)
        TextButton(model::reloadPreferences, enabled = !state.saving) { Text("Reload preferences") }
    }
    if (rules) AlertDialog(
        onDismissRequest = { rules = false },
        title = { Text("Channel rules") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Keep #xzgroup respectful and on topic. No harassment, threats, hate, sexual content, exploitation, impersonation, scams, spam or illegal content.")
                Text("Never post someone else's personal details. Use the message menu to block or report abuse. Moderators may remove users or ban them.")
                Text("Your nickname and posts are public. The network sees your IP address. Participants and servers may keep copies. Chat does not share audio, location or logbook entries.")
                Text("Reports go to ${ChatReport.ADDRESS} through your email app. Review before sending. Your email address will be visible to the moderator.")
            }
        },
        confirmButton = {
            if (prefs?.accepted != true) Button({ model.acceptRules(); rules = false }, enabled = prefs != null && !state.saving) {
                Text("Accept rules")
            }
        },
        dismissButton = { TextButton({ rules = false }) { Text("Close") } },
    )
    if (manage) AlertDialog(
        onDismissRequest = { manage = false },
        title = { Text("Muted & blocked") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Mute lasts for this session. Blocks stay on this device. Both apply to the IRC nickname, which can change or be reused.")
                if (state.muted.isEmpty() && prefs?.blocked.isNullOrEmpty()) Text("No hidden nicknames.")
                for (nick in state.muted.sorted()) TextButton({ model.mute(nick, false) }) { Text("Unmute $nick") }
                for (nick in prefs?.blocked.orEmpty().sorted()) TextButton({ model.block(nick, false) }, enabled = !state.saving) {
                    Text("Unblock $nick")
                }
                state.storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ manage = false }) { Text("Close") } },
    )
}

@Composable
fun MessageActions(line: ChatLine, model: ChatViewModel, saving: Boolean, composeEmail: (ChatReport) -> Boolean, close: () -> Unit) {
    var includeText by remember(line) { mutableStateOf<Boolean?>(null) }
    var reason by remember(line) { mutableStateOf<ReportReason?>(null) }
    var unavailable by remember(line) { mutableStateOf(false) }
    val report = reason?.let { ChatReport(line, includeText == true, it) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(when {
            report != null -> "Review report"
            includeText == true -> "Report message"
            includeText == false -> "Report user"
            else -> "Message actions"
        }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (report != null) {
                    SelectionContainer {
                        Column {
                            Text(ChatReport.ADDRESS)
                            Text(report.body)
                        }
                    }
                    Text("Your email address will be visible. Check the email and send it yourself. Nothing is posted to chat.")
                    Text("Moderators may escalate network abuse to Azzurra staff. Reports are deleted within 30 days of closure.")
                    if (unavailable) Text("No email app available. Copy the report above and email it to the moderator.", color = MaterialTheme.colorScheme.error)
                } else {
                    Text("IRC nickname  ${line.nick}")
                    if (includeText == null) {
                        TextButton({ includeText = true }) { Text("Report message") }
                        TextButton({ includeText = false }) { Text("Report user") }
                        TextButton({ model.mute(line.nick, true); close() }) { Text("Mute for this session") }
                        TextButton({ model.block(line.nick, true); close() }, enabled = !saving) {
                            Text("Block on this device")
                        }
                        Text("Hiding this nickname removes its messages from your screen only.")
                    } else {
                        Text(if (includeText == true) "Include this message and nickname." else "Include the nickname without the message.")
                        ReportReason.entries.forEach { option ->
                            TextButton({ reason = option }) { Text(option.label) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (report != null) Button({ if (composeEmail(report)) close() else unavailable = true }) { Text("Open email") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}
