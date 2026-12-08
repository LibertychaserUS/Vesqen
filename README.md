<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/assets/vesqen-mark-inverse.svg">
    <img src="docs/brand/assets/vesqen-mark-primary.svg" width="128" alt="Vesqen logo">
  </picture>
</p>

<h1 align="center">Vesqen</h1>

<p align="center"><strong>An offline music player for Android. Every track comes with liner notes.</strong></p>

<p align="center">
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/latest"><img src="https://img.shields.io/github/v/release/Sumire-no-kai/Vesqen?color=7A4F00" alt="Stable release"></a>
  <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/Android-9.0%2B%20(API%2028%2B)-3DDC84?logo=android&amp;logoColor=white" alt="Android 9.0 and later"></a>
  <a href="https://github.com/Sumire-no-kai/Vesqen/actions/workflows/android.yml"><img src="https://github.com/Sumire-no-kai/Vesqen/actions/workflows/android.yml/badge.svg?branch=master" alt="Android CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-536B1E" alt="License: Apache 2.0"></a>
</p>

<p align="center">
  <a href="https://vesqen.sumirenokai.com">Website</a> ·
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/latest">Stable download</a> ·
  <a href="https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1">2.0 public beta</a> ·
  <a href="https://vesqen.sumirenokai.com/changelog/">Changelog</a> ·
  <a href="https://vesqen.sumirenokai.com/status/">Known issues and plans</a> ·
  <a href="https://vesqen.sumirenokai.com/privacy/">Privacy policy</a> ·
  <a href="https://vesqen.sumirenokai.com/support/">Support</a>
</p>

<p align="center"><strong>English</strong> · <a href="README.zh-CN.md">简体中文</a></p>

Vesqen plays local music on Android without an account. The Chain page shows the source file, decoding, processing and audio output, with the source and confidence of each reading.

| GitHub release | Version | What to expect |
| --- | --- | --- |
| Stable | [1.2.0](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v1.2.0) | Local playback, library, lyrics and Chain. Strict USB output uses Android's official path. |
| Public beta | [2.0.0-beta.1](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1) | Adds Vesqen's own USB output, DSD-to-PCM playback and optional storage scanning. |

The 2.0 public beta is a GitHub pre-release with limited device testing. Installing it over 1.2.0 keeps your app data. Returning to 1.x requires uninstalling Vesqen, which deletes your library records, playlists, favorites and settings.

## Features

<p align="center">
  <img src="docs/readme/now-en.png" width="250" alt="Now: the lyrics of Glass Harbor by Maren Holt">
  <img src="docs/readme/chain-en.png" width="250" alt="Chain page: the SYSTEM MIXED status and the pinned metrics">
  <img src="docs/readme/library-en.png" width="250" alt="Library: the song list with the A to Z index">
</p>

*Screenshots from Vesqen 1.2.0.*

- **Your library.** Finds music through Android's media library and in folders you add. Browse by song, album, artist, folder, genre or playlist, keep favorites, and edit a queue that is still there next time.
- **Formats.** Lossless FLAC, ALAC, WAV and AIFF, plus MP3, AAC, Ogg Vorbis and Opus, as far as your phone's decoders support them.
- **Background playback** with controls in the notification and on the lock screen.
- **The Chain page** shows the source file, the decoder, what AudioTrack and Android's mixer report, and the output route. Each value says whether it was measured, derived or estimated, and when it was observed. On Android 13 and later it also shows the Bluetooth codec, sample rate and bit depth Android reports.
- **Strict USB output.** In 1.2.0, a compatible USB DAC and a phone that exposes Android's official bit-perfect path are required. That path is available only on Android 14 and later.
- **Output verification records** can be imported. `BIT-PERFECT VERIFIED` appears only when a record signed by Vesqen's verification issuer matches the exact app build, phone and ROM, DAC, source format and output format.
- **Updates.** The GitHub version checks for new versions at most once a day, downloads only when you ask, verifies the file's SHA-256 and signature, and installs after Android asks you to confirm.
- **Device reports.** If something goes wrong, you can build a report of your phone, Android version and output path, see all of it, and then share, email or upload it.
- **Languages:** English, Simplified Chinese, Traditional Chinese and Japanese.

## What's new in the 2.0 public beta

