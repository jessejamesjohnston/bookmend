<p align="center">
  <img src="docs/images/icon.png" width="96" alt="Bookmend icon: a closed navy book with a crack held together by three coral stitches">
</p>

<h1 align="center">Bookmend</h1>

<p align="center"><b>Recovery drives for Chromebooks and Googlebooks, made on an Android device.</b></p>

<p align="center">
  Bookmend makes a USB recovery drive for a Chromebook or Googlebook from Google's official images, on an Android phone, tablet or Googlebook. No other computer needed.
</p>

<p align="center">
  <a href="../../releases/latest"><b>Download the latest release</b></a>
  &nbsp;·&nbsp; <a href="https://merrimentlabs.com/bookmend">merrimentlabs.com/bookmend</a>
  &nbsp;·&nbsp; <a href="https://merrimentlabs.com/privacy/bookmend">Privacy</a>
  &nbsp;·&nbsp; <a href="#install">Install</a>
</p>

<p align="center"><sub>Android 8.0 or newer · phones, tablets and Googlebooks · talks only to Google's download server, and to GitHub when you check for updates · Apache License 2.0</sub></p>

<table>
  <tr>
    <td width="25%"><img src="docs/images/welcome.png" alt="The welcome screen: make a recovery drive for a Chromebook or Googlebook, what you'll need (a USB drive you can erase, maybe a USB-C adapter, an internet connection), Get started and Use an image file"></td>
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

When a Chromebook or Googlebook can't start, Google's fix is to make a recovery drive on another computer with Chrome. If the broken laptop was your only computer, that's where it stops. Bookmend does the same job from your phone, tablet or a second Googlebook: it downloads the official image for your exact model and writes it straight to a USB drive plugged into that device.

