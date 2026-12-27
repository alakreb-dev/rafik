# Signing

ونيس is signed with its **own** key. It is not the key of any other product, and nothing else is
signed with it.

- Certificate subject: `CN=Wanis, C=EG` (no organisation: there is no second name in it)
- Certificate SHA-256: `103727882ad942796eed93a8939cfb35da246b02dcbb01b587f29cb6bcf4b923`
- Certificate SHA-1: `974e1adeca2fffec565b08a1af738b4bbc0685be`
- Key: RSA 4096, PKCS12 keystore, alias `wanis`, valid until 14 May 2054
- Scheme: APK Signature Scheme v2 and v3 (v1 off, which is normal at minSdk 26)
- Never signed with the Android debug key: the debug key is the one every Android machine has, so a
  debug-signed build cannot be told apart from a forged one.

## Why this cannot be regenerated

Android decides whether an update may replace an installed app by comparing the **signing
certificate**, not the version number and not the package alone. A new key with the same package is a
different identity: the phone refuses the update, and the only way forward is to uninstall, which
wipes the app's reminders and its memory.

So this key is the app's identity for as long as ونيس exists. It cannot be re-created - a keystore is
random bytes, not something derived from a name - and it must be backed up somewhere that survives
this machine. If it is lost, every future build is a new app to every phone that already has one.

## Where it lives

- Keystore: `wanis-release.jks`, kept with the release pipeline, never in this repository.
- Password: in the vault, never in a file that is committed and never on a command line that is
  logged.

## How a release is made

    gradle --offline assembleRelease
    zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk /tmp/aligned.apk
    apksigner sign --ks <keystore> --ks-key-alias wanis --ks-pass file:<password file> \
        --out Wanis-<version>.apk /tmp/aligned.apk

`tools/make-release.sh` does exactly that and takes the artefact name from `versionName`. Then the
artefact is opened and checked before it is published: `aapt2 dump badging` for the package name,
version and label, `apksigner verify --print-certs` for the certificate, and the SHA-256 read back
from the download rather than from the build machine.