- **Vesqen's own USB output.** When Android's official bit-perfect path is unavailable, Vesqen can send PCM directly to a compatible USB Audio Class device, including on Android 9 to 13. Chain shows the format sent, DAC volume and stream statistics.
- **DSD playback.** DSF and DSDIFF (`.dff`) play after conversion to PCM. Chain shows the conversion. In strict USB mode you can choose to pause on tracks that need conversion or continue playback with the reason shown.
- **Library and playback.** In the GitHub build, **Scan all storage** can find music, covers and matching lyrics in shared storage, on SD cards and on USB drives. The beta also deduplicates tracks found by multiple library sources, fixes ALAC playback on the tested Qualcomm device, and adds continuous playback across folders.

The [2.0.0-beta.1 release notes](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1) list the full changes and hardware limitations.

## Output states

| State | Meaning |
| --- | --- |
| `SYSTEM MIXED` | Audio uses Android's normal playback path, where the system may mix, resample or apply effects. |
| `BIT-PERFECT AVAILABLE` | A compatible USB output path is available. Strict playback has yet to start. |
| `BIT-PERFECT REQUESTED` | Vesqen is preparing the USB output and checking the settings for the selected path. |
| `BIT-PERFECT ACTIVE` | On Android's official path, the AudioTrack format, mixer settings and route match. On Vesqen's own path, its USB output is configured and is sending audio to the DAC. |
| `BIT-PERFECT VERIFIED` | A signed external measurement record matches the exact app build, phone and ROM, DAC, source format and output format. |
| `STRICT OUTPUT STOPPED` | Playback paused or stopped because strict output could not continue. |

The 2.0 beta also marks tracks played with an exception, such as converted DSD, with **This track is not bit-perfect** and explains why. Verifying the DAC's final output requires external measurement.

For how the player and Vesqen's own USB output work, see the [technical overview](docs/TECHNICAL_OVERVIEW.zh-CN.md) (in Chinese).

## Download and install

