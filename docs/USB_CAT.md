# USB serial transport

**Experimental · hardware unverified**. Opening a port sends no CAT commands.
The port does not route audio. Some drivers
or adapters can change control lines during initialization or flow control.
Check the wiring before opening, especially where a line can activate PTT.

## Open a port

1. In **Settings → Operating profiles**, choose USB CAT, select a catalog model
   and set baud, data bits, stop bits, parity and flow control. Save and apply.
2. Open **Settings → USB / CAT**, tap **Find USB devices** and request access
   for the intended adapter. Cancellation discards the pending callback. Android
   controls the system dialog and may still retain a grant.
3. Check the displayed parameters and choose **Open device … · port …**.
   Ports are numbered from one on screen. Unsupported settings fail without
   silently substituting defaults. A busy port can be retried after release.
4. For a [supported model](HAMLIB.md), tap **Read radio status**. The result
   is a single snapshot in Hz with mode and RX/TX status. It never sets the
   dial or authorizes TX. The app clears a previous result on a new request.
   If a read fails, verify the model, settings and cable before reopening.
5. Use **Cancel opening** or **Close port**. Switching tabs or rotating keeps
   the session. A profile change, permission loss detected on refresh, unplug
   or destruction of the owner ends it. Recheck access and select a port
   explicitly after reconnecting. Android may still remember a permission.
   Opening the port alone sends no commands. Reconnection is manual.

The ten-second open timeout cancels the request. An in-progress blocking
driver call must return before cleanup can finish. Late handles are closed.
The internal byte API accepts 1–4096 bytes and a 1–5000 ms timeout. Reads
accumulate fragments under one deadline and fail closed on incomplete input.
To select a model from **USB / CAT**, tap **Load Hamlib models**, search
for the exact name (for example **FT-710**), choose the matching row and
tap **Use FT-710 in …**. Verify the profile name, baud and framing before
saving and applying. The app never derives a radio model from a USB chip.

## Manual controls

Use VFO A or the selected CI-V VFO in normal receive mode. Check the
model and radio display before sending. After **Read radio status**, the
available **Set** buttons send immediately. They change the radio dial
or sideband independently of station settings, logged values and audio offsets.

