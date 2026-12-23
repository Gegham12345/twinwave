# Twinwave

Share a contact card, a photo or clipboard text by tapping two phones together. An Android phone running Twinwave starts the transfer. The other person can use Twinwave on Android or open the invitation in a mobile browser, including Safari on iPhone.

<p align="center">
  <img src="docs/ready.png" alt="Choose a contact card, photos, files or clipboard text" width="28%">
  <img src="docs/one-tap.png" alt="Two cards exchanged and one saved to Google Contacts" width="28%">
  <img src="docs/received.png" alt="Review a returned contact on the sending phone" width="28%">
</p>

**Version 0.18** · Android 12 and later · Kotlin and Jetpack Compose · [Release notes](RELEASE_NOTES.md)

## Install or update

Download **Twinwave.apk** from the GitHub release. If you already have the supplied 0.18 test build, choose **Update** to keep your cards and settings. Cancel any request to uninstall. See the [upgrade guide](GUIDE.md) for earlier versions and the [release notes](RELEASE_NOTES.md) for checksums.

## Try it

1. On the Android sender, create a profile and choose **Exchange contact**. For a photo, use **Share → Twinwave** in your gallery.
2. Unlock both phones, turn on NFC and connect each to the internet. Touch their backs together, or hold the top edge of an iPhone near the Android NFC antenna.
3. Accept any system prompt. The other phone opens the card or file. Use the QR code if NFC is unavailable.

For hands-free exchange between two Android phones, review [one-time setup](GUIDE.md). Each person can independently enable **One-tap exchange** and **Auto-save to Google Contacts**. The latter checks contacts already visible on that phone before adding an entry to the selected Google account. Pixel-to-Pixel taps are excluded.

## What travels over the network

NFC delivers a short-lived invitation. The normal transfer uses an encrypted internet relay through ppng.io. The phones can use different networks. The browser receiver uses a page hosted by here.now by default, or a compatible host you choose. Keep invitation links private. Approve only details you want nearby recipients to see when your phone is unlocked. See the [protocol and trust assumptions](PROTOCOL.md).

## Build a local test APK

Open [android](android) in Android Studio with JDK 21, Android SDK platform 37 and Build Tools 36.0.0. From the repository root on Linux or macOS, run

```sh
cd android
sh gradlew :app:assembleDebug :app:testDebugUnitTest
```

On Windows, run `gradlew.bat :app:assembleDebug :app:testDebugUnitTest` in the Android project directory. The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk` relative to the repository root. Local builds use your own signing key. Use a separate test device or emulator if the installed app uses a different key. The repository contains no private signing key.

## Project guide

| Resource | What it covers |
| --- | --- |
| [User guide](GUIDE.md) | Profiles, app links, background sharing, permissions and fallback options |
| [Build and setup](SETUP.md) | Android configuration, Google account options and custom hosting |
| [Implementation](IMPLEMENTATION.md) | Components, state and storage |
| [Testing](TESTING.md) | Automated checks and physical device test steps |
| [Android app](android/app/src/main) | Kotlin code, resources and the browser receiver |
| [Optional iOS companion](ios) | Separate SwiftUI project for local transfers |

The Android interface supports Armenian, English, Russian, Ukrainian and Kazakh. The screenshots use sample data.
