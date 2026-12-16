# Hamlib catalog, CAT and native API

**Settings → USB / CAT** includes an explicitly loaded model catalog and a
software-only Dummy check. Neither connects to a physical radio. USB descriptor
permissions remain a separate feature; discovery still opens no serial port.

## Experimental status reads

Select the exact radio in **USB / CAT**. **Use … in …** stages a model in
the named profile for review. Finish or discard other edits first. Save
and apply the profile, then follow [the USB guide](USB_CAT.md). This is
independent of the catalog's upstream capability flags.

| Backend family | Models covered by host transcripts |
| --- | --- |
| Yaesu NewCAT | FT-710, FT-991, FT-891, FTDX10, FTDX101D, FTDX101MP, FTDX1200, FTDX3000 |
| Kenwood | TS-2000, TS-480, TS-590S, TS-590SG |
| Icom CI-V | IC-7300, IC-7100, IC-7610, IC-705, IC-9700 |

Use default CI-V addresses. Reads target VFO A or the selected CI-V VFO.
Mode and RX/TX indications can refer to the current receiver or global rig
state. Split, memory operation, unsolicited frames, alternate addresses and
firmware variants are unqualified. A failed request closes the port. No
hardware combination has been verified.

The adapter opens a fresh pinned Hamlib rig with a private capability table
and no OS device path. It omits normal initialization and shutdown hooks
that may change radio settings. Explicit backend getters drive the transaction.
Linker wrappers intercept synchronous block writes, reads and flush requests
only on the calling thread. Exact model-specific query forms and response
structure are checked before backend parsing. A Yaesu identity mismatch stops
before any status query. There is no model guessing or raw command field.

The controller owns the worker and serial lock. Each frame has a 900 ms
budget including writes and fragments, with at most 12 exchanges, 128 bytes
per response and 4.5 seconds of transaction I/O. A five-second coroutine
timeout cancels the request. Native calls and driver I/O finish cooperatively.
Callbacks are synchronous and invalid after return. Recheck the adapter
against any new Hamlib pin before changing the supported set.

## Explicit changes

