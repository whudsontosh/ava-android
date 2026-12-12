# Ava for Android

The phone and tablet app for [Ava](https://github.com/whudsontosh/ava), the Windows desktop companion: your Home,
questions with visuals and maths, Projects, PC controls, files (on your PC and your Pi), and handwritten **Notes**
that Ava checks. A native app (Kotlin and Jetpack Compose). You don't need Tailscale or any other VPN on the phone.

## Install

1. On your phone or tablet, download the latest `Ava-x.y.z.apk` from [Releases](../../releases/latest) and open it.
   Android will ask you to allow installs from your browser or Files app the first time. It updates the older
   version of the app in place.
2. On your PC, open Ava → Settings → Phone, choose how the phone reaches Ava (**Funnel** is free and needs no
   domain), and press **Pair a phone**.
3. Open Ava on the phone and tap **Scan pairing code** (or paste the pairing link).

To pair with a different PC: PC tab → **Pair with a different PC**.

## Notes

Made for a tablet with a pen (such as a Samsung with an S Pen):

- **The pen draws with low latency**: the stroke being written goes straight to the screen's front buffer
  (`androidx.graphics` `CanvasFrontBufferedRenderer`, Android 10+), and finished strokes are cached as a few paths
  each. Pressure sets the width; the pen's side button erases; a resting palm is ignored; a finger scrolls with
  Android's own scrolling.
- Pages are lined, grid or blank, sorted into folders and tags, in the same format as the Pi's `.avanote` files.
- Notes are saved on the device first and synced to your Pi, straight to it after **Connect straight to my Pi**
  (needs `sudo ava-vault public on` on the Pi; works with your PC off), otherwise through Ava on your PC.
- **AVA** checks a page: fix mistakes (numbered pins beside the lines), fill gaps, tidy into text, quiz, diagrams,
  or anything you type or say. Ava sees the page with line numbers in the margin. This part needs your PC on.

## Notifications

Ava can't use Google's push service for an app anyone can install, so the app collects its own: at once while it's
connected, otherwise by checking every 15 minutes or so. Turn on **Stay connected** (Home tab) to get them at once
all the time; it keeps a quiet notification showing while it's on.

## Building and testing

GitHub Actions (`.github/workflows/build.yml`) builds the APK on every push and runs the whole-app test
(`app/src/androidTest`) on a tablet emulator against a stand-in PC (`ci/mock-pc.js`) with a real Ava Vault behind
it: pairing, every tab, writing with a simulated S Pen (pressure and the side button), and Ava's marks, typed text,
quiz and diagram. Screenshots go to the `ci-shots` branch. A `v*` tag, or a manual run with **Publish**, publishes a
release.

To build locally: JDK 17, the Android SDK (platform 35) and Gradle 8.14, then `gradle :app:assembleRelease`.
Without the signing environment variables the APK is signed with your debug key.

Releases are signed with one key, kept as the repository secrets `AVA_KEYSTORE_B64` (the `.jks`, base64) and
`AVA_KEYSTORE_PASSWORD`. Its SHA-256 is in `signing-fingerprint.txt`. Never commit the key. If it's lost, existing
installs can't be updated (people would uninstall and install again).

Fonts: Share Tech Mono, Barlow and Rajdhani (SIL Open Font License 1.1).
