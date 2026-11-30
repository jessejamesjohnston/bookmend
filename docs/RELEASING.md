# Releasing Bookmend

Bookmend is released as a signed APK on GitHub. Every release is built from a clean checkout of a
signed tag and signed on the maintainer's machine by `scripts/release.sh`. CI never sees a key and
never builds a release; it builds and tests only.

## What the script checks

Before it builds anything, `scripts/release.sh <tag>` refuses the tag unless:

1. it is a tag object, not a lightweight tag;
2. the object was made for this tag's own name, so a signed tag for another version can't be
   moved here;
3. it carries an SSH signature, and no OpenPGP or X.509 block anywhere: git would check one of
   those against whatever keyring you have, so the script refuses it before git runs;
4. `git verify-tag` accepts it against the file named by `gpg.ssh.allowedSignersFile`, with
   ssh-keygen as the verifier whatever git config names. ssh-keygen reads the file as its manual
   documents (options such as `namespaces="git"` included) and finds the signer by key, never by
   your git email;
5. the signing key's fingerprint is the expected one: Bookmend's release-tag key unless
   `BOOKMEND_TAG_KEY` names another;
6. no branch has the tag's name. The tag is resolved as `refs/tags/<tag>` everywhere, and the
   build checks out the commit by its id.

It prints the key and the principal that signed. `scripts/release.sh --check-tag <tag>` runs this
check alone, with only git and ssh-keygen. `tools/test-release-tag-check.sh` proves it against
throwaway keys in a scratch repository, in 16 cases from a good tag to a tag moved mid-build.

After the tag check, the script checks the keystore and its password, builds in a temporary
clone of the tag, and refuses the APK unless it verifies, carries the expected certificate, isn't
debug-signed, and records the tag's commit. Just before it writes `dist/` it checks the tag again,
and that the tag still names the commit it built.

## The maintainer's release

The values the script expects by default:

- Release-tag key (SSH): `SHA256:sxKlr/5ruHyIbd2mZcZCEW4L0hVedAq35LioP5GuUBE`
- Release certificate SHA-256:
  `D4:DD:79:8A:C8:E4:D8:10:75:F8:FB:A2:FA:6E:61:73:BB:5F:1E:0D:1C:C8:E2:BE:84:42:8F:EB:51:48:D1:5C`
  (`apksigner` prints it as `d4dd798ac8e4d81075f8fba2fa6e6173bb5f1e0d1cc8e2be84428feb5148d15c`)

One key signs every release, so each installs over the last; a lost key or password means no more
updates to installed copies. The keystore is backed up on a second machine and its password lives
in a password manager, never in a file. Never commit a keystore or put its password in a file, a
command line or a log.

1. **Version.** Raise `versionCode` by one and set `versionName` in `android/app/build.gradle.kts`.
   An installed copy refuses an update whose `versionCode` isn't higher. Date the CHANGELOG entry.
2. **Tag**, signed with the release-tag key (with `gpg.format ssh` and that key as
   `user.signingkey`): `git tag -s v<versionName> -m "Bookmend <versionName>"`.
3. **Build:** `scripts/release.sh v<versionName>`. The keystore defaults to
   `~/.config/bookmend/keystore.jks` (or `BOOKMEND_KEYSTORE_PATH`); the script asks for the
   password, or reads `BOOKMEND_KEYSTORE_PASS`.
4. **Publish** `dist/bookmend-<version>.apk` and `dist/SHA256SUMS` on the GitHub release, with the
   certificate SHA-256 in the notes. Keep `dist/bookmend-<version>-mapping.txt` with your copy
   and never publish it: only that build's mapping can read its crash stack traces.

## Signing your own build

You can build and sign Bookmend with your own keys. Android won't install it over an official
release (the signatures differ), so uninstall the official copy first.

1. Set `versionName` in `android/app/build.gradle.kts` to your version and commit. The tag must be
   `v` plus that version.
2. Let git check your tag's signature. The script builds only a tag with an SSH signature, by the
   key you name in step 4, that the file named by `gpg.ssh.allowedSignersFile` lists:

   ```sh
   mkdir -p ~/.config/git
   echo "me $(cat ~/.ssh/id_ed25519.pub)" >> ~/.config/git/allowed_signers
   git config gpg.ssh.allowedSignersFile ~/.config/git/allowed_signers
   git config gpg.format ssh
   git config user.signingkey ~/.ssh/id_ed25519.pub
   ```

3. Find your certificate's SHA-256; the script refuses an APK signed with any other:

   ```sh
   keytool -list -v -keystore ~/keys/mykey.p12 | grep 'SHA256:'
   ```

4. Tag and build:

   ```sh
   git tag -s v0.1.0-mine -m "Bookmend 0.1.0-mine"
   BOOKMEND_KEYSTORE_PATH=~/keys/mykey.p12 \
   BOOKMEND_EXPECTED_CERT=<the SHA256 value from step 3> \
   BOOKMEND_TAG_KEY="$(ssh-keygen -lf ~/.ssh/id_ed25519.pub | awk '{print $2}')" \
   scripts/release.sh v0.1.0-mine
   ```

The script uses one password for the keystore and the key, so your key's password must equal the
store's (keytool makes PKCS12 keystores that way). `BOOKMEND_KEYSTORE_KEYALIAS` can be left out
when the keystore holds a single key, or a key named `bookmend`. A wrong password or alias stops it
before anything is fetched or built, without printing the password.

## How Gradle gets the key

`scripts/release.sh` passes the key to Gradle only through the environment
(`BOOKMEND_KEYSTORE_PATH`, `_KEYALIAS`, `_STOREPASSWORD`, `_KEYPASSWORD`). Without it, a release
build may read `~/.config/bookmend/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`), but only when a release build that signs was asked for: debug builds, tests and
lint never open that file. `-PdebugSignRelease` signs a shrunk release build with the debug key
for local testing; such a build is never published, and doesn't open the file either.

## The Gradle wrapper

The wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) is Gradle 9.4.1's own, generated by
`gradle wrapper --gradle-version 9.4.1 --distribution-type bin` from the distribution Gradle
publishes. Checked against Gradle's published checksums:

- `gradle/wrapper/gradle-wrapper.jar`, SHA-256
  `55243ef57851f12b070ad14f7f5bb8302daceeebc5bce5ece5fa6edb23e1145c`, which equals
  `https://services.gradle.org/distributions/gradle-9.4.1-wrapper.jar.sha256`.
- The distribution, `gradle-9.4.1-bin.zip`, SHA-256
  `2ab2958f2a1e51120c326cad6f385153bb11ee93b3c216c5fccebfdfbb7ec6cb`, pinned as
  `distributionSha256Sum`, so the wrapper refuses a download that doesn't match.

When Gradle is upgraded, regenerate all four files the same way and update both values here.
