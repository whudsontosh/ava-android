# Ava for Android

The phone app for [Ava](https://github.com/whudsontosh/ava), the Windows desktop companion. It shows the phone app
that Ava serves from your PC (your Home, questions with visuals, Projects, notifications, files and PC controls),
full screen, as a real installed app. You don't need Tailscale or any other VPN on the phone.

## Install

1. On your phone, download the latest `Ava-x.y.z.apk` from [Releases](../../releases/latest) and open it.
   Android will ask you to allow installs from your browser or Files app the first time.
2. On your PC, open Ava → Settings → Phone, choose how the phone reaches Ava (**Funnel** is free and needs no
   domain), and press **Pair a phone**.
3. Open Ava on the phone and tap **Scan pairing code**.

The app remembers your PC. To pair with a different one, long-press the app icon → **Change PC**.

## How it works

Ava for Android is a [Trusted Web Activity](https://developer.chrome.com/docs/android/trusted-web-activity): Chrome's
engine shows `https://<your Ava address>/`, without browser bars, so live answers, Web Push notifications and
uploads work exactly as they do in Chrome. Everyone's PC has a different address, so the app learns yours from the
pairing QR code (`https://<address>/#pair=<code>`) instead of having one built in.

Each Ava (1.4 and later) serves `/.well-known/assetlinks.json` naming this app and its signing key. That's how
Chrome knows the app may show the page full screen; with an older Ava it still works, with a small address bar.

Notifications are delegated from Chrome, so they arrive as Ava's own. Scanning uses Google Play services' code
scanner, so the app never asks for the camera.

## Building

GitHub Actions builds it (`.github/workflows/build.yml`): every push to `main` attaches a test APK to the run, and a
`v*` tag (or a manual run with **Publish**) publishes a release.

To build locally: JDK 17, the Android SDK (platform 35) and Gradle 8.14, then `gradle :app:assembleRelease`.
Without the signing environment variables the APK is signed with your debug key.

Releases are signed with one key, kept as the repository secrets `AVA_KEYSTORE_B64` (the `.jks`, base64) and
`AVA_KEYSTORE_PASSWORD`. Its SHA-256 is in `signing-fingerprint.txt`, and the same value is in Ava's
`src/main/assetlinks.ts`. Never commit the key. If it's lost, existing installs can't be updated (people would
uninstall and install again), and Ava's assetlinks would need the new fingerprint.
