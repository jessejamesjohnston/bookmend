#!/usr/bin/env bash
# Build and sign a Bookmend release APK from a clean checkout of a tag, then verify it.
#
#   scripts/release.sh v0.1.0             build, sign and verify
#   scripts/release.sh --check-tag <tag>  run the release-tag check only (git and ssh-keygen only)
#   scripts/release.sh --verify <apk>     verify an APK only (its recorded commit is not compared)
#
# The build and --verify need unzip and apksigner: the newest build-tools in ANDROID_HOME (or ANDROID_SDK_ROOT), or
# else the apksigner on PATH (Debian's apksigner package, for one).
#
# You supply the key, through the environment:
#   BOOKMEND_KEYSTORE_PATH      the keystore file (PKCS12 or JKS). Default:
#                               ~/.config/bookmend/keystore.jks.
#   BOOKMEND_KEYSTORE_KEYALIAS  the key's alias. Optional when the keystore holds one key (it is
#                               used whatever its alias), or a key named bookmend.
#   BOOKMEND_KEYSTORE_PASS      the password, used for the store and the key. If unset, the
#                               script asks for it (so it needs a terminal).
#   BOOKMEND_TAG_KEY            the fingerprint (SHA256:...) of the SSH key that must have signed
#                               the tag. Default: the key that signs Bookmend's release tags. Set it
#                               to your own key's fingerprint (ssh-keygen -lf <key>.pub) when you
#                               sign tags yourself.
#   BOOKMEND_EXPECTED_CERT      the SHA-256 of the certificate the APK must be signed with.
#                               Default: the certificate of the published Bookmend releases. Set
#                               it to your own certificate when you sign with your own key. Either
#                               form works: the colon form this script prints, or apksigner's
#                               lowercase hex.
#
# The tag must be a tag object made for this tag's own name, carrying an SSH signature by the
# BOOKMEND_TAG_KEY key that verifies against the keys in the file git's gpg.ssh.allowedSignersFile
# setting names; the script refuses anything else (see check_tag below), before it reads the
# keystore and again just before it writes dist/, so a tag moved during the build is refused too.
#
# The password and the alias are checked against the keystore, and the password must unlock the
# key, before anything is cloned or built, so a wrong one fails at once. The tag is cloned into
# a temporary directory and built there, so uncommitted changes and untracked files in this
# checkout never reach the release, and the commit recorded inside the APK is the tag's. The
# password reaches keytool and Gradle only through the environment: it is never printed, never
# put on a command line and never written to disk, and Gradle runs without its daemon or
# configuration cache so it does not outlive this run.
#
# Output in dist/: bookmend-<version>.apk, SHA256SUMS and bookmend-<version>-mapping.txt (R8's map
# from obfuscated names back to the source names; kept to read crash stack traces from this
# build, never published). Nothing lands there unless the build succeeds and every check passes.
set -euo pipefail

# One form for every certificate fingerprint: uppercase hex pairs joined by colons, whatever
# spacing, case or colons it was given in.
cert_form() { tr -d ': \t' <<<"$1" | tr 'a-f' 'A-F' | sed 's/../&:/g; s/:$//'; }

OFFICIAL_CERT="D4:DD:79:8A:C8:E4:D8:10:75:F8:FB:A2:FA:6E:61:73:BB:5F:1E:0D:1C:C8:E2:BE:84:42:8F:EB:51:48:D1:5C"
EXPECTED_CERT="$(cert_form "${BOOKMEND_EXPECTED_CERT:-$OFFICIAL_CERT}")"
[[ "$EXPECTED_CERT" =~ ^([0-9A-F]{2}:){31}[0-9A-F]{2}$ ]] \
    || { echo "release: BOOKMEND_EXPECTED_CERT is not a SHA-256 digest (64 hex digits, with or without colons)" >&2; exit 1; }
# The release tags' signing key, by fingerprint (an email would identify a person, not a key).
OFFICIAL_TAG_KEY="SHA256:sxKlr/5ruHyIbd2mZcZCEW4L0hVedAq35LioP5GuUBE"
EXPECTED_TAG_KEY="${BOOKMEND_TAG_KEY:-$OFFICIAL_TAG_KEY}"
[[ "$EXPECTED_TAG_KEY" =~ ^SHA256:[A-Za-z0-9+/]{43}$ ]] \
    || { echo "release: BOOKMEND_TAG_KEY is not an SSH key fingerprint (SHA256:... as ssh-keygen -lf prints it)" >&2; exit 1; }
VCS_ENTRY=META-INF/version-control-info.textproto

die() { echo "release: $*" >&2; exit 1; }

