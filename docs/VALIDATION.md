# Validation

[Device results](#current-device-qualification) · [Open checks](#checks-still-pending) · [Reference tests](#reproducible-coverage) · [Phone procedures](#phone-procedures) · [Earlier builds](VALIDATION_HISTORY.md)

## Current device qualification

[PR #66](https://github.com/vash909/8CBdroid/pull/66#issuecomment-7873036415)
tested `71d37ac` on a Galaxy A51 running Android 13. The
[Android and reference jobs](https://github.com/vash909/8CBdroid/actions/runs/50523882511)
passed. The installed app, device checks and engine probe matched the CI artifacts.
Local checks covered 1,203 JVM tests, lint and debug builds.

| Scenario | Observed result |
| --- | --- |
| First launch and upgrade | A clean install, skipping setup and a same-signer upgrade preserved the expected station state. These checks used an isolated debug application ID and local version codes. Play delivery remains untested. |
| Recovery | Offline startup without GPS, microphone denial and revocation, a missing desktop and process restart left TX idle. |
| Logbook | Migration, duplicate ADIF review and backup restoration preserved the original contacts and permissions. |
| Long-press reply | WSJT-CB independently decoded all three phone replies. The largest first-tone error was 47.1 ms against a ±200 ms acceptance limit. |
| Chat | The test used a local TLS server with a synthetic identity. It covered repeated connection attempts, disconnect, retry and channel isolation. |

### Concurrent chat and reception

During [21 minutes of microphone RX](SESSION_DIAGNOSTICS.md#concurrent-chat-and-reception)
the A51 continued in the background with the screen off. The phone received
126 ordered chat messages, applied two time renewals and decoded 40 slots
from 42 reference plays. Notification Stop worked. No unexpected TX, input
failure or decode failure was reported.

| A51 measurement | Earlier RX test ([PR #45](https://github.com/vash909/8CBdroid/pull/45)) | RX with chat (PR #66) |
| --- | ---: | ---: |
| Mean CPU cores, first 31 samples | 0.664 | 0.706 |
| Mean process PSS, first 31 samples | 124.5 MiB | 132.3 MiB |
| Charge level on external power | 75% → 85% | 100% → 100% |
| Complete windows / finished decodes, full session | 57 / 57 in 15 min | 80 / 79 in 21 min |
| Partial windows discarded | 3 | 3 |

The first 31 resource samples cover about 15 minutes. The separate window
checkpoint for the chat run was last updated at 872 seconds (55/55).
One complete window in the full run had no recorded decode outcome. A JVM
check reproduced that gap by cancelling work already in progress. The phone
report cannot establish the cause. Both runs used external power, so
these observations cannot measure battery drain.

### Earlier device builds

| Feature | Accepted PR head | Successful CI | Phone evidence |
| --- | --- | --- | --- |
| Continuous microphone/LAN RX | [`1e5ecdf`](https://github.com/vash909/8CBdroid/commit/1e5ecdfcb162ac622eaa7b5cc2a2d673fd1e9807) | [43475161685](https://github.com/vash909/8CBdroid/actions/runs/43475161685) | A51 / Android 13; [PR #43](https://github.com/vash909/8CBdroid/pull/43). |
| Continuous manual TX/AutoSeq | [`1625283`](https://github.com/vash909/8CBdroid/commit/162528353a714fcf36aa352c66d48fc100d23361) | [43530752589](https://github.com/vash909/8CBdroid/actions/runs/43530752589) | A51 / Android 13; [PR #44](https://github.com/vash909/8CBdroid/pull/44). |
| Diagnostic reports and sustained RX | [`01a7233`](https://github.com/vash909/8CBdroid/commit/01a7233bcac15a03fcca94156a1c355fdf0a5b95) | [44073029972](https://github.com/vash909/8CBdroid/actions/runs/44073029972) | A51 / Android 13 and S25 FE / Android 17; [PR #45](https://github.com/vash909/8CBdroid/pull/45). |
| ADIF and full log backups | [`3581c73`](https://github.com/vash909/8CBdroid/commit/3581c73047d288d07dfa1e3781451e5fbc288feb) | [44109098372](https://github.com/vash909/8CBdroid/actions/runs/44109098372) | A51 / Android 13; [PR #46](https://github.com/vash909/8CBdroid/pull/46). |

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

## Checks still pending

- Physical USB audio, serial permission and detach behavior, CAT/PTT and
  radio operation with documented phone, adapter, firmware and radio models.
  Phone audio tests alone cannot establish VOX keying or RF transmission.
- [Public chat](CHAT_MODERATION.md) delivery and live moderator response.
  Local TLS tests send nothing to the public channel.
- Longer sessions on battery, broader thermal and memory coverage, calibrated
  SNR, weak or overlapping signals and false positives. Check the window
  counters around cancellation and time renewals.
- Release-signed installs and upgrades. LAN tests use a scripted desktop for
  [contact import](WSJT_CB_INTEGRATION.md#review-desktop-contacts). The app
  does not implement remote desktop TX.

## Reproducible coverage

| Corpus/check | Scope |
| --- | --- |
| 240 complete-call + 75 type 4 predicates | Pinned desktop text admissibility. The complete-call results are compared with the Kotlin validator. |
| 82 packing cases + 15 hash vectors | Desktop payloads and callsign hashes. |
| 129 QSO traces + 72 generated-message payloads | Original desktop parser/generation/AutoSeq methods in a host adapter, not Android automation or a full TX lifecycle. |
| 154 message cases | Kotlin exact payload/cold-text or explicit rejection checks on JVM and phone. |
| 96 hash-session scenarios | Cold and warm lookups, collisions and state boundaries on JVM and phone. Ambiguous calls stay unresolved. |
| 131 channel vectors + 4 clean WAVs | Exact codewords/tones and independently generated desktop audio. Includes payloads whose text can be unsupported or lossy. |
| 21 generated PCM cases | Seven payloads at three frequency/level pairs; original desktop LDPC/CRC/unpacker with supplied synchronization, plus waveform measurements. |
| 12 recorded-slot cases | Four clean, four AWGN, two onset shifts, corrupted data with intact sync and noise-only rejection. AWGN SNR estimate within 3 dB at the injected test levels. |
| 20 acoustic events + RX reset | Reproducible numeric/slash exchanges, cold/warm hashes, degraded input and foreign finals; physical acceptance results are recorded in [PR #37](https://github.com/vash909/8CBdroid/pull/37). |

Use the [host commands](DEVELOPMENT.md#desktop-reference-and-native-checks)
and [reference manifests](../reference/wsjtcb/README.md) to reproduce these checks.
The [historical record](VALIDATION_HISTORY.md) retains the original device results
and revision-specific scope.

## Phone procedures

Install [matching APKs](DEVELOPMENT.md#deploy-and-test-on-a-phone). Start with
the [regression checklist](#regression-checks-before-distribution). Use the
[feature checks](DEVELOPMENT.md#phone-checks) for the routes under test.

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

### Chat checks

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

### Continuous local routes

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

### Setup guide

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

### Regression checks before distribution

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
