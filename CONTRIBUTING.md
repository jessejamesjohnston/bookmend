# Contributing to Bookmend

Thanks for taking a look. Bookmend is maintained by one person in spare time, so there is no
support promise and replies can take a while.

## Issues

Bug reports and ideas are welcome as [issues](../../issues/new/choose). For a drive that didn't
write, say which model you chose, the drive's size and make, how it was connected (directly or
through an adapter or hub), what the screen said, and the Android version. Security problems go
through [SECURITY.md](SECURITY.md), not a public issue.

## Pull requests

Pull requests are read. This public repository is a copy of a private working repository, so a
change that fits is applied there and carried back here as its own commit, credited to you in
the commit message. Small, focused changes with a test are the easiest to take. Before a larger
change, open an issue so we can agree on the shape first. There is no contributor agreement;
contributions are accepted under the [Apache License 2.0](LICENSE).

## Building and testing

You need JDK 21 and the Android SDK with platform 37. Point Gradle at the SDK with
`ANDROID_HOME` or `sdk.dir` in `android/local.properties`.

```sh
cd android
./gradlew assembleDebug testDebugUnitTest koverVerifyDebug lint
```

The tests also compare the main screens with reference pictures in `android/app/src/test/pictures`.
If you changed a screen on purpose, run `./gradlew :app:recordPictures` on Linux, look at each
changed picture, and commit them with the change.

CI runs the same commands on every pull request, and compiles the on-device tests. Line
coverage below 95% fails the build, and so does any Kotlin compiler warning, in app or test
code, or any lint warning (`android/app/lint.xml` lists the few checks that are off, and why).
The first test run downloads Robolectric's Android runtime, a few hundred megabytes. The
on-device tests run with `./gradlew connectedDebugAndroidTest` against one attached emulator.

Never test a write against a drive that holds anything you want to keep: the app erases it.

## What the code holds to

- Recovery images come only from `https://dl.google.com`; a catalog entry pointing anywhere else
  is dropped (`ImageHost`). A change that contacts another host is a change to what the app is,
  and to its privacy statement.
- An engine's or library's own words never reach the screen. The app says what happened and
  what to do; the detail goes to the log.
- Numbers on screen are written in US English whatever the device's language, because the
  interface is English only.
- All user-facing text lives in `strings.xml`, in sentence case. `StringStyleTest` checks the
  rest on every build: no closing period on a single sentence, an ellipsis only on something in
  progress, a middle dot or a comma (never a dash or a semicolon) to join two parts, American
  spelling and natural contractions.
- Every control is reachable with Tab and works with Enter or Space, with a visible focus ring;
  the first screen fits without scrolling on a laptop window and a phone on its side.
- Tests read as behavior: a test's name says what the app does. Fixtures are invented, never
  real accounts or personal data.
- Comments say why, for a stranger reading the code later.
- A refactor changes no behavior and lands apart from fixes.
