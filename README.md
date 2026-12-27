# الرفيق (Rafik)

The companion app: a face on the screen, continuous listening, reminders. It is a member of the
Nexus family - Nexus is the product line, Rafik is this app - and it shares nothing with the Nexus
unlocker except the person who ships it and the key it is signed with.

- Package: `com.nexus.rafik`
- minSdk 26, targetSdk 34, compileSdk 34, Java 17
- Landscape, immersive, no dependencies
- Native: the face is drawn with `Canvas` in `FaceView`, the voice is the system recogniser and
  `TextToSpeech`, reminders are SQLite plus `AlarmManager`, the brain is offline rules. There is no
  WebView, no HTML and no assets inside the APK - the build refuses to package any.
- The browser demo is the same face in a page, and it lives at the repo root in `demo/`. The Pages
  workflow publishes that folder and nothing else, so the demo has its own host and the app has no
  web code in it.

## Build

The build machine has no network, so the Gradle cache must already hold the Android Gradle plugin
8.5.2. There are no other dependencies on purpose.

    export JAVA_HOME=<a JDK 17>
    export ANDROID_HOME=<an Android SDK with build-tools 34.0.0>
    gradle --offline assembleRelease

Then align and sign with the release keystore, second alias `rafik` - see `SIGNING.md`.

## Direction

- Everything the app needs is bundled in the APK. Size is not a constraint; a feature is not worth
  having if it depends on a download to work.
- The app works with no network at all. The network is for learning and for updates, nothing else.
- The learning pipeline is **not built** and has no settled design - there is no server model yet.
  The architecture must not assume one exists: no feature may be blocked on a call home, and no
  screen may wait for one.

## The name

This is Rafik. Nexus is the company; Nexus Unlocker is a different product with its own app. No
artefact, package, label, log line, release tag or page here carries that other name. The build
enforces it: the `checkProductName` task scans the manifest, resources, page assets and Java sources
and fails the build when the word appears. The release artefact is named from `versionName` by
`tools/make-release.sh`, so it is `Rafik-<version>.apk` and never anything else.

The one place the other name survives is the signing certificate's own subject
(`CN=Nexus Unlocker Rafik`). A certificate cannot be renamed without a new key, and a new key would
stop the app installing over the previous version.

## Version history

- **0.2.0** (versionCode 4) - the app rewritten natively: Canvas face, system recogniser,
  `TextToSpeech`, SQLite reminders, a microphone foreground service, offline rules. No WebView, no
  assets, and no `INTERNET` permission in the manifest. Installs over 0.1.1 because the version code
  is higher and the key is the same. **Not launched on a device.**
- **0.1.2** - the artefact is named `Rafik-0.1.2.apk`. The app's own name is the only name in it;
  the build gate above exists so it stays that way. Same applicationId, so it installs over 0.1.1.
  Not launched on a device.
- **0.1.1** - the page loads from a virtual https origin instead of `file://`, so its modules run.
  Three visible Arabic failure screens replace a silent black one: a main-frame load error, a page
  script error, and a 3-second watchdog if the page never initialises. Built and signed, and the
  page itself was rendered and inspected - **not yet launched on a phone**.
- **0.1.0** - first build. Compiles, signs, installs - and opened on a black screen, because the
  WebView refused the ES module from a `file://` origin. Superseded; do not install.

## What it is not

It does not talk to the Nexus unlocker, does not check a licence, and carries no catalogue. It is
one person's companion app, published here so it has its own history rather than living inside
another product's repository.
