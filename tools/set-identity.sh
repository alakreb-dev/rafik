#!/bin/sh
# Give the app its own identity: the package it lives in and the name he sees.
#
#   sh tools/set-identity.sh
#
# Run this after merging a tree. The robot agent writes the old package name and
# the old label every time, so the identity is applied here rather than edited by
# hand in eight files.
#
# What it does:
#   - package and applicationId become com.wanis.app
#   - the Java tree moves from com/nexus/companion to com/wanis/app
#   - the label and every self-reference become ونيس
#   - internal ids that carried the old names (intents, database, channel, uri,
#     thread name) move with them
#
# What it does NOT touch: the signing key. The build's identity on the phone is
# the package name; the certificate stays the same key.
set -e
here=$(cd "$(dirname "$0")/.." && pwd)
cd "$here"

old_pkg='com.nexus.companion'
new_pkg='com.wanis.app'
old_name='الرفيق'
new_name='ونيس'

# 1. the Java package
if [ -d "app/src/main/java/com/nexus/companion" ]; then
    mkdir -p app/src/main/java/com/wanis
    rm -rf app/src/main/java/com/wanis/app
    mv app/src/main/java/com/nexus/companion app/src/main/java/com/wanis/app
    rmdir app/src/main/java/com/nexus 2>/dev/null || true
fi
find app/src/main/java -name '*.java' -print0 | xargs -0 sed -i "s/$old_pkg/$new_pkg/g"

# 2. gradle
sed -i "s/namespace 'com.nexus.companion'/namespace '$new_pkg'/; s/applicationId \"com.nexus.rafik\"/applicationId \"$new_pkg\"/" app/build.gradle

# 3. the name he sees. The earlier names go too: a tree from the robot agent carries
#    whichever one it was written with, and none of them may survive into a build.
for n in "$old_name" 'ونيس' 'أنوسة'; do
    sed -i "s|$n|$new_name|g" app/src/main/res/values/strings.xml
    find app/src/main/java -name '*.java' -print0 | xargs -0 sed -i "s|$n|$new_name|g"
done

# 4. ids that carried the old names
find app/src/main/java -name '*.java' -print0 | xargs -0 sed -i \
    -e 's/"rafik-listener"/"wanis-listener"/' \
    -e 's/"rafik\.db"/"wanis.db"/' \
    -e 's/"rafik\.reminders"/"wanis.reminders"/' \
    -e 's|"rafik://|"wanis://|'

# 4b. names that survived inside comments and ids
find app/src/main/java -name '*.java' -print0 | xargs -0 sed -i \
    -e 's|com\.nexus\.rafik/|com.wanis.app/|' \
    -e 's/"rafik"/"wanis"/'
sed -i 's/"rafik\.memory\.v1"/"wanis.memory.v1"/; s/not a Rafik memory file/not a wanis memory file/' demo/memory.js 2>/dev/null || true

# 5. the browser demo is the same product
sed -i "s|$old_name|$new_name|g" demo/index.html demo/manifest.webmanifest demo/brain.js 2>/dev/null || true
sed -i 's/Rafik’s launcher icon/The launcher icon/; s/Rafik'"'"'s launcher icon/The launcher icon/' app/src/main/res/drawable/ic_launcher_foreground.xml

# 6. permissions the code uses structurally, which robot trees keep dropping.
#    The build refuses to compile without them (checkPermissionsUsed), so this is
#    the repair, not the guard.
ensure_permission() {
    grep -q "android.permission.$1" app/src/main/AndroidManifest.xml && return 0
    sed -i "s|    <uses-permission android:name=\"android.permission.POST_NOTIFICATIONS\" />|&\n    <uses-permission android:name=\"android.permission.$1\" />|" app/src/main/AndroidManifest.xml
}
ensure_permission VIBRATE
ensure_permission WRITE_SETTINGS

echo "identity set: $new_pkg / $new_name"
echo "now check: grep -rni 'nexus\\|rafik' app/src/main demo | grep -v '^Binary'"