# The release-tag check. Builds nothing and reads no keystore; run first, and again just before
# anything is written to dist/. Only a tag signed with the release-tag key passes:
# 1. it is a tag object (a lightweight tag carries no signature);
# 2. the object names this tag, so a signed tag made for another version can't be moved here;
# 3. its signature is an SSH signature. An OpenPGP or X.509 block anywhere in the tag is refused
#    before git sees it, because git would check one against whatever keyring the releaser has;
# 4. git verify-tag accepts it against the allowed-signers file git's gpg.ssh.allowedSignersFile
#    names. git asks ssh-keygen (-Y find-principals, then -Y verify in the "git" namespace at the
#    tag's own date), so the file is read as ssh-keygen documents it, options such as
#    namespaces="git", valid-after=... and cert-authority included, and the signer is found by
#    its key, never by git's user.email;
# 5. the signing key's fingerprint is EXPECTED_TAG_KEY;
# 6. no branch has the tag's name. The tag is resolved as refs/tags/<tag> everywhere, and the
#    build checks out the commit by its id.
# Prints the key and the principal that signed. Sets TAG_OBJECT and TAG_COMMIT.
check_tag() {
    local text named signers verified good principal key
    git -C "$REPO" rev-parse -q --verify "refs/tags/$TAG" >/dev/null || die "no tag $TAG in $REPO"
    # A branch with the tag's name could be built in its place by anything that resolves the bare
    # name; the tag is always resolved as refs/tags/<tag> here, and such a branch is refused.
    ! git -C "$REPO" show-ref --verify -q "refs/heads/$TAG" \
        || die "a branch is also named $TAG; rename or delete it, so only the tag can be built"
    TAG_OBJECT="$(git -C "$REPO" rev-parse "refs/tags/$TAG")"
    [[ "$(git -C "$REPO" cat-file -t "$TAG_OBJECT")" == tag ]] || die "tag $TAG is a lightweight tag, so it carries no signature"
    text="$(git -C "$REPO" cat-file tag "$TAG_OBJECT")"
    named="$(sed -n '1,/^$/s/^tag //p' <<<"$text")"
    [[ "$named" == "$TAG" ]] || die "the tag object at $TAG was made for another name ($named)"
    ! grep -qE -- '^-----BEGIN (PGP SIGNATURE|PGP MESSAGE|SIGNED MESSAGE)-----' <<<"$text" \
        || die "tag $TAG carries an OpenPGP or X.509 signature, which this script does not accept (only SSH)"
    grep -qx -- '-----BEGIN SSH SIGNATURE-----' <<<"$text" || die "tag $TAG has no SSH signature (it is unsigned)"
    signers="$(git -C "$REPO" config --type=path --get gpg.ssh.allowedSignersFile || true)"
    [[ -n "$signers" && -f "$signers" ]] \
        || die "set gpg.ssh.allowedSignersFile (git config) to the file of keys allowed to sign release tags"
    # ssh-keygen itself, whatever git config names: a configured stand-in could print a good line.
    verified="$(git -C "$REPO" -c gpg.format=ssh -c gpg.ssh.program=ssh-keygen -c gpg.ssh.allowedSignersFile="$signers" verify-tag --raw "$TAG_OBJECT" 2>&1)" \
        || die "the SSH signature on tag $TAG does not verify against $signers (a key it does not list, or an altered tag)"
    # ssh-keygen reports: Good "git" signature for <principal> with <TYPE> key SHA256:<fingerprint>
    # (a certificate adds its ID and CA after the fingerprint). Without a listed principal git
    # still reports a good signature, but not "for" anyone, and that is refused.
    good="$(grep -m1 '^Good "git" signature for .* with [^ ]* key SHA256:' <<<"$verified" || true)"
    principal="$(sed -n 's/^Good "git" signature for \(.*\) with [^ ]* key SHA256:.*$/\1/p' <<<"$good")"
    key="$(sed -n 's/^Good "git" signature for .* with [^ ]* key \(SHA256:[A-Za-z0-9+/]*\).*$/\1/p' <<<"$good")"
    [[ -n "$principal" && -n "$key" ]] || die "tag $TAG is signed by a key that $signers does not list"
    [[ "$key" == "$EXPECTED_TAG_KEY" ]] \
        || die "tag $TAG is signed by $key ($principal), not by the release-tag key $EXPECTED_TAG_KEY (set BOOKMEND_TAG_KEY to build with your own key)"
    TAG_COMMIT="$(git -C "$REPO" rev-parse "$TAG_OBJECT^{commit}")"
    echo "release: tag $TAG is signed by $key, listed for $principal in $signers"
}

REPO="$(cd "$(dirname "$0")/.." && pwd)"

# Needs only git and ssh-keygen, so it runs before the build tools are looked for.
if [[ "${1:-}" == "--check-tag" ]]; then
    TAG="${2:-}"
    [[ -n "$TAG" ]] || { echo "usage: scripts/release.sh --check-tag <tag>" >&2; exit 2; }
    check_tag
    echo "release: tag $TAG passes the release-tag check (commit $TAG_COMMIT)"
    exit 0