The native bridge remains restricted to getters. The serial owner uses a
separate typed encoder for one change between two Hamlib reads under one
lock, with an 11-second overall timeout. No generic setter, initialization
sequence or automatic retry runs. See [operator controls](USB_CAT.md#manual-controls).

- NewCAT uses the validated FA response width and MD0 for the main receiver.
- Kenwood uses 11 digits for FA. MD can target a different receiver, so
  mode changes are unavailable.
- CI-V uses commands 25 00 and 26 00 with the selected model's default
  address. Sideband selection clears data mode and retains the reported
  filter index. The controller requires a positive addressed acknowledgement
  before readback. The IC-9700 has no 27 MHz dial preset and remains status-only.

## Available behavior

Press **Load Hamlib models** to load compiled model IDs, manufacturers, names,
upstream driver status, serial rate ranges and declared read capabilities.
Search by manufacturer, model substring or exact numeric ID. Up to twelve
matches are shown; refine the search to find another model. Tap a row to inspect
its metadata. An upstream “Stable” driver status is not a tested Android setup.
No catalog selection grants USB access or enables frequency writes/PTT.

**Run Dummy check** opens only Hamlib model 1 (Dummy), sets its simulated
frequency to 27.265 MHz, USB mode and PTT off, reads them back and closes it.
The native API accepts neither a model ID nor a device path for this operation.
It uses no microphone, USB connection, network radio or physical PTT.

Catalog/search/selection results survive rotation in `HamlibViewModel`, but are
not durable operating profiles. Save model ID/version and serial preferences
separately in [Operating profiles](OPERATING_PROFILES.md); neither picker opens a radio. Controls admit one request at a time. Cancel
invalidates the request and discards late results; another explicit request can
retry. Finite native catalog/Dummy operations finish cooperatively before the
serialized native boundary is released; coroutine cancellation cannot interrupt
arbitrary C code. Catalog and Dummy calls never access an adapter.

## Source pin and build

- Hamlib **4.7.2**, release revision
  `40f63488fe0bd751b147f48d62fd217bf53713a0`.
- Official release archive URL and SHA-256:
  [`radio/hamlib/source.json`](../radio/hamlib/source.json).
- Built from source into `libeightcbdroid_hamlib.so`, separately from FT8 DSP.
  Android ABIs: `arm64-v8a` and `x86_64`, API 26, NDK 28.2.13676358.
- `scripts/build_hamlib.py` verifies the archive and patch hashes, uses explicit
  toolchains, bounds download size and subprocess time, and builds only the
  static library/dependencies. Binaries, extracted source and build state are
  generated under ignored build directories. No prebuilt Hamlib binary is committed.
- Android Gradle tasks prepare both ABI libraries before CMake configuration.
  GNU Make and `patch` are required in addition to the existing Python/SDK setup.
  No autotools regeneration or system Hamlib package is required.
- Native calls are serialized. The catalog is capped at 4096 entries and model
  IDs must be unique. Read flags describe backend function pointers, not
  successful operations on attached hardware.

The [upstream Android guide](https://github.com/Hamlib/Hamlib/blob/4.7.2/README.android)
uses API 28. This integration keeps API 26 by disabling desktop glob-based
microHAM discovery on Android and applying two narrow, hash-pinned patches:

1. Register the optional Android sensor rotator only when configured present.
   This build omits that rotator and supplies no fake sensor callbacks.
2. Compile the microHAM discovery-thread body only when its `glob` dependency
   exists, matching the existing discovery function guard. Android uses the
   no-glob configuration because `glob()` requires API 28 and desktop `/dev`
   discovery does not provide Android USB permission/access.

No radio command implementation is changed by these patches. Direct libusb,
INDI, Winradio, language bindings and the sensor rotator are excluded. The
catalog therefore describes this particular compiled configuration.

The USB bridge patch from
[JS8Call Android](https://github.com/JS8Call-improved/Android-port/tree/55d18d44100c990f6f7074615036c3aeca2924bb/android/hamlib)
was evaluated for applicability to stable 4.7.2. It is not included or linked:
the read path uses the bounded callback adapter described above.
A patch applying cleanly does not establish a working transport.

## Verify the backend

The normal `bash scripts/check.sh` includes the module's lint and both ABI
builds. For native host checks, install C/C++, CMake, Make and `patch`, then run:

```bash
timeout 900 bash scripts/check_hamlib.sh
```

This runs the same native adapter with the pinned source library and checks
catalog identities/metadata, representative manufacturer coverage, repeated
catalog loads, scripted CAT responses for all 17 enabled IDs, malformed frames, identity mismatch, recovery and twenty Dummy cycles. It opens no radio ports.

For a phone, install matching app/probe APKs from a successful CI run, then:

```bash
source scripts/env.sh
timeout 45 adb shell am instrument --user 0 -w -r \
  net.vash.ft8cbdroid.engineprobe/net.vash.ft8cbdroid.engineprobe.HamlibProbe
```

Alternatively run `bash scripts/check_hamlib_phone.sh` for a bounded check and
comparison with the report cached on the phone. Expect `hamlib_result=PASS`. The report records version, catalog count, ABI,
Android version, twenty Dummy cycles and three catalog reloads, and explicitly
states `hardware_tested=false`. It is cached privately in the probe app.
Also verify catalog search/details, empty results, reload, Dummy, rotation and
reopening through the real app UI. Evidence belongs in [validation](VALIDATION.md).

## Remaining work

Qualify [serial reads and changes](USB_CAT.md) with physical cables and radios. Frequency
and mode changes, PTT control and USB audio are separate capabilities.

Hamlib is LGPL-2.1-or-later, with bundled cJSON under MIT. Source pins, local
patches and license assets accompany the build; see
[third-party notices](../THIRD_PARTY_NOTICES.md). The application remains GPL-3.0-only.