- **GitHub Releases.** Choose [the latest stable release](https://github.com/Sumire-no-kai/Vesqen/releases/latest) for regular use or the [2.0 public beta release](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1) to try 2.0. Each release supplies a signed APK and a SHA-256 checksum. The [Support page](https://vesqen.sumirenokai.com/support/#install-title) walks through installation.
- **App updates.** Vesqen 1.2.0 checks for stable releases. To join the public beta, install its APK from GitHub. The beta's updater offers subsequent beta builds. Google Play stays on the 1.x series and manages updates for builds it distributes.
- **System requirements.** Android 9.0 or later. Strict USB output requires compatible USB hardware. Android 8.0 and 8.1 can use [1.0.0-beta.3](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v1.0.0-beta.3).

The GitHub and Google Play builds use the same application signing key. Check the certificate with `apksigner verify --print-certs`.

`74:3E:96:FC:B7:1D:C5:81:88:49:68:19:A0:01:A2:7C:D8:8D:90:91:62:C5:AE:92:9C:87:BF:A2:9A:B8:62:93`

## Pricing and plans

All features are free in 1.x and throughout the 2.0 public beta. Library, playback, System output and Chain stay free. Starting with the stable 2.0.0 release, Pro features such as strict USB output have a 7-day free trial from first use, followed by a one-time purchase. There is no subscription or advertising.

The 2.0.0 plan includes wider USB DAC testing and sample-by-sample external measurements for the first verification record. Follow the [known issues and plans](https://github.com/Sumire-no-kai/Vesqen/issues/163) and [milestones](https://github.com/Sumire-no-kai/Vesqen/milestones).

## Privacy

Starting with the 2.0 public beta, **Scan all storage** is optional in the GitHub build. On Android 10, add music folders individually. The scan is off by default and keeps its results on your device. See the [privacy policy](docs/PRIVACY_POLICY.md) for the permissions and how to turn it off.

Playback and your library never use the network, and your library, playlists and play counts stay in the app's private storage on your phone. Since 1.0.0-beta.2 the app uses the network for three things, each of which you can turn off: usage statistics at most once a day with no ID attached (in the EU, EEA, UK, mainland China and South Korea, only if you agree), device reports you choose to upload, and, in the GitHub version, update checks. The [privacy policy](https://vesqen.sumirenokai.com/privacy/) ([中文](https://vesqen.sumirenokai.com/zh/privacy/)) lists what each one sends and how long it is kept. It is also inside the app, under Settings → Privacy policy.

## Known limitations

- **Stable 1.2.0.** Strict USB output depends on Android's official bit-perfect path, which many phones do not expose. The [1.2.0 release notes](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v1.2.0) cover its format, playback and library limitations.
- **Public beta 2.0.0-beta.1.** Vesqen's own USB output was tested on an iQOO 9 running Android 15 with a JBL Flip 7 USB speaker. Wider UAC2 and asynchronous DAC testing is still pending. DSD plays as PCM, and **Scan all storage** is unavailable on Android 10. See the [beta release notes](https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0-beta.1) for details.
- **Output verification.** No phone and DAC combination has an external bit-perfect verification record. Bluetooth playback is re-encoded by the phone.

See [known issues and plans](https://vesqen.sumirenokai.com/status/) for both release channels.

## Feedback and support

- **Questions and problems:** email vesqen@sumirenokai.com, in English or Chinese.
- **Discussions:** ask questions, share your phone and DAC setup, or suggest ideas in [GitHub Discussions](https://github.com/Sumire-no-kai/Vesqen/discussions).
- **Bugs and ideas:** [open an issue](https://github.com/Sumire-no-kai/Vesqen/issues/new/choose). Include the app version, phone model, Android version, DAC or headphones and the file format. For output problems, a screenshot of the Chain page helps. You don't need to turn on any logging.
- **Security issues:** follow [SECURITY.md](SECURITY.md) and please don't report them in public.
- **Support development:** if Vesqen is useful to you, you can support its development on [Buy Me a Coffee](https://buymeacoffee.com/edward_lee). It is voluntary and doesn't unlock any features.

## Building from source

You need JDK 25, Android SDK Platform 36, NDK 30.0.16248370 and CMake 4.1.2. The Gradle wrapper provides Gradle 9.5.0 and Android Gradle Plugin 9.3.2. `minSdk` is 28, `compileSdk` and `targetSdk` are 36, and the application ID is `io.github.sumirenokai.vesqen`.

```bash
./gradlew :app:testDebugUnitTest :usb-engine:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

On Windows, use `.\gradlew.bat` instead. Debug APKs are written to `app/build/outputs/apk/github/debug/` and `app/build/outputs/apk/play/debug/`, one per build flavor (see [versioning](docs/VERSIONING.md#build-flavors-and-channels)).

For previews and scrolling checks, use the Profile build. It isn't debuggable, it uses Release's R8 optimization, and it is signed with the local debug key:

```bash
./gradlew :app:installProfile
```

Keep `app/build/outputs/mapping/<variant>/mapping.txt` with any optimized APK so crash traces can be decoded. Release signing uses the maintainer's keys, which never enter the repository ([release signing](docs/RELEASE_SIGNING.md)). Versions come from [`version.properties`](version.properties) ([versioning](docs/VERSIONING.md)).

## Documentation

- Product: [PRODUCT.md](PRODUCT.md), [requirements](docs/PRD.md), [milestone overview](docs/ROADMAP.md)
- Design: [DESIGN.md](DESIGN.md), [visual identity](docs/brand/VISUAL_IDENTITY.md), [redesign direction](docs/redesign/README.md)
- Technical design: [technical overview](docs/TECHNICAL_OVERVIEW.zh-CN.md) (in Chinese), [USB architecture](docs/M7_USB_ARCHITECTURE.md) (in Chinese)
- Engineering: [architecture review](docs/ARCHITECTURE_REVIEW.md), [engineering casebook](docs/ENGINEERING_CASEBOOK.md), [development log](docs/DEVELOPMENT_LOG.md), [Media3 fade-in study](docs/MEDIA3_FADE_IN_STUDY.md)
- Releases: [release roadmap and schedule](docs/LAUNCH_BACKLOG.md), [beta checklist](docs/M4_BETA_RELEASE.md), [device acceptance](docs/M4_DEVICE_ACCEPTANCE.md)

## Contributing and license

Read [CONTRIBUTING.md](CONTRIBUTING.md) before proposing changes. Vesqen is developed by Sumire Studio and released under the [Apache License 2.0](LICENSE).

Vesqen is developed with the help of AI coding assistants (Codex and Claude Code). Contributions made with AI tools are welcome too; as with any change, you are responsible for reviewing and testing what you submit.