| Models in the [status table](HAMLIB.md#experimental-status-reads) | Dial in Hz | Sideband |
| --- | --- | --- |
| Yaesu NewCAT | 27265000 or 27045000 | USB or LSB |
| Kenwood | 27265000 or 27045000 | Unavailable |
| Icom except IC-9700 | 27265000 or 27045000 | USB or LSB, data mode off |
| IC-9700 | Unavailable | Unavailable |

Each tap first checks the dial, mode and RX/TX state again. If anything
changed, no setting command is sent. A verified result requires all three
fields to match the expected state after the change. A mismatch shows the
actual values and requires another explicit read. A timeout, unplug or
cancellation can leave an applied change unconfirmed. Check the radio
before reopening. The app never retries or rolls back a write automatically.
No status read or setting change starts a transmission.

## One-slot PTT

**Experimental · hardware unverified.** Only the eight Yaesu NewCAT models
in the [status table](HAMLIB.md#experimental-status-reads) offer this action.
A disconnected cable, stalled driver or stopped Android process can prevent
release. Keep the radio within reach and check its own TX indication.

For [manual sends in Operate](MANUAL_OPERATION.md), the applied USB CAT
profile binds each arm to a matching RX snapshot on the reference dial.
For [AutoSeq](AUTOSEQ.md), read RX once before starting. Each automatic
slot gets a fresh preflight on that same port and profile. Only a confirmed
release permits another slot. A competing read or change invalidates the
sequence. Use the notification to stop TX even after leaving Operate.

Both speaker and USB output are supported in Operate. The steps below cover the
separate speaker-only Message tools action.

1. Open the applied model and read RX on 27265000 or 27045000 Hz in USB.
   Check the actual dial, audio input, VFO and radio settings. Do not use split.
2. In **Settings → Message tools**, prepare [one timed slot](UTC_AUDIO_SCHEDULING.md)
   with a synchronized clock, generated message, phone speaker and measured latency.
3. Choose **Queue with CAT PTT…**, review the model and dial and confirm
   **Transmit one slot**. Stay on the page. Ordinary preview, calibration,
   **Queue one UTC slot**, and VOX profiles never send PTT commands.
4. Use **Stop TX** to cancel. A change to the session, leaving the page or
   a playback error also cancels. No slot repeats. Read status before another attempt.
5. If RX is unconfirmed, stop transmission at the radio immediately. Check
   the connection, reopen the same model and explicitly read RX to clear
   the warning. No automatic reconnect or rearm occurs.

The controller rechecks identity, frequency, mode and RX near the slot.
It targets key-on 600 ms before the scheduled player command and requires
a positive TX status with at least 100 ms left. It sends OFF after playback
plus a 100 ms tail, or immediately on cancellation. A 17-second watchdog
bounds the intended key interval independently of audio completion. Release
is best effort and requires an RX reply. A CAT response cannot verify RF.

## Discovery and permission

The **Settings → USB / CAT** page can enumerate attached USB devices, show VID/PID and device
ID, identify serial drivers/port counts and request Android access to a recognized
serial interface. Attach/detach updates the list while the app process is alive.
Tap **Find USB devices** for an initial or manual refresh. Permission requests
are explicit, one at a time, and can be retried after denial.

Discovery opens no USB device or serial port,
changes no baud rate or control line, and sends no CAT/PTT command. Access granted
means Android permission only; it does not mean that a radio is connected. Unknown
USB devices remain visible but cannot be selected for a serial permission request.
A USB audio interface may legitimately have no recognized serial driver.

## Chosen approach and dependency

Use Android `UsbManager` plus Java USB serial drivers, following the approach in
[FT8CN CableSerialPort](https://github.com/N0BOY/FT8CN/blob/a98fbfaec379a0c7a07d2a50c27be223aef948d8/ft8cn/app/src/main/java/com/bg7yoz/ft8cn/connector/CableSerialPort.java).
Its [prober](https://github.com/N0BOY/FT8CN/blob/a98fbfaec379a0c7a07d2a50c27be223aef948d8/ft8cn/app/src/main/java/com/bg7yoz/ft8cn/serialport/UsbSerialProber.java)
identifies `usb-serial-for-android` as its source. This project uses the upstream
library rather than copying FT8CN's connector or its vendored driver snapshot.

Dependency: `com.github.mik3y:usb-serial-for-android:3.11.0`, MIT license, from
[JitPack](https://github.com/mik3y/usb-serial-for-android/tree/3.11.0). The Gradle
repository filter allows only this module from JitPack. The upstream license is
included in APK assets and linked in [third-party notices](../THIRD_PARTY_NOTICES.md).
Descriptor discovery and permission handling use no native driver. A separate
source-built Hamlib library now exposes a model catalog and software-only Dummy
check; it does not consume these USB grants or open ports. See [the Hamlib guide](HAMLIB.md).
The separate status bridge uses the Android-owned open port.
[Operating profiles](OPERATING_PROFILES.md) can save a Hamlib model/version and
serial preferences. Saving never binds an adapter or opens a port.
The FT8 DSP library remains separate from CAT.

Use only the default prober's recognized devices. Do not force an unknown device
into a serial driver. Distinguish identical adapters by Android device path and
ID, not vendor ID alone. Permission callbacks must match the pending request URI,
path and device ID, and the current Android grant is rechecked. Removed devices
invalidate pending requests. Receivers are owned by the ViewModel's application-
context inventory and are unregistered when the owner is cleared; no Activity is
retained. UI rotation preserves the inventory through the ViewModel. No operation
starts automatically when permission is granted.

See [Android USB host documentation](https://developer.android.com/develop/connectivity/usb/host)
for enumeration, permission and device lifetime.

## Phone verification

Without OTG hardware:

1. Install the debug APK, open **Settings → USB / CAT** and tap **Find USB devices**.
2. An OTG-capable phone with nothing attached should report **No USB devices
   found**; a device without host support should explain that host mode is unavailable.
3. Rotate, switch tabs and reopen the app. There should be no automatic permission
   request, crash or claim that a radio is connected. Verify English text with a
   non-English phone locale.

When a data/OTG adapter and serial interface are available:

1. Attach the interface, refresh and record phone/Android version, interface
   chipset, VID/PID, driver and port count. Verify it against the actual hardware.
2. Tap **Request USB permission** for one interface. Deny the Android prompt:
   the app should show denial and allow retry. Retry and grant: it should show
   access granted without opening a port.
3. Detach while a permission prompt is pending; dismiss it and confirm the device
   disappears. Reattach and ensure the old callback cannot grant access to a new
   request. Rotate during a prompt and verify the result reaches the retained owner.
4. If available, attach two adapters with the same VID/PID and verify permission
   state belongs to the selected device only. Test a non-serial USB device as well.
5. With a suitable test adapter, open each port separately, close and reopen.
   Check denial, busy port, unsupported parameters and unplug during opening
   and after success. No reconnect, automatic data or CAT/PTT command is expected.

With the matching debug and test APKs installed, run the isolated Android check.
It scans the actual inventory, stages FT-710 without saving and exercises
a simulated two-port adapter with loopback sockets. It verifies fragmented
JNI status reads, dial and mode changes, mismatch recovery, TX rejection, busy retry, close, detach during a read and wrong identity.
It also exercises the PTT confirmation dialog, a low-level 15-second phone
speaker slot using fixture time, Stop, unconfirmed release and explicit RX
recovery. It never requests real USB access or opens a physical interface.

```sh
timeout 120 adb shell am instrument -w -e scenario usb-serial -e preview_run local \
  net.vash.ft8cbdroid.test/net.vash.ft8cbdroid.validation.WaveformPhoneChecks
adb exec-out run-as net.vash.ft8cbdroid cat cache/usb-serial-report.json
```

Check for instrumentation code -1 and a matching run with result PASS.

Automated JVM tests cover permission-state isolation, retry, duplicate-request
blocking, removal, replacement, revocation and ViewModel cleanup. They do not test
the Android system dialog or physical USB interoperability. No phone/interface
combination is certified by the discovery feature; physical OTG/CAT tests remain
pending. Current accepted checks are recorded in [validation](VALIDATION.md).

## CAT support boundary

No radio/OTG-cable combination is qualified. For hardware validation:

- Compare a snapshot against the radio display and record mode, firmware,
  VFO, interface, settings and results without exposing serial numbers.
- Check each supported preset and sideband against the display in RX. Restore the original settings manually.
- Verify permission, connection, identity/frequency read, repeated reconnect and
  unplug with the documented phone/radio/cable. Keep CAT and USB audio separate.

A recognized FTDI/CP210x/CH34x/CDC or other serial interface is transport support,
not evidence that every radio behind it speaks the same CAT protocol.
