# Architecture

The UI receives state and callbacks. Android device/file access and UDP I/O stay
outside Compose; CB rules live in JVM code. LAN listening, file decoding, microphone capture and WAV
generation are explicit actions. No radio or live audio session starts on launch.
For current capabilities and tested revisions, see [validation](VALIDATION.md).

The UI shell has Operate, Settings and Chat destinations. Operate renders one
selected source; local estimates and desktop reports keep distinct labels.
Settings owns configuration/tool pages. `ReceiveRuntime` holds the process-local
capture, clock, station, profile, LAN, manual operating and logbook graph outside Activity stores; `ReceiveService`
owns explicit active reception and authorized operating output, with a foreground
notification and Stop controls. Navigation,
rotation, background and screen-off observe the same session. The Activity-scoped
`ChatViewModel` observes saved Station state independently of the receiver.
It retains a bounded in-memory conversation across navigation and rotation.
Explicit Connect starts one session with at most three retries. Each attempt
checks the saved identity, opens a new TLS socket, waits for welcome before
joining and waits for channel membership before allowing sends. Each socket
owns its own outbound queue. Disconnect and station changes invalidate the
retry timer and late callbacks. Chat has no logbook or radio write path.
A dedicated preferences DataStore holds the rules version and blocked nickname
keys. Mutes and transcript entries are session-only. The UI limits pending
message callbacks and visible history to 150 each. Under overload additional
messages may be dropped. Session control events bypass this limit. Reporting
creates an email draft only after the user previews the selected fields.
ManualOperatingViewModel freezes one explicit CB message and owns
one scheduled speaker send, using the same retained PhoneAudioCoordinator as
Message tools. Protocol templates/peer selection and QSO admission/advice live in core; Android output and
capture stay behind contracts. Sent records audio only; QSO advice infers protocol
progress separately and never enables or sends output by itself. The separately
started JVM `CbAutoSequence` policy drives that same session owner with
bounded retries, qualified early RX windows and actual output confirmations;
[AutoSeq](AUTOSEQ.md) documents timing and cancellation.

## Modules and ownership

```text
app (Compose, ViewModels, DataStore, Android USB/document access)
 ├── core (station models, CB codec/hash sessions/QSO model, WAV/recorded-slot logic,
 │        log/ADIF codecs, radio/audio/DSP contracts)
 ├── audio (AndroidMicrophoneCapture; device access and recording worker)
 │    └── core
 ├── radio:hamlib (pinned catalog, Dummy and read-only serial JNI)
 │    └── core
 ├── dsp:ft8 (NativeFt8Engine + JNI bridge)
 │    └── core
 ├── protocol:irc (fixed Azzurra channel, registration, TLS and message framing)
 │    └── core
 ├── protocol:ntp (SNTP wire validation, bounded DNS/UDP backend)
 │    └── core
 └── protocol:wsjtcb (wire codec, UDP listener and peer state)
      └── core

native (CMake, pinned ft8_lib channel routines + waveform/metadata adapters)
engineprobe (separate development APK; offline and explicit acoustic entry points)
reference/wsjtcb (host-only original sources, adapters and expected fixtures)
```

`core`, `protocol:ntp`, `protocol:irc` and `protocol:wsjtcb` are Kotlin/JVM modules, testable
without Android. The Android native library is built from source through `dsp:ft8`;
Fortran, Qt and Boost are host reference-test dependencies, not APK runtimes.
Main-app packages exclude the reference corpus. The separate probe packages test
fixtures; the offline entry point opens no devices. The separate audio probe
uses microphone permission only when explicitly invoked. Neither uses USB/network.

## State lifetime

