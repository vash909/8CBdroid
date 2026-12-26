package net.vash.ft8cbdroid

import net.vash.ft8cbdroid.profile.*
import net.vash.ft8cbdroid.chat.*
import net.vash.ft8cbdroid.operate.*
import net.vash.ft8cbdroid.logbook.*
import net.vash.ft8cbdroid.time.*
import net.vash.ft8cbdroid.radio.*
import net.vash.ft8cbdroid.receive.*
import net.vash.ft8cbdroid.diagnostics.*
import android.app.NotificationManager
import android.content.Intent
import android.content.ClipData
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import net.vash.ft8cbdroid.ui.*
import net.vash.ft8cbdroid.audio.SpectrumPlot
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.vash.ft8cbdroid.recording.RecordedSlotViewModel
import net.vash.ft8cbdroid.recording.RecordedSlotUiState
import net.vash.ft8cbdroid.recording.RecordedSlotPanel
import net.vash.ft8cbdroid.audio.CaptureViewModel
import net.vash.ft8cbdroid.audio.CaptureUiState
import net.vash.ft8cbdroid.audio.CapturePanel
import net.vash.ft8cbdroid.core.audio.SpectrumView
import net.vash.ft8cbdroid.core.audio.localSpectrumMarkers
import net.vash.ft8cbdroid.audio.CaptureObservationHost
import net.vash.ft8cbdroid.audio.CaptureObservations
import net.vash.ft8cbdroid.audio.SpectrumHost
import net.vash.ft8cbdroid.audio.SpectrumPanel
import net.vash.ft8cbdroid.audio.LiveReceivePanel
import net.vash.ft8cbdroid.message.MessagePreviewPanel
import net.vash.ft8cbdroid.message.CatSlotButton
import net.vash.ft8cbdroid.message.HashSessionViewModel
import net.vash.ft8cbdroid.message.HashSessionUiState
import net.vash.ft8cbdroid.message.WaveformViewModel
import net.vash.ft8cbdroid.message.WaveformUiState
import net.vash.ft8cbdroid.core.message.EncodingMode
import net.vash.ft8cbdroid.core.Ft8Payload77
import net.vash.ft8cbdroid.core.Ft8DecodeProfile
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.usb.PortState
import net.vash.ft8cbdroid.core.UsbRadioConfig
import net.vash.ft8cbdroid.usb.UsbPanel
import net.vash.ft8cbdroid.core.radio.PttPhase
import net.vash.ft8cbdroid.core.radio.canKey
import net.vash.ft8cbdroid.core.radio.RadioChange
import net.vash.ft8cbdroid.core.radio.RadioSnapshot
import net.vash.ft8cbdroid.usb.UsbInventoryState
import net.vash.ft8cbdroid.lan.LanPanel
import net.vash.ft8cbdroid.lan.LanUiState
import net.vash.ft8cbdroid.lan.LanViewModel
import net.vash.ft8cbdroid.settings.StationSettingsUiState

