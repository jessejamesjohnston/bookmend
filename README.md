<p align="center">
  <img src="docs/images/icon.png" width="96" alt="Bookmend icon: a closed navy book with a crack held together by three coral stitches">
</p>

<h1 align="center">Bookmend</h1>

<p align="center"><b>Recovery drives for Chromebooks and Googlebooks, made on an Android device.</b></p>

<p align="center">
  Bookmend downloads Google's official image for your model and writes it to a USB drive. No other computer needed.
</p>

<p align="center">
  <a href="../../releases/latest"><b>Download the latest release</b></a>
  &nbsp;·&nbsp; <a href="https://merrimentlabs.com/bookmend">merrimentlabs.com/bookmend</a>
  &nbsp;·&nbsp; <a href="https://merrimentlabs.com/privacy/bookmend">Privacy</a>
  &nbsp;·&nbsp; <a href="#install">Install</a>
</p>

<p align="center"><sub>Android 8.0 or newer · phones, foldables, tablets and Googlebooks · no account, no ads, no analytics · Apache License 2.0</sub></p>

<table>
  <tr>
    <td width="25%"><img src="docs/images/welcome.png" alt="The welcome screen lists a USB drive, a possible adapter and an internet connection, with Get started and Use an image file below"></td>
    <td width="25%"><img src="docs/images/versions.png" alt="An Acer Chromebook's versions: Stable marked Recommended, then Long-term support candidate and Beta, each with its download size and the drive size it needs"></td>
    <td width="25%"><img src="docs/images/confirm.png" alt="A sheet asking to erase a 64 GB Samsung drive for the Acer Chromebook 514, with a Hold to erase and write button and Cancel"></td>
    <td width="25%"><img src="docs/images/ready.png" alt="The finished screen: the drive is ready and matches Google's checksum, then four numbered steps to recover the Chromebook with the right keys"></td>
  </tr>
  <tr>
    <td>What you need, before anything starts.</td>
    <td>Pick the model and version.</td>
    <td>Erasing takes a deliberate hold.</td>
    <td>Checked, then the steps to recover.</td>
  </tr>
</table>

## What it does

When a Chromebook or Googlebook can't start, Google's fix is a recovery drive made on another computer. If the broken one was your only computer, that's where it stops. Bookmend makes the drive from your phone, tablet or a second Googlebook. **Writing it erases the USB drive.**

- **Finds your model.** Type the code from a Chromebook's recovery screen, or browse every model in Google's catalogs by manufacturer.
- **Checks before it erases.** Only USB storage is listed, and a drive that's too small is stopped before anything downloads. Erasing takes a press and hold, or with TalkBack and similar settings, a dialog that names the drive.
- **Proves the result.** The download is checked against the checksum Google publishes, and every byte written is read back from the drive and compared.
- **Survives a shaky connection.** A dropped download picks up where it stopped. You can use another app meanwhile, but swiping Bookmend out of **Recents** stops the write, and **Stop and erase** erases the drive.
- **Tells you what's next.** The finished screen shows the recovery steps, with the right keys for a Chromebook or a Googlebook.
- **Writes your own image file too.** **Use an image file** takes a recovery image you already have. Bookmend can't tell a genuine image from a lookalike, so use one you trust.

Downloads cover the models in Google's public catalogs. A Googlebook that isn't there yet can't be recovered this way, by Bookmend or by Google's own tool.

## A look around

<table>
  <tr>
    <td width="33%"><img src="docs/images/drives.png" alt="Six USB drives with their status, including a 64 GB drive, a 4 GB drive that's too small, an unreadable card reader and a busy drive"></td>
    <td width="33%"><img src="docs/images/flashing.png" alt="A write in progress with a percentage, wavy progress bar, time estimate, reminder to keep the drive plugged in and Stop and erase"></td>
    <td width="33%"><img src="docs/images/about.png" alt="Settings: the About block with Bookmend 0.1.5, Merriment Labs, Source code, Privacy, Open-source notices, License, Check for updates with its weekly switch, Help and Contact"></td>
  </tr>
  <tr>
    <td>Every drive says what it is. Too small or busy shows in red, with the reason.</td>
    <td>Progress, time left, and one way out.</td>
    <td><b>Settings</b> holds the <b>About</b> block.</td>
  </tr>
</table>

<img src="docs/images/laptop.png" alt="The welcome screen in a Googlebook window: the introduction and Get started on the left, what you'll need on the right">

<img src="docs/images/wide.png" alt="A wide window with the Chromebook list on the left and the Acer Chromebook 514's versions on the right">

In a wide window, the introduction and supplies sit side by side, as do the model list and versions. Light and dark follow the system.

<p align="center"><img src="docs/images/welcome-dark.png" width="300" alt="The welcome screen in dark mode"></p>

The tests render these images with invented data. `scripts/readme-images.sh` copies them here.

## Your data

Bookmend has no account, no ads, no analytics and no crash reporting, and we receive nothing. Images stream straight to the drive, and none is kept on your device. If a write ends before Bookmend can tell you, it keeps one sentence about it until you've seen it. Android's backup is off.

The app contacts:

- **Google's download server** (`dl.google.com`), for its three public recovery catalogs and the image you choose. Any other download address is refused.
- **GitHub** (`api.github.com`), when you choose **Check for updates**, and once a week if you turn that on. It's asked for the latest release, with nothing about you or your device.

On Android 17, **Continue On** can hand your model choice to another device of yours, through Android and not through us. It hasn't been tried between real devices yet.