| State | Owner | Lifetime / side effects |
| --- | --- | --- |
| Saved operating profiles | `ProfilesViewModel` / DataStore / pure JVM profile codec | Bounded versioned configuration; no device IDs or sessions. Startup/apply joins receiver cleanup and clears timing before configuring disconnected backends. |
| Saved station callsign/locator | DataStore repository | Durable across process restarts; written only by explicit Save. |
| Station draft/load/save status | `StationSettingsViewModel` | Process-owned across screens/recreation; unread data cannot be overwritten while loading or after a read failure. |
| LAN endpoint, peer/status/history and optional desktop inbox | `LanViewModel` / `WsjtCbBridge` | Endpoint restored from an applied profile; temporary edits survive rotation. Navigation/background retain active listening; Stop/process death ends it. Peer loss clears previews. Confirmed imports use the same atomic log merge as file imports. |
| USB inventory and pending permission | `UsbViewModel` / `AndroidUsbInventory` | Application-context inventory retained by the ViewModel; detach invalidates pending state. Android grants are rechecked. |
| Hamlib catalog/search/selection and Dummy result | `HamlibViewModel` / `NativeHamlibCatalog` | Explicit requests, rotation retained, process-local. Serialized native calls; cancellation discards late results. No hardware handles or profile persistence. |
| Simulated receive hash session | `HashSessionViewModel` | Explicit pending/commit/reset; rotation retained, process restart resets. Saved callsign changes reset it. |
| Generated waveform/export snapshot | `WaveformViewModel` | Edits invalidate old PCM; rotation retained, process restart discards it. Exported documents remain outside the session. |
| Capture selection/metrics/recent PCM | `CaptureViewModel` / `MicrophoneCapture` | Explicit service-owned RX survives navigation/rotation/background. Stop joins cleanup; no restart after process death or automatic saved PCM. |
| Operating messages/QSO/AutoSeq | Process-owned `ManualOperatingViewModel` | Explicit service-authorized audio across navigation/background; Stop/failure invalidates work. No restart after process death. |
| Saved contacts and pending reviews | `SqliteQsoLogRepository` / `LogbookViewModel` | Durable SQLite data; accepted transactions survive Activity teardown. Unsaved drafts are process-local. |
| Log file transfer | Process-owned `LogTransferViewModel` / `AndroidLogDocuments` | Frozen export and read-only review survive recreation. Explicit atomic merge; no destructive restore. |
| Optional diagnostic report | `DiagnosticsViewModel` / private checkpoint | Bounded collection and durable report; interrupted collection never restarts automatically. |
| Imported recording/results/UTC | `RecordedSlotViewModel` | One request, isolated hash interpretation; rotation retained, process restart discards it. UTC or saved-call changes invalidate results. |

Operating profiles, station identity and NTP preset/custom-server preferences are stored as app configuration.
NTP/GNSS measurements are process-local and expire. Initial application is
explicit; periodic selected-NTP renewal stages measurements until an idle audio
boundary, while queued/playing plans keep their original mapping. GPS remains explicit.
[UTC slot assembly](UTC_RECEIVE_SLOTS.md) consumes boot-clock timestamps behind
the capture contract; it never calls the decoder or changes Android time. Choosing a radio
connection label does not establish a radio session. See [operating profiles](OPERATING_PROFILES.md) for durable configuration and explicit application. Android
system picker history/USB grants have their own OS lifecycle.

## CB QSO domain model

`CbQsoProgression` is a serialized, process-local JVM model, separate from the
manual operating ViewModel's `CbQsoAdvisor`. It accepts explicit peer selection,
already-qualified received semantics and opaque prepared/sent/cancelled tickets.
Snapshots distinguish observed/queued text from confirmed output. Replacing a
peer, resetting or aborting invalidates old tickets; protocol completion requires
both reports, acknowledgements, confirmed local final and peer closing evidence. It neither selects the next
message nor opens hardware, schedules output or persists a log. The live advisor supplies qualified peer context; the manual owner confirms only full
successful output and handles cancellation. See [the domain contract](CB_QSO_PROGRESSION.md).

`CaptureViewModel` publishes a receiver generation, start UTC and time-mapping
revision. The manual owner observes its filtered local stream outside Compose,
excludes inactive/own-output windows and binds admission to that live run. Advice
never edits TX fields until explicit application. Stop/service/setup invalidation
aborts active tracking; own-output recovery preserves facts with a fresh receiver
binding. No QSO state/ticket or armed work is persisted. See [advice](QSO_ADVICE.md).

## Station settings

