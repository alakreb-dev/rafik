# ونيس (Wanis)

A face on the screen, continuous listening, reminders: a companion app. It is its own product with
its own name, its own package and its own signing key.

- Package: `com.wanis.app`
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

Then align and sign with the release keystore, alias `wanis` - see `SIGNING.md`.

## Direction

- Everything the app needs is bundled in the APK. Size is not a constraint; a feature is not worth
  having if it depends on a download to work.
- The app works with no network at all. The network is for learning and for updates, nothing else.
- The learning pipeline is **not built** and has no settled design - there is no server model yet.
  The architecture must not assume one exists: no feature may be blocked on a call home, and no
  screen may wait for one.

## The name

This is ونيس. Its name, its package and its signing key are its own; no other product's name appears
in the app, its artefact name, its package, its label or its signature. The build
enforces it: the `checkProductName` task scans the manifest, resources, page assets and Java sources
and fails the build when the word appears. The release artefact is named from `versionName` by
`tools/make-release.sh`, so it is `Wanis-<version>.apk` and never anything else.

The signing certificate's subject is `CN=Wanis, C=EG` - its own identity, and the only one it has
ever had. See `SIGNING.md` for why it must never be replaced.

## Version history

- **0.4.0** (versionCode 7) - the app is ونيس, package `com.wanis.app`, signed with its own key. The
  microphone is closed before it speaks so it cannot hear itself; one reply per turn; interrupting is
  a tap on the face; an Egyptian voice first, then any Arabic; short Egyptian replies. **Not launched
  on a device.**
- **0.2.0** (versionCode 4) - the app rewritten natively: Canvas face, system recogniser,
  `TextToSpeech`, SQLite reminders, a microphone foreground service, offline rules. No WebView, no
  assets, and no `INTERNET` permission in the manifest. Installs over 0.1.1 because the version code
  is higher and the key is the same. **Not launched on a device.**
- **0.1.1** - the page loads from a virtual https origin instead of `file://`, so its modules run.
  Three visible Arabic failure screens replace a silent black one: a main-frame load error, a page
  script error, and a 3-second watchdog if the page never initialises. Built and signed, and the
  page itself was rendered and inspected - **not yet launched on a phone**.
- **0.1.0** - first build. Compiles, signs, installs - and opened on a black screen, because the
  WebView refused the ES module from a `file://` origin. Superseded; do not install.

## What it is not

It does not talk to any other app, does not check a licence, and carries no catalogue. It is
one person's companion app, published here so it has its own history rather than living inside
another product's repository.