class MainActivity : ComponentActivity() {
    val receiveRuntime get() = (application as EightCbApplication).receiver
    private val outputOwner = Any()
    private var permissions by mutableStateOf(ReceivePermissions())
    private fun refreshPermissions() {
        permissions = ReceivePermissions(
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            getSystemService(NotificationManager::class.java).areNotificationsEnabled())
    }
    override fun onResume() { super.onResume(); refreshPermissions() }
    private var pendingReceive: (() -> Unit)? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshPermissions()
        val action = pendingReceive; pendingReceive = null
        if (granted && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) action?.invoke()
        else receiveRuntime.session.error("Allow receive notifications, then press Start RX again.")
    }
    private fun requestReception(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingReceive = action; notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            receiveRuntime.session.error("Allow receive notifications in Android settings, then start RX again.")
        } else action()
    }
    private lateinit var timeViewModel: TimeViewModel
    private val gpsPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        timeViewModel.gpsPermissionResult(it[Manifest.permission.ACCESS_FINE_LOCATION] == true)
    }
    private val utcSlotDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) {
        captureViewModel.export(it?.toString())
    }
    private lateinit var captureViewModel: CaptureViewModel
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshPermissions()
        captureViewModel.permissionResult(it)
    }
    private val microphoneDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) {
        captureViewModel.export(it?.toString())
    }
    private lateinit var lanViewModel: LanViewModel
    private lateinit var waveformViewModel: WaveformViewModel
    private lateinit var manualViewModel: ManualOperatingViewModel
    private val wavDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) {
        waveformViewModel.export(it?.toString())
    }
    private lateinit var recordedSlotViewModel: RecordedSlotViewModel
    private val wavSource = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        recordedSlotViewModel.importDocument(it?.toString())
    }
    private val diagnosticDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        receiveRuntime.diagnostics.export(it?.toString())
    }
    private val adifSource = registerForActivityResult(ActivityResultContracts.OpenDocument()) { receiveRuntime.logTransfer.document(it?.toString()) }
    private val backupSource = registerForActivityResult(ActivityResultContracts.OpenDocument()) { receiveRuntime.logTransfer.document(it?.toString()) }
    private val adifDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-adif")) { receiveRuntime.logTransfer.document(it?.toString()) }
    private val backupDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { receiveRuntime.logTransfer.document(it?.toString()) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val stationViewModel = receiveRuntime.station
        val chat = ViewModelProvider(this, ChatViewModel.factory(stationViewModel.uiState,
            ChatPreferencesRepository(applicationContext.chatPreferences)))[ChatViewModel::class.java]
        lanViewModel = receiveRuntime.lan
        val usbViewModel = receiveRuntime.usb
        val hamlibViewModel = ViewModelProvider(this)[HamlibViewModel::class.java]
        val hashViewModel = ViewModelProvider(this)[HashSessionViewModel::class.java]
        recordedSlotViewModel = ViewModelProvider(this, RecordedSlotViewModel.factory(contentResolver))[RecordedSlotViewModel::class.java]
        timeViewModel = receiveRuntime.time
        captureViewModel = receiveRuntime.capture
        val previewLan = lanViewModel
        val app = applicationContext
        val receiver = receiveRuntime
        val audioCoordinator = receiver.audioCoordinator
        waveformViewModel = ViewModelProvider(this, WaveformViewModel.factory(contentResolver, app, timeViewModel.clock, audioCoordinator) {
            receiver.manual.stopAndJoin("Bench output selected. TX disabled.")
            previewLan.stopForProfile()
        })[WaveformViewModel::class.java]
        val logbookViewModel = receiver.logbook
        manualViewModel = receiver.manual
        val outputBench = waveformViewModel
        receiveRuntime.attachOutput(outputOwner) { profile ->
            if (profile) outputBench.stopForProfile() else outputBench.stopAndJoin()
        }
        val profilesViewModel = receiveRuntime.profiles
        val spectrumChange: (SpectrumView) -> Unit = { view ->
            val previous = captureViewModel.uiState.value.spectrumView
            captureViewModel.spectrumView(view)
            if (view.txHz != previous.txHz) manualViewModel.frequency(view.txHz.toString())
        }
        setContent {
            val transfer by receiveRuntime.logTransfer.uiState.collectAsStateWithLifecycle()
            LaunchedEffect(transfer.request?.id) {
                transfer.request?.let { request ->
                    try {
                        when {
                            request.read && request.kind == LogFileKind.ADIF -> adifSource.launch(arrayOf("*/*"))
                            request.read -> backupSource.launch(arrayOf("*/*"))
                            request.kind == LogFileKind.ADIF -> adifDestination.launch("8CBdroid-log.adi")
                            else -> backupDestination.launch("8CBdroid-log.8cblog")
                        }
                        receiveRuntime.logTransfer.requestLaunched(request.id)
                    } catch (_: RuntimeException) { receiveRuntime.logTransfer.cancel() }
                }
            }
            LaunchedEffect(transfer.shareUri) {
                transfer.shareUri?.let { value ->
                    try {
                        val uri = Uri.parse(value)
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/x-adif")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .apply { clipData = ClipData.newRawUri("ADIF log", uri) }, "Share ADIF log"))
                        receiveRuntime.logTransfer.shared()
                    } catch (_: RuntimeException) { receiveRuntime.logTransfer.shared("No app could open the shared ADIF file. Export it to a document instead.") }
                }
            }
            val receiveSession by receiveRuntime.session.uiState.collectAsStateWithLifecycle()
            val profiles by profilesViewModel.uiState.collectAsStateWithLifecycle()
            val serial by usbViewModel.serial.collectAsStateWithLifecycle()
            val usb by usbViewModel.uiState.collectAsStateWithLifecycle()
            val hamlib by hamlibViewModel.uiState.collectAsStateWithLifecycle()
            val station by stationViewModel.uiState.collectAsStateWithLifecycle()
            val lan by lanViewModel.uiState.collectAsStateWithLifecycle()
            val hashes by hashViewModel.uiState.collectAsStateWithLifecycle()
            val waveform by waveformViewModel.uiState.collectAsStateWithLifecycle()
            val manual by manualViewModel.uiState.collectAsStateWithLifecycle()
            val logbook by logbookViewModel.uiState.collectAsStateWithLifecycle()
            val recording by recordedSlotViewModel.uiState.collectAsStateWithLifecycle()
            val capture by captureViewModel.controls.collectAsStateWithLifecycle(initialValue = CaptureUiState())
            val time by timeViewModel.uiState.collectAsStateWithLifecycle()
            LaunchedEffect(station.saved?.callsign, station.isLoading) {
                val call = station.saved?.callsign?.takeIf { it.isNotBlank() }
                hashViewModel.changeStation(call)
                recordedSlotViewModel.changeStation(call)
            }
            EightCbApp(
                station = station,
                permissions = permissions,
                openPermissions = {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null)))
                },
                elapsedNanos = { android.os.SystemClock.elapsedRealtimeNanos() },
                chatContent = { openStation ->
                    val chatState by chat.uiState.collectAsStateWithLifecycle()
                    ChatPanel(chatState, chat, openStation)
                },
                diagnosticsContent = {
                    val diagnostics by receiver.diagnostics.uiState.collectAsStateWithLifecycle()
                    DiagnosticsPanel(diagnostics, receiver.diagnostics::start, receiver.diagnostics::stop,
                        receiver.diagnostics::delete, {
                            if (receiver.diagnostics.prepareExport()) diagnosticDestination.launch("8CBdroid-session-report.json")
                        }, receiver.diagnostics::load)
                },
                receiveSession = receiveSession,
                onStopSession = { receiveRuntime.stop() },
                onStopTx = { manualViewModel.stop("TX stopped by operator. Restart explicitly.") },
                logbook = logbook,
                logbookContent = {
                    if (logbook.draft == null) DesktopLogPanel(lan.connection, lanViewModel, logbook, logbookViewModel,
                        !transfer.busy && !transfer.choosing && transfer.preview == null)
                    if (logbook.draft == null) LogTransferPanel(transfer, receiveRuntime.logTransfer, logbook)
                    LogbookPanel(logbook, logbookViewModel, station.saved, profiles.applied?.referenceFrequencyHz ?: 27_265_000L)
                },
                manual = manual,
                manualActions = ManualActions(manualViewModel::peer, manualViewModel::report,
                    manualViewModel::choose, manualViewModel::custom, manualViewModel::freeText,
                    manualViewModel::acceptChanges, { text -> manualViewModel.frequency(text)
                        audioOffset(text)?.let { hz -> captureViewModel.spectrumView(captureViewModel.uiState.value.spectrumView.copy(txHz = hz)) } }, manualViewModel::level,
                    manualViewModel::period, manualViewModel::output, manualViewModel::calibrate,
                    manualViewModel::testTone, {
                        val tx = manualViewModel.uiState.value
                        manualViewModel.enableTx(if (tx.route.cat) usbViewModel.manualPtt(tx.referenceDialHz) else null)
                    }, manualViewModel::send, { peer ->
                        manualViewModel.selectPeer(peer)
                        captureViewModel.spectrumView(captureViewModel.uiState.value.spectrumView.copy(rxHz = peer.frequencyHz.coerceIn(200, 2950), txHz = peer.frequencyHz.coerceIn(200, 2950)))
                    }, useSuggestion = { manualViewModel.useSuggestion()
                        audioOffset(manualViewModel.uiState.value.frequency)?.let { hz ->
                            captureViewModel.spectrumView(captureViewModel.uiState.value.spectrumView.copy(txHz = hz)) }
                    }, resetQso = manualViewModel::resetQso, startAutomatic = manualViewModel::startAutomatic,
                    stopAutomatic = { manualViewModel.stop("AutoSeq stopped by operator.") }, answerDecode = { row ->
                        if (manualViewModel.answerDecode(row)) {
                            audioOffset(manualViewModel.uiState.value.frequency)?.let { hz ->
                                captureViewModel.spectrumView(captureViewModel.uiState.value.spectrumView.copy(rxHz = hz, txHz = hz))
                            }
                        }
                    }),
                profiles = profiles,
                onSourceChange = { manualViewModel.stop("Source changed. TX disabled."); profilesViewModel.temporarySource(it == OperatingSource.LAN) },
                profilesContent = { ProfilesPanel(profiles, profilesViewModel::edit, profilesViewModel::select,
                    profilesViewModel::newProfile, profilesViewModel::discard, profilesViewModel::save,
                    profilesViewModel::apply, profilesViewModel::delete, profilesViewModel::load,
                    profilesViewModel::loadModels, profilesViewModel::query, profilesViewModel::chooseModel) },
                usb = usb,
                serial = serial,
                onOpenPort = usbViewModel::open,
                onReadRadio = usbViewModel::readStatus,
                onChangeRadio = usbViewModel::change,
                onUseRadio = { id -> hamlib.catalog?.let { profilesViewModel.stageUsbModel(it, id) } },
                onClosePort = usbViewModel::closePort,
                onCancelPermission = usbViewModel::cancelPermission,
                hamlib = hamlib,
                onLoadHamlib = hamlibViewModel::load,
                onHamlibQuery = hamlibViewModel::query,
                onHamlibSelect = hamlibViewModel::select,
                onHamlibDummy = hamlibViewModel::checkDummy,
                onCancelHamlib = hamlibViewModel::cancel,
                onRefreshUsb = usbViewModel::refresh,
                onUsbPermission = usbViewModel::requestPermission,
                lan = lan,
                onLanPortChange = lanViewModel::changePort,
                onLanAddressChange = lanViewModel::changeAddress,
                onStartLan = { if (profilesViewModel.uiState.value.ready) requestReception { lanViewModel.start() } },
                onStopLan = { receiveRuntime.stop() },
                onReplayLan = lanViewModel::requestReplay,
                onClearLan = lanViewModel::clearDecodes,
                onCallsignChange = stationViewModel::changeCallsign,
                onGridChange = stationViewModel::changeGrid,
                onSaveStation = stationViewModel::save,
                onRetryLoad = stationViewModel::retryLoad,
                hashes = hashes,
                onSimulateReceive = hashViewModel::receive,
                onCommitHashes = hashViewModel::commit,
                onResetHashes = hashViewModel::reset,
                recording = recording,
                capture = capture,
                captureObservations = { CaptureObservationHost(captureViewModel.uiState) },
                spectrumContent = { SpectrumHost(captureViewModel.uiState, spectrumChange) },
                compactSpectrumContent = { SpectrumHost(captureViewModel.uiState, spectrumChange, compact = true) },
                time = time,
                timeActions = TimeActions(timeViewModel::selectPreset, timeViewModel::changeCustom,
                    save = { receiveRuntime.stop("Time settings changed. Start RX explicitly."); timeViewModel.save() },
                    retry = timeViewModel::load, ntp = timeViewModel::measureNtp,
                    gps = { if (timeViewModel.requestGps(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED))
                        gpsPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                    apply = { receiveRuntime.stop("Time correction changed. Start RX explicitly."); timeViewModel.applyMeasurement() },
                    cancel = timeViewModel::cancel, preferGps = timeViewModel::preferGps),
                onAssembleUtc = captureViewModel::assembleUtc,
                onDecodeLive = captureViewModel::decodeLive,
                onLiveProfile = captureViewModel::liveProfile,
                onSpectrumView = spectrumChange,
                onSaveUtcSlot = { if (captureViewModel.prepareSlotExport()) {
                    val utc = captureViewModel.uiState.value.latestSlotUtcMillis
                    val stamp = utc?.let { java.time.Instant.ofEpochMilli(it).toString().replace(":", "-") } ?: "slot"
                    utcSlotDestination.launch("8CBdroid-UTC-$stamp.wav")
                } },
                onSelectInput = captureViewModel::select,
                onStartCapture = { requestReception {
                    if (profilesViewModel.uiState.value.ready && captureViewModel.requestStart(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED))
                        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                } },
                onStopCapture = { manualViewModel.stop(); receiveRuntime.stop() },
                onLeaveAudio = { receiveRuntime.stop() },
                onSaveCapture = {
                    if (captureViewModel.prepareExport()) microphoneDestination.launch("8CBdroid-microphone.wav")
                },
                onRecordedUtc = recordedSlotViewModel::changeUtc,
                onRecordedProfile = recordedSlotViewModel::changeProfile,
                onImportRecording = { if (recordedSlotViewModel.prepareImport()) wavSource.launch(arrayOf("audio/wav", "audio/x-wav", "audio/wave")) },
                onCancelRecording = recordedSlotViewModel::cancel,
                onClearRecording = recordedSlotViewModel::clear,
                waveform = waveform,
                onWaveformInput = waveformViewModel::changeInput,
                onWaveformFrequency = waveformViewModel::changeFrequency,
                onWaveformLevel = waveformViewModel::changeLevel,
                onWaveformConsent = waveformViewModel::acceptChanges,
                onGenerateWaveform = waveformViewModel::generate,
                onCancelWaveform = waveformViewModel::cancel,
                onPreviewOutput = waveformViewModel::selectOutput,
                onPreviewGain = waveformViewModel::previewGain,
                onPreviewRamp = waveformViewModel::previewRamp,
                onPlayPreview = waveformViewModel::playPreview,
                onStopPreview = { waveformViewModel.stopPreview() },
                onMeasureLatency = waveformViewModel::measureLatency,
                onSlotPeriod = waveformViewModel::period,
                onQueueSlot = waveformViewModel::queueSlot,
                ptt = usbViewModel.ptt.collectAsStateWithLifecycle().value,
                onQueuePtt = { waveformViewModel.queueSlot(usbViewModel.scheduledPtt(it)) },
                onResumeReceive = waveformViewModel::resumeReceive,
                onSaveWaveform = { if (waveformViewModel.prepareExport()) wavDestination.launch("8CBdroid-FT8.wav") },
            )
        }
    }

    override fun onDestroy() {
        receiveRuntime.detachOutput(outputOwner)
        super.onDestroy()
    }
    override fun onStop() {
        receiveRuntime.foreground(false)
        pendingReceive = null
        waveformViewModel.stopPreview("Preview stopped because the app left the foreground.")
        timeViewModel.cancelManualMeasurement()
        if (captureViewModel.uiState.value.awaitingPermission) captureViewModel.stop()
        super.onStop()
    }
    override fun onStart() { super.onStart(); receiveRuntime.foreground(true) }
}