fi

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
APKSIGNER=""
if [[ -n "$SDK" ]]; then
    APKSIGNER="$( (ls -d "$SDK"/build-tools/* 2>/dev/null || true) | sort -V | tail -1)/apksigner"
fi
[[ -x "$APKSIGNER" ]] || APKSIGNER="$(command -v apksigner || true)"
[[ -n "$APKSIGNER" ]] || die "no apksigner: set ANDROID_HOME to an Android SDK with build-tools, or put apksigner on PATH"
command -v unzip >/dev/null || die "unzip not on PATH"

# Every check a release APK must pass. $2, when given, is the commit the APK must record.
# Prints what it checked; returns non-zero on any failure.
verify() {
    local apk="$1" want="${2:-}" fail=0 out rc sha dn rev
    [[ -f "$apk" ]] || die "no APK at $apk"

    echo "== Signature"
    # One apksigner run: its exit status says whether the signature verifies at all (a modified
    # APK does not), and its output names the signing certificate.
    rc=0
    out="$("$APKSIGNER" verify --verbose --print-certs "$apk" 2>&1)" || rc=$?
    if (( rc != 0 )); then
        echo "  the signature does not verify (the APK was modified after signing, or is not signed)" >&2
        sed -n 's/^ERROR: /  apksigner: /p' <<<"$out" | head -3 >&2
        return 1
    fi
    grep -E "^Verified using|^Verifies" <<<"$out" || true
    sha=$(cert_form "$(sed -n 's/^.*[Ss]igner.* certificate SHA-256 digest: //p' <<<"$out" | head -1)")
    dn=$(sed -n 's/^.*[Ss]igner.* certificate DN: //p' <<<"$out" | head -1)
    echo "Certificate SHA-256: $sha"
    echo "Expected:            $EXPECTED_CERT"
    [[ "$sha" == "$EXPECTED_CERT" ]] || { echo "  not the expected certificate" >&2; fail=1; }
    # Android's debug keys all carry this subject; a debug-signed APK must never be published.
    [[ "$dn" != *"CN=Android Debug"* ]] || { echo "  signed with a debug key" >&2; fail=1; }

    # The Android Gradle Plugin records the commit a release was built from, so anyone can check
    # out the exact source.
    echo "== Source commit"
    rev=$(unzip -p "$apk" "$VCS_ENTRY" 2>/dev/null | sed -n 's/^ *revision: "\([0-9a-f]*\)".*/\1/p' | head -1)
    if [[ -z "$rev" ]]; then
        echo "  no $VCS_ENTRY naming a commit" >&2; fail=1
    else
        echo "Recorded: $rev"
        if [[ -n "$want" ]]; then
            echo "Tag:      $want"
            [[ "$rev" == "$want" ]] || { echo "  not the tag's commit" >&2; fail=1; }
        fi
    fi

    return "$fail"
}

if [[ "${1:-}" == "--verify" ]]; then
    verify "${2:-}" || die "verification FAILED"
    echo "release: verified"
    exit 0
fi

TAG="${1:-}"
[[ -n "$TAG" ]] || { echo "usage: scripts/release.sh <tag> | --check-tag <tag> | --verify <apk>" >&2; exit 2; }

check_tag

STORE="${BOOKMEND_KEYSTORE_PATH:-$HOME/.config/bookmend/keystore.jks}"
[[ -f "$STORE" ]] || die "no keystore at $STORE (set BOOKMEND_KEYSTORE_PATH to your keystore file)"
STORE="$(cd "$(dirname "$STORE")" && pwd)/$(basename "$STORE")"

if [[ -z "${BOOKMEND_KEYSTORE_PASS:-}" ]]; then
    [[ -t 0 ]] || die "set BOOKMEND_KEYSTORE_PASS or run this in a terminal"
    read -rsp "Keystore password: " BOOKMEND_KEYSTORE_PASS; echo >&2
fi
[[ -n "$BOOKMEND_KEYSTORE_PASS" ]] || die "empty keystore password"
# Fail before Gradle if the password or alias is wrong. keytool reads the password from the
# environment, and runs in English so its listing can be parsed the same way everywhere. The
# locale is left alone: Java decodes the password in the locale's character set, as Gradle will
# when it signs, so a password with non-ASCII characters checks out here exactly when it works there.
export BOOKMEND_KEYSTORE_PASS
keytool_en() { keytool -J-Duser.language=en -J-Duser.country=US "$@"; }
KEYS="$(keytool_en -list -keystore "$STORE" -storepass:env BOOKMEND_KEYSTORE_PASS 2>/dev/null)" \
    || die "the keystore or its password did not check out"