Preferences DataStore writes callsign and locator together on Save. StateFlow
reports completion after the write succeeds; initial-read failures expose Retry
and keep editing disabled. The application-context delegate supplies one
DataStore instance per process. Unsaved station drafts do not change RX hash
context. No station setting arms TX or opens hardware.

## Durable local log

`core/logbook` validates CB contact fields and tracks one completion identity
from qualified receiver/confirmed output events. `ManualOperatingViewModel`
dispatches candidates to `LogbookViewModel` without blocking audio or putting
storage in Compose. `SqliteQsoLogRepository` uses an app-context singleton,
serialized IO transactions and SQLite schema 2 (a layout-preserving upgrade from schema 1). Candidate insertion is durable;
operator-reviewed insertion and candidate removal form one transaction. Unique
completion identities prevent duplicate records; edit versions prevent stale
overwrites. Accepted writes survive Activity teardown.

Radio dial frequency requires explicit confirmation. Origin, UTC provenance and
the last confirmed audio offset stay separate; no CAT/RF measurement is inferred.
Read/schema/corruption failures preserve existing data and expose recovery;
the corruption handler never deletes the database. Existing preferences are
separate. `Adif` and `LogBackup` are bounded JVM codecs. `LogTransferViewModel` owns
frozen exports and read-only previews in the application graph. A reviewed merge
compares the current log with the preview snapshot and inserts the selected
records/pending items in one transaction; stale previews cannot overwrite data.
`AndroidLogDocuments` owns cancellable descriptor I/O and a narrowly scoped cache
FileProvider. Compose only renders state and requests actions. See
[logbook storage](LOGBOOK.md) and [file exchange](ADIF.md).

Worked derives only from saved contacts for the current station. Filters and
log searches are presentation projections, never QSO/AutoSeq input or peer
selection. LAN/imported decodes cannot stage a local completion.

## LAN monitoring

`LanViewModel` validates IPv4/port inputs and serializes Start/Stop/Replay.
`UdpWsjtCbBridge` binds on IO and receives unicast UDP on a socket-owning worker.
Only a valid heartbeat establishes a peer; IP, ephemeral source port and instance
ID remain pinned until Close or timeout. Status/Decode/Clear from that peer
refresh its lifetime. Appended extensions are ignored after required fields.

Decode history holds 200 distinct payloads; a Live decode upgrades a matching
Replay. Desktop Clear, peer loss and Stop clear history. Local Clear list changes
only phone state. Outbound messages are heartbeat and explicit Replay; there is
no Reply, QSO log import or radio/TX control.

Socket close unblocks receive without joining on the UI thread. A new bind waits
on IO for the old receiver to exit, and session guards reject stale publications.
The explicit receive service keeps listening through background/rotation and
provides Stop; Activity destruction never creates or closes a second listener. See [the LAN contract](WSJT_CB_INTEGRATION.md).
LAN SNR/timing are supplied by the desktop, separately from local recorded estimates.

## Offline message and audio-file paths

1. `CbMessageCodec` packs/unpacks selected WSJT-CB text formats and calculates
   callsign hashes. It is stateless; TX previews can render only explicitly
   supplied identities and never warm a receiver cache.
2. `CbMessageSession` stages/commits bounded full-call learning and preserves
   unknown/ambiguous hashes. Its Message tools simulator is independent of LAN and
   imported recordings. See [codec](CB_MESSAGE_CODEC.md) and [sessions](CB_HASH_SESSIONS.md).
3. `OfflineFt8Generator` packs a message, requires consent for content changes,
   calls `Ft8Engine.encode` and produces PCM16 WAV bytes. Android's
   `DocumentWaveformExporter` writes a frozen snapshot on IO. Edits/cancellation
   cannot publish stale generation results. See [waveform generation](OFFLINE_WAVEFORM.md).
4. `DocumentRecordedSlotReader` opens a selected URI on IO; the JVM
   `RecordedSlotWav` reader validates size, RIFF chunks, format and full-slot length.
   `RecordedSlotDecoder` combines CRC/LDPC-qualified frames, supplied UTC and a
   fresh CB session with the saved station. Files do not teach other sessions.
   See [recorded slots](RECORDED_SLOTS.md).

