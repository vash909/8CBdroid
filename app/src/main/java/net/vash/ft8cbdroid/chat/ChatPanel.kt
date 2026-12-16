package net.vash.ft8cbdroid.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import net.vash.ft8cbdroid.core.chat.ChatLine
import net.vash.ft8cbdroid.core.chat.ChatReport
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import net.vash.ft8cbdroid.core.chat.OperatorChat
import net.vash.ft8cbdroid.ui.RadioColors

@Composable
fun ChatPanel(state: ChatState, model: ChatViewModel, station: () -> Unit,
    reportHandler: ((ChatReport) -> Boolean)? = null) {
    val context = LocalContext.current
    val offline = state.phase == ChatPhase.OFFLINE
    val online = state.phase == ChatPhase.ONLINE
    var selected by remember(state.call, offline) { mutableStateOf<ChatLine?>(null) }
    selected?.let { line ->
        MessageActions(line, model, state.saving, reportHandler ?: { openReport(context, it) }) { selected = null }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(OperatorChat.CHANNEL, style = MaterialTheme.typography.titleLarge)
                    Text(when (state.phase) {
                        ChatPhase.OFFLINE -> "Disconnected"
                        ChatPhase.CONNECTING -> if (state.retry == 0) "Connecting…" else "Reconnecting…"
                        ChatPhase.RETRY_WAIT -> "Retry ${state.retry}/${ChatViewModel.retrySeconds.size} in ${ChatViewModel.retrySeconds[state.retry - 1]} s"
                        ChatPhase.ONLINE -> "Connected"
                    }, color = if (online) RadioColors.olive else RadioColors.muted)
                }
                if (!offline) OutlinedButton(model::disconnect) { Text("Disconnect") }
            }
            Text("${OperatorChat.HOST} · TLS ${OperatorChat.PORT}", style = MaterialTheme.typography.bodySmall)
            if (state.call == null) {
                Text("Save a valid callsign and locator in Station to connect.")
                Button(station) { Text("Open Station") }
                return@Column
            }
            Text("${state.call}  ·  IRC ${state.nickname}", fontFamily = FontFamily.Monospace, color = RadioColors.gold)
            ChatSafetyControls(state, model)
            state.notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (offline) {
                Text("Your saved callsign identifies you in this public channel. A nickname does not verify who is behind it.")
                Text("Azzurra sees your IP address. Other users can see your nickname and messages. The network or participants may keep logs.")
                Text("Disconnecting clears this chat on your phone. Network support: irc@azzurra.chat", style = MaterialTheme.typography.bodySmall)
                Button(model::connect, Modifier.fillMaxWidth(), enabled = state.preferences?.accepted == true) { Text("Connect") }
            } else if (online || state.retry > 0) {
                if (!online) LinearProgressIndicator(Modifier.fillMaxWidth())
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxWidth().height((height - 332.dp).coerceAtLeast(120.dp)),
                    reverseLayout = true, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)) {
                    if (state.messages.isEmpty()) item { Text("No messages this session.", color = RadioColors.muted) }
                    items(state.messages.asReversed()) { entry ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(OperatorChat.displayName(entry.nick), Modifier.weight(1f), fontFamily = FontFamily.Monospace,
                                    color = if (entry.nick == state.nickname) RadioColors.gold else RadioColors.olive)
                                if (entry.nick != state.nickname) IconButton(onClick = { selected = entry },
                                    modifier = Modifier.semantics { contentDescription = "Actions for ${entry.nick}" }) {
                                    Text("•••", style = MaterialTheme.typography.titleMedium)
                                }
                            }
                            Text(entry.text)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(state.draft, model::edit, Modifier.weight(1f), singleLine = true, enabled = online,
                        label = { Text("Message") }, isError = online && state.draft.isNotBlank() && !state.canSend)
                    Button(model::send, enabled = state.canSend) { Text("Send") }
                }
                if (online && state.draft.isNotBlank() && !state.canSend)
                    Text("Use plain text up to ${OperatorChat.MAX_BYTES} UTF-8 bytes. Commands and line breaks are blocked.")
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}
