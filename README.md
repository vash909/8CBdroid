# 8CBdroid

**FT8 for CB radio on Android.** Decode 11-metre signals through your phone's
microphone, reply through its speaker using your radio's VOX, and log the
contact on the phone. The app uses [WSJT-CB](https://github.com/vash909/WSJT-CB)
callsigns and message formats. You can operate without a desktop or chat account.

**Development build** · Android 8.0+ · ARM64 or x86-64 · English interface

[Get the debug APK](#install-a-development-build) · [Operator guides](docs/README.md) · [Build from source](docs/DEVELOPMENT.md) · [Test results](docs/VALIDATION.md)

| Setup guide | Operate · LAN reception | Settings |
| :---: | :---: | :---: |
| <img src="docs/images/setup-guide.png" alt="Setup guide showing station, phone audio and synchronized UTC" width="240"> | <img src="docs/images/operate-lan.png" alt="Operate showing CQ messages received over LAN, their signal reports and audio frequencies" width="240"> | <img src="docs/images/settings.png" alt="Settings with operating profiles, audio, time, LAN and USB controls" width="240"> |

*Galaxy A51 screenshots with a test station and simulated desktop traffic.*

## Install a development build

Open a successful [Android workflow run](https://github.com/vash909/8CBdroid/actions/workflows/android.yml)
on `main`, download **8CBdroid-debug** under **Artifacts**, extract the ZIP
and install `app-debug.apk`. You only need the app APK to operate.

Back up your log before updating. Debug signing keys can differ between builds.
If Android rejects the update, [check the installation instructions](docs/DEVELOPMENT.md#deploy-and-test-on-a-phone)
before removing anything. Uninstalling erases the app's local data.

## Receive your first FT8 messages

1. Open **Settings → Setup guide**. You can listen before saving a callsign.
2. Tap **Choose audio or LAN**, select **Phone / USB audio** and the built-in
   microphone, then tap **Back to guide**. Place the phone
   near the radio speaker. Check that the guide shows **UTC synchronized**.
   The app tries [NTP or GPS](docs/UTC_RECEIVE_SLOTS.md) automatically.
3. Tap **Start RX**, allow microphone access and notifications, then choose
   **View received messages**. Allow 15–30 seconds for the first complete window.
   **RX Hz** highlights nearby signals while decoding continues across the passband.

**Tap to inspect. A long press can transmit.** Tap a local message and choose
**Use peer** to review a reply. Holding a fresh, eligible local decode starts
**Auto answer** when the transmission requirements are met.

## Make a contact

Save your CB callsign and Maidenhead locator. Configure VOX on the radio,
select **Phone speaker** and tap **Calibrate speaker**. Check the radio dial, TX audio frequency, level and even/odd
period. With local RX running, choose **Enable TX → Send one slot** for a
[manual reply](docs/MANUAL_OPERATION.md) or start [AutoSeq](docs/AUTOSEQ.md).

Changing screens or locking the phone leaves an active session running.
Use **Stop TX** to cancel output or **Stop session** to stop both RX and TX.
When only reception is active, use **Stop RX**.
Review the contact and confirm the radio dial in [Logbook](docs/LOGBOOK.md).
A completed audio slot alone cannot confirm that the radio transmitted.

## Other ways to use 8CBdroid

| Task | Where to start |
| --- | --- |
| Monitor a desktop | [WSJT-CB LAN](docs/WSJT_CB_INTEGRATION.md) shows status and decodes and lets you review desktop contacts for import. LAN carries no audio and cannot start desktop TX. |
| Move contacts | [ADIF and backups](docs/ADIF.md) explains how to exchange saved contacts and preserve pending reviews. |
| Talk to other operators | [Chat](docs/INTERFACE.md#chat) connects to the public `#xzgroup` channel on Azzurra over TLS using your station identity. [Channel rules](docs/CHAT_MODERATION.md) apply. |
| Connect a radio over USB | **Experimental, hardware unverified.** Select the exact [Hamlib model](docs/HAMLIB.md). [USB CAT/PTT](docs/USB_CAT.md) and [USB audio](docs/MICROPHONE_CAPTURE.md#usb-reception) are separate options. |

## Support 8CBdroid

If 8CBdroid helps you make contacts, you can support development with
**Settings → Donate via PayPal**. Donations are optional. All features
are available without a donation.

## Development and licensing

See the [documentation index](docs/README.md) for audio tools, architecture,
[WSJT-CB compatibility](docs/WSJT_CB_COMPATIBILITY.md) and testing. Include
reproduction steps and remove private data when [reporting a bug](docs/DEVELOPMENT.md#reproduce-and-report-a-bug).

8CBdroid uses [GPL-3.0-only](LICENSE). See the [third-party notices](THIRD_PARTY_NOTICES.md)
and [distribution guide](docs/COMMERCIAL_DISTRIBUTION.md) for source and license obligations.
