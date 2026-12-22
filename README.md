![](logo.png)
![](main.jpg)

# FT8 Unicode

[![Version](https://img.shields.io/badge/VERSION-1.1.0.261222-blue?style=for-the-badge)](https://github.com/BI3BJU/FT8_Unicode_Android)
[![Platform](https://img.shields.io/badge/PLATFORM-ANDROID-3DDC84?style=for-the-badge)](https://github.com/BI3BJU/FT8_Unicode_Android)
[![License](https://img.shields.io/badge/LICENSE-MIT-yellow?style=for-the-badge)](https://github.com/BI3BJU/FT8_Unicode_Android/blob/main/LICENSE)
[![Release](https://img.shields.io/badge/RELEASE-1.1.0.261222-blue?style=for-the-badge)](https://github.com/BI3BJU/FT8_Unicode_Android/releases)
[![Download](https://img.shields.io/badge/DOWNLOAD-APK-success?style=for-the-badge)](https://github.com/BI3BJU/FT8_Unicode_Android/releases)

**FT8 on Android — standard FT8 plus Unicode long-text messaging.**

FT8 Unicode is an Android derivative of FT8AF. It keeps all of FT8AF's standard FT8 operation, radio control, logging, map and waterfall features, and adds the **FT8 Unicode extension (i3=6)**: UTF-8 text is split into frames and sent over consecutive FT8 slots. A single message is limited to **143 bytes** (full UTF-8, including 4-byte characters such as emoji; about 47 CJK characters) and **16 frames** (about 4 minutes). Standard FT8 clients treat i3=6 as an unknown message type and ignore it, so normal operation is unaffected.

The Android app is based on [FT8AF](https://github.com/patrickrb/FT8AF) and uses the same over-the-air FT8 Unicode protocol as the JTDX-based Windows version, so Unicode messages can be exchanged directly in both directions.

## FT8 Unicode extension frame format

The FT8 Unicode extension uses the standard FT8 physical layer and channel coding (15-second slots, 79 8-FSK symbols). Only the meaning of the 77-bit payload changes:

```text
[d72: 72 bit][f2: 2 bit][i3: 3 bit = 110]
```

- Packing: `P = (d72 << 5) | (f2 << 3) | 6` (bit 76 is transmitted first)
- Unpacking: `f2 = (P >> 3) & 3`, `d72 = P >> 5`, `i3 = P & 7`

| f2 | Meaning | d72 |
|---|---|---|
| 0 | Tail frame | 8 data bytes + 1 CRC-8 byte |
| 1 | Non-tail frame | 9 data bytes |
| 2/3 | Reserved (ARQ) | Ignored |

### Encoding

1. Strip leading and trailing spaces; an empty message is rejected (`EMPTY_TEXT`).
2. UTF-8 encode (1–4-byte characters; the surrogate range and U+0000 are rejected).
3. `L ≤ 143` bytes; frame count `N = max(1, ceil((L + 1) / 9)) ≤ 16`.
4. Pad on the right with `0x00` to `9N − 1` bytes.
5. `CRC8 = CRC-8/ATM` (polynomial `0x07`, initial value `0x00`, no reflection, xorout `0x00`) over all `9N − 1` bytes.
6. Framing: the first `N − 1` frames have `f2 = 1` (9 bytes per frame); frame `N` has `f2 = 0` (8 data bytes + CRC-8).

### Capacity

| Frames N | Data bytes | Duration |
|---:|---:|---|
| 1 | 8 | 15 s |
| 2 | 17 | 30 s |
| 4 | 35 | 1 min |
| 8 | 71 | 2 min |
| 16 | 143 | 4 min |

A CJK character is about 3 bytes, an emoji or other supplementary-plane character 4 bytes; ASCII is 1 byte per character.

### Test vectors

CRC check value: `CRC8("123456789") = 0xF4`.

| Text | Frames | f2 | P (hex) |
|---|---|---|---|
| `A` | 1/1 | 0 | `0x82000000000000019E6` |
| `Hi` | 1/1 | 0 | `0x90D20000000000012A6` |
| `1234567890123` | 1/2 | 1 | `0x626466686A6C6E7072E` |
| `1234567890123` | 2/2 | 0 | `0x60626466000000010A6` |

> Padding is `0x00`; for `1234567890123` the CRC covers 17 bytes (13 text bytes + 4 padding bytes) and has the value `0x85`.

### Decoding

- Only `i3 = 6` is processed; `f2 = 2/3` are reserved and ignored.
- Frames of the same session must be within 10 Hz (inclusive) of the audio frequency of the first frame; more than 10 Hz starts another session.
- `f2 = 1`: append 9 bytes; more than 143 bytes → `INCOMPLETE_OVERFLOW`.
- `f2 = 0`: append 8 bytes and verify the CRC-8.
- Timeout: 3 slots with no new frame after the last received frame (4-frame window = 60 s) → `INCOMPLETE_TIMEOUT`.
- Text is decoded incrementally as UTF-8; invalid sequences are replaced with U+FFFD; trailing `0x00` padding is removed.
- A missing intermediate frame inserts one `U+FFFD` (`�`) placeholder per missing frame to preserve byte alignment.
- States: `COMPLETE` / `INCOMPLETE_CRC` / `INCOMPLETE_TIMEOUT` / `INCOMPLETE_OVERFLOW`; **incomplete messages are displayed as well**.
- Half-duplex: echoes and duplicate decodes inside our own transmit slots are discarded.

### Limitations

- No frame sequence number or session ID: interleaved transmissions can contaminate each other; duplicate frames rely on implementation-level deduplication.
- No retransmission or acknowledgement; a lost intermediate frame causes misalignment, which the CRC can flag as incomplete.
- Maximum message length is 143 bytes; longer text must be split by the application.
- Text must not contain U+0000 (it conflicts with the `0x00` padding byte).
- FT8 clients without this extension treat i3=6 as an unknown type and continue to work normally.

## Features

### FT8 Unicode extension

**Receive**

- 7th "Unicode" tab; processes only `i3=6` frames, in parallel with standard FT8 decoding;
- multi-frame reassembly (up to 16 frames), cross-frame CRC-8 verification; missing frames are shown as `�`;
- per-frame streaming display: partial/assembling text appears as soon as the first frame arrives and is extended by later frames;
- complete, CRC error, timeout, overflow and receiving states are shown in the message header and state text;
- the history list is reloaded from `FT8_Unicode.txt` after a restart.

**Transmit**

- Type text in the Unicode input field (up to 143 UTF-8 bytes) and tap Transmit;
- waits for the next 15-second slot and transmits consecutive frames, up to 16;
- the UI shows `Bytes sent/total`, `Frames sent/total`, `Time sent/total`;
- normal completion clears the input field and resets all three counters to zero;
- manual stop keeps the input field and total values, and resets the sent count to 0;
- Unicode is available only in FT8; switching to FT4/FT2 or other modes hides the panel and aborts transmission.

**Saved format**

The history file is in the app's private directory `files/FT8_Unicode.txt`, one plain-text record per line:

```text
2026-12-15 08:31:00  27.265MHz  1250Hz  received_complete 一二三四五
```

- Two spaces separate the UTC time, frequency, audio offset and state; one space separates the state from the message body;
- frequency is the actual dial/base frequency (`xx.xxxMHz`), offset is audio Hz;
- state is a fixed English code (it does not change with the UI language): `transmit_complete`, `transmit_abort`, `received_complete`, `received_error`, `received_incomplete`;
- the UI header shows localized state text (e.g. `received_complete` → "Received complete");
- old JSON Lines records are ignored and not migrated;
- the log-file feature has been removed; `FT8_Unicode.log` and other ft8 data files are no longer created.

### Bands and frequencies

- The band/mode panel lists all bands (built-in and custom), including hidden bands;
- the first row is the fixed custom entry `Custom (xx.xxxMHz)`; tap it and enter **`xx.xxx`** (MHz, 3 decimals, no `MHz` suffix) to switch frequency temporarily;
- temporary custom frequencies are not saved; after a restart the previous band is restored;
- the band picker is a dropdown; selecting a band sets the rig frequency and clears decodes.

### Standard FT8 features

**Receive**

- real-time decode list: UTC slot grouping, callsign, SNR, DT, audio frequency;
- filters: All / CQ calls / CQ POTA / new DXCC / new zones, etc.;
- Hunt: automatically follow/call stations of interest, with configurable minimum SNR and related options;
- map and waterfall (adjustable spectrum width, continuous scrolling, UTC slot time marks);
- background receive: a foreground service keeps listening and recording while the screen is off or the app is in the background.

**Transmit**

- manual text entry or CQ calling, AutoSeq;
- TX1/TX2 slot selection, TX frequency, power/volume control, Tune;
- message generation, automatic callsign/grid fill, QSO panel and call queue;
- output volume, ALC/SWR protection and other radio controls.

**Radio and audio**

- USB CAT control (Icom, Yaesu, Kenwood, Elecraft, Xiegu, FlexRadio, Guohe, truSDX and Hamlib-driven rigs, etc.);
- USB audio, Bluetooth and network rig control;
- audio input/output device selection, RX channel, input gain, per-band volume memory;
- frequency calibration, PTT method (CAT/DTR/RTS/VOX), Data/PKT mode, etc.

**Logbook and services**

- local QSO log, ADIF import/export, callsign/grid/distance information;
- automatic log upload to Cloudlog / Wavelog and QRZ.com (when enabled);
- POTA page (activation, sharing, upload);
- PSK Reporter reporting (when enabled).

**UI and languages**

- Jetpack Compose + Material 3 UI with 7 tabs: Decode, Map, Waterfall, POTA, Logbook, Unicode, Settings;
- English plus 17 localized languages: Arabic, Czech, Spanish, French, Indonesian, Italian, Japanese, Korean, Dutch, Polish, Portuguese, Brazilian Portuguese, Russian, Turkish, Ukrainian, Simplified Chinese, Traditional Chinese;
- Android 13+ per-app language selection and an in-app language switch;
- decode depth Fast/Balanced/Deep, default **Balanced** (fewer noise false decodes);
- "Auto-sync clock from decodes" is off at startup and the clock correction is reset to zero.

## Interoperability with the Windows version

FT8 Unicode for Android and FT8 Unicode for Windows use the same over-the-air protocol and decode each other directly:

- standard FT8 messages are fully compatible and unaffected by the extension;
- `i3=6` Unicode extension frames (72-bit data + 2-bit f2 + i3) work in both directions;
- no gateway or text conversion is needed: both programs transmit and receive the same FT8 waveform at the same audio offset;
- verified with Android `1.1.0.261222` and Windows `2.2.159.261222` (JTDX-based);
- Unicode text requires both ends to run a build that supports i3=6.

## Install

Download the latest APK from the Releases page, or build it yourself:

```bash
cd ft8_unicode

# Windows
gradlew.bat assembleDebug

# Linux / macOS
./gradlew assembleDebug
```

Build requirements:

- JDK 17
- Android SDK 36
- NDK 27.0.12077973
- CMake 3.22.1
- AGP 8.9.1 / Gradle 8.11.1 / Kotlin 2.0.21

Debug APK output:

```text
ft8_unicode/app/build/outputs/apk/debug/app-debug.apk
```

Install on a connected device:

```bash
gradlew.bat installDebug
```

Signed release build (signing information supplied through Gradle properties):

```bash
gradlew.bat assembleRelease ^
  -PRELEASE_STORE_FILE=D:\path\to\BI3BJU.jks ^
  -PRELEASE_STORE_PASSWORD=****** ^
  -PRELEASE_KEY_ALIAS=key0 ^
  -PRELEASE_KEY_PASSWORD=****** ^
  -PSIGN_ONLY=true
```

`-PSIGN_ONLY=true` disables R8 obfuscation/resource shrinking (signing only).

Current version:

- **Version:** `1.1.0.261222` (versionCode 5)
- **Application ID:** `radio.bi3bju.ft8_unicode`
- **Display name:** FT8 Unicode
- **Minimum Android:** 6.0 (API 23)
- **Target Android:** 16 (API 36)

## Native code

The FT8 Unicode extension codec lives in `ft8_unicode/app/src/main/cpp/ft8af_glue/`:

- `ft8u.c` / `ft8u.h`: UTF-8 validation, message packing, 77-bit frame assembly, CRC-8, multi-frame receive reassembly and deduplication;
- `ft8u_jni.cpp`: JNI interface (`Ft8uNative`: `pack`, `frameBits`, `crc8`, `pushPayload`, `drain`, etc.).

The standard FT8 DSP core is a vendored copy of [kgoba ft8_lib](https://github.com/kgoba/ft8_lib), pinned to the commit recorded in `ft8_unicode/app/src/main/cpp/ft8_lib/FT8_LIB_PIN.txt`; the FT8AF-specific FFT/waterfall, resampling, rig control and USB audio glue also live in `ft8af_glue/`. Everything is built from source by the NDK/CMake toolchain into `libft8af.so`.

Tests:

- Android instrumented tests: `app/src/androidTest/.../ft8u/Ft8uCodecTest.kt`, `Ft8uTxTest.kt`;
- host-side test scripts: `app/src/main/cpp/ft8af_glue/run_host_tests.ps1` / `.sh`.

## Heritage and acknowledgements

FT8 Unicode for Android is based on [FT8AF](https://github.com/patrickrb/FT8AF), which is derived from [FT8CN](https://github.com/N0BOY/FT8CN) by **BG7YOZ** (hosted by **N0BOY**). Rig CAT control, the USB serial/audio stack, UI theme and logbook all carry over from that lineage, and the FT8 Unicode (i3=6) extension was added on top.

Thanks to the FT8CN authors and to the WSJT-X team (K1JT, K9AN, G4KLA, N9ADG, DL3WDG and others) for the FT8 protocol and implementation. The Windows version is based on JTDX.

## License

MIT. See [LICENSE](LICENSE).

## Privacy

No ads, no analytics, no telemetry. See [privacy.md](privacy.md).

---

## About

Built by:

- **Patrick Burns — [K1AF](https://www.qrz.com/db/K1AF)**
- **Reid — [N0RC](https://www.qrz.com/db/N0RC)**
- **BI3BJU** — FT8 Unicode extension and Android maintenance

Project: <https://github.com/BI3BJU/FT8_Unicode_Android>

73.