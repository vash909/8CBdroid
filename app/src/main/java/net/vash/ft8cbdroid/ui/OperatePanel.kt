package net.vash.ft8cbdroid.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.vash.ft8cbdroid.audio.*
import net.vash.ft8cbdroid.operate.*
import net.vash.ft8cbdroid.core.CbCallsign
import net.vash.ft8cbdroid.core.context.*
import net.vash.ft8cbdroid.core.message.ManualPeer
import net.vash.ft8cbdroid.core.message.manualPeer
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.core.message.UnpackResult
import net.vash.ft8cbdroid.core.recording.RecordedDecodeFlag
import kotlin.math.roundToInt
import net.vash.ft8cbdroid.lan.LanUiState
import net.vash.ft8cbdroid.protocol.LanPhase
import net.vash.ft8cbdroid.settings.StationSettingsUiState
import net.vash.ft8cbdroid.time.TimeUiState
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val utcTime = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC)

data class ActivityMessage(val time: String, val message: String, val signal: String, val offset: Int,
    val detail: String, val peer: ManualPeer? = null, val context: CbActivityContext = CbActivityContext(),
    val localDecode: LiveDecodeRow? = null)

/** Display selection only; the decoder still searches its complete audio passband. */
fun isOnRxFrequency(offset: Int, rxHz: Int): Boolean = kotlin.math.abs(offset.toLong() - rxHz.toLong()) <= 25L

/** Local estimates and desktop reports keep their source and confidence labels. */
fun activityMessages(source: OperatingSource, capture: CaptureUiState, lan: LanUiState, ownCall: String = ""): List<ActivityMessage> =
    if (source == OperatingSource.LOCAL) capture.live.rows.map { row ->
        ActivityMessage(utcTime.format(row.decode.slotStartUtc), when (val text = row.decode.message) {
            is UnpackResult.Decoded -> text.message.text
            is UnpackResult.Unsupported -> "Unsupported: ${text.reason}"
        }, row.decode.frame.estimatedSnrDb?.let { String.format(Locale.ROOT, "%+.0f", it) } ?: "—",
            row.decode.frame.audioFrequencyHz.roundToInt(), buildList {
                add("Local audio · estimated SNR · DT ${String.format(Locale.ROOT, "%+.2f", row.decode.deltaTimeSeconds)} s")
                if (RecordedDecodeFlag.UNKNOWN_HASH in row.decode.flags) add("Unknown hash")
                if (RecordedDecodeFlag.AMBIGUOUS_HASH in row.decode.flags) add("Ambiguous hash")
            }.joinToString(" · "), manualPeer(row, ownCall),
            (row.decode.message as? UnpackResult.Decoded)?.message?.let(CbOperatingContext::fromMessage) ?: CbActivityContext(), row)
    } else lan.connection.decodes.asReversed().map { row ->
        val time = row.utcMillisOfDay?.let { String.format(Locale.ROOT, "%02d:%02d:%02d", it / 3_600_000, it / 60_000 % 60, it / 1000 % 60) } ?: "—"
        ActivityMessage(time, row.message.ifEmpty { "(empty message)" }, String.format(Locale.ROOT, "%+d", row.snr),
            row.deltaFrequencyHz.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
            listOfNotNull(if (row.isNew) "Desktop · live · ${row.mode}" else "Desktop · replay · ${row.mode}", if (row.offAir) "Off air" else null,
                if (row.lowConfidence) "Low confidence" else null).joinToString(" · "),
            context = CbOperatingContext.fromDesktopText(row.message))
    }