# "alias, date, PrivateKeyEntry," per key. Keystores store aliases in lowercase.
ALIASES="$(sed -n 's/^\([^,]*\),.*PrivateKeyEntry.*/\1/p' <<<"$KEYS")"
[[ -n "$ALIASES" ]] || die "no private key in the keystore"
if [[ -n "${BOOKMEND_KEYSTORE_KEYALIAS:-}" ]]; then
    ALIAS="$BOOKMEND_KEYSTORE_KEYALIAS"
    # Keystore lookups ignore case, so MyKey names the key listed as mykey.
    grep -qixF "$ALIAS" <<<"$ALIASES" || die "no key named '$ALIAS' in the keystore (it holds: $(paste -sd, - <<<"$ALIASES"))"
elif [[ "$(grep -c . <<<"$ALIASES")" == 1 ]]; then
    ALIAS="$ALIASES"
elif grep -qixF bookmend <<<"$ALIASES"; then
    ALIAS=bookmend
else
    die "the keystore holds several keys ($(paste -sd, - <<<"$ALIASES")); set BOOKMEND_KEYSTORE_KEYALIAS to one"
fi
# The build uses the same password for the key. Unlocking the key proves it (the request
# keytool writes is thrown away).
keytool_en -certreq -keystore "$STORE" -alias "$ALIAS" -storepass:env BOOKMEND_KEYSTORE_PASS \
    -keypass:env BOOKMEND_KEYSTORE_PASS >/dev/null 2>&1 \
    || die "the password does not unlock the key '$ALIAS' (the key's password must equal the keystore's)"
echo "release: signing with key '$ALIAS'"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
# The commit the checked tag names, by its id: never a name a branch could also answer to.
git clone --quiet --no-local --no-checkout "file://$REPO" "$WORK/src"
git -C "$WORK/src" -c advice.detachedHead=false checkout --quiet --detach "$TAG_COMMIT"
cd "$WORK/src"

# The Gradle project lives in android/. The Android Gradle Plugin records the commit inside the
# APK only when the Gradle root holds a .git directory, so this clone's is linked in there.
cd android
ln -s ../.git .git
VERSION="$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' app/build.gradle.kts)"
[[ "$TAG" == "v$VERSION" ]] || die "tag $TAG does not match versionName $VERSION (expected v$VERSION)"

export BOOKMEND_KEYSTORE_PATH="$STORE"
export BOOKMEND_KEYSTORE_KEYALIAS="$ALIAS"
export BOOKMEND_KEYSTORE_STOREPASSWORD="$BOOKMEND_KEYSTORE_PASS"
export BOOKMEND_KEYSTORE_KEYPASSWORD="$BOOKMEND_KEYSTORE_PASS"
unset BOOKMEND_KEYSTORE_PASS

echo "release: building $TAG ($(git rev-parse --short HEAD)) with R8"
./gradlew --no-daemon --no-configuration-cache --no-build-cache --console=plain -q :app:assembleRelease
unset BOOKMEND_KEYSTORE_STOREPASSWORD BOOKMEND_KEYSTORE_KEYPASSWORD

BUILT_APK=app/build/outputs/apk/release/app-release.apk
BUILT_MAPPING=app/build/outputs/mapping/release/mapping.txt
# Each R8 build renames differently, so only this build's mapping can retrace its stack traces.
[[ -s "$BUILT_MAPPING" ]] || die "R8 wrote no mapping at $BUILT_MAPPING; dist/ left as it was"

verify "$BUILT_APK" "$TAG_COMMIT" || die "verification FAILED; dist/ left as it was"

# The tag could have been moved or replaced while the build ran: check it again, and that it
# still names the commit that was built.
BUILT_OBJECT="$TAG_OBJECT"
check_tag
[[ "$TAG_OBJECT" == "$BUILT_OBJECT" ]] \
    || die "tag $TAG moved during the build (it was $BUILT_OBJECT, now $TAG_OBJECT); dist/ left as it was"

mkdir -p "$REPO/dist"
APK="bookmend-$VERSION.apk"
MAPPING="bookmend-$VERSION-mapping.txt"
cp "$BUILT_APK" "$REPO/dist/$APK"
cp "$BUILT_MAPPING" "$REPO/dist/$MAPPING"
cd "$REPO/dist"
if command -v sha256sum >/dev/null; then sha256sum "$APK" > SHA256SUMS; else shasum -a 256 "$APK" > SHA256SUMS; fi
cat SHA256SUMS
ls -l "$APK" | awk '{printf "%s  %.1f MB\n", $NF, $5/1048576}'
echo "release: wrote dist/$APK, dist/SHA256SUMS and dist/$MAPPING (keep the mapping; do not publish it)."
echo "release: certificate SHA-256: $EXPECTED_CERT"
