# الرفيق (Rafik)

The companion app: a face on the screen, continuous listening, reminders. It is a member of the
Nexus family - Nexus is the product line, Rafik is this app - and it shares nothing with the Nexus
unlocker except the person who ships it and the key it is signed with.

- Package: `com.nexus.rafik`
- minSdk 26, targetSdk 34, compileSdk 34, Java 17
- Landscape, immersive, no dependencies
- The face is drawn from `app/src/main/assets/` - the same files drive the browser preview and the
  app, so the two cannot drift apart

## Build

The build machine has no network, so the Gradle cache must already hold the Android Gradle plugin
8.5.2. There are no other dependencies on purpose.

    export JAVA_HOME=<a JDK 17>
    export ANDROID_HOME=<an Android SDK with build-tools 34.0.0>
    gradle --offline assembleRelease

Then align and sign with the release keystore, second alias `rafik` - see `SIGNING.md`.

## What it is not

It does not talk to the Nexus unlocker, does not check a licence, and carries no catalogue. It is
one person's companion app, published here so it has its own history rather than living inside
another product's repository.