@Composable
fun OperatePanel(station: StationSettingsUiState, source: OperatingSource, capture: CaptureUiState,
    lan: LanUiState, time: TimeUiState, onDestination: (AppDestination) -> Unit,
    onReceive: () -> Unit, onMonitor: () -> Unit, onStop: () -> Unit,
    onView: (SpectrumView) -> Unit, spectrum: @Composable () -> Unit,
    profileName: String? = null, referenceFrequencyHz: Long = 27_265_000L, profileReady: Boolean = true,
    manual: ManualOperatingState = ManualOperatingState(), manualActions: ManualActions = ManualActions(),
    workedCalls: Set<String> = emptySet(), workedAvailable: Boolean = false, pendingQsos: Int = 0) {
    var sent by rememberSaveable { mutableStateOf(false) }
    var filterName by rememberSaveable { mutableStateOf(ActivityFilter.ALL.name) }
    var detail by remember { mutableStateOf<ActivityMessage?>(null) }
    LaunchedEffect(source) { detail = null }
    val filter = ActivityFilter.entries.firstOrNull { it.name == filterName } ?: ActivityFilter.ALL
    val receiving = if (source == OperatingSource.LOCAL) capture.phase != CapturePhase.IDLE || capture.awaitingPermission else lan.active || lan.busy
    val rows = remember(source, capture.live.rows, lan.connection.decodes, station.saved?.callsign) { activityMessages(source, capture, lan, station.saved?.callsign.orEmpty()) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stackHeader = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.25f
        val small = stackHeader || source == OperatingSource.LOCAL || maxHeight < 740.dp || LocalDensity.current.fontScale > 1.2f || capture.error != null || lan.error != null
        Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().weight(1f).then(if (small) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { onDestination(AppDestination.PROFILES) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) {
                    Text(if (profileReady) "Profile: ${profileName ?: "Default"}" else "Profiles need attention · open settings",
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { onDestination(AppDestination.LOGBOOK) }) {
                    Text(if (pendingQsos > 0) "Logbook · $pendingQsos pending" else "Logbook")
                }
            }
            if (source == OperatingSource.LOCAL) {
                Text(routeSummary(source, capture, manual), style = MaterialTheme.typography.bodySmall, color = RadioColors.olive)
                if (time.refreshWarning != null || !time.periodCorrected) {
                    TextButton(onClick = { onDestination(AppDestination.TIME) },
                        modifier = Modifier.semantics { contentDescription = "Time synchronization warning: ${time.refreshWarning ?: time.clockLabel()}" }) {
                        Text(time.clockLabel(), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            @Composable
            fun dialInfo(modifier: Modifier) {
                Column(modifier) {
                    Text("8CBdroid", style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace, color = RadioColors.gold)
                    val dial = if (source == OperatingSource.LOCAL) String.format(Locale.ROOT, "%.3f", referenceFrequencyHz / 1_000_000.0) else lan.connection.status?.let {
                        String.format(Locale.ROOT, "%.3f", it.dialFrequencyHz / 1_000_000.0)
                    } ?: "—"
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(dial, fontSize = 28.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
                        Text("MHz / ${if (source == OperatingSource.LOCAL) "FT8" else lan.connection.status?.mode?.ifBlank { "—" } ?: "—"}",
                            Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = RadioColors.muted)
                    }
                    Text(if (source == OperatingSource.LOCAL) "PROFILE REFERENCE DIAL" else "DESKTOP DIAL · READ ONLY",
                        style = MaterialTheme.typography.labelSmall, color = RadioColors.muted)
                }
            }
            @Composable
            fun stationInfo() {
                Column(horizontalAlignment = if (stackHeader) Alignment.Start else Alignment.End) {
                    TextButton(onClick = { onDestination(AppDestination.STATION) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(station.saved?.callsign?.takeIf { it.isNotBlank() } ?: "Set station")
                        station.saved?.grid?.takeIf { it.isNotBlank() }?.let { Text(" / $it", color = RadioColors.muted, style = MaterialTheme.typography.labelSmall) }
                    }
                    Text(if (!receiving) "RX IDLE" else if (source == OperatingSource.LAN) {
                        if (lan.connection.status?.transmitting == true) "DESKTOP TX"
                        else if (lan.connection.phase == LanPhase.CONNECTED) "LAN CONNECTED" else "LISTENING"
                    } else if (capture.decodeLive) "RECEIVING" else "MONITORING",
                        style = MaterialTheme.typography.labelMedium, color = if (receiving) RadioColors.olive else RadioColors.muted)
                    if (source == OperatingSource.LOCAL && manual.autoSequence.calling &&
                        (manual.autoSequence.active || manual.autoSequence.cqTransmissions > 0))
                        Text("CQ ${manual.autoSequence.cqTransmissions}/20", style = MaterialTheme.typography.labelSmall, color = RadioColors.olive)
                }
            }
            if (stackHeader) {
                dialInfo(Modifier.fillMaxWidth())
                stationInfo()
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                dialInfo(Modifier.weight(1f))
                stationInfo()
            }
            Surface(shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, RadioColors.line)) {
                Box(Modifier.padding(6.dp)) {
                    if (source == OperatingSource.LOCAL) spectrum() else Box(Modifier.fillMaxWidth().height(108.dp), contentAlignment = Alignment.Center) {
                        Text("LAN carries messages, not waterfall audio.", style = MaterialTheme.typography.bodySmall, color = RadioColors.muted)
                    }
                    TextButton(onClick = { onDestination(if (source == OperatingSource.LOCAL) AppDestination.CAPTURE else AppDestination.LAN) },
                        modifier = Modifier.align(Alignment.TopEnd).background(RadioColors.background.copy(alpha = .9f), MaterialTheme.shapes.small),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Text(if (source == OperatingSource.LOCAL) "Expand ↗" else "Connection ↗", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (CbCallsign.isValid(manual.peer) && source == OperatingSource.LOCAL) {
                val division = CbCountries.lookup(manual.peer)
                Text("Peer country: CB ${division?.prefix ?: "—"} · ${division?.countryName ?: "Country unknown"}",
                    style = MaterialTheme.typography.labelSmall, color = RadioColors.muted)
            }
            ActivityLog(rows, sent, { sent = it }, source,
                if (small) Modifier.fillMaxWidth().height(420.dp) else Modifier.fillMaxWidth().weight(1f), onView, capture.spectrumView,
                manual.sent.map { entry -> ActivityMessage(utcTime.format(java.time.Instant.ofEpochMilli(entry.utcMillis)), entry.text,
                    "—", entry.frequencyHz.roundToInt(), "${entry.route.label} · RF unconfirmed · reference dial ${entry.referenceDialHz} Hz") },
                { detail = it }, manualActions.selectPeer, filter, { filterName = it.name }, station.saved?.callsign.orEmpty(), workedCalls, workedAvailable,
                manualActions.answerDecode, !manual.busy && !manual.autoSequence.active)
            (if (source == OperatingSource.LOCAL) capture.error else lan.error ?: lan.connection.error)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OffsetField("RX Hz", capture.spectrumView.rxHz, source == OperatingSource.LOCAL, Modifier.weight(1f)) {
                    onView(capture.spectrumView.copy(cursor = OffsetCursor.RX).select(it.toFloat()))
                }
                OutlinedTextField(value = if (source == OperatingSource.LOCAL) manual.frequency else "—", onValueChange = manualActions.frequency,
                    label = { Text("TX Hz") }, singleLine = true, enabled = source == OperatingSource.LOCAL,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                Surface(color = RadioColors.panel, shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, RadioColors.line)) {
                    Text(if (source == OperatingSource.LAN) "LOCAL TX OFF" else if (manual.busy) when (manual.phase) {
                        ManualPhase.CALIBRATING -> "CALIBRATING"
                        ManualPhase.GENERATING -> "ENCODING"
                        ManualPhase.WAITING -> "TX QUEUED"
                        ManualPhase.PLAYING -> "TX AUDIO"
                        ManualPhase.TONE -> "TEST TONE"
                        ManualPhase.TIME_SYNC -> "TIME SYNC"
                        else -> "CLEANUP"
                    } else if (manual.armed) "TX ARMED" else "TX OFF", Modifier.padding(10.dp), style = MaterialTheme.typography.labelMedium, color = RadioColors.muted)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = onReceive, enabled = profileReady && !receiving && if (source == OperatingSource.LOCAL) capture.canStart else lan.canStart,
                    modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Start RX") }
                OutlinedButton(onClick = onStop, enabled = receiving || manual.busy || manual.armed, modifier = Modifier.weight(.7f), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Stop") }
                OutlinedButton(onClick = manualActions.enable, enabled = source == OperatingSource.LOCAL && !manual.busy && (manual.armed || manual.canArm), modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) { Text(if (manual.armed) "Disable TX" else "Enable TX") }
            }
            if (source == OperatingSource.LOCAL) {
                manual.queuedUtcMillis?.let { Text("Queued UTC: ${java.time.Instant.ofEpochMilli(it)}", style = MaterialTheme.typography.bodySmall) }
                manual.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                manual.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (manual.route.cat) Text("CAT PTT · ${manual.referenceDialHz} Hz · Send and AutoSeq key the radio",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                Button(onClick = manualActions.send, enabled = manual.armed && !manual.busy, modifier = Modifier.fillMaxWidth()) { Text("Send one slot") }
                TextButton(onClick = onMonitor, enabled = profileReady && !receiving && capture.canStart) { Text("Monitor") }
                ManualOperatingPanel(manual, manualActions)
            } else Text("Local audio TX is disabled in LAN mode.", style = MaterialTheme.typography.bodySmall)
            // The correction remains explicit; this summary never implies system-clock synchronization.
            Text(time.sourceDescription, style = MaterialTheme.typography.labelSmall, color = RadioColors.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Ft8PeriodStrip(time)
        }
    }
    detail?.let { row ->
        AlertDialog(onDismissRequest = { detail = null }, title = { Text("Message details") }, text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.message, fontFamily = FontFamily.Monospace)
                Text("UTC ${row.time} · ${row.signal} dB · ${row.offset} Hz")
                Text(row.detail)
                if (!sent) countryLabel(row.context).takeIf { it.isNotEmpty() }?.let { Text(it) }
            }
        }, confirmButton = { TextButton(onClick = { detail = null }) { Text("Close") } }, dismissButton = {
            if (!sent && source == OperatingSource.LOCAL) Row {
                TextButton(onClick = {
                    onView(capture.spectrumView.copy(cursor = OffsetCursor.RX).select(row.offset.toFloat())); detail = null
                }) { Text("→ RX") }
                row.peer?.let { peer -> TextButton(onClick = { manualActions.selectPeer(peer); detail = null }) { Text("Use peer") } }
            }
        })
    }
}

@Composable
private fun OffsetField(label: String, value: Int, enabled: Boolean, modifier: Modifier, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(value = if (enabled) text else "—", onValueChange = { next ->
        if (next.length <= 4 && next.all { it in '0'..'9' }) { text = next; audioOffset(next)?.let(onValue) }
    }, label = { Text(label) }, enabled = enabled, isError = enabled && audioOffset(text) == null, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActivityLog(rows: List<ActivityMessage>, sent: Boolean, onSent: (Boolean) -> Unit,
    source: OperatingSource, modifier: Modifier, onView: (SpectrumView) -> Unit, view: SpectrumView, sentRows: List<ActivityMessage> = emptyList(), onOpen: (ActivityMessage) -> Unit = {}, onPeer: (ManualPeer) -> Unit = {},
    filter: ActivityFilter = ActivityFilter.ALL, onFilter: (ActivityFilter) -> Unit = {}, ownCall: String = "",
    workedCalls: Set<String> = emptySet(), workedAvailable: Boolean = false,
    onAnswer: (LiveDecodeRow) -> Unit = {}, canAnswer: Boolean = false) {
    val filtered = rows.filter { it.context.matches(filter, ownCall, if (workedAvailable) workedCalls else emptySet()) }
    val visible = if (sent) sentRows else filtered
    Surface(modifier, shape = MaterialTheme.shapes.small, border = BorderStroke(1.dp, RadioColors.line)) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { onSent(false) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(if (filter == ActivityFilter.ALL) "Received ${rows.size}" else "Received ${filtered.size}/${rows.size}", color = if (!sent) RadioColors.gold else RadioColors.muted)
                }
                TextButton(onClick = { onSent(true) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("Sent ${sentRows.size}", color = if (sent) RadioColors.gold else RadioColors.muted)
                }
                Spacer(Modifier.weight(1f))
                Text(if (source == OperatingSource.LOCAL) "LOCAL" else "LAN", style = MaterialTheme.typography.labelSmall, color = RadioColors.olive)
            }
            if (!sent) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((choice, label) in listOf(ActivityFilter.ALL to "All", ActivityFilter.CQ to "CQ", ActivityFilter.TO_ME to "To me")) {
                        FilterChip(selected = filter == choice, onClick = { onFilter(choice) }, label = { Text(label) })
                    }
                    FilterChip(selected = filter == ActivityFilter.WORKED, enabled = workedAvailable,
                        onClick = { onFilter(ActivityFilter.WORKED) }, label = { Text("Worked") },
                        modifier = Modifier.semantics { contentDescription = "Show senders saved in this station's QSO log" })
                }
            }
            HorizontalDivider(color = RadioColors.line)
            if (visible.isEmpty()) Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (sent) "No transmitted messages" else if (rows.isNotEmpty()) "No messages match this filter" else "Listening starts here", style = MaterialTheme.typography.bodyMedium)
                    Text(if (sent) "Only completed audio slots appear here; this is not a QSO log." else if (rows.isNotEmpty()) "Choose All to show every received message." else "${if (source == OperatingSource.LOCAL) "Start RX after time synchronization" else "Start RX to listen for a desktop"}.",
                        style = MaterialTheme.typography.bodySmall, color = RadioColors.muted)
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
                    Text("UTC", Modifier.width(54.dp), style = MaterialTheme.typography.labelSmall, color = RadioColors.muted)
                    Text("dB", Modifier.width(30.dp), style = MaterialTheme.typography.labelSmall, color = RadioColors.muted)
                    Text("Hz", Modifier.width(36.dp), style = MaterialTheme.typography.labelSmall, color = RadioColors.muted)
                    Text("Message · tap for details", style = MaterialTheme.typography.labelSmall, color = RadioColors.muted)
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    itemsIndexed(visible) { _, row ->
                        val onRx = !sent && source == OperatingSource.LOCAL && isOnRxFrequency(row.offset, view.rxHz)
                        val answer = row.localDecode?.takeIf { !sent && source == OperatingSource.LOCAL && canAnswer && row.peer != null }
                        Row(Modifier.fillMaxWidth()
                            .background(if (onRx) RadioColors.olive.copy(alpha = .18f) else androidx.compose.ui.graphics.Color.Transparent)
                            .combinedClickable(onClickLabel = "Open message details", onClick = { onOpen(row) },
                                onLongClickLabel = answer?.let { "Answer ${row.peer?.callsign} with AutoSeq" },
                                onLongClick = answer?.let { { onAnswer(it) } })
                            .semantics(mergeDescendants = true) {
                                selected = onRx
                                contentDescription = listOf("Message: ${row.message}; UTC ${row.time}, ${row.signal} dB, ${row.offset} Hz",
                                    countryLabel(row.context), row.detail, if (onRx) "On RX frequency" else "").filter { it.isNotEmpty() }.joinToString("; ")
                                if (!sent && source == OperatingSource.LOCAL) customActions = buildList {
                                    add(CustomAccessibilityAction("→ RX") { onView(view.copy(cursor = OffsetCursor.RX).select(row.offset.toFloat())); true })
                                    row.peer?.let { peer -> add(CustomAccessibilityAction("Use peer") { onPeer(peer); true }) }
                                }
                            }.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(row.time, Modifier.width(54.dp), fontSize = 10.sp, lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace, color = RadioColors.muted, maxLines = 1)
                            Text(row.signal, Modifier.width(30.dp), fontSize = 10.sp, lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace, color = RadioColors.olive, maxLines = 1)
                            Text(row.offset.toString(), Modifier.width(36.dp), fontSize = 10.sp, lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace, color = RadioColors.muted, maxLines = 1)
                            Text(row.message, Modifier.weight(1f), fontSize = 12.sp, lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider(color = RadioColors.line)
                    }
                }
            }
        }
    }
}

/** Only explicit sender identities supply country labels; destination-only reports keep their sender unknown. */
fun countryLabel(context: CbActivityContext): String = context.sender?.let {
    "From $it · CB ${context.division?.prefix ?: "—"} · ${context.division?.countryName ?: "Country unknown"}"
} ?: ""