The [privacy policy](https://merrimentlabs.com/privacy/bookmend) lists every permission and has the details.

## Install

Download `bookmend-<version>.apk` from the [latest release](../../releases/latest) and open it on a device with Android 8.0 or newer. Android asks you to allow installs from your browser or file manager, because the app doesn't come from a store.

You also need a USB drive you can erase, and a device that can host one. Most Chromebooks need 8 GB, some need 16 or 32 GB, and Googlebooks need 32 GB. Bookmend shows the size for your model.

To check that the file is the real one, compare its SHA-256 with `SHA256SUMS` in the release. To check who signed it, run `scripts/release.sh --verify bookmend-<version>.apk` from a clone of this repository. It needs `unzip` and the Android SDK's `apksigner`, and compares the signing certificate with Bookmend's:

`D4:DD:79:8A:C8:E4:D8:10:75:F8:FB:A2:FA:6E:61:73:BB:5F:1E:0D:1C:C8:E2:BE:84:42:8F:EB:51:48:D1:5C`

`apksigner verify --print-certs bookmend-<version>.apk` prints the same value as

`d4dd798ac8e4d81075f8fba2fa6e6173bb5f1e0d1cc8e2be84428feb5148d15c`

For new versions, use **Settings**, **About**, **Check for updates**, and turn on its switch to check once a week. You can also watch this repository's releases, or add it to [Obtainium](https://github.com/ImranR98/Obtainium). Bookmend never downloads or installs an update itself.

## How it's built

**Catalogs and downloads.** The Kotlin app matches Chromebook recovery codes against hardware IDs. Googlebooks are listed by name. It accepts only HTTPS downloads from `dl.google.com`, checks SHA-1 for Chromebook downloads and MD5 for Googlebook downloads, and resumes interrupted transfers only if the file still matches.

**Writing the drive.** Bookmend speaks USB Mass Storage directly, without root. It checks capacity and requires 512-byte sectors. A small C helper resets the selected port for drives that need it. The engine streams and unzips whole sectors, then reads them back. A raw file cut short of its reported size fails. Without a reported size, verification covers only the bytes received.

**Permission to erase.** Confirmation creates a one-use grant in memory tied to the drive's identity. A reported unplug withdraws permission, including **Try again**. Reconnecting the same drive requires fresh confirmation. If Android recreates the write screen after closing the app, it can't start writing on its own.

**Tests.** Over 880 JVM tests include a simulated SCSI drive, interrupted transfers and Compose screens. Coverage is 98.1% with a 95% CI minimum. Physical USB interfaces, lifecycle wrappers and two Android 17 handoff calls are excluded. Another 37 emulator tests cover accessibility at up to 200% text and large zip files on Android 14 and 17. Hardware checks used two Googlebooks, a phone, a flash drive and a USB SSD, including stopped writes. A Chromebook and a Googlebook were each recovered.

**How this is built.** I'm a product manager who builds. I decide what each app does, how it
should feel, and what it leaves out. The code is written with AI coding agents that I direct,
inside a process I designed: every change has to pass unit tests, a license audit and an
independent review before it lands, and I check the result on real devices before anything
ships. This repo starts from a clean snapshot of my private working repo, and each change after
that is carried over as its own commit. I write about how the process works at
[jessejohnston.ai](https://jessejohnston.ai).

## Build it yourself

You need JDK 21 and Android SDK platform 37. Set `ANDROID_HOME` or put `sdk.dir` in `android/local.properties`.

```sh
cd android
./gradlew assembleDebug testDebugUnitTest koverVerifyDebug lint
./gradlew connectedDebugAndroidTest    # the emulator tests, with one emulator attached
```

Your debug key signs `android/app/build/outputs/apk/debug/app-debug.apk`. The first test run downloads Robolectric's Android runtime. Never test a write on a drive holding anything you need.

`scripts/release.sh <tag>` requires a signed tag and release key, and checks the certificate and recorded commit. Keep the exact build's R8 mapping private. Use `-PdebugSignRelease` only for local testing. See [docs/RELEASING.md](docs/RELEASING.md).

## Roadmap

Next:

- Consider keeping a verified download to write a second drive without downloading it again.

Not planned:

- Running a server of our own.
- Adding recovery support for models outside Google's catalogs.

## Contributing

Issues are welcome: bugs, ideas, anything that got in your way. One person maintains Bookmend, so there's no promise of support. Pull requests are read, and a change that fits goes into the private working repository and comes back here as its own commit, credited to you.

[CONTRIBUTING.md](CONTRIBUTING.md) has the details, and [SECURITY.md](SECURITY.md) says how to report a security problem privately.

## License

Bookmend is under the [Apache License 2.0](LICENSE). If you redistribute it or build on it, keep the [NOTICE](NOTICE) file with your copy:

```
Bookmend
Copyright 2026 Jesse Johnston
Published by Merriment Labs (https://merrimentlabs.com)
```

The license gives no permission to use the Bookmend or Merriment Labs names (section 6).

**Settings**, **About**, **Open-source notices** has every library's license, all Apache-2.0. The text is set in Figtree, under the SIL Open Font License 1.1.

## About

> Bookmend is made by [Merriment Labs](https://merrimentlabs.com), a one-person Android
> studio run by Jesse Johnston. Questions, bugs and ideas are welcome at
> [merrimentlabs.com/contact](https://merrimentlabs.com/contact) or
> hello@merrimentlabs.com. Bookmend is not affiliated with or endorsed by Google.
>
> Copyright 2026 Jesse Johnston. Published by Merriment Labs.
