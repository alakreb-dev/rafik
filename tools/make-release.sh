#!/bin/sh
# Build, align, sign, commit, push, and name the release artefact.
#
# The name is derived from versionName in app/build.gradle, so the file can never
# be called something the product is not: Wanis-<version>.apk.
#
#   ANDROID_HOME=/path/to/sdk \
#   NEXUS_KS=/path/to/release.jks NEXUS_KS_PASS_FILE=/path/to/password \
#   GITHUB_TOKEN=... \
#   sh tools/make-release.sh /tmp/out
#
# The push is part of the build, not a habit. He has one rule about this project:
# every step is stored on GitHub. A build that exists only on this machine is one
# lost disk away from being nothing, so the script commits and pushes the tree
# before it hands back an artefact, checks the remote actually has that commit,
# and marks the APK unusable if it does not.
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
: "${GITHUB_TOKEN:?set GITHUB_TOKEN - a build that is not pushed does not count}"

gradle --offline --no-daemon -q assembleRelease ${GRADLE_ARGS:-}

bt="$ANDROID_HOME/build-tools/34.0.0"
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
"$bt/zipalign" -f -p 4 "$unsigned" "$out/aligned.apk"
# --ks-pass file: once, never --key-pass with the same file (that exhausts it).
"$bt/apksigner" sign --ks "$NEXUS_KS" --ks-key-alias "${NEXUS_KS_ALIAS:-wanis}" \
    --ks-pass "file:$NEXUS_KS_PASS_FILE" --out "$out/Nour-$version.apk" "$out/aligned.apk"
rm -f "$out/aligned.apk"

# ------------------------------------------------------------ the tree goes up
remote=${GITHUB_REMOTE:-https://x-access-token:$GITHUB_TOKEN@github.com/alakreb-dev/rafik.git}
branch=${GITHUB_BRANCH:-main}

git add -A
if git diff --cached --quiet; then
    echo "tree: nothing new to commit (already at $(git rev-parse --short HEAD))"
else
    git -c user.email=dev@wanis.local -c user.name=wanis \
        commit -q -m "build $version: the tree that produced Nour-$version.apk"
    echo "committed $(git rev-parse --short HEAD)"
fi

if ! git push -q "$remote" "HEAD:$branch"; then
    mv "$out/Nour-$version.apk" "$out/Nour-$version.apk.UNPUSHED"
    echo "PUSH FAILED - this build is not on GitHub, so it is not a build." >&2
    echo "the artefact is at $out/Nour-$version.apk.UNPUSHED and must not be published" >&2
    exit 1
fi

local_head=$(git rev-parse HEAD)
remote_head=$(git ls-remote "$remote" "refs/heads/$branch" | cut -f1)
if [ "$local_head" != "$remote_head" ]; then
    mv "$out/Nour-$version.apk" "$out/Nour-$version.apk.UNPUSHED"
    echo "remote $branch is $remote_head, local is $local_head - the push did not land" >&2
    exit 1
fi
echo "pushed: $branch is $local_head"

# The exact source of this build, as one downloadable file, so a release page can
# carry it even if the repo one day cannot be read.
git archive --format=zip -o "$out/source-$version.zip" HEAD
echo "source: $out/source-$version.zip $(stat -c '%s bytes' "$out/source-$version.zip")"

"$bt/apksigner" verify --print-certs "$out/Nour-$version.apk" | head -3
"$bt/aapt2" dump badging "$out/Nour-$version.apk" \
    | grep -E "^package|application-label|launchable-activity"
sha256sum "$out/Nour-$version.apk" "$out/source-$version.zip"
stat -c '%s bytes  %n' "$out/Nour-$version.apk" "$out/source-$version.zip"
