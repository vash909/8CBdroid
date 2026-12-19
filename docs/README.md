# 8CBdroid documentation

[Project and APK](../README.md) · [Setup guide](INTERFACE.md#setup-guide) · [Device results](VALIDATION.md) · [Developer setup](DEVELOPMENT.md)

## Operate

| I want to… | Read |
| --- | --- |
| Set up a station and find the controls | [Interface](INTERFACE.md) · [Operating profiles](OPERATING_PROFILES.md) |
| Receive signals from a radio | [Time synchronization](UTC_RECEIVE_SLOTS.md) · [Microphone and USB input](MICROPHONE_CAPTURE.md) · [Live decoding](LIVE_RECEIVE.md) |
| Identify a station or adjust the display | [Countries and filters](CB_OPERATING_CONTEXT.md) · [Waterfall and cursors](SPECTRUM.md) · [Decoder profiles](DECODER_PROFILES.md) |
| Reply to a CQ or call a station | [Manual operation](MANUAL_OPERATION.md) · [Suggested replies](QSO_ADVICE.md) · [AutoSeq](AUTOSEQ.md) |
| Keep operating with the screen off or stop a session | [Background operation and Stop controls](CONTINUOUS_RECEPTION.md) |
| Monitor WSJT-CB on the same network | [Desktop setup](WSJT_CB_INTEGRATION.md#desktop-setup-and-phone-test) · [Review desktop contacts](WSJT_CB_INTEGRATION.md#review-desktop-contacts) |
| Save, edit or move contacts | [Logbook](LOGBOOK.md) · [ADIF and full backups](ADIF.md) |
| Join the operator channel or report a message | [Chat controls](INTERFACE.md#chat) · [Rules and moderation](CHAT_MODERATION.md) |

## Connect equipment and troubleshoot

- **Experimental USB** — Check [model support](HAMLIB.md) before configuring
  [serial control and PTT](USB_CAT.md). Select [USB audio input](MICROPHONE_CAPTURE.md#usb-reception)
  and [output](AUDIO_PREVIEW.md#usb-output) independently. Physical setups remain unverified.
- **Test audio with the radio disconnected** — [Generate a WAV](OFFLINE_WAVEFORM.md),
  [decode a recording](RECORDED_SLOTS.md), [preview playback](AUDIO_PREVIEW.md)
  or [schedule a single slot](UTC_AUDIO_SCHEDULING.md). See [phone audio](PHONE_AUDIO.md)
  for microphone recovery after playback.
- **Investigate a problem** — [Session diagnostics](SESSION_DIAGNOSTICS.md)
  describes the optional local report. [Bug reporting](DEVELOPMENT.md#reproduce-and-report-a-bug)
  lists useful details and what to remove before sharing.

## Build and verify

| Topic | References |
| --- | --- |
| Android project | [Build, deploy and test](DEVELOPMENT.md) · [Architecture](ARCHITECTURE.md) · [FT8 engine](FT8_ENGINE.md) |
| Evidence | [Device results and limitations](VALIDATION.md) · [Phone checks](DEVELOPMENT.md#phone-checks) · [Earlier measurements](VALIDATION_HISTORY.md) |
| Protocol | [WSJT-CB compatibility](WSJT_CB_COMPATIBILITY.md) · [LAN messages](WSJT_CB_INTEGRATION.md) · [Acoustic interoperability](ACOUSTIC_INTEROP.md) |
| CB messages | [Codec](CB_MESSAGE_CODEC.md) · [Callsign hash sessions](CB_HASH_SESSIONS.md) · [QSO progression](CB_QSO_PROGRESSION.md) |
| Desktop reference | [Sources and fixtures](../reference/wsjtcb/README.md) · [Packing vectors](../reference/wsjtcb/PACKING.md) · [QSO traces](../reference/wsjtcb/QSO.md) |
| Distribution | [License](../LICENSE) · [Third-party notices](../THIRD_PARTY_NOTICES.md) · [Commercial distribution](COMMERCIAL_DISTRIBUTION.md) |

Keep operator instructions in the feature guides, build commands in the development
guide and dated test outcomes in the validation record. Include the tested
revision, device and limits when reporting results.