`Ft8Engine` accepts immutable 77-bit payloads and normalized 12 kHz mono slots.
`NativeFt8Engine` runs JNI on `Dispatchers.Default`. A process-wide mutex permits
one native encode/decode at a time across instances. The shared JVM
`Ft8WorkGate` admits one active call plus one FIFO waiter and rejects further
requests before dispatcher work/copies; ViewModels still own input snapshots
and stale-result checks. The native channel layer has
no text/hash cache or absolute UTC. It returns relative timing, offset, sync
score and a nullable experimental SNR estimate. The JVM recorded-slot layer
supplies UTC and derives DT. A sync score is not SNR.

Cancellation signals a per-call native flag and is checked between FFT blocks,
candidate operations and SNR symbols. Fast/Standard profiles bound candidates,
iterations and cooperative native deadlines. The unchanged vendor operations
finish before their next check. A blocking document read must still return
before its work ends. Finite device cost and 15-minute RX observations are
recorded in [validation](VALIDATION.md); broader workloads and memory-pressure
recovery remain outside those measurements. See [decoder work bounds](DECODER_PROFILES.md). See [engine bounds](FT8_ENGINE.md).

## USB audio input

Android audio discovery and AudioRecord own USB RX independently of serial
permissions and CAT. The capture adapter counts frames, selects the left channel
of stereo PCM16 and converts the stream to 12 kHz before UTC assembly. A
per-session route guard checks the selected device on both sides of each read.
Only confirmed input reaches the waterfall, rolling buffer or decoder.

## USB discovery and radio control

The application-context inventory uses `UsbManager` and pinned Java serial
drivers to enumerate descriptors and request access to recognized interfaces.
A pure JVM session tracks pending/granted/denied access per device. No device or
serial port is opened when access is granted. Compose never owns receivers or
USB handles; inventory receivers are released with their ViewModel.

The retained USB ViewModel owns an explicit port session. It watches the applied
profile and inventory, cancels on detach or access loss, and waits for cleanup
before accepting another open. `SerialRadioController` serializes bounded byte
transfers and lifecycle operations on a worker dispatcher. `AndroidSerialConnector`
rechecks device identity, port and permission, then applies the profile settings.
No handles or Android device IDs are persisted. `NativeRadioReader` uses the
applied model ID and version under the same controller lock. A synchronous JNI
callback exchanges bounded frames on that worker. The UI discards readouts
on refresh attempts, cancellation, failure, profile change and close. A read
never changes the operating frequency, QSO log, audio or TX authorization.
An explicit change holds the port lock through a fresh status check, one
typed command and a full readback. The UI drops the actionable snapshot on
any discrepancy. Neither a read nor a write can arm TX.
See [USB scope and verification](USB_CAT.md).

## Microphone input and bench audio preview

`MicrophoneCapture` is the core input boundary; `AndroidMicrophoneCapture` in the
Android `audio` module owns the recorder, effect handles, device callbacks and
nonblocking IO worker. Compose receives only state/callbacks. `CaptureViewModel`
owns permission handoff, explicit starts, cancellation/cleanup and frozen WAV
exports. `AndroidAudioPreview` handles output through `ScheduledAudioPreview`.
See [phone audio coordination](PHONE_AUDIO.md) for the handoff between the two.

The JVM `CaptureResampler` preserves filter history/rational phase across chunks,
and `CaptureBuffer` retains five seconds at 12 kHz. Metering happens before
conversion. Device selection must match the actual route; interruptions stop the
session. Timestamped complete slots can feed the bounded live receiver described below. Details and test boundaries are in
[microphone capture](MICROPHONE_CAPTURE.md).

`LiveSlotReceiver` is a JVM coordinator owned by each `CaptureViewModel` run.
It consumes immutable complete UTC slots through a single pending-slot channel
and serially calls the shared `Ft8Engine` gate on a worker dispatcher. A newer
pending slot replaces an older one rather than growing a queue or blocking the
recorder. Metadata/UI delivery is conflated; PCM is not sent to Compose.
Each run owns a `CbMessageSession`, commits full-call learning after a complete
decode batch, and retains at most 300 message rows. Stop/input/station change
cancel the decoder and clear its results/cache; restart waits for cleanup.
LAN, recorded files and message previews cannot populate the live session.
See [live reception](LIVE_RECEIVE.md).

