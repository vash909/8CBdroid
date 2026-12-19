# Implementation and validation record

Current feature qualification covers **PR #46 (ADIF/log backups)** on
**2026-11-17**. This record separates implemented behavior, finite device checks
and historical observations. It is not release qualification.

## Implemented capabilities

| Area | Implementation | Evidence / remaining boundary |
| --- | --- | --- |
| Station settings | Persistent callsign and locator, explicit save/read errors. | JVM persistence tests and phone reopening. Operating profiles and NTP/GPS preferences have separate persistence coverage. |
| Chat | Explicit TLS connection to Azzurra and a fixed public channel with station-derived nicknames. | JVM tests cover identity, framing, rejection, loopback and session isolation. See [Chat checks](#chat-checks). |
| LAN | Heartbeat/status, live/replayed decodes, bounded history and explicit Replay/Clear. | Wire/loopback/ViewModel tests and accepted LAN changes. [Desktop log review](WSJT_CB_INTEGRATION.md#review-desktop-contacts) uses a scripted UDP sender. Remote TX remains unavailable. |
| [USB serial](USB_CAT.md) | Explicit permission, device/port selection, profile settings, open, on-demand Hamlib status, manual changes with readback and close. | Host transcripts cover 17 backends. JVM checks and Android loopback exercise errors and recovery. Physical OTG and radio interoperability remain unverified. |
| CB codec and hash sessions | Stateless packing/unpacking plus isolated, bounded RX hash learning with explicit ambiguity. | Desktop-derived JVM/phone fixtures. Full decoder plausibility and QSO admission are separate concerns. |
| Generated audio file | Message-to-PCM and Android WAV export. | Independent channel fixtures and A51 generation/export; speaker playback and scheduling are qualified separately below. |
| Speaker preview | Explicit phone-speaker playback, gain/ramps, focus and cancellation. | R14 A51/Android 13 checks: two complete slots, physical PC-microphone recordings decoded by the pinned desktop known-time/frequency adapter, plus UI/lifecycle checks. Bench only. |
| One-shot UTC output | Frozen message/clock/output, measured latency and even/odd bench slots. | Virtual-clock/ViewModel tests and real speaker/onset checks described in [the scheduling guide](UTC_AUDIO_SCHEDULING.md). No radio PTT/VOX qualification. |
| Recorded reception | WAV import, supplied UTC, CB interpretation, onset/DT/offset and estimated SNR. | R08 host reference comparisons, A51 probe and real document-picker/UI checks. Complete desktop decoder parity remains unverified. |
| Microphone capture | Selected explicit input, levels, bounded PCM, resampling and diagnostic export. | R10 built-in A51 microphone and acoustic PC/phone tone checks. |
| UTC receive slots | Complete timestamped windows using measured NTP/GPS app time. | R11 A51/S25 FE checks below; incomplete or interrupted windows are discarded. |
| Live local reception | Automatic complete-slot decoding, bounded work/history and per-run CB hash learning. | R12 desktop-speaker to A51-microphone reception plus real UI/lifecycle checks below. RX and explicitly started TX/AutoSeq use the operating service; see continuous-session checks below. |
| Spectrum and waterfall | 2 Hz microphone display, 96-row history, zoom/pan, independent RX/TX selection and decoded-frequency markers. | A51 physical-tone, acoustic FT8 and UI checks below. Cursors do not filter, tune or transmit. |
| CB operating context | Offline division/country labels and receive filters for local/LAN activity. | 350 pinned divisions and 1,249 original C++ lookup comparisons; message/filter tests and a short physical acoustic/UDP UI regression described in [the guide](CB_OPERATING_CONTEXT.md). Worked uses saved local contacts. |
| ADIF files and complete log backup | Reviewed ADI import/export/share, non-destructive merge and full pending/saved backup. | [Pinned desktop ADIF methods and real-device checks](ADIF.md#reproduce-the-compatibility-check). |
| Session diagnostics | Explicit bounded private reports, atomic checkpoints, export and deletion. | UI/file/recovery checks and 15-minute actual RX on A51/S25 FE; see current qualification below. |
| Local QSO log | Durable completion candidates, reviewed/manual/imported contacts, edit/search and Worked history. | Domain/ViewModel tests and [real SQLite/acoustic/UI reproduction](LOGBOOK.md#reproduce-checks); feature PR records the exact tested CI/device. No CAT readback or RF confirmation is inferred. |

The offline engine probe replays a desktop WAV as 44.1 kHz stereo and 48 kHz
mono PCM16 through the capture adapter, timestamp settling and UTC assembly.
Both decoded payloads must match the original 77 bits. JVM tests inject USB
route loss, replacement, failed timestamp continuity and pending permission
cancellation. [Physical USB tests](MICROPHONE_CAPTURE.md#usb-reception)
remain separate.

### Manual QSO replay

With matching debug and test APKs, run the silent replay on an unlocked phone.

```sh
adb shell am instrument -w -e scenario manual-replay -e preview_run local \
  net.vash.ft8cbdroid.test/net.vash.ft8cbdroid.validation.WaveformPhoneChecks
adb exec-out run-as net.vash.ft8cbdroid cat cache/logbook-report.json
```

Expect PASS, six completed exchanges and three interrupted finals. Each role
uses the pinned WSJT-CB payload sequence with phone audio and CAT, USB audio
and VOX, and USB audio and CAT. The test substitutes the audio devices, clock,
PTT and signal reports. It runs the native codec in memory, checks receiver
exclusion and recovery, cancels and reopens a review, and verifies both ADIF
band policies after reopening an isolated SQLite log. No physical radio or
USB qualification follows from this test. The JVM test uses the same script
with a payload loopback.

### USB output

With the matching debug and test APKs, run the simulated USB output check.

```sh
adb shell am instrument -w -e scenario usb-output -e preview_run local \
  net.vash.ft8cbdroid.test/net.vash.ft8cbdroid.validation.WaveformPhoneChecks
adb exec-out run-as net.vash.ft8cbdroid cat cache/usb-output-report.json
```

Check the run ID, PASS and 180,000 simulated frames. This tests UI, calibration
binding, a missing Android device, Stop and detach using a simulated output.
It also exercises manual USB slots with simulated VOX and CAT routes,
including receiver ownership. It does not measure USB latency. For physical testing record the interface,
phone and Android version, client frames, timing error, interruption behavior
and clean RX restart with the [USB bench controls](AUDIO_PREVIEW.md#usb-output).

Single-slot CAT PTT uses virtual-clock tests, simulated serial responses
and an Android speaker scenario covering Message tools and a manual slot with simulated RX ownership. Actual radio PTT and USB audio remain unqualified. The operating service owns
explicitly started local TX and AutoSeq across screens and background, see
the continuous-session checks below and [PR #44](https://github.com/vash909/8CBdroid/pull/44)
for finite device qualification. The local log records reviewed/operator contacts;
neither a saved contact nor a completed waveform independently verifies RF.

## Reproducible coverage

| Corpus/check | Scope |
| --- | --- |
| 240 complete-call + 75 type 4 predicates | Pinned desktop text admissibility. The complete-call results are compared with the Kotlin validator. |
| 82 packing cases + 15 hash vectors + 96 RX scenarios | Desktop payloads, cold/warm hashes, collisions and state boundaries. |
| 129 QSO traces + 72 generated-message payloads | Original desktop parser/generation/AutoSeq methods in a host adapter, not Android automation or a full TX lifecycle. |
| 154 message cases | Kotlin exact payload/cold-text or explicit rejection checks on JVM and phone. |
| 96 hash-session scenarios | Shared JVM/phone adapter; documented collision outcomes deliberately differ from desktop last-writer lookup. |
| 131 channel vectors + 4 clean WAVs | Exact codewords/tones and independently generated desktop audio. Includes payloads whose text can be unsupported or lossy. |
| 21 generated PCM cases | Seven payloads at three frequency/level pairs; original desktop LDPC/CRC/unpacker with supplied synchronization, plus waveform measurements. |
| 12 recorded-slot cases | Four clean, four AWGN, two onset shifts, corrupted data with intact sync and noise-only rejection. AWGN SNR estimate within 3 dB at the injected test levels. |
| 20 acoustic events + RX reset | Reproducible numeric/slash exchanges, cold/warm hashes, degraded input and foreign finals; physical acceptance results are recorded in [PR #37](https://github.com/vash909/8CBdroid/pull/37). |

At the R08 tested commit, the Android check reported **755 JVM tests** (678 core,
32 protocol, 45 app), lint success and both debug APKs built. The separate
reference job also passed **41 Python tests** and the native/reference checks.
These are revision-specific counts; use current CI reports for later changes.

Reproduction commands and host dependencies are centralized in
[development](DEVELOPMENT.md#desktop-reference-and-native-checks). Fixture
provenance is in [the reference directory](../reference/wsjtcb/README.md).

## Current device qualification

The latest feature validation is [PR #46](https://github.com/vash909/8CBdroid/pull/46),
merged as `40a8f4f8dda7ae435967d4ee981317d7207c9f8d`. Its code passed 1,091 JVM tests,
46 Python tests, lint and app/probe/device-check builds. Documentation maintenance
can follow this revision without changing the tested application behavior.

| Feature | Accepted PR head | Successful CI | Phone evidence |
| --- | --- | --- | --- |
| Continuous microphone/LAN RX | [`1e5ecdf`](https://github.com/vash909/8CBdroid/commit/1e5ecdfcb162ac622eaa7b5cc2a2d673fd1e9807) | [43475161685](https://github.com/vash909/8CBdroid/actions/runs/43475161685) | A51 / Android 13; [PR #43](https://github.com/vash909/8CBdroid/pull/43). |
| Continuous manual TX/AutoSeq | [`1625283`](https://github.com/vash909/8CBdroid/commit/162528353a714fcf36aa352c66d48fc100d23361) | [43530752589](https://github.com/vash909/8CBdroid/actions/runs/43530752589) | A51 / Android 13; [PR #44](https://github.com/vash909/8CBdroid/pull/44). |
| Diagnostic reports and sustained RX | [`01a7233`](https://github.com/vash909/8CBdroid/commit/01a7233bcac15a03fcca94156a1c355fdf0a5b95) | [44073029972](https://github.com/vash909/8CBdroid/actions/runs/44073029972) | A51 / Android 13 and S25 FE / Android 17; [PR #45](https://github.com/vash909/8CBdroid/pull/45). |
| ADIF and full log backups | [`3581c73`](https://github.com/vash909/8CBdroid/commit/3581c73047d288d07dfa1e3781451e5fbc288feb) | [44109098372](https://github.com/vash909/8CBdroid/actions/runs/44109098372) | A51 / Android 13; [PR #46](https://github.com/vash909/8CBdroid/pull/46). |

These PRs record installed artifact identity, actual checks and recovery results.
PRs #43/#44 also distinguish the full physical test commits from final UI/document
changes and verify equivalence of the affected production code. Each result
qualifies its tested behavior and device, rather than every later hardware route.

### Continuous sessions and diagnostics

Actual acoustic inputs/outputs and UDP reception were tested through navigation,
Activity recreation/destruction, background, screen-off and explicit notification
Stop. Manual sends and calling/answering AutoSeq included physical phone output
recorded and independently decoded on the desktop. Permission/focus/route/profile
guards, bounded retries, periodic NTP renewal and cold startup without rearming
were covered in the corresponding PRs.

Diagnostic checks passed explicit opt-in, export cancellation, provider error/retry,
interrupted checkpoint reopening and confirmed deletion on both phones. Sustained
RX used physical desktop-speaker signals near each phone's microphone, while
charging, over approximately 901 seconds per phone. Each produced 57 complete
processed windows, two NTP renewals and 31 resource samples, with zero recorded
input/decode errors. Initial/time-refresh partial windows were discarded.

| Phone | Reference plays decoded | Mean / maximum successful decode | Sampled PSS range |
| --- | --- | --- | --- |
| A51 / Android 13 | 27/30 | 216.1 / 277 ms | 119.9–135.3 MiB |
| S25 FE / Android 17 | 30/30 | 103.4 / 191 ms | 126.9–159.0 MiB |

These are finite acoustic observations with different physical inputs. They do
not establish relative decoder sensitivity, process-memory peaks, battery drain,
operating life or unlimited runtime. See [session diagnostics](SESSION_DIAGNOSTICS.md)
for collection limits and reproduction.

### ADIF and log restoration

Real Android document-picker import/export/cancel, duplicate selection and review,
Unicode notes, exact CB dial Hz, imported provenance/editing, malformed/rejected
records, denied-write retry and stalled-pipe cancellation passed on the A51.
Full saved/pending restoration, repeat-restore skips, Activity recreation and
cold-process persistence also passed. A separate-UID receiver could read only
with a grant and received byte-exact shared content.

Actual SQLite checks covered schema 1→2 preservation, atomic rollback/retry,
idempotence, stale-preview refusal and future-schema/corruption preservation.
Original contacts, settings and runtime permissions were preserved; test records
were removed by identity. Pinned WSJT-CB writer/loader/field methods accepted actual
provider and SAF exports with CB calls, UTC and exact frequency retained. DXCC is
stubbed in that host harness. See [ADIF reproduction](ADIF.md#reproduce-the-compatibility-check).

## Historical feature evidence

The following sections retain observations at their original commits, including
older foreground-only behavior and test counts. Their scope limits describe those
checks; current session lifetime and supported features are summarized above.
Existing links and fixture provenance remain available for reproducing regressions.

## Samsung A51 result: R08

Device: **Samsung Galaxy A51 / SM-A515F, Android 13, ARM64**. No radio/audio
hardware was connected. The tested APKs came from
[CI run 42235684450](https://github.com/vash909/8CBdroid/actions/runs/42235684450),
PR head **`d2634e03ce36a6060dfc5c52c572bac8fc1e629d`**.
[PR #23](https://github.com/vash909/8CBdroid/pull/23) was merged as
`9744a2e1b86a82483eb9c4d1aeaa8c205c165cd5` after review.

Artifact ZIP digests, PR/run commit and installed APK hashes were verified.
A signing conflict required a reinstall; persistent app
files were backed up and restored byte for byte before launch.

| Probe result | Observation |
| --- | --- |
| Text / hash checks | 154 message cases and 96 hash-session scenarios passed. |
| Original desktop WAVs | Four exact payload decodes; 143, 164, 208, 200 ms. |
| Generated waveforms | 12 encode/decode cases passed; CQ encode 35 ms. |
| Recorded-slot cases | 12/12 passed through the production WAV reader and recorded decoder. |
| Recorded-slot times, corpus order | 160, 170, 165, 173, 200, 170, 184, 173, 144, 168, 163, 133 ms. |
| Post-test memory | PSS 31,786 KiB; allocated native heap 7,209,544 bytes. Neither is a peak measurement. |

The real UI/document-picker checks passed for:

- Empty UTC and an off-boundary UTC rejected before import.
- Clean CQ WAV: `CQ 1AT106`, offset 1000 Hz, DT +0.30 s and signal UTC +0.800 s.
- Noisy CQ WAV: same text, estimated SNR -3.8 dB against injected -4 dB.
- Corrupted data and pure noise: no valid frames.
- Short WAV: explicit sample-count error; subsequent valid import succeeds.
- Picker cancellation and retry, rotation with result retained, and restoration
  of the phone's original rotation setting.
- Force-stop/reopen: station preserved, transient recording/UTC discarded, then
  a fresh clean import succeeds.

These are short debug-build observations, not peak-memory, sustained-load,
thermal, battery, sensitivity or false-positive-rate measurements.

## R07 export evidence

[PR #22](https://github.com/vash909/8CBdroid/pull/22), tested head
`f0ff8c40eabbbe05c0111d937a67c2b35c5069d3`, used
[CI run 42200352693](https://github.com/vash909/8CBdroid/actions/runs/42200352693).
The A51 passed 12 generated waveforms, message/hash checks and four desktop WAVs.
UI checks passed generation, document export, invalid frequency/level,
loss-consent/reset, invalidation after edits and reopening.

The exported CQ WAV was **360,044 bytes**, SHA-256
`2aca24c402918763725ca19547197ee79b78a7043b3afd12e11ac79fb38d5618`.
It matched the phone probe's generated file byte for byte and passed the
original desktop channel routines through the known-time/frequency adapter.
This did not run the complete WSJT-CB desktop GUI decoder.

### R07 closure checks (PR #26)

On 2026-11-06 the same A51 passed the remaining generation/export checks:
rotation retained the generated result; cancelling the document picker retained
Save WAV, and a subsequent export succeeded. Original rotation settings were
restored. CQ and both directed hash orientations were exported through the real
Android picker at 1000 Hz / 40%, each as 360,044-byte PCM16 WAV.

| Message | Actual exported WAV SHA-256 |
| --- | --- |
| `CQ 1AT106` | `2aca24c402918763725ca19547197ee79b78a7043b3afd12e11ac79fb38d5618` |
| `<1AT106> 26AT101` | `602162e18be80226b6d604b6578ab1db7b74138cd46a9f0af5f3d0f6ebcc425b` |
| `26AT101 <1AT106>` | `3d7926fa841c2053f285b80eaa77742af94aa7b0cbd8d05791fd42b0cbb38eaf` |

The actual phone exports were opened through **File → Open** in the complete
installed **WSJT-CB 1.4.1** application. Its full FT8 file decoder displayed
`CQ 1AT106`, `<1AT106> 26AT101` and `26AT101 <1AT106>`, respectively, at 1000 Hz
and DT +0.3 s. CQ was loaded first to teach the hash. Files were copied without
PCM conversion and given UTC basenames `261106_120000.wav`, `261106_120015.wav`
and `261106_120030.wav`. An isolated desktop profile was used; radio, Tune and
TX were not exercised. The window's default band label does not establish a
27 MHz radio test.

Desktop binary SHA-256 (`/usr/lib/wsjtcb/bin/wsjtcb`):
`76337a8f5114256ce122feefdf60a28bbdce437234ada9fe33c8481fb4282e5d`.
Decoder binary SHA-256 (`jt9`):
`c7ecfe58e6f47f0daeab4239a956ee2bbb55e290f1f5163ff5043018d8b0bcd9`.
The same WAVs also passed the pinned channel adapter's exact payload/tone,
duration, level, ramp and limited spectral checks. Cold hashes remained `<...>`
there, as expected; the warm desktop session resolved them.

The new test-only instrumentation passed a real ContentResolver write failure,
visible error and successful retry with the exact CQ hash above. It also passed
the actual Cancel generation control with bounded queued work, cancellation
observed during native encoding, cleanup/no stale result, generation retry and
actual text-field rejection of `<...> 26AT101` with Generate disabled. Only the
queued-control check temporarily parks dispatcher workers; the separate active
native cancellation check uses the real encoder. No production backend is mocked.

The closure test was first qualified locally on the A51; the final verified CI
commit/run, APK hashes and repeated device results are recorded in
[PR #26](https://github.com/vash909/8CBdroid/pull/26). See
[the reproducible procedure](DEVELOPMENT.md#r07-device-checks).
This closes the outstanding R07 file-generation checks, not noisy reception,
RF interoperability, playback or a complete QSO.

## Samsung A51 result: R09

[PR #24](https://github.com/vash909/8CBdroid/pull/24) was merged as
`d9d797ec911c295f345151fdebc3be846f072881` after review. Its tested head
`66698752061e2198f73ec81652a6dd63d36b4864` came from successful
[CI run 42248909556](https://github.com/vash909/8CBdroid/actions/runs/42248909556).
The matching CI APKs were verified/installed on the same A51, preserving settings.

| Profile | Signals recovered | Unexpected frames | p50 / p95 / maximum |
| --- | --- | --- | --- |
| Fast | 32/34 | 0 | 148 / 235 / 246 ms |
| Standard | 32/34 | 0 | 160 / 257 / 275 ms |

Each profile used 40 fixed slots, including six negative controls. Five actual
native cancellations released in 5–17 ms; queued cancellation and third-request
rejection passed. Sampled maxima were 39,882 KiB PSS and 13,328,872 bytes native
heap, not exact allocator peaks. A 45-second soak completed 298 decodes. Android
thermal status was 0 before/after, no severe event was observed during the soak,
and reported battery temperature remained 21.4 °C at the sampled endpoints.
This finite corpus does not establish a statistical false-positive rate, usable
sensitivity or sustained-session qualification.

UI checks passed both profiles, profile/time display, stale-result invalidation,
negative WAV import, picker cancellation/retry, rotation and reopening with saved
station retained. Local validation included 762 JVM tests, lint/debug APKs and
native/reference regression checks. See [decoder bounds](DECODER_PROFILES.md).

## Samsung A51 result: R10

[PR #25](https://github.com/vash909/8CBdroid/pull/25) was merged as
`7cefb71c4cb4f3a5d2368ed57c99784df01f9abe` after review. Tested head
`eacb2d4a6a30b07ac9719c50ff4f44b5657e0c5a` used successful
[CI run 42258964880](https://github.com/vash909/8CBdroid/actions/runs/42258964880).
Local checks passed 774 JVM tests (689 core, 32 protocol, 53 app), lint and APK
builds. The verified CI APKs ran on the same A51 with settings restored byte for byte.

The built-in microphone reported 48 kHz mono PCM16 with the voice-recognition
fallback source; echo cancellation was disabled, AGC/noise suppression were
unavailable. Vendor processing remains possible. Capture converted to 12 kHz,
retained at most five seconds and exported a 120,044-byte diagnostic WAV.

The acoustic probe passed a 1000 Hz speaker-to-microphone tone and cancellation/
restart cleanup. With the nearby PC, 1500 Hz PC speaker → A51 microphone and
1000 Hz A51 speaker → PC microphone checks both passed through physical audio.
These are reference tones, not bidirectional FT8 or a radio QSO.

Main UI checks passed permission denial/retry, actual route and levels, bounded
buffer, stop/export, navigation away, rotation and background/reopening without
automatic restart. Rotation settings and saved station data were preserved.
Physical wired-headset detach testing was not performed; external inputs,
USB/wired interoperability, sustained capture and live decoding remain unqualified.
See [microphone capture](MICROPHONE_CAPTURE.md).

## R11 time synchronization and UTC capture

R11 adds NTP/GPS-only time correction, regional/custom NTP server
preferences and timestamped complete microphone slots. Manual offsets and an
unsynchronized fallback are excluded. See [UTC slots](UTC_RECEIVE_SLOTS.md).
Review builds on the Galaxy A51 (SM-A515F, Android 13) have exercised actual NTP
exchanges using an IPv4 address and a hostname, app-only correction, physical
speaker-to-microphone tone capture across two UTC windows, and a 360,044-byte
slot export. The actual UI also exercised regional/custom preferences,
permission denial/allow, measurement cancellation, cold microphone startup,
Stop and document-picker cancellation/retry. Timestamp startup and UI handoff
faults found during review have regression tests; the audio timing guard now
allows a declared 10 ms budget, also included in slot uncertainty.

The Galaxy S25 FE (SM-S731B, Android 17) passed real GPS measurement,
cancellation/retry and explicit application of the correction. With Wi-Fi and
mobile data disabled and no active default network, the actual UI also completed
a fresh GPS measurement/apply and the disabled-Location error/recovery flow.
GPS timing uncertainty remains unavailable rather than inferred from position
accuracy. These checks do not calibrate absolute satellite timing accuracy.

The S25 FE separately passed hostname NTP synchronization and physical
speaker-to-microphone capture across two complete UTC slots, reference-tone
recovery, 360,044-byte export and the unchanged-Android-clock check.

The automated offline GPS slot/export UI sequence did not finish because its UI
driver could not find the idle state after Stop. An automated complete offline
GPS slot/export pass is therefore not established. Complete-slot audio, export
and lifecycle evidence from the matching A51 build remains applicable; the
additional S25 FE capture/export probe used NTP.

Qualification must match the final CI APK. The tested commits, CI runs, device
results and qualification limits are recorded in
[PR #27](https://github.com/vash909/8CBdroid/pull/27). Previous-build evidence
does not qualify a changed backend.

GPS acquisition timed out on this A51, including outdoors. The cause has not
been diagnosed. The successful S25 FE measurements do not
qualify the A51 receiver or guarantee acquisition on other devices or sky views.

## R12 live local reception (PR #28)

Device: **Samsung Galaxy A51 / SM-A515F, Android 13**. The tested CI APKs came
from [run 42313349465](https://github.com/vash909/8CBdroid/actions/runs/42313349465),
commit **`6d5357d0e6c36e91b640f633dc25549914300939`**. Local checks and CI passed
813 JVM tests (709 core, 32 WSJT-CB, 5 NTP, 67 app), lint and debug builds.
The desktop reference job passed. Artifact digests and installed APK hashes
were verified; settings were restored byte for byte after the signing-conflict
reinstall.

The physical check used pinned desktop-generated WAVs, actual PC speakers and
the built-in phone microphone, with applied NTP time from `time.cloudflare.com`.
It supplied no PCM or decoder results to the phone and sent no LAN messages.

| Check | Observation |
| --- | --- |
| Consecutive complete slots | `CQ 1AT106`, then `<1AT106> 26AT101`; the second slot resolved the identity learned from the first. |
| Timing/work | Two complete UTC slots; last decode 157 ms. This is one measurement, not sustained-performance qualification. |
| Actual UI | The local-source heading and directed message were visible in the Audio screen. |
| Stop/restart | Results and learned calls cleared; the same directed fixture became `<...> 26AT101` after an explicit cold restart. Zero native calls remained after Stop. |
| Permission retry | Denied the real Android microphone prompt, verified the error, then granted it on retry and opened the actual recorder. |
| Profiles/mode | Fast/Standard controls, real Fast microphone capture, and disabling UTC assembly also disabling live mode passed. |
| Lifecycle | Rotation, background/reopen and leaving Audio stopped capture, cleared local results/cache and did not restart reception. |

The bounded physical helper finished in 78 seconds; the separate UI sequence
finished in 396 seconds. Temporary power/rotation settings were restored.
JVM tests also cover slow DSP/latest-slot replacement, 60-row history, unknown
and staged hashes, busy/deadline recovery, and cancellation with late results.
See [live reception](LIVE_RECEIVE.md) for reproduction and interpretation limits.
These checks establish acoustic foreground RX on this device, not RF/VOX, USB,
speaker TX, calibrated weak-signal performance or a complete QSO.

## R13 spectrum/waterfall (PR #29)

Device: **Samsung Galaxy A51 / SM-A515F, Android 13**. The qualified app and
instrumentation came from successful [CI run 42384811302](https://github.com/vash909/8CBdroid/actions/runs/42384811302),
commit **`c4ab82cc8969765f767df60890f2d8fdbe43b2cc`**. Local checks and CI passed
824 JVM tests (717 core, 32 WSJT-CB, 5 NTP, 70 app), lint, debug builds and the
desktop reference check. Artifact digests and installed APK hashes matched;
settings were backed up and restored after the signing-conflict reinstall.

The physical spectrum helper used independent 700/1900 Hz tones from actual PC
speakers into the built-in microphone, with the whole plot visible. It injected
neither PCM nor analyzer results. Plain spectrum capture required no time sync.
The display uses a fixed **2 Hz** cadence; 96 rows span about 48 seconds.

| Check | Observation |
| --- | --- |
| Sustained display | 242 analyzed windows in 120,971 ms; 96 retained rows, zero replaced windows, and progress at every one-second observation. |
| Frequency axis | Peaks at 700.1953 and 1901.3672 Hz; both tones passed all 120 observations within the 6 Hz tolerance. |
| Memory/work | PSS 155,359 KiB after a full-history warmup and 157,716 KiB at the end; maximum observed analysis 8,283 µs. |
| Actual controls | RX/TX buttons, graph tap, zoom 1×/4×, band pan, independent cursors, navigation, Stop and explicit cold restart passed. |
| Acoustic FT8 | NTP from `ntp.metas.ch`; received `CQ 1AT106` then `<1AT106> 26AT101`, selected the visible decoded-frequency marker into RX, and verified local-source text. Three complete slots; last decode 198 ms. |
| Session cleanup | Stop cleared results/history/hash learning and left zero native calls. A directed fixture after restart decoded as `<...> 26AT101`. |
| Separate UI checks | Real permission denial/grant retry, diagnostics expand/collapse, slider TX selection at 2220 Hz with RX unchanged, rotation, background/reopen and process recreation passed. |

The separate UI sequence used CI run 42383372135 / commit
`5bb1865baaf1239e68de57ffac9774e312c59f89`. Every unsigned app/engine APK entry
matched the qualified build; the subsequent change affected instrumentation
scrolling only, and both affected acoustic probes were repeated successfully.
The spectrum, live FT8 and separate UI helpers finished in 140, 101 and 342
seconds respectively. Final documentation-only CI APK identity and deployment
are recorded in [PR #29](https://github.com/vash909/8CBdroid/pull/29).

Process CPU during the two-minute spectrum check was 142,934 ms (about 1.18 CPU
cores on average). Android graphics recorded 352 frames after warmup, p90 81 ms
and 99.43% janky frames against Android's animation deadlines. These are debug
build diagnostics: the acceptance checks establish regular 2 Hz updates and
working controls, not 60 fps animation, battery efficiency or thermal endurance.
Memory measurements are snapshots, not peak or long-session qualification.

See [the spectrum guide](SPECTRUM.md) for reproduction, levels and display-only
cursor limits. This milestone does not qualify speaker TX, RF, USB or a QSO.

## Coordinated phone audio bench (PR #35)

On Samsung A51 / SM-A515F, Android 13 / ARM64, tested commit
`fb5ba9713144ea9e4258ab752b6e20ca2d290769` with successful CI run
[42689390307](https://github.com/vash909/8CBdroid/actions/runs/42689390307).
The matching app/test/probe APKs were verified by artifact and installed hashes.
Local checks passed 899 JVM tests, lint and debug builds.

Physical PC-speaker to phone-microphone reception passed before output and after
each of two scheduled even/odd phone-speaker slots. Silent latency calibration
also recovered an existing receiver. The microphone stayed closed during queued
waiting/playback; attempted starts were rejected, no receive DSP ran, and resumed
sessions discarded partial slots, old results and learned calls.

Both PC-microphone captures independently decoded `CQ 1AT106`, with matching
77-bit payload and all 79 observed tones through the pinned desktop adapter.
Estimated acoustic first-tone errors against UTC slot +500 ms were +24/+45 ms;
nearby PC capture anchors spread 1.8/9.4 ms. Neither active signal clipped.
Android presentation estimates were +7.8/+11.6 ms, with 180,000 frames per slot.
These are finite bench measurements, not guarantees of DAC or acoustic timing.
NTP uncertainty and the uncalibrated host microphone path remain relevant.

Stop, explicit microphone Stop, real separate-app focus loss, correction reset,
message edit, navigation, retained Activity recreation and profile cleanup
passed. Errors/cancellation did not resume capture; profile application cleared
recovery consent. See [the phone audio guide](PHONE_AUDIO.md) for reproducible
checks. Radio VOX/PTT, RF QSOs, USB audio and continuous background operation
are outside this evidence. Later changes and final APK checks are recorded in
[PR #35](https://github.com/vash909/8CBdroid/pull/35).

## Manual acoustic operation (PR #36)

Samsung A51 / SM-A515F, Android 13 / ARM64, ran matching CI app/test/probe APKs
for `700b6606a5cd9552d8767f1dfa1240e5862b69e1`, successful CI
[42703999857](https://github.com/vash909/8CBdroid/actions/runs/42703999857).
Local checks passed 972 JVM tests, lint and debug builds. Sixty-one manual
text/payload expectations match the pinned independently generated desktop corpus.
See [manual operation](MANUAL_OPERATION.md) for setup and limits.

The physical PC-speaker/phone-microphone scenario received desktop-reference CQ,
directed reply, report and RR73 messages. Operate's actual peer selection,
calibration, Enable TX and Send one slot controls emitted reply, R-report and 73
through the phone speaker. Each completed 180,000-frame slot disarmed TX and
recovered the previously active receiver with old results/learned calls cleared.
Warm receive context and fresh sessions after output were observed. This basic
scenario used even output slots; both scheduler periods have separate earlier
phone evidence, and the manual ViewModel's odd-slot selection is JVM-tested.

All three actual PC-microphone recordings passed the pinned desktop known-time/
frequency LDPC/CRC adapter with exact expected 77-bit payloads and all 79 observed
tones. The reply's destination remains `<...>` in the deliberately unseeded
adapter; its wire payload matches `<26AT101> 1AT106`. The other texts decoded as
`26AT101 R-12` and `26AT101 73`. Estimated acoustic onset errors against UTC slot
+500 ms were +56.7/+74.2/+70.2 ms, with nearby capture-anchor spreads
1.7/20.8/14.4 ms. These are finite acoustic bench observations, not DAC guarantees.
NTP RTT was 23.3 ms with reported uncertainty 22.6 ms.

Queued Stop, Stop during actual playback, edits, correction reset, real separate-
app focus loss, navigation, retained Activity recreation and profile cleanup
passed. Playback Stop cleanup took 111 ms in this observation; interrupted audio
was not added to Sent. The explicit two-second test tone recovered RX without
adding a message. Field/source and system microphone-permission denial/retry
checks passed on an application payload identical to this tested revision.

An earlier receive attempt observed a 338.9 ms hardware timestamp departure.
The existing 10 ms guard stopped capture and discarded the incomplete audio;
an explicit new session completed the full scenario. The guard was not relaxed.
This does not characterize long-session capture reliability. Further final APK/
UI checks are recorded in [PR #36](https://github.com/vash909/8CBdroid/pull/36).
No radio, RF QSO, CAT/USB qualification, AutoSeq or persistent QSO logging is
established by this acoustic scenario.

## Broader acoustic interoperability suite (PR #37)

The [acoustic bench guide](ACOUSTIC_INTEROP.md) defines the scenario inputs,
independently generated desktop expectations and physical reproduction steps.
Six phone outputs cover both even/odd periods and both initiating/answering roles.
Fourteen incoming messages include an 18 dB attenuated CQ, deterministic noisy
input, both hash orientations and finals for other calls. Every received message
must leave manual peer/message selection and TX state unchanged.

Acceptance requires physical microphone/speaker exchanges and independent
decoding of all six phone recordings. The installed WSJT-CB `jt9` searches the
timestamp-derived UTC recordings; the pinned known-time/frequency adapter
separately checks exact payloads and observed tones. Synthetic preflight checks
alone cannot satisfy this bench. Tested commits, CI artifacts, device identity,
measurements and outcomes are recorded in [PR #37](https://github.com/vash909/8CBdroid/pull/37).
The suite renews test time explicitly at safe idle boundaries when needed.
That historical matrix does not qualify the client’s current automatic NTP/GPS
refresh or correction holdover.
No RF contact, AutoSeq or sustained-operation qualification follows from this
finite acoustic matrix.

## CB QSO domain progression

The [JVM domain model](CB_QSO_PROGRESSION.md) separates observed messages,
qualified receptions, prepared output and successful sent callbacks. Its test-only
six-message relay uses pinned desktop-generated text/payloads; Android completion
expectations are explicit policy, not evidence of desktop audio completion.
Five shared safety scenarios also run in the separate Android probe. Broader JVM
cases cover both roles, numeric/slash calls, report bounds, duplicate/late events,
abort, peer replacement and stale tickets. Device/CI results belong in the feature
PR. The [local advisor](QSO_ADVICE.md) now connects qualified live decoding and
confirmed manual output. Explicit [foreground AutoSeq](AUTOSEQ.md) adds bounded
automatic execution; its device evidence is recorded separately from these domain callbacks.

## Local decode admission and QSO advice

The separate 25-case admission corpus runs original desktop parser/AutoSeq code
and an independent Fortran packer at O0/O2. Its test-only adapter compares actual
wire payload admission and next-message decisions, including explicit Android
safety differences. The six-message two-station relay also runs through payload
unpacking/admission. Shared scenarios execute in the phone probe; ViewModel tests
cover explicit application, receiver failure, time reset and partner-elsewhere Stop.
The manual acoustic phone suite additionally requires live report/final advice,
explicit button application without arming and closure after actual speaker output.
Exact tested artifacts and finite device observations are recorded in the feature
PR; synthetic callback traces alone do not qualify physical integration.

## Checks still pending

- Wider/noisier and multiple-signal reception, calibrated SNR, false-positive
  rates and large overlapping-signal workloads beyond the finite reference and
  acoustic corpora.
- Longer sessions and broader device/workload coverage beyond the A51/S25 FE
  15-minute checks; memory peaks, battery drain/life and wider thermal behavior.
- Physical OTG permission/detach, a documented radio/CAT connection, USB audio,
  CAT/PTT and actual radio/RF observations. Radio VOX is operator-configured. Bench speaker scheduling
  and phone audio recovery are covered separately above.
- Desktop LAN TX and live desktop interoperability checks, physical logging/automation
  through future CAT/USB backends. Local acoustic AutoSeq/logging and file-based
  ADIF exchange have separate completed qualification.

A JVM test, a successful APK build, an engine probe and a radio bench test are
separate evidence. Report each with its actual scope when updating this record.


## Foreground acoustic automatic execution

`CbAutoSequence` applies explicit CQ/answer intent, three-transmission repeat
limits, a two-minute no-progress timeout and a four-minute session limit. It
consumes the existing qualified admission/model facts, never raw text or LAN.
The foreground audio owner freezes each output and confirms actual playback.

The native decoder now accepts a separately typed 13.5-second actual receive
window without padding. Automatic output verifies and omits only generated
zero tail padding, recording 161280 actual frames; manual output and WAV slots
remain 180000. The unchanged echo guard and timestamp validation still apply.
Periodic selected-NTP refresh stages successful observations for a safe boundary;
failed requests retain the previous original expiry and show an accessible warning.
GPS remains explicit. Tests cover policy limits, timing integrity and failures.

[Physical reproduction](AUTOSEQ.md#reproduce-checks) requires eleven independently
decoded outputs across calling, answering and no-response cases, an actual lost
and repeated response, immediate following RX windows, a real NTP renewal and
interruption/lifecycle checks. Device qualification is recorded in the feature
PR; the implementation and offline probe alone do not establish an acoustic pass,
radio/RF behavior, hardware support or durable QSO logging.

## CB operating context

[PR #41](https://github.com/vash909/8CBdroid/pull/41) adds offline CB country labels
and display-only All/CQ/To-me filters. The 350-entry pinned country map and 1,249
lookup comparisons passed original C++ regeneration at O0/O2. Local validation
passed 1,032 JVM tests with no failures, errors or skips, 46 Python tests,
lint and debug/device-check builds.

The successful 110-second SM-A515F / Android 13 check used the matching APKs
from CI `43295359554`, commit `e93c80a7015ce6690325e5026d6201999b3a17aa`.
Three original desktop waveforms were received through the phone microphone:
`CQ 999ZZ999`, `1AT106 -07` and `CQ 26AT101`. Actual UI checks covered country
labels, no label for an unidentified sender, CQ/To-me counts, unchanged backend
rows, explicit peer/country selection, retained filter on Activity recreation
and explicit RX recovery/Stop. A real UDP exchange with a simulated desktop
verified LAN country/filter presentation and replay/off-air/low-confidence
labels. No output was armed or sent. Earlier attempts stopped at host playback
overlap or unreachable networks and are excluded from this full pass.

See the PR for final-head CI/APK identity and device evidence, and
[the feature guide](CB_OPERATING_CONTEXT.md) for reproduction. Worked history,
locator/distance display and radio/RF qualification are outside this change.

## Durable local QSO log

[PR #42](https://github.com/vash909/8CBdroid/pull/42) adds durable completion
reviews, operator-confirmed dial frequency, manual contacts, edit/search and
Worked filtering. The first schema creates a separate SQLite database without
converting or replacing the existing station/profile/time preferences.

The acquisition/UI/cold-reopen run used matching CI `43413234618` APKs at
`a9a979d8406f4f64b810cb6693618c8c1b751da3` on SM-A515F / Android 13. Real SQLite
checks passed restart/idempotence, concurrent duplicate saves, injected atomic
rollback/retry, optimistic editing, UTC provenance, manual/worked scoping,
future-schema refusal and preservation of corrupt bytes. The integrated check
completed one real acoustic automatic answer and created one durable review
candidate. Actual UI checks passed cancel, dial confirmation, an injected failed
database insert/retry, edit/search, manual cancel/save, draft recreation, Worked
with two real CQ receptions and cold-process persistence without RX/TX rearming.
Test entries were removed by exact IDs and the original logical log was verified
unchanged; no bench fixture remains as a worked contact.

The 239-second acquisition/UI/reopen run completed its device checks; initial
host analysis stopped because the selected Python lacked NumPy. Reanalysis used
the existing NumPy/SciPy environment and the unmodified saved microphone WAV.
All three phone outputs passed full desktop candidate search and original
packing/LDPC/CRC checks. Measured onset errors were −74.6 to −60.1 ms, within
the then-current 150 ms bound, with no clipping. The initial host did not persist
per-play launch timestamps before its analysis failure; the phone output UTC
and original capture timestamps remain in the retained evidence.

Local checks passed 1,042 JVM tests without failures/errors/skips, lint and
debug/device-check builds. Calling completion and abort behavior also have JVM
callback coverage. The PR records final-head CI/APK identity and phone evidence.
See [log reproduction](LOGBOOK.md#reproduce-checks). No CAT, USB, measured radio
frequency or RF-contact qualification is inferred from these software/bench tests.


## Continuous reception validation

The receive service and process-owned graph implement explicit microphone/LAN
continuity across screen navigation, Activity recreation, background and screen-off,
with notification Stop and non-sticky process-death behavior. Standard checks
include start/Stop command generations and service promotion before actual input/
socket start. The [real-phone reproduction](CONTINUOUS_RECEPTION.md#reproduce-phone-checks)
uses actual microphone FT8, interruptions and UDP traffic. Exact successful CI and
physical device evidence must be recorded in the feature PR before qualification;
implementation alone does not establish all Android/OEM or USB support.

## Continuous operating validation

The process-owned graph now also owns manual output, AutoSeq, station context
and log completion callbacks. The existing service promotes microphone sessions
with mediaPlayback before authorizing output; generation-bound authorization is
never restored. JVM tests cover failed promotion, stopped/replacement generations,
manual arm expiry and stalled generation/automatic-preparation watchdogs.

The updated [manual](MANUAL_OPERATION.md#reference-and-physical-checks) and
[continuous AutoSeq](CONTINUOUS_RECEPTION.md#reproduce-continuous-tx-and-autoseq)
checks exercise actual complete waveforms through lifecycle transitions, explicit
UI/notification Stop, permission/focus/profile failures, bounded retries and
headless completion staging. Match the successful CI APKs to the tested commit,
independently decode and measure the physical recordings, and record exact device
results in the feature PR. Prior foreground cancellation evidence remains
historical; it does not assert that navigation cancels current operating output.

## Chat checks

Run `./gradlew --no-daemon :protocol:irc:test :app:testDebugUnitTest`.
The IRC loopback test exercises the real socket reader and writer on a local
connection. It never uses the public service. The Android instrumentation
scenario `chat-ui` checks the offline tab, missing station, nickname collision,
rules acceptance, manual retry, send and receive, muting, incoming messages
while on Operate, saved identity change and session clearing with
an isolated station and a scripted chat backend.

For a controlled TLS check install the matching debug and instrumentation
APKs on an unlocked test phone. With Python 3, OpenSSL and ADB on the path,
run `python3 scripts/check_chat_phone.py`. Select the device via `ANDROID_SERIAL`
if needed. This stops the debug app, uses a temporary ADB reverse mapping
and runs `chat-recovery` against a loopback server. The test trusts an ephemeral
CA in its own TLS context. Private keys remain in a temporary directory on the
computer. The test covers registration, PING/PONG, a dropped socket,
rejoin while viewing Operate, ignored traffic, no resend, kick, rejection of a
wrong hostname and unknown issuer, and explicit retry cancellation. It checks
that the LAN listener remains active and the log snapshot stays unchanged.
A second local TLS client exercises a nickname collision, a message report
and a 250-message burst after blocking. The phone checks the recipient and
encoded mail draft, both report scopes and cancellation using an intercepted
email action. No email leaves the test device. JVM tests reopen the private
preference store and check failed writes.

The separate `chat-live` scenario connects to Azzurra and joins `#xzgroup` under
a synthetic test nickname, making the test connection visible to the network
and channel. Run only with permission. It sends no channel messages and
disconnects after checking the join. These scenarios leave saved Station data intact.
Live moderation, report delivery and public chat delivery require separate checks.

## Continuous local routes

Run the debug test APK with a saved station, a phone audio profile, microphone
and notification permissions. Disconnect radios and use low media volume.
Use a distinct run ID for each scenario and verify it in the cache report.

```sh
adb shell am instrument -w -e scenario usb-serial -e preview_run serial1 \
  net.vash.ft8cbdroid.test/net.vash.ft8cbdroid.validation.WaveformPhoneChecks
```

Check `cache/usb-serial-report.json` for one complete automatic waveform,
a fresh second preflight, Stop and uncertain release recovery. This uses
real speaker playback with a local FT-710 protocol fixture and simulated RX.

Run the same command with `continuous-routes` and a new ID. While it runs,
read `adb shell run-as net.vash.ft8cbdroid cat cache/receive-ready.json`.
Once the matching run reports `armed`, notification Stop and Activity
recreation have passed with a real microphone. Within 20 seconds run
`adb shell am force-stop net.vash.ft8cbdroid` to interrupt the test.
Run `receive-cold` with another ID and check `cache/receive-cold-report.json`
for no RX or TX restart. Physical USB, radio keying and RF remain unverified.

## Setup guide

Use the matching debug and test APKs on an unlocked phone. Save a valid
station, apply a phone audio profile, allow microphone and notifications,
and provide working NTP. Disconnect any radio.

```sh
adb shell am instrument -w -e scenario setup-guide -e preview_run setup1 \
  net.vash.ft8cbdroid.test/net.vash.ft8cbdroid.validation.WaveformPhoneChecks
```

Look for `setup_result=PASS` and the matching ID in
`cache/setup-guide-report.json`. The real path checks returning startup,
silent calibration, microphone RX and stopping an armed message from Settings
without sending it. A separate 320 dp, 150% text fixture uses an in-memory
blank station to check the guide, LAN selection and log navigation.
Rotate with the guide open and verify the current page and reachable controls.
Check that a missing permission offers Android settings and that returning
updates its status. The JVM suite covers text contrast and route/time state.

## Regression checks before distribution

- Install on a clean test profile, skip the guide and cold-start again. Update
  a configured older build in place using the same application ID and signing
  certificate and a higher version code. Verify that station and contacts
  survive and that RX and TX stay off. Keep the operator installation separate.
- Start offline without location access. Check the time warning, local logbook
  and idle TX. Deny microphone access, retry, revoke during RX and relaunch.
  Check LAN without a desktop and repeat Connect while a connection is pending.
- Run the log transfer and cold checks above, including older database versions,
  duplicate import, backup recovery and pending review. Use the
  [hold-to-answer check](AUTOSEQ.md#reproduce-checks) with bench audio.
- Run [concurrent chat and reception](SESSION_DIAGNOSTICS.md#concurrent-chat-and-reception).
  The JVM timing test injects an 11 ms departure during a partial window to
  exercise the A51 interruption path. Capture must stop, discard the incomplete
  audio and wait for an explicit restart. Check the device for unexpected TX,
  crashes and leakage of private station or chat data before accepting a build.
