#!/bin/sh
# Take a tree from the robot agent and put it into this repo without losing the
# parts of the repo the robot does not own.
#
#   sh tools/merge-tree.sh /downloads/rafik-android-XXXXXXXX.zip
#
# What the robot owns and this script replaces: app/src/main/java, the manifest,
# strings.xml.
# What the repo owns and this script keeps: the launcher and notification icons,
# the two build gates, the deprecation flags, the version numbers, the demo page.
#
# The reason this exists: the robot's trees keep arriving with the stock system
# icon back in the manifest and the stock notification glyph back in the two
# notification callers. Both were fixed here twice. A hand re-apply is the kind of
# step that gets forgotten on the day it matters, so it is a script now.
set -e
zip=${1:?usage: sh tools/merge-tree.sh <zip>}
here=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

unzip -q "$zip" -d "$work"
tree=$(dirname "$(find "$work" -maxdepth 3 -name settings.gradle | head -1)")
[ -n "$tree" ] || { echo "no settings.gradle in the zip" >&2; exit 1; }

rm -rf "$here/app/src/main/java"
cp -r "$tree/app/src/main/java" "$here/app/src/main/java"
cp "$tree/app/src/main/AndroidManifest.xml" "$here/app/src/main/AndroidManifest.xml"
cp "$tree/app/src/main/res/values/strings.xml" "$here/app/src/main/res/values/strings.xml"

# The icons are the repo's, not the tree's.
sed -i 's|android:icon="@android:drawable/ic_btn_speak_now"|android:icon="@mipmap/ic_launcher"|' \
    "$here/app/src/main/AndroidManifest.xml"
sed -i 's|\.setSmallIcon(android\.R\.drawable\.ic_btn_speak_now)|.setSmallIcon(R.drawable.ic_notification)|; s|\.setSmallIcon(android\.R\.drawable\.ic_popup_reminder)|.setSmallIcon(R.drawable.ic_notification)|' \
    "$here/app/src/main/java/com/wanis/app/ListeningService.java" \
    "$here/app/src/main/java/com/wanis/app/schedule/ReminderReceiver.java"
grep -q "import com.nexus.companion.R;" "$here/app/src/main/java/com/wanis/app/schedule/ReminderReceiver.java" || \
    sed -i '0,/^import android.content.Intent;$/s//import android.content.Intent;\nimport com.nexus.companion.R;/' \
        "$here/app/src/main/java/com/wanis/app/schedule/ReminderReceiver.java"

echo "merged. now check, in this order:"
echo "  grep -rn 'quadraticTo' app/src/main/java   # must be empty; Android has quadTo"
echo "  grep -n 'versionCode\|versionName' app/build.gradle   # bump by hand"
echo "  git diff --stat"

# The wake-word screen main approved (no microphone button, one question at first
# launch, the chip as the way in and out) is not the robot agent's, and its trees
# keep arriving without it. Applied here so a merge cannot lose it.
sh "$here/tools/apply-wake-ui.sh"
