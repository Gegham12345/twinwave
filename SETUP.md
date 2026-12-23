# Building 0.18

## Release build

For an in-place update from the distributed 0.18 build 23, install the signed **Twinwave.apk** described in [the release notes](RELEASE_NOTES.md). Test local builds on a separate device or emulator when their signatures differ.

To build the unsigned release from the android directory, use `sh gradlew :app:assembleRelease`. The result is `app/build/outputs/apk/release/app-release-unsigned.apk`. A maintainer must sign it with the release key and its signing history before distribution. Keep both outside the repository.

## Local Android development

Open the android directory in Android Studio. Use JDK 21, SDK platform 37, build tools 36.0.0 and the included Gradle wrapper. The minimum supported SDK is 31. Set ANDROID_HOME or create a local.properties file with sdk.dir.

```sh
cd android
sh gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
sh gradlew :app:signingReport
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Use gradlew.bat on Windows. The source archive excludes keys, credentials and build products. A local debug signing key will usually differ from the supplied APK. Keep the key you use for future updates. Export your profiles before changing signing keys. The installed application ID is app.twinwave.next. The Kotlin namespace remains app.twinwave.

The app asks for READ_CONTACTS and WRITE_CONTACTS when the user enables auto-save. READ_SYNC_SETTINGS is used to check the chosen Google account. No broad storage, photo library or accessibility permission is required. Android grants the selected files through its pickers or share intents. Keep the optional extendedPermissions Gradle property off for the default build.

## Android-to-Android testing

Install the same 0.18 build on both phones. Turn on NFC, unlock both and give each an internet connection. The sender needs host card emulation. Keep existing link approvals. For automatic exchange, approve a background card and turn on One-tap exchange on each device. For automatic review of native replies while minimized, turn on Auto-open Tap assist under Background exchange and grant Display over other apps. On each new receiver choose **Set up links → Open supported links → Add link** and approve `*.here.now`. The app registers only `/twinwave/tap`. If this setting is missing, test with the receiving app open at its idle home screen. An NFC confirmation can still appear. See [device checks](TESTING.md).

The app does not control here.now and makes no automatic verification claim. The user can revoke this association at any time in Android’s Open by default screen. A domain can have only one default app per user. For a production deployment using a dedicated domain, publish the [Digital Asset Links file](https://developer.android.com/training/app-links/configure-assetlinks) with the production signing fingerprint, register that host with autoVerify, update TapLinks and the publisher, and run the link tests with the new host. Do not claim the entire shared host. Custom web pages outside the default host are browser routes when the app is closed.

## Developers retaining a 0.10 signing key

If you built your own 0.10 and still have its signing key, use the Gradle property -Plegacy010=true with :app:assembleDebug to build with the original app.twinwave application ID. Use your original signing configuration and compare the installed and new certificate fingerprints with apksigner verify --print-certs before attempting an update. The property only changes the application ID. It cannot replace the missing key for the previously supplied 0.10 APK. The APK checker targets the default 0.18 build.

## Automatic Google Contacts saving

Choose a syncing Google account through Android when you enable **Auto-save to Google Contacts**. This feature uses Android’s Contacts Provider and the phone’s Google sync adapter. It works independently of Google OAuth configuration in this project. Confirm that Contacts sync is active for that account and that your contacts have finished downloading. Repeat setup on the other phone if needed. When permission, account visibility or sync is unavailable, check Android settings and choose the account again. A phone without a usable Google sync provider keeps manual contact editing.

## Optional Google People API access

Local profiles, system Contacts and browser exchange all work without Google OAuth setup. To connect your own People API project, enable Google People API, configure the consent screen and add your test account if applicable. Register an Android OAuth client for app.twinwave.next with the certificate SHA-1 from your signing report. The signed 0.18 release uses SHA-1 `F2:6B:B5:8F:9F:1D:F3:54:B8:94:7B:9A:E7:B7:52:95:E3:67:E9:07`. If you registered the previous test build, add a separate Android OAuth client for the release fingerprint with the same application ID.

Under More options, Load Google card requests userinfo.profile, userinfo.email and user.phonenumbers.read. Save to Google Contacts uses contacts and userinfo.email. Confirm the destination account before creating a contact. This separate manual People API action does not check for duplicates. Do not use it for a contact already saved by auto-save. The People API path maps social links as URLs. To include a portrait use the vCard path. This build does not upload a separate Google contact photo.

## Upgrading the browser receiver

Install 0.18 on the Android sender. The web template is unchanged from 0.16.1. Always use a new tap after upgrading. Existing Safari tabs have the old script. If you host a custom page, deploy the bundled exchange.html before using the updated sender.

## Optional static hosting

Copy android/app/src/main/assets/exchange.html unchanged to your HTTPS host. Serve it as HTML at a short, stable URL without a redirect, query or fragment. Disable script injection, automatic rewriting and analytics. The same page must be returned when the tap query is present. Choose Use my own page in the review dialog. Hosts that serve an earlier version need the new template.

By default the app verifies or publishes the blank template through here.now on user approval. The host may impose rate limits and temporary availability. Preparing a gallery share automatically uses this default only if you approved the shortcut.

## Optional paired iOS companion

The app-free path uses the HTML asset. The archived Xcode project is still available for a separate native transfer on the same Wi-Fi. On a Mac choose your signing team and bundle ID, configure NFC entitlements if using native tag reading, then run on an iPhone. In Android choose a single item, open More options and choose the paired iOS action. Use the companion scanner for the private QR, compare the codes and confirm. This optional transfer sends the complete file or exported vCard. On iPhone the app-free effects live in the browser page. The new app-to-app receiver is Android only. The optional Swift companion keeps its existing interface.
