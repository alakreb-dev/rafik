# Signing

Rafik is signed with the Nexus release keystore, **second alias** `rafik`. The unlocker's alias
(`nexus`) is untouched, so the two products share a key file but not a signature.

- Certificate: `CN=Nexus Unlocker Rafik, O=Nexus Unlocker, C=EG`
- Certificate SHA-256: `605e4ee19006c79d13905ab70c31c1edb49ef9b51ccb78de97badae66d2bb248`
- Scheme: APK Signature Scheme v2 and v3 (v1 off, which is normal at minSdk 26)
- Never signed with the Android debug key: the debug key is the one every Android machine has, so
  a debug-signed build cannot be told apart from a forged one.

The keystore itself is not in this repository. It lives with the release pipeline, and the password
is held in the vault, never in a file that is committed or a command line that is logged.

## How a release is made

    gradle --offline assembleRelease
    zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk /tmp/rafik-aligned.apk
    apksigner sign --ks <keystore> --ks-key-alias rafik --ks-pass file:<password file> \
        --out NexusUnlocker-companion-<version>.apk /tmp/rafik-aligned.apk

Then the artefact is opened and checked before it is published: `aapt2 dump badging` for the
package name and versionCode, `apksigner verify --print-certs` for the certificate, and the SHA-256
read back from the download rather than from the build machine.