`AudioPreview` is a separate core boundary implemented by `AndroidAudioPreview`.
It plays one immutable generated slot through an explicitly selected speaker or USB sink in Message tools,
with bounded writes, focus/route checks and cancellation cleanup. The ViewModel
uses the JVM `PhoneAudioCoordinator` to block microphone starts and join receive
cleanup before calibration, waiting or playback. Recovery is opt-in, follows
output cleanup and a 500 ms tail guard, and uses a one-use configuration-bound
attempt. USB handles cannot alias speaker IDs. Operate shares the USB output backend. The streaming writer admits only leading silence until the
selected route and any scheduled timestamp checks pass. No stale permission callback or failed/cancelled output may restart
input. See [audio preview](AUDIO_PREVIEW.md) and [phone audio](PHONE_AUDIO.md).

R11 supplies timestamped buffers, continuity/clock guards and complete UTC slots.
Radio VOX setup is operator-configured; acoustic bench evidence does not observe
RF transmission. The pure JVM UTC planner and timestamp-based speaker scheduling
are described in [one-shot UTC scheduling](UTC_AUDIO_SCHEDULING.md).
[AutoSeq](AUTOSEQ.md) reuses that owner with early receive windows. The application
owns the operating ViewModel and log completion callback, so no Activity is needed
for execution. Explicit output authorization belongs to one microphone-service
generation and requires successful mediaPlayback promotion. Stop invalidates it
before joined cleanup; no output state is persisted. [Continuous sessions](CONTINUOUS_RECEPTION.md)
cover local RX and operating TX with VOX or CAT. The process owns the USB
controller so Activity destruction cannot orphan an active CAT slot.
AutoSeq binds one port and profile revision and accepts only its own verified
release between slots. Manual and Message tools sends consume a single read.
All three use `ScheduledPtt`. It claims the same audio owner
and holds the serial lock through the scheduled output and release check.
A sibling coroutine runs the release path on cancellation or watchdog expiry,
including during delayed audio cleanup. No native getter runs while keyed.

## Microphone visualization

`PcmMicrophoneCapture` exposes the same normalized 12 kHz stream used by UTC
assembly, without requiring a clock mapping for plain visualization. Its reader
callback only fills/copies windows. A JVM `SpectrumMonitor` owns one serial FFT
worker, one replaceable pending window and 96 immutable history rows.
`CaptureViewModel` cancels it with capture and rejects late publications.
`SpectrumPanel` prepares color images on a display worker and draws matching
history only; it cannot call hardware or FT8 DSP. `SpectrumView` owns temporary
zoom/pan and independent RX/TX cursors; those values do not drive a radio or TX.
See [spectrum limits and tests](SPECTRUM.md).

## Native radio catalog

`RadioCatalog` and its typed model/Dummy results live in the JVM core. The
Android `radio:hamlib` adapter loads the compiled catalog on an IO dispatcher
through a serialized JNI boundary. `HamlibViewModel` admits one request and
invalidates cancelled results; Compose only renders state/actions. Physical model
reads use a separate, restricted native entry point. Dummy is never selected
as a fallback. See [the Hamlib guide](HAMLIB.md) for source pin, build, API bounds and transport gaps.

## Optional session diagnostics

The application graph owns `DiagnosticsViewModel` independently of Activity stores.
A Kotlin/JVM `SessionDiagnostics` journal accepts typed counters and bounded
observations; passive capture/decoder events never include payloads or audio.
Android adapters read low-rate process/power metrics and atomically checkpoint one
report in backup-excluded private storage. Document export uses the selected
ContentResolver destination. Stop/delete join checkpoint work; reopening an active
checkpoint marks it interrupted without starting any session. See
[session diagnostics](SESSION_DIAGNOSTICS.md) for limits and reproduction commands.