- **Finds your model.** Type the code from a Chromebook's recovery screen ("SPHERION C4B-K3E"), in the Chromebook step or the model list's search, or browse every Chromebook and Googlebook in Google's catalogs by manufacturer.
- **Checks the drive before it erases anything.** Only USB storage is listed. Each drive shows its size, read without a tap where Android allows it, a drive too small for the image is stopped before anything is downloaded, and erasing takes a deliberate press and hold, by touch or by holding Space or Enter. With TalkBack, Switch Access, Voice Access or another setting that changes how touch works, a button and a dialog that names the drive take the hold's place.
- **Proves the result.** The download is checked against the checksum Google publishes (a version published without one can't be chosen), and every byte written is read back from the drive and compared.
- **Writes your own image file too.** "Use an image file" takes a recovery image you already have, raw or zipped. Before the drive step it checks that the file is shaped like one (a GPT disk image, or a zip whose first `.bin` is one, of at least 1 GB) and refuses anything else, and the write checks the first sector again. A raw image must give exactly the bytes its file reports, so a file a cloud provider cuts short stops the write instead of passing the check. It can't tell a genuine image from a lookalike, so the finished screen says only that the file is on the drive and matches it (or, for a file that reports no size, that every byte read matches).
- **Survives a shaky connection.** If the connection drops partway through a 7.7 GB Googlebook image, Bookmend picks up from the byte where it stopped.
- **Keeps you posted.** The write screen shows what is happening, how far it has got and the time left. You can switch to another app: progress continues in a notification. Swiping Bookmend out of Recents stops the write, and a notification says what the drive holds. Stopping a write from its screen asks first, because it erases the drive.
- **Tells you what's next.** The finished screen shows the recovery steps for your device, with the right keys for a Chromebook or a Googlebook.
- **Carries your choice across devices.** On Android 17, Continue On hands your model choice to another device of yours, such as the Googlebook with the drive plugged in. It is switched off while a drive is being written. Not yet tried between real devices.

Bookmend can only make drives for models in Google's public recovery catalogs. A Googlebook that isn't in the catalog yet can't be recovered this way, by Bookmend or by Google's own tool.

## A look around

<table>
  <tr>
    <td width="33%"><img src="docs/images/drives.png" alt="The drive step showing six drives: one waiting to be checked, one being checked, a 64 GB drive, a 4 GB drive flagged as too small, a card reader whose size couldn't be read, and a busy drive with its reason"></td>
    <td width="33%"><img src="docs/images/flashing.png" alt="A write in progress: Writing to the drive, the percentage in large digits over a wavy progress bar, Estimating time left, the reminder to keep the drive plugged in, and Stop and erase"></td>
    <td width="33%"><img src="docs/images/about.png" alt="Settings: the About block with Bookmend 0.1.3, Merriment Labs, Source code, Privacy, Open-source notices, License, Check for updates with its weekly switch, Help and Contact"></td>
  </tr>
  <tr>
    <td>Every drive says what it is. Too small or busy shows in red, with the reason.</td>
    <td>Progress, time left, and one way out.</td>
    <td>Settings holds the About block.</td>
  </tr>
</table>

<img src="docs/images/laptop.png" alt="The welcome screen in a laptop window: the introduction and Get started on the left, what you'll need on the right">

<img src="docs/images/wide.png" alt="A wide window with the Chromebook list on the left and the Acer Chromebook 514's versions on the right">

On a Googlebook, a tablet or a phone on its side, the welcome screen puts what you need beside the introduction, and the model list and its versions sit side by side. Light and dark follow the system, always in the app's own navy and coral.

<p align="center"><img src="docs/images/welcome-dark.png" width="300" alt="The welcome screen in dark mode"></p>

The screenshots are rendered by the app's own tests with invented data; `scripts/readme-images.sh` copies them here.

## Privacy

Bookmend downloads from one server: `dl.google.com`, for Google's three public recovery catalogs and the image you choose. A catalog entry that points anywhere else is refused, and so is a redirect to any other host: the app stops with a message instead of following it. The only other address it contacts is GitHub's releases API (`api.github.com`), to see whether a newer version is out: when you select Check for updates in Settings, About, and once a week if you turn on that row's switch (off until you do) and Bookmend's notifications can show. That request carries no account and nothing about your device beyond what any web request carries, such as your IP address; with the switch off and the row not selected, Bookmend never contacts GitHub. Bookmend has no accounts, analytics, ads or crash reporting, and it sends nothing about you or your devices anywhere. Images stream from the server to the drive; no image is kept on your device, and backup is off. If a write ends before Bookmend can tell you, it keeps one sentence about it, with a code that tells that drive from others, and deletes both once you have seen it the next time you open the app. A local image file you pick stays where it is. Continue On hands your model choice to your own device through Android, not through any server of ours. The links in Settings, About open in your browser.

Bookmend asks for these permissions: internet (to download); network state, used only so the weekly update check waits for a connection; notifications and, on Android 16 and newer, promoted notifications (to show progress and the result while you are in another app); a foreground service for a connected device (so Android doesn't stop a long write); and running at startup, used only by the weekly update check so its schedule survives a restart. The APK also lists `com.merrimentlabs.bookmend.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which AndroidX adds so that, on Android 12 and older, other apps can't send to the receiver the drive step registers for USB events; it asks you for nothing. It needs a device that can host USB drives, and Android asks you before Bookmend can use each drive.

## Install

Download `bookmend-<version>.apk` from the [latest release](../../releases/latest) on a device with Android 8.0 or newer and support for USB drives (often called USB OTG), open it, and allow your browser or file manager to install apps when Android asks. Installing from outside an app store means updates come only when you install them, and Android refuses any update not signed with the same key as the copy you have.

Check the download before you install it. `SHA256SUMS` in each release gives the file's SHA-256; `sha256sum -c SHA256SUMS` in the folder holding both files compares them. To check the signature, run `scripts/release.sh --verify bookmend-<version>.apk` from a clone of this repository. It needs no key, only `unzip` and `apksigner` from the Android SDK's build-tools (in `ANDROID_HOME`, or on `PATH`); it stops and says which is missing. It checks the signature, compares the signing certificate with Bookmend's, shows the commit the APK was built from, and prints the certificate SHA-256 in this form:

`D4:DD:79:8A:C8:E4:D8:10:75:F8:FB:A2:FA:6E:61:73:BB:5F:1E:0D:1C:C8:E2:BE:84:42:8F:EB:51:48:D1:5C`

To check by hand, run `apksigner verify --print-certs bookmend-<version>.apk`. It prints the same value in lowercase without colons, on the line `Signer #1 certificate SHA-256 digest:`

`d4dd798ac8e4d81075f8fba2fa6e6173bb5f1e0d1cc8e2be84428feb5148d15c`

You'll also want a USB drive you can erase. 8 GB is enough for most Chromebooks, some (ChromeOS Flex among them) need 16 or 32 GB, and Googlebooks need 32 GB. Bookmend shows the size your model needs, and the drive step checks the drive's real capacity against the same figure. Use an adapter if it doesn't fit your device's port.

In Settings, About, selecting Check for updates asks GitHub whether a newer version is out, and the switch at the end of that row (off until you turn it on) asks once a week and tells you with a notification. While notifications are off for Bookmend, or its App updates notifications are turned off, the weekly check asks nothing, and a newer version is announced once they are back on. While notifications are off for Bookmend, a note under the row says so, with Allow notifications or Open Settings. The answer appears in a message at the bottom of the screen; for a newer version it offers View release, which opens the release page only when you choose it. Bookmend never downloads or installs anything itself, and Android asks you to confirm any install. You can also watch this repository's releases on GitHub (Watch, Custom, Releases), or add the repository to an updater such as [Obtainium](https://github.com/ImranR98/Obtainium).

## How it's built

Bookmend is a single Jetpack Compose app in Kotlin. Its work happens in four layers, and each can be tested without the one below it.

**Catalogs.** `RecoveryRepository` reads Google's public catalogs: ChromeOS (`recovery2.json`), ChromeOS Flex, and the Googlebook catalog that Google's Device Recovery Utility uses. Chromebook entries carry a SHA-1 of the download and a hardware-ID pattern, which is how a code typed from the recovery screen finds its model. Googlebook entries carry an MD5 of the download and are browsed by name. `ImageHost` drops any entry whose address isn't https on `dl.google.com`, and every request, catalog or image, goes through `ImageHost.connect`, which follows redirects by hand and only to that same host.

**The flash.** Android doesn't give apps block access to a USB drive, so Bookmend speaks the USB Mass Storage protocol itself: SCSI `READ CAPACITY`, `WRITE` and `READ` (the 10-byte commands, or the 16-byte ones past 2 TiB) and `SYNCHRONIZE CACHE` over the drive's two bulk endpoints, with no root. Some fast drives whose bridge the system ran in its USB Attached SCSI mode won't answer that protocol until their port is reset, which Android's USB API doesn't offer apps; for those, and only for the drive you selected, one small C file (`src/main/jni/usbfs.c`) asks Linux for the reset on the connection Android opened, the way libusb does it, and the drive is checked again before anything is written. A drive whose sectors aren't 512 bytes is refused at the drive step: recovery images are laid out for 512-byte sectors. `FlashEngine` streams the download through a digest and an unzip straight onto the drive in whole sectors. Nothing is stored on the device, so a 19 GB Googlebook image needs no free space. It reads the drive's size first, so a drive that is too small fails at once rather than 16 GB in. When the write ends, it finishes the download's checksum and reads every sector back. `ResumableHttpStream` resumes a dropped download with an HTTP `Range` request, guarded by `If-Range` so a file that changed on the server is refused rather than spliced in. An unexpected failure is reported in the app's own words; the detail goes to the log.

**The wizard.** One `WizardViewModel` holds the choices in `SavedStateHandle`, so rotation, resizing and process death keep them; that is also what Continue On sends to another device. The drive is the exception: the finished hold (or, with an accessibility service that changes how touch works, a button and a confirmation dialog that names the drive) makes a `WriteGrant` that lives in memory only and is taken by one write or erase screen. It names the drive by vendor, product, serial (when Android gives one) and size, not only by its USB path, and every open for writing or erasing goes through one check (`ConfirmedDrive`) against what is at that path now, refusing after any unplug since the hold that Android has reported. That screen's "Try again" and its reset erase after a stop reuse it only while the drive is still the one held: unplugging it withdraws "Try again", and another drive, or the same one plugged back in, needs a new hold on the drive step. A write screen Android rebuilds after closing the app has no grant, so it asks for the drive again and never writes on its own. Each screen saves what you typed or were told the same way. The model browser is a Material 3 adaptive list-detail layout, and the rest follows Material 3 Expressive: springy motion, the wavy progress bar, a step indicator and predictive back. Every control takes keyboard focus with a visible ring, Escape goes back, and Ctrl+comma opens Settings.

**Testing.**
- **Over 840 JVM tests.** The core is a simulated USB drive that parses the real SCSI command blocks, so the full flash runs in tests: download, unzip, write, checksum and read-back. The simulated drive can fail writes, corrupt reads, return partial transfers and run out of space. Every screen is tested with Compose UI tests under Robolectric, including keyboard use, saving and restoring state, numbers under German and Arabic, frames held still with animations off, and the first screen fitting a laptop window and a phone on its side. A generated test throws exceptions carrying a marker from every place the flash can meet one and checks the marker never reaches the screen; others generate catalog addresses, redirects and picked files that must be refused, ways to reach a write screen without a fresh hold, and drive sizes on either side of each image's limit.
- **97.9% line coverage, gated at 95% in CI**, and any compiler or lint warning fails the build. The only code left out is marked `@CoverageExempt` with its reason:
  - `UsbBulkTransport`, `UsbDriveConnector` with its helpers `UsbOpenSteps` and `UsbPortResetSteps`, and `Usbfs`: the last thin layer over a physical USB device. Its decisions (the open order, when a port reset is made, the reset's steps, the bounds on the native calls) are tested on their own.
  - `DriveScreen`: the wrapper that listens for USB plug-in and permission broadcasts, and `rememberInFront` beside it, which follows the real lifecycle and window focus. The interface inside it, `DrivePicker`, its saved state and the decision `rememberInFront` feeds are fully tested.
  - Two `MainActivity` calls: the Android 17 handoff API, which Robolectric doesn't model yet.
- **37 tests on an Android emulator:**
  - Google's Accessibility Test Framework over every main screen, in light, dark and at 200% font. A deliberately bad button proves the checks are live.
  - The Googlebook image's zip layout (sizes stored after the data, past 4 GiB) read with Android's own zip code, on Android 14 and Android 17.
- **Strings.** A unit test reads every string and fails the build on a closing period after a single sentence, an ellipsis on anything not in progress, a dash or semicolon join, UK spelling, or an uncontracted "do not".

Checked on hardware: a write, its read-back check and a stopped write, on two Googlebooks and an Android phone, with a USB flash drive and a USB SSD. A Chromebook and a Googlebook have each been recovered from a drive Bookmend made.

**How this is built.** I'm a product manager who builds. I decide what each app does, how it
should feel, and what it leaves out. The code is written with AI coding agents that I direct,
inside a process I designed: every change has to pass unit tests, a license audit and an
independent review before it lands, and I check the result on real devices before anything
ships. This repo starts from a clean snapshot of my private working repo, and each change after
that is carried over as its own commit. I write about how the process works at
[jessejohnston.ai](https://jessejohnston.ai).

## Build it yourself

You need JDK 21 and the Android SDK with platform 37. Point Gradle at the SDK with `ANDROID_HOME` (or `sdk.dir` in `android/local.properties`). Then:

```sh
cd android
./gradlew assembleDebug testDebugUnitTest koverVerifyDebug lint
./gradlew connectedDebugAndroidTest    # the emulator tests, with one emulator attached
```

The debug APK is `android/app/build/outputs/apk/debug/app-debug.apk`, signed with your own debug key, so anyone can build and install it. The first test run downloads Robolectric's Android runtime, a few hundred megabytes. Never point a test write at a drive that holds anything you want to keep.

Release builds are shrunk with R8. `scripts/release.sh <tag>` builds a signed release APK from a clean checkout of a tag, with a key you supply: the keystore at `~/.config/bookmend/keystore.jks` (or `BOOKMEND_KEYSTORE_PATH`), with `BOOKMEND_KEYSTORE_KEYALIAS` and `BOOKMEND_KEYSTORE_PASS` (or a password prompt). It builds only a tag signed with the release-tag key (or the key in `BOOKMEND_TAG_KEY`), checks the key before building, then refuses unless the APK carries Bookmend's certificate (or the one in `BOOKMEND_EXPECTED_CERT`, when you sign with your own key), isn't debug-signed, and records the tag's commit, and it writes the APK, `SHA256SUMS` and R8's mapping file to `dist/`. Keep the mapping with your copy of the release, and never publish it: a crash stack trace from a release install can only be read with the mapping from that exact build. To try a shrunk build without a release key, pass `-PdebugSignRelease` (debug-signed, not for distribution). [docs/RELEASING.md](docs/RELEASING.md) has the steps, for the maintainer's release and for signing with your own keys.

## Roadmap

Next, if it earns its place: keeping a checked download on the device, so a second drive doesn't need a second one.

Not planned:

- Images from anywhere but Google's public catalogs, or any server of its own.
- Recovering models that aren't in Google's catalogs.

## Contributing

Issues are welcome: bugs, drives that didn't write, and ideas. Bookmend is maintained by one person, so there is no support promise. Pull requests are read; a change that fits is applied in the private working repository and carried back here as its own commit, credited to you. [CONTRIBUTING.md](CONTRIBUTING.md) has the details, and [SECURITY.md](SECURITY.md) says how to report a security problem privately.

## License

Bookmend is licensed under the [Apache License 2.0](LICENSE). If you redistribute it or build on it, keep the [NOTICE](NOTICE) file with your copy; it reads:

```
Bookmend
Copyright 2026 Jesse Johnston
Published by Merriment Labs (https://merrimentlabs.com)
```

The license gives no permission to use the Bookmend or Merriment Labs names (section 6).

Bookmend is built with open-source libraries (AndroidX, Jetpack Compose, Material 3, Kotlin coroutines, Gson and their dependencies) under the Apache License 2.0, and sets its text in Figtree (SIL Open Font License 1.1). The build fails if a dependency arrives under any other license. The full list, generated from the build, with every license text, is in the app under Settings, About, Open-source notices.

## About

> Bookmend is made by [Merriment Labs](https://merrimentlabs.com), a one-person Android
> studio run by Jesse Johnston. Questions, bugs and ideas are welcome at
> [merrimentlabs.com/contact](https://merrimentlabs.com/contact) or
> hello@merrimentlabs.com. Bookmend is not affiliated with or endorsed by Google.
>
> Copyright 2026 Jesse Johnston. Published by Merriment Labs.