@Composable
fun EightCbApp(
    station: StationSettingsUiState,
    permissions: ReceivePermissions = ReceivePermissions(),
    openPermissions: () -> Unit = {},
    elapsedNanos: () -> Long = { 0L },
    chatContent: @Composable (() -> Unit) -> Unit = {},
    diagnosticsContent: @Composable () -> Unit = {},
    receiveSession: ReceiveSessionState = ReceiveSessionState(),
    onStopSession: () -> Unit = {},
    onStopTx: () -> Unit = {},
    logbook: LogbookState = LogbookState(),
    logbookContent: @Composable () -> Unit = {},
    manual: ManualOperatingState = ManualOperatingState(),
    manualActions: ManualActions = ManualActions(),
    onLeaveOperate: () -> Unit = {},
    profiles: ProfilesUiState = ProfilesUiState(),
    profilesContent: @Composable () -> Unit = {},
    onSourceChange: (OperatingSource) -> Unit = {},
    lan: LanUiState = LanUiState(),
    usb: UsbInventoryState = UsbInventoryState(),
    serial: PortState = PortState(),
    onOpenPort: (UsbRadioConfig) -> Unit = {},
    onReadRadio: () -> Unit = {},
    onChangeRadio: (RadioSnapshot, RadioChange) -> Unit = { _, _ -> },
    onUseRadio: (Int) -> Unit = {},
    onClosePort: () -> Unit = {},
    onCancelPermission: () -> Unit = {},
    hamlib: HamlibUiState = HamlibUiState(),
    onLoadHamlib: () -> Unit = {},
    onHamlibQuery: (String) -> Unit = {},
    onHamlibSelect: (Int) -> Unit = {},
    onHamlibDummy: () -> Unit = {},
    onCancelHamlib: () -> Unit = {},
    onRefreshUsb: () -> Unit = {},
    onUsbPermission: (String) -> Unit = {},
    onLanPortChange: (String) -> Unit = {},
    onLanAddressChange: (String) -> Unit = {},
    onStartLan: () -> Unit = {},
    onStopLan: () -> Unit = {},
    onReplayLan: () -> Unit = {},
    onClearLan: () -> Unit = {},
    onCallsignChange: (String) -> Unit = {},
    onGridChange: (String) -> Unit = {},
    onSaveStation: () -> Unit = {},
    onRetryLoad: () -> Unit = {},
    hashes: HashSessionUiState = HashSessionUiState(),
    onSimulateReceive: (Ft8Payload77) -> Unit = {},
    onCommitHashes: () -> Unit = {},
    onResetHashes: () -> Unit = {},
    recording: RecordedSlotUiState = RecordedSlotUiState(),
    capture: CaptureUiState = CaptureUiState(),
    time: TimeUiState = TimeUiState(),
    timeActions: TimeActions = TimeActions(),
    onAssembleUtc: (Boolean) -> Unit = {},
    onDecodeLive: (Boolean) -> Unit = {},
    onLiveProfile: (Ft8DecodeProfile) -> Unit = {},
    onSpectrumView: (SpectrumView) -> Unit = {},
    captureObservations: @Composable () -> Unit = { CaptureObservations(capture.metrics, capture.slots) },
    spectrumContent: @Composable () -> Unit = { SpectrumPanel(capture.spectrum, capture.spectrumView, localSpectrumMarkers(capture.live.rows), onSpectrumView) },
    compactSpectrumContent: @Composable () -> Unit = { SpectrumPlot(capture.spectrum, capture.spectrumView, localSpectrumMarkers(capture.live.rows), onSpectrumView, 96.dp) },
    onSaveUtcSlot: () -> Unit = {},
    onSelectInput: (Int) -> Unit = {},
    onStartCapture: () -> Unit = {},
    onStopCapture: () -> Unit = {},
    onLeaveAudio: () -> Unit = {},
    onSaveCapture: () -> Unit = {},
    onRecordedUtc: (String) -> Unit = {},
    onRecordedProfile: (Ft8DecodeProfile) -> Unit = {},
    onImportRecording: () -> Unit = {},
    onCancelRecording: () -> Unit = {},
    onClearRecording: () -> Unit = {},
    waveform: WaveformUiState = WaveformUiState(),
    onWaveformInput: (String, EncodingMode) -> Unit = { _, _ -> },
    onWaveformFrequency: (String) -> Unit = {},
    onWaveformLevel: (String) -> Unit = {},
    onWaveformConsent: (Boolean) -> Unit = {},
    onGenerateWaveform: (String, EncodingMode) -> Unit = { _, _ -> },
    onCancelWaveform: () -> Unit = {},
    onSaveWaveform: () -> Unit = {},
    onPreviewOutput: (Int?) -> Unit = {},
    onPreviewGain: (String) -> Unit = {},
    onPreviewRamp: (String) -> Unit = {},
    onPlayPreview: () -> Unit = {},
    onStopPreview: () -> Unit = {},
    onMeasureLatency: () -> Unit = {},
    onSlotPeriod: (net.vash.ft8cbdroid.core.audio.SlotPeriod) -> Unit = {},
    onQueueSlot: () -> Unit = {},
    ptt: PttPhase = PttPhase.IDLE,
    onQueuePtt: (RadioSnapshot) -> Unit = {},
    onResumeReceive: (Boolean) -> Unit = {},
) {
    var selectedPage by rememberSaveable { mutableStateOf<AppDestination?>(null) }
    var returnToGuide by rememberSaveable { mutableStateOf(false) }
    val destination = selectedPage ?: initialPage(station, receiveSession.active || manual.hasTxOperation)
    if (destination == null) {
        RadioTheme { Surface(Modifier.fillMaxSize()) { Text("Loading station…", Modifier.safeDrawingPadding()) } }
        return
    }
    // Saving a station must not dismiss the rest of the guide.
    SideEffect { if (selectedPage == null) selectedPage = destination }
    val pending = logbook.snapshot.pending.size + logbook.unsavedCompletions
    val source = if (profiles.receiveLan) OperatingSource.LAN else OperatingSource.LOCAL
    val pageStates = rememberSaveableStateHolder()
    fun navigate(next: AppDestination) {
        if (destination == AppDestination.OPERATE && next != destination) onLeaveOperate()
        if (destination == AppDestination.MESSAGES && next != destination) onStopPreview()
        returnToGuide = (destination == AppDestination.GUIDE || returnToGuide) &&
            next.tab == AppDestination.SETTINGS && next != AppDestination.GUIDE && next != AppDestination.SETTINGS
        selectedPage = next
    }
    fun startRx() {
        if (source == OperatingSource.LAN) onStartLan() else {
            onDecodeLive(true)
            onAssembleUtc(true)
            onStartCapture()
        }
    }
    BackHandler(enabled = destination != AppDestination.OPERATE) {
        navigate(when {
            returnToGuide -> AppDestination.GUIDE
            destination == AppDestination.GUIDE || destination == AppDestination.SETTINGS ||
                destination == AppDestination.CHAT -> AppDestination.OPERATE
            else -> AppDestination.SETTINGS
        })
    }
    RadioTheme {
        Scaffold(
            modifier = Modifier.imePadding(),
            topBar = {
                if (ptt != PttPhase.IDLE) Surface {
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        val warning = ptt == PttPhase.UNCERTAIN || ptt == PttPhase.RELEASING
                        val owner = outputOwnerLabel(manual, waveform.isPlaying)
                        Text(when (ptt) {
                            PttPhase.UNCERTAIN -> "PTT release unconfirmed. Stop TX on the radio. Reopen USB / CAT and read RX on the same model."
                            PttPhase.RELEASING -> "Releasing PTT. Stop TX on the radio if RX does not return."
                            PttPhase.ACTIVE -> "$owner · CAT PTT active"
                            PttPhase.KEYING -> "$owner · Checking CAT PTT…"
                            else -> "$owner · CAT slot queued"
                        }, Modifier.weight(1f), color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        if (!warning || manual.hasTxOperation || waveform.isPlaying)
                            TextButton(onClick = { onStopTx(); onStopPreview() }) { Text("Stop TX") }
                        else if (receiveSession.active) TextButton(onClick = onStopSession) { Text("Stop RX") }
                    }
                } else if (receiveSession.active || receiveSession.error != null || manual.hasTxOperation || waveform.isPlaying) Surface {
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        val owner = outputOwnerLabel(manual, waveform.isPlaying)
                        val message = when {
                            waveform.isPlaying -> owner
                            manual.hasTxOperation -> "$owner · ${manual.route.label}\n${operatingSummary(manual, receiveSession)}"
                            else -> receiveSession.error ?: operatingSummary(manual, receiveSession)
                        }
                        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = if (receiveSession.error != null && !manual.hasTxOperation) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurface)
                        Column {
                            if (waveform.isPlaying) TextButton(onClick = onStopPreview) { Text("Stop preview") }
                            else if (manual.hasTxOperation) TextButton(onClick = onStopTx) { Text("Stop TX") }
                            if (receiveSession.active) TextButton(onClick = onStopSession) {
                                Text(if (manual.hasTxOperation) "Stop session" else "Stop RX")
                            }
                        }
                    }
                }
            },
            bottomBar = {
                NavigationBar(containerColor = RadioColors.background, tonalElevation = 0.dp) {
                    listOf(AppDestination.OPERATE, AppDestination.SETTINGS, AppDestination.CHAT).forEach { tab ->
                        NavigationBarItem(selected = destination.tab == tab, onClick = { navigate(tab) },
                            icon = { NavigationGlyph(tab) }, label = { Text(tab.title) })
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                pageStates.SaveableStateProvider(destination.name) {
                when (destination) {
                    AppDestination.OPERATE -> OperatePanel(station, source, capture, lan, time, ::navigate,
                        onReceive = ::startRx, onMonitor = { onDecodeLive(false); onAssembleUtc(false); onStartCapture() },
                        onStop = { if (source == OperatingSource.LAN) onStopLan() else onStopCapture() },
                        onView = onSpectrumView, spectrum = compactSpectrumContent,
                        profileName = profiles.applied?.name, referenceFrequencyHz = profiles.applied?.referenceFrequencyHz ?: 27_265_000L,
                        profileReady = profiles.ready, manual = manual, manualActions = manualActions,
                        workedCalls = logbook.snapshot.workedCalls(station.saved?.callsign.orEmpty()),
                        workedAvailable = logbook.workedAvailable, pendingQsos = pending)
                    AppDestination.CHAT -> chatContent { navigate(AppDestination.STATION) }
                    else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (destination != AppDestination.SETTINGS && destination != AppDestination.GUIDE)
                            TextButton(onClick = { navigate(if (returnToGuide) AppDestination.GUIDE else AppDestination.SETTINGS) },
                                contentPadding = PaddingValues(0.dp)) { Text(if (returnToGuide) "← Back to guide" else "← All settings") }
                        if (destination != AppDestination.SETTINGS)
                            Text(destination.title, style = MaterialTheme.typography.headlineLarge)
                        when (destination) {
                            AppDestination.SETTINGS -> SettingsMenu(::navigate)
                            AppDestination.GUIDE -> SetupGuide(station,
                                { StationSettingsPanel(station, onCallsignChange, onGridChange, onSaveStation, onRetryLoad) },
                                profiles, capture, lan, time, permissions, receiveSession, manual, manualActions,
                                manual.calibratedAt(elapsedNanos()), pending, ::navigate, ::startRx, openPermissions)
                            AppDestination.PROFILES -> profilesContent()
                            AppDestination.LOGBOOK -> logbookContent()
                            AppDestination.DIAGNOSTICS -> diagnosticsContent()
                            AppDestination.STATION -> StationSettingsPanel(station, onCallsignChange, onGridChange, onSaveStation, onRetryLoad)
                            AppDestination.TIME -> TimePanel(time, timeActions)
                            AppDestination.AUDIO -> AudioSourceSettings(source, capture,
                                onSource = { next ->
                                    if (next != source) { onLeaveAudio(); onStopLan(); onSourceChange(next) }
                                }, onSelectInput, onLiveProfile, ::navigate)
                            AppDestination.LAN -> LanPanel(lan.copy(busy = lan.busy || !profiles.ready), onLanPortChange, onLanAddressChange,
                                onStartLan, onStopLan, onReplayLan, onClearLan)
                            AppDestination.USB -> {
                                UsbPanel(usb, profiles, serial, onRefreshUsb, onUsbPermission, onCancelPermission, onOpenPort, onClosePort, onReadRadio, onChangeRadio, ptt)
                                OutlinedButton(onClick = { navigate(AppDestination.PROFILES) }) { Text("Edit operating profiles") }
                                HamlibPanel(hamlib, onLoadHamlib, onHamlibQuery, onHamlibSelect, onHamlibDummy, onCancelHamlib,
                                    profiles.draft?.value?.name?.takeIf { profiles.canEdit && !profiles.dirty &&
                                        serial.phase == net.vash.ft8cbdroid.usb.PortPhase.CLOSED }) { id ->
                                    onUseRadio(id)
                                    navigate(AppDestination.PROFILES)
                                }
                            }
                            AppDestination.CAPTURE -> {
                                CapturePanel(if (profiles.ready) capture else capture.copy(selectedId = null), onSelectInput, onStartCapture, onStopCapture, onSaveCapture,
                                    onAssembleUtc, onSaveUtcSlot, onDecodeLive, onLiveProfile,
                                    visualization = spectrumContent, observations = captureObservations)
                                Text("UTC time: ${time.sourceDescription}")
                                if (capture.decodeLive) LiveReceivePanel(capture.live, capture.liveProfile, capture.phase)
                            }
                            AppDestination.MESSAGES -> {
                                net.vash.ft8cbdroid.audio.PhoneAudioPanel(if (profiles.ready) capture else capture.copy(selectedId = null), onSelectInput,
                                    onReceive = { onDecodeLive(true); onAssembleUtc(true); onStartCapture() },
                                    onMonitor = { onDecodeLive(false); onAssembleUtc(false); onStartCapture() }, onStop = onStopCapture)
                                MessagePreviewPanel(hashes, onSimulateReceive, onCommitHashes, onResetHashes,
                                waveform, onWaveformInput, onWaveformFrequency, onWaveformLevel, onWaveformConsent,
                                onGenerateWaveform, onCancelWaveform, onSaveWaveform,
                                onPreviewOutput, onPreviewGain, onPreviewRamp, onPlayPreview, onStopPreview, onMeasureLatency, onSlotPeriod, onQueueSlot, onResumeReceive) {
                                    val model = profiles.applied?.radio
                                    val before = serial.snapshot
                                    if (ptt == PttPhase.IDLE && model != null && before != null && before.canKey(model.id)) {
                                        CatSlotButton(model.label, before, waveform.canPlay && waveform.latency != null, onQueuePtt)
                                    }
                                }
                            }
                            AppDestination.RECORDINGS -> RecordedSlotPanel(recording, onRecordedUtc, onRecordedProfile,
                                onImportRecording, onCancelRecording, onClearRecording)
                            else -> Unit
                        }
                    }
                }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AppPreview() {
    EightCbApp(StationSettingsUiState(saved = StationIdentity(), isLoading = false))
}
