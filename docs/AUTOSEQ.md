# Local FT8 AutoSeq

Auto CQ and Auto answer use the applied local phone or USB audio profile.
Save your station, synchronize via NTP or GPS, select the matching input,
calibrate the output and start live FT8 RX. LAN and recordings cannot drive TX.
With VOX, set up keying on the radio.

For [experimental CAT](USB_CAT.md#one-slot-ptt), open the selected port and
read RX on the profile dial in upper sideband before starting. **Auto CQ**,
**Auto answer** and holding a fresh decode can all key the radio. Every slot
rechecks the radio and requires a confirmed return to RX. A competing status
read, a port change or a failed check ends the sequence. Reconnecting never
rearms TX. Read RX again and start explicitly. Physical USB is unverified.
Keep the radio within reach and stop TX there if release is uncertain.

On Operate, press
**Auto CQ**. It calls on the chosen period and follows the first qualified
addressed reply. To answer, select a complete decoded sender with **Use peer**,
review offset/period, then press **Auto answer**. Advice alone never starts
AutoSeq. Reports use the local SNR estimate until sent, then remain fixed.

Alternatively, hold a received local station row to select its sender, estimated
report, audio frequency and opposite UTC period and start **Auto answer** in one
explicit gesture. No additional Enable TX or Auto answer press is required.
A short tap continues to open details; **Use peer** alone continues to select
without transmitting. All normal output, time, profile and live-RX interlocks
still apply, and a failure is shown on Operate.

The hold accepts only a complete, CRC-valid, unambiguous sender in the active
receiver's latest complete window (up to 15 seconds after that window ends).
LAN, imported recordings, own-call echoes, unresolved hashes and older history
cannot start automatic output. Holding while output or AutoSeq is already active
does not interrupt or duplicate it. The first answer targets the next opposite
UTC period; if preparation misses its fixed deadline, AutoSeq stops rather than
transmitting late. After an ordinary 15-second decode, the next matching period
can be a cycle later; early AutoSeq reception supports the immediate response.

Auto CQ sends up to **20 calls** without a peer, with a compact **CQ n/20**
counter on Operate. Calling has an eleven-minute watchdog, enough for all twenty
normal alternating periods. After peer selection, the exchange retains three
copies per message, a two-minute no-progress timeout and a fresh four-minute
exchange limit. An overall 910-second watchdog also bounds preparation and cleanup. Completed
exchanges stop; another CQ requires an explicit new start. A lost message can
lead to a bounded repeat; duplicate or regressive messages do not invent
progress. Unknown hashes, unrelated finals and invalid messages retain the
[admission rules](QSO_ADVICE.md). Actual completed output confirms sent facts.

**Stop**, **Stop AutoSeq**, edits, a peer/period/source/profile change,
clock/latency failure, or an audio error cancel automatic work. An interrupted waveform is not added to Sent. Returning
to the page, regaining focus, refreshing time or recreating the process never
arms or restarts a stopped transmission. Once started explicitly, the operating
service preserves the exchange across navigation, Activity recreation, background
and screen-off. Use **Stop TX** or **Stop session** in the ongoing notification
or global in-app controls. Recalibrate when the twenty-minute latency measurement
expires. See [continuous sessions](CONTINUOUS_RECEPTION.md).

## Immediate response timing

Automatic reception decodes exactly 162000 genuine samples: UTC boundary through
+13.5 seconds at 12 kHz. The decoder consumes that length directly; it does not
pad an unrecorded tail. Gaps and initial partial windows are discarded. The
current automatic receiver keeps this timing after the exchange ends; a fresh
explicit Start RX selects ordinary 15-second reception again. Exported slots and
WAV import retain their 15-second contract.
Late signals outside the early observation can be missed. Late decoding never
causes a stale or shifted transmission: the fixed response deadline stops AutoSeq.

The generated slot remains 180000 samples. Automatic playback verifies its
leading/trailing silence, plays all 161280 frames through the complete 79-tone
waveform, and omits only the final verified zero padding. Sent and playback
reports record **161280 actual played frames**, not a claimed 15-second output.
Manual one-shot output still plays all 180000 frames. Audio remains exclusive:
the same coordinator releases output, waits the unchanged 500 ms echo guard,
then reopens the selected input with the existing timestamp-settling checks.

The early RX result supplies the next message before the following boundary.
The outgoing plan fixes that UTC boundary and requires preparation time before
its compensated command deadline. Device timing must pass the physical checks;
passing an offline decoder probe alone does not establish immediate RX recovery.

## Time renewal

NTP/GPS synchronization starts automatically with the saved source preference
at app startup. The other source is tried when the preferred source fails;
GPS requires previously granted precise-location permission. Successful time
updates wait for idle input/output boundaries and never change queued plans.
Corrections over 50 ms require review/application; the previous correction is
retained until then. No synchronization attempt starts or rearms audio.

Attempts run every ten minutes while visible or receiving. If neither source
can synchronize, an accessible warning icon links to Time synchronization.
An applied correction remains usable in holdover: ten-minute age or a failed
refresh does not stop RX, manual TX or AutoSeq. A new process still needs its
fresh automatic measurement. Clock jumps, route changes and audio/permission
failures retain their existing stop behavior. See [time synchronization](UTC_RECEIVE_SLOTS.md).

## Reproduce checks

Run the normal JVM/lint/debug checks and native controls. With matching CI APKs,
the offline probe also reports `early_receive_windows=20` for original desktop
and generated inputs. Those checks do not exercise audio devices.

For physical acceptance, install the same run's app, device-check and engine-probe
APKs, save station `1AT106` with a valid locator, apply a Phone profile and select
a working NTP service. Place an unlocked phone near physical PC speakers and
microphone. Use a synchronized Linux host with reference compilers, NumPy/SciPy,
PipeWire tools and an installed **WSJT-CB** `jt9` decoder:

Select physical ALSA speakers and microphone before starting. The runner pins
both stream targets so a Bluetooth default-device change cannot redirect the test.

```bash
source scripts/env.sh
timeout 4000 python3 scripts/autoseq_audio_checks.py \
  --output /tmp/8cbdroid-autoseq --jt9 /path/to/wsjt-cb/jt9
```

For a focused hold-to-answer check, add `--hold-answer` and use a new output
directory. It physically holds the row of a real acoustically decoded CQ and
qualifies one complete answering exchange with three independently decoded
phone waveforms. It does not repeat the full suite's calling, interruption,
screen-off or source-outage checks. Run `operate-layout` separately for RX
highlights, short-tap details and busy-state gesture blocking.

`--twenty-cq` qualifies twenty actual speaker waveforms, the visible CQ counter,
natural clock age beyond ten minutes, a dual-source warning and the real ten-minute
retry interval. Its outage fixture temporarily saves an unreachable NTP host and
reuses the genuine startup observation. Run it with GPS permission temporarily
denied so GPS cannot resolve the intentional outage; preserve/restore permission
and original time preferences. It does not simulate a satellite fix or qualify GPS
acquisition. The `time-startup` and `gps-startup` device scenarios separately test
fresh-process automatic acquisition without pressing Measure/Apply, persistence,
Activity recreation and the absence of automatic audio starts.

The test uses actual Operate buttons, five calling outputs with an intentionally
lost reply and repeated reply, three answering outputs and twenty no-response
CQs. All expected peer responses use the immediately following RX period; a
whole-cycle delay fails acceptance. It observes a real ten-minute time renewal,
then checks queued/playing Stop, edits, clock reset, focus, profile and microphone
access loss; navigation/recreation retain automation until an explicit Stop. The PC decodes each actual phone waveform with installed WSJT-CB
before supplying its response, using a genuine 15-second observation ending at
slot +13.4 seconds. It uses desktop depth 2 within the fixed next-response
deadline and accepts a complete decoded message printed before the decoder
process finishes. All twenty-eight
recordings must also pass depth-2 desktop candidate search,
independent original packing/LDPC/CRC with the exact recovered 77-bit payload,
desktop candidate synchronization and measured first-tone timing. The acoustic
limit is ±200 ms from UTC slot +500 ms. Nearby PC timestamp anchors must span
less than 30 ms. The search extends to ±250 ms to detect out-of-range peaks. All 79
observed hard tones and any LDPC-corrected symbol errors are retained in the
report; acoustic noise need not leave every hard decision error-free. Keep reports and ambient recordings private. Failed or
partial attempts do not constitute a full pass. An analysis-only replay uses
`--analyze-only` with the same output and decoder.

The test requires USB ADB. Its final time scenario saves/disables phone Wi-Fi
and mobile data, observes a real periodic failure and the warning link, restores
the original network states and respects the server request interval before an
explicit NTP retry/application. Use `--time-only` with a fresh output directory to
repeat this isolated phase against an unchanged app APK; keep its result separate
from the operating/audio report. No network or debug-phone settings are saved in
the public source tree. Time recovery must leave RX/TX and AutoSeq stopped.

The relevant PR records tested commit, CI, device, results and limitations.
This is acoustic software interoperability and inferred protocol completion;
it does not establish radio TX, an RF QSO or USB/CAT operation. The separate
[logbook checks](LOGBOOK.md#reproduce-checks) qualify completion review and storage.

Add `--continuous` to run interruption guards first, then calling and no-response
exchanges in the background and a complete answering exchange with the screen
off. This mode verifies the actual microphone/mediaPlayback foreground service
and omits the separate network-outage/UI-recovery phase. Both modes remove only
their staged bench log completions by ID; existing operator data stays intact.
