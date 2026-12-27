#!/bin/sh
# Build, align, sign and name the release artefact.
#
# The name is derived from versionName in app/build.gradle, so the file can never
# be called something the product is not: Rafik-<version>.apk.
#
#   ANDROID_HOME=/path/to/sdk \
#   NEXUS_KS=/path/to/release.jks NEXUS_KS_PASS_FILE=/path/to/password \
#   sh tools/make-release.sh /tmp/out
set -e
out=${1:-/tmp}
here=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$out"
cd "$here"

version=$(sed -n 's/^ *versionName "\(.*\)"$/\1/p' app/build.gradle | head -1)
[ -n "$version" ] || { echo "no versionName in app/build.gradle" >&2; exit 1; }
: "${ANDROID_HOME:?set ANDROID_HOME}"
: "${NEXUS_KS:?set NEXUS_KS}"
: "${NEXUS_KS_PASS_FILE:?set NEXUS_KS_PASS_FILE}"

gradle --offline --no-daemon -q assembleRelease

bt="$ANDROID_HOME/build-tools/34.0.0"
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
"$bt/zipalign" -f -p 4 "$unsigned" "$out/aligned.apk"
# --ks-pass file: once, never --key-pass with the same file (that exhausts it).
"$bt/apksigner" sign --ks "$NEXUS_KS" --ks-key-alias "${NEXUS_KS_ALIAS:-wanis}" \
    --ks-pass "file:$NEXUS_KS_PASS_FILE" --out "$out/Wanis-$version.apk" "$out/aligned.apk"
rm -f "$out/aligned.apk"

"$bt/apksigner" verify --print-certs "$out/Wanis-$version.apk" | head -3
"$bt/aapt2" dump badging "$out/Wanis-$version.apk" \
    | grep -E "^package|application-label|launchable-activity"
sha256sum "$out/Wanis-$version.apk"
stat -c '%s bytes' "$out/Wanis-$version.apk"
