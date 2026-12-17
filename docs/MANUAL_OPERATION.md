# Manual FT8 operation

**Operate** sends one FT8 message at a time. [AutoSeq](AUTOSEQ.md) and
hold-to-answer require phone input and output with VOX. LAN is receive-only.

## Experimental USB and CAT routes

Physical USB and radio interoperability remain unverified. Keep the radio
within reach. A cable failure can prevent PTT release.

1. Save your station. In Profiles, choose Audio / VOX or USB CAT and choose
   Phone or USB audio for each direction. For CAT select the exact model,
   serial settings and reference dial. Save and apply the profile.
2. Select the matching input in Audio & source. Synchronize time. In Operate,
   select the actual output and press **Calibrate USB** or **Calibrate speaker**.
   A USB device change requires selection and calibration again. Check the
   [routing limitations](AUDIO_PREVIEW.md#usb-output) before connecting a radio.
3. Start live FT8 RX. With VOX, set dial, mode and keying on the radio.
   With CAT, open the port in **USB / CAT** and read RX in upper sideband
   on the profile dial before each send. Only [supported NewCAT models](USB_CAT.md#one-slot-ptt)
   can key. A stale or mismatched read blocks output. No automatic tuning occurs.
4. Return to Operate. Review the route, dial, message, level and period.
   **Enable TX** arms one slot. **Send one slot** can key the radio.
   Stay on Operate until playback and release finish. Leaving the page or
   backgrounding cancels hardware output. Use **Stop TX** to cancel explicitly.
5. Check RX on the radio. An uncertain release requires immediate manual
   intervention and a new RX read on the same model. Only successful playback
   and, for CAT, confirmed release allow automatic input recovery and a Sent entry.

## Prepare phone audio with VOX

1. Save a complete CB callsign and locator in **Settings → Station**. Apply a
   profile with **Phone** input and output, and select the built-in microphone.
   The profile's reference dial is entered configuration, not radio readback.
2. Let startup synchronize NTP/GPS automatically, or measure/apply manually in
   **Time synchronization**. Check any source-outage warning. Return to
   **Operate**, select **Phone speaker** and press **Calibrate speaker**.
   Silent calibration expires after twenty minutes; recalibrate when necessary.
3. Press **Start RX** and grant microphone permission. Live FT8 reception must
   be active before enabling or sending a message. Plain Monitor is insufficient.
4. Set **TX Hz**, audio level and Even (00/30) or Odd (15/45). The TX cursor also
   selects the output frequency. Output accepts 200–2900 Hz; the RX/display
   cursor extends to 2950 Hz. These controls do not tune or filter the radio.
5. **Test tone · 2 s** explicitly plays a two-second tone with short ramps and
   100 ms silence at both ends. It disarms TX, pauses reception and never adds
   an FT8 message to Sent. Audio level is a digital amplitude, not calibrated RF power.

## Exchange messages

Tap a received row to open **Message details**. **Use peer** appears there only for an integrity-checked local message with a complete,
unambiguous CB sender different from your own station. It suggests a reply,
opposite UTC period, TX audio frequency and editable estimated SNR report.
**Use peer** never enables TX. **→ RX** in the same dialog changes only the RX cursor
and its ±25 Hz received-row highlight. You can instead
enter a complete **CB peer** manually; unknown hashes cannot supply an identity.

Holding a fresh local station row is a separate explicit command: it selects the
sender and starts [Auto answer](AUTOSEQ.md), including automatic TX on the next
matching period when all interlocks pass. Use a short tap for details without
starting output. RX highlighting never filters or narrows decoding.

Choose CQ, Reply, Report, R-report, RR73 or 73. Templates follow the pinned
WSJT-CB FT8/NONE rules, including its one-callsign reports and hash orientations
for long CB calls. For example, with `1AT106` and peer `26AT101`, Reply is
`<26AT101> 1AT106`, Report is `26AT101 -07`, and R-report is `26AT101 R-07`.
The report field is an editable estimate, not a calibrated measurement.

Editing **TX message** creates a custom message. Inspect **Encoded** before
sending. Select free-text mode explicitly when wanted; its limit is 13 encoded
characters. Lossy content changes require consent, which any edit revokes.
Unsupported input, unresolved placeholders and incomplete CB identities block TX.

Press **Enable TX**, then **Send one slot**. Enabling alone produces no audio; an unused arm expires after two minutes.
The message, payload, peer, level, output, period and time mapping are frozen for
one slot with at least two seconds of preparation margin. A changed correction
cancels rather than moving the transmission. The microphone and decoder are
stopped and joined for the entire wait and output; no self-decoding occurs.

After successful playback, audio ownership is released, a 500 ms echo guard
passes, and the previously active receiver is reopened if its setup is
still valid. Old samples, results and learned hashes are cleared; the first
partial receive slot is discarded. Choose and enable the next message manually.
[Local QSO advice](QSO_ADVICE.md) shows qualified progress and a suggested template.
**Use suggested message** applies it and disables TX; it never sends. **Reset QSO**
clears tracking. The model records protocol completion only after the required
received evidence and actual local final output. There is no automatic repeat,
answer, retry or final-message output in manual mode. Completed model exchanges
become pending reviews in the separate [persistent logbook](LOGBOOK.md).

**Sent** retains up to 30 completed audio slots in the current process, with
slot UTC and text. It confirms complete audio playback only: it cannot confirm
radio keying, RF output, receipt by another station or a completed QSO. It is not
a persistent log. Interrupted slots are omitted; audio already emitted before
Stop cannot be recalled.

## Stop and recovery

**Stop** cancels queued/playing audio, disarms TX and stops reception. Message,
peer, report, period, frequency, level or output edits also cancel/disarm.
Source/profile/station changes, audio-focus loss, an invalid or explicitly reset time mapping or
calibration, and route changes require explicit recovery. Output errors never
restart RX. Check the displayed error, start RX and enable/send again; nothing
resumes silently. The session notification and every page expose **Stop TX**
while armed or active; **Stop session** ends RX and TX together.

With phone input and output, VOX and an explicitly started microphone session, navigating, recreating the
Activity, switching apps and screen-off preserve the same manual output owner.
Speaker selection/calibration and QSO tracking survive these transitions.
Standalone calibration/tone without RX and Message tools previews remain
foreground-only. Applying a profile or changing operating setup clears speaker
selection/calibration. A new process restores neither queued work nor armed TX;
station/profile/server preferences remain saved. Cancelled output cannot silently
resume its paused input. See [continuous sessions](CONTINUOUS_RECEPTION.md).

## Reference and physical checks

`python3 scripts/manual_messages_reference.py --check` verifies 61 template/text/
payload expectations extracted from the independently generated pinned desktop
QSO corpus. JVM tests cover CB peer selection, encoding consent, frozen one-shot
work, cancellation, expiry, failures and fresh-process state.

For an acoustic bench, save station `1AT106` with a valid locator and apply a
Phone input/output profile. Install matching app/test/probe APKs, grant microphone
permission and leave the phone unlocked near physical PC speakers and microphone.
Use the desktop compiler setup in [development](DEVELOPMENT.md), then run:

```bash
source scripts/env.sh
python3 scripts/phone_audio_checks.py --manual --output /path/to/new-private-directory
```

`--ntp-host HOST --ntp-port PORT` selects a real nearby NTP reference. The host
generates incoming WAVs using pinned original WSJT-CB channel routines, plays
six incoming messages acoustically, including RRR and a foreign final, and records three outgoing phone messages with physical
microphone timestamps. The phone checks actual Operate controls, manual peer/
message advice/application without arming, actual report/final progression through
confirmed output, RX/output recovery, cold/warm receive context, bounded tone,
Stop, edits, focus loss, time reset, actual navigation/Activity destruction and
rotation through complete output, notification Stop, a real unused-arm watchdog
and profile cleanup. It removes only its staged bench log fixtures by ID.
Independently decode all recorded outgoing payloads/tones and measure onset;
Android playback counters alone are insufficient. These are acoustic software
checks, not radio/RF observations or the complete desktop GUI/search pipeline.
Keep recordings and settings backups private. See [validation](VALIDATION.md)
for observed results and [UTC scheduling](UTC_AUDIO_SCHEDULING.md) for timing limits.

The broader [acoustic interoperability suite](ACOUSTIC_INTEROP.md) checks complete
calling/answering exchanges, numeric/slash peers, cold/warm hash context,
attenuated/noisy input and foreign finals. It also runs the installed desktop
decoder's full candidate search against physical recordings of phone output.
