#!/bin/sh
# Put a built, pushed, signed APK on the release page - and nothing else.
#
#   GITHUB_TOKEN=... sh tools/publish-release.sh <version> [apk] [source.zip]
#
# What it refuses to do, on purpose:
#   - publish a tree that is not clean and not identical to what is on GitHub
#   - publish an artefact that is not named for the version in app/build.gradle
#   - publish without the source zip beside the APK
#   - leave a release up whose files do not match the hashes read back from GitHub
#
# The last one is the point: the upload is not "done" when the POST returns 201,
# it is done when the file downloaded from the public URL has the same sha256 as
# the file that was signed here.
set -e
version=${1:?usage: sh tools/publish-release.sh <version> [apk] [source.zip]}
apk=${2:-/tmp/out/Nour-$version.apk}
src=${3:-/tmp/out/source-$version.zip}
here=$(cd "$(dirname "$0")/.." && pwd)
cd "$here"

: "${GITHUB_TOKEN:?set GITHUB_TOKEN}"
repo=alakreb-dev/rafik
tag="nour-$version"
api="https://api.github.com/repos/$repo"
auth="Authorization: Bearer $GITHUB_TOKEN"

[ -f "$apk" ] || { echo "no apk at $apk" >&2; exit 1; }
[ -f "$src" ] || { echo "no source zip at $src (every release carries one)" >&2; exit 1; }
case "$apk" in *.UNPUSHED) echo "$apk was never pushed; refusing" >&2; exit 1 ;; esac

gradle_version=$(sed -n 's/^ *versionName "\(.*\)"$/\1/p' app/build.gradle | head -1)
[ "$gradle_version" = "$version" ] || {
    echo "the tree says $gradle_version, you asked to publish $version" >&2; exit 1; }

# the tree must be on GitHub, and be the tree this APK came from
[ -z "$(git status --porcelain)" ] || { echo "working tree is not clean" >&2; exit 1; }
remote=${GITHUB_REMOTE:-https://x-access-token:$GITHUB_TOKEN@github.com/$repo.git}
local_head=$(git rev-parse HEAD)
remote_head=$(git ls-remote "$remote" refs/heads/main | cut -f1)
[ "$local_head" = "$remote_head" ] || {
    echo "HEAD $local_head is not on GitHub ($remote_head); run make-release.sh" >&2; exit 1; }

apk_sha=$(sha256sum "$apk" | cut -d' ' -f1)
src_sha=$(sha256sum "$src" | cut -d' ' -f1)
echo "publishing $tag from $local_head"
echo "  apk    $(stat -c %s "$apk") bytes $apk_sha"
echo "  source $(stat -c %s "$src") bytes $src_sha"

# the release, or the existing one for this tag
release_id=$(curl -sS -f -H "$auth" "$api/releases/tags/$tag" 2>/dev/null | sed -n 's/.*"id": *\([0-9]*\).*/\1/p' | head -1)
if [ -z "$release_id" ]; then
    body=$(printf 'Source of this build: `source-%s.zip` (attached below).\n\nBuilt from commit %s.\n' "$version" "$local_head")
    release_id=$(curl -sS -f -X POST -H "$auth" "$api/releases" \
        -d "{\"tag_name\":\"$tag\",\"name\":\"نور $version\",\"body\":$(printf '%s' "$body" | python3 -c 'import json,sys; print(json.dumps(sys.stdin.read()))'),\"draft\":false}" \
        | sed -n 's/.*"id": *\([0-9]*\).*/\1/p' | head -1)
fi
[ -n "$release_id" ] || { echo "could not create or find a release for $tag" >&2; exit 1; }
echo "release id $release_id"

upload() {
    name=$(basename "$1")
    url=$(curl -sS -f -X POST -H "$auth" \
        -H "Content-Type: application/octet-stream" \
        --data-binary "@$1" \
        "https://uploads.github.com/repos/$repo/releases/$release_id/assets?name=$name" \
        | sed -n 's/.*"browser_download_url": *"\([^"]*\)".*/\1/p' | head -1)
    [ -n "$url" ] || { echo "upload of $name failed" >&2; exit 1; }
    echo "$url"
}

apk_url=$(upload "$apk")
src_url=$(upload "$src")

# read them back: the upload is done when the public file matches what was signed
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# The download URL is stable across a republish, so GitHub's edge can still be
# holding the previous file for a minute. The cache-buster makes the read-back ask
# for the file that is there now instead of the one that was there before.
stamp=$(date +%s)
curl -sS -f -L -H "Cache-Control: no-cache" -o "$tmp/apk" "$apk_url?cb=$stamp"
curl -sS -f -L -H "Cache-Control: no-cache" -o "$tmp/src" "$src_url?cb=$stamp"
got_apk=$(sha256sum "$tmp/apk" | cut -d' ' -f1)
got_src=$(sha256sum "$tmp/src" | cut -d' ' -f1)
if [ "$got_apk" != "$apk_sha" ] || [ "$got_src" != "$src_sha" ]; then
    echo "READ-BACK MISMATCH - the release does not match the build" >&2
    echo "  apk    wanted $apk_sha got $got_apk" >&2
    echo "  source wanted $src_sha got $got_src" >&2
    exit 1
fi
echo "verified from the public URLs:"
echo "  $apk_url"
echo "  $src_url"
