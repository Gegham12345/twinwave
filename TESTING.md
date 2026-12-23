# 0.18 verification

## Signed 0.18 update

1. Confirm the SHA-256 of the downloaded APK against [the release notes](RELEASE_NOTES.md). Run `bash tests/check-apk.sh /path/to/Twinwave.apk` with ANDROID_HOME set. Verify the signing history with `apksigner lineage --in /path/to/Twinwave.apk --print-certs -v`. Both certificate fingerprints must match the notes, in order, with installed-data capability enabled on the earlier certificate.
2. On a test phone running the supplied build 23, save two sample cards and change a preference. Record the selected card, language, Google account, inbox and background exchange status. Install build 24 as an update. Cancel any uninstall prompt.
3. Open the updated app and check those values. Confirm there is one installation of app.twinwave.next. Restart the phone, unlock it and check the saved cards again.

## Google Contacts auto-save

1. Update over 0.17. Verify that automatic saving starts off, requires Contacts permission, and allows a Google account to be chosen without changing the sharing settings. Use a test account with sync complete.
2. Enable auto-save on both phones. With one-tap exchange on, tap once. Check both receiving screens, the account in Android Contacts and, after sync, Google Contacts on the web. Verify the name, numbers, email, company, title, photo and public links. Check the private label and notes were excluded.
3. Repeat in reverse with both apps minimized. Repeat from the open sending screen and with a manual return. Verify one entry per person and no duplicate after a retap, including after restarting Twinwave.
4. Test a pre-existing phone with changed punctuation and an email with different letter case. Try identifiers split between two people, an existing name with different identifiers and an address book entirely in a different Google account. Check Twinwave skips matches or asks for review. No existing entry should change.
5. Turn off sync, revoke permission or remove the selected account. Check that a failed save never silently falls back to another account. Turn off auto-save and check manual saving still works. Confirm an iPhone reply, ordinary link, QR, shared file and clipboard do not create contacts.

## One-tap exchange

1. Upgrade the Pixel 9 and a different Android brand from 0.16.1. Verify the approved card, link association, settings and inbox survive. One-tap exchange must be off after this first upgrade.
2. In Background exchange, enable One-tap exchange on both phones. Review the exact card. Try the same test first from both launchers, then from the two idle Twinwave screens. Keep phones unlocked with NFC and internet active.
3. Tap once. Allow any Android prompt. Expect the incoming card to rise, then the sending status and finally Cards exchanged. Verify the returned card matches the approved profile. Do not press either manual reply button. With auto-save off, no contact should appear automatically in the Android address book.
4. Test each phone as the sender using Exchange contact. Try Automatic and App only. Confirm one automatic response, even on an immediate NFC reread. Retest after restarting with background sharing enabled.
5. Change or remove the approved card and verify approval clears. Try a normal web link, QR, 0.16.1 sender, expired tap window, disabled option, locked or paused receiver and Pixel pair. None may return an automatic card. Test clipboard, a file, a photo and an iPhone browser independently.
6. Confirm an unacknowledged return never reports Cards exchanged. Review the original sender’s inbox before retrying. A lost acknowledgment can leave the card stored.

## Manual replies on two Android phones, both directions

Turn One-tap exchange off for manual return tests.

1. Install 0.18 over 0.17 on the Pixel and the other brand. Open each once. Keep any existing approved link selection. Check that existing cards and language remain available.
2. Approve a background card and enable Auto-open Tap assist and Display over other apps on the sender. Unlock both devices. Leave the sender on the launcher and tap. Confirm the receiving card rises into view and the buttons stay steady.
3. On the receiver wait more than five seconds, then use Share my card back → Send this card before the invitation expires. The sender should show the corresponding card with its portrait and stay open. Check that an older unread card remains unread. Swap phones and repeat.
4. Repeat with the sending screen open. Press Home after delivery is confirmed, then reply. Repeat without pressing Home. Confirm that Done on the receiving phone alone shares nothing. Stop waiting must cancel the wait.
5. Turn off automatic opening and try a background exchange. Use the notification to open the saved contact. Disable alerts and repeat using the envelope. Lock the sender after delivery and check no private preview appears over the lock screen. Re-enable automatic opening and check Reduce motion.

### Optional Android simulations

The Kotlin tests [GoogleBookAndroidTest.kt](tests/simulation/GoogleBookAndroidTest.kt), [OneTapAndroidTest.kt](tests/simulation/OneTapAndroidTest.kt) and [RenderTest.kt](tests/simulation/RenderTest.kt) are separate from the default JVM suite. In a disposable copy of the Android project, copy all three simulation files into app/src/test/java/app/twinwave. Add these blocks to app/build.gradle.kts and run the three test classes. They use test identities and an in-memory transport. The simulator needs its SDK 35 runtime available locally or from Maven Central.

```kotlin
android { testOptions { unitTests.isIncludeAndroidResources = true } }
dependencies { testImplementation("org.robolectric:robolectric:4.16.1") }
tasks.withType<Test>().configureEach {
    maxHeapSize = "2g"
    forkEvery = 1
}
```

```sh
sh gradlew :app:testDebugUnitTest --tests app.twinwave.OneTapAndroidTest --tests app.twinwave.RenderTest --tests app.twinwave.GoogleBookAndroidTest
```

GoogleBookAndroidTest exercises Android’s batch API with an in-memory Contacts Provider and test Google accounts. It checks the chosen account, mapped fields, repeat taps, eight simultaneous callers, an address book change between scan and insert, an unavailable account, permission revocation, disabled sync, uncertain results and settings changes mid-transfer. No real address book, cloud account, sync service or hardware NFC read is used. Confirm cloud sync separately on a real device.

OneTapAndroidTest uses simulated Type 4 tag intents and the actual ReceiveModel. It checks link-only fallback, both dispatch routes, changes of approved card, a paused receiver and older senders. A separate Robolectric API 35 simulation tested the sender launch, permission and opt-in fallbacks, card selection, unread state, the wait after Home and the screen after six seconds. The exchange and reply images in the README use sample data. NativeTest checks both phone roles and all 128 policy input combinations. A physical NFC test on a Pixel and Huawei is still needed.

## Automatic routing with one sender

1. Install 0.18 over the supplied 0.17 on both Android phones. Check that both now use Automatic. Retain profiles, language, clipboard review and background approval.
2. On the Pixel 9 use Set up links. Enable Open supported links and select `*.here.now` under Add link. Check the setup card disappears when you return to the app. Put the unlocked Pixel on the launcher. Enable NFC and internet on both devices.
3. Send a test contact from Huawei using Exchange contact. Tap and accept any OS prompt. Check for the native receiver. Reply once with a test profile. Repeat from the approved Huawei background card. Check receipt of the reply on the Huawei. Repeat with the Pixel at its idle Twinwave home screen.
4. Leave the sending phone unchanged. Use a new tap with an iPhone, then an Android phone without Twinwave. Expect a browser card without an app prompt from the page. Try a photo, clipboard message and QR separately. Repeat with the sender and receiver roles reversed after setting up the Huawei links.
5. On Android, revoke the receiver’s supported-link selection. The app should show setup on return. If Android sends the new URL to the browser, verify that it receives the transfer without a choice screen. Repeat the test with the app open at Ready to receive. On Android versions that dispatch NDEF directly, the NFC receiver may work without a link association.
6. Verify Pixel-to-Pixel decline. Confirm that unrelated paths on a here.now subdomain open normally outside Twinwave. Capture device and OS versions and which phone was on its launcher. Do not include any session URL or personal contact in a report.

## Background iPhone reply

1. Update a Pixel from the supplied 0.17 APK without uninstalling. Check for a previous reply using the envelope. Review any existing replies to clear the badge.
2. Use the approved background card with the app minimized. Unlock both phones. Open a fresh invitation in Safari and send a test name and phone number. Confirm that the page waits for a receipt and then says which inbox received it.
3. On the Pixel, open Twinwave and select the new reply banner. Compare the exact details, then select Save in Contacts. Reopen Twinwave. The badge should be cleared and the card should remain available under the envelope.
4. Repeat with Android notifications off and automatic Tap assist off. This must still work. Declining to reply must not add a contact.
5. Also test foreground sharing. Check for the review screen and no duplicate inbox file. If the network drops during confirmation, check the inbox before retrying.

## Android-to-Android regression check

1. Install 0.18 over the supplied 0.17 APK on both phones. Verify the selected profile and language. Unlock both and turn on NFC and internet. You can put one device on mobile data.
2. On the Huawei, open the Twinwave home screen. Check **Ready to receive**. On the Pixel select Clipboard, type two lines of sample text, use Automatic and choose Ready to tap. Touch the NFC antennas together. Check that the Huawei displays the message inside Twinwave. Tap Copy, paste elsewhere and compare. Try again with the roles reversed.
3. Return the Huawei to its Android launcher while unlocked. On the Pixel select **App only** in review and start a fresh NFC exchange. Check for a system prompt or direct launch. If it fails, record the phone model and OS, the last visible status on each phone and whether the foreground test worked. Reopen the receiving home screen and try again. Omit private text and links in reports.
4. Exchange a sample contact. Select Share my card back on the receiver, choose a profile and review before sending. Check the name, numbers, photo and social links. Try Done on a fresh exchange. No profile should return without approval.
5. Share a photo and another file from Gallery or Files. Verify progress, sizes and saved files in the Twinwave subfolders. Cancel halfway through a separate large transfer. Confirm there is no saved partial download.
6. Compare edge motion and haptics with the local Play tap effect preview. Try a different glow color and Reduce motion. Check that both phones indicate completion only for successful deliveries.
7. Use separate standard-mode sessions to check an iPhone and a Huawei without Twinwave. Keep Automatic selected for Safari, Chrome and QR.

## Clipboard regression checks

1. Copy two lines containing Armenian letters, emoji and punctuation. Choose Clipboard. Check the preview and change one word. Choose Ready to tap and touch the Pixel to a Huawei or iPhone. Verify the browser shows text without starting a download. Tap Copy and paste into Notes. Compare both lines with the edited text.
2. Share an HTTPS link from Chrome through Share → Twinwave. Check Copy and Open link separately. Cancel a new draft, then confirm the previous card is selected.
3. Try the QR fallback. If automatic copying is denied after pressing Copy, select the message and copy it manually. Check that no contact or file is offered alongside the message.
4. From a non-Pixel Android with Twinwave 0.18, send clipboard text to the Pixel. Test a real .txt attachment separately to check that it still downloads.

When reporting an issue, include the phone models, browser, whether you used Clipboard or Android Share and the last visible status on each phone. Omit personal text and private invitation links.

## Repeatable checks

Run these from the extracted Twinwave folder with the Android SDK and JDK configured.

```sh
python3 tests/check-languages.py
python3 tests/check-routing.py
node tests/check-assist.mjs
node tests/check-clipboard.mjs
node tests/check-receipt.mjs
cd android
sh gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
cd ..
bash tests/check-apk.sh android/app/build/outputs/apk/debug/app-debug.apk
```

If Swift is available, tests/check-interop.sh also parses the Swift sources and exercises wire fixtures.

ExchangeTest verifies a saved inbox reply before acknowledgment, a disconnected browser, storage failure, decline, a broken long poll and foreground receipt behavior. The receipt script exercises seven confirmation outcomes using the bundled page functions. ExchangeTest also covers positive and rejected compatibility signals, malformed messages, media framing, exact bytes, negative acknowledgments, batch limits, two-way contacts, private profile labels and social links. The classifier script runs 40 simulated browser identities and matches the embedded script against the content security policy. Some older protocol unit tests use test-only fixtures.

NativeTest exercises native transfer with a paired, in-memory relay, public profile round trips, decline, inline text, exact media bytes, partial transfer cleanup and NFC read limits. During the 0.18 release a second local harness paired sender and receiver through a loopback TLS relay. Seven checks covered automatic exchange in both directions, a manual profile reply, text, a file batch, Pixel-to-Pixel rejection and a declined reply.

The packaged build was checked locally with 127 passing unit tests. Android lint had zero errors and five warnings. One suggests enabling autoVerify. This build deliberately requires user approval because here.now is a shared hosting service. Three concern free disk space and one notes that Android 12 ignores localeConfig. On Android 12 the in-app language picker stores a local preference. The implementation reserves free space and rejects oversized files while reading.

The clipboard tests check inline delivery, cancellation before release on a declined hello, missing delivery confirmation, single-use behavior, large messages, link detection and the manual copy fallback.

For the unchanged 0.16.1 browser page, local Chromium and WebKit checks used a loopback relay and simulated NFC commands. They exercised iPhone, Samsung and Huawei paths, non-Pixel to Pixel acceptance, Pixel pair rejection, automatic delivery without Tap assist on model-hidden Android, portrait and link rendering, decline and reply, and a photo plus a multi-frame binary file. The received bytes matched the originals. The tests exercised Android photo downloads and simulated a native share dialog. Checks also covered two glow colors, the arrival and success animations, dark mode, a narrow 320 px viewport and reduced motion. They did not publish a page, exercise the live relay or run a real Android activity.

The USB helper includes six independent simulation tests using temporary directories on POSIX platforms. Run python3 -B migration/test_migrate.py to verify copies, cancellation, conflict handling, recovery and package checks. These simulations exercise local file commands and mocked app installation. Use the separate 0.11.1 kit for migration from 0.10. Install 0.18 over the resulting app. It includes the matching APK and hash file.

An API 35 Robolectric simulation checked the single web record, browser and NDEF intent entry points, mismatched NFC data, invalid links, old two-record taps and duplicate suppression on a simulated Pixel. System default selection, physical NFC dispatch and the live hosting service were not exercised. In the 0.14.1 release a Robolectric harness rendered the inbox banner in five languages, simulated receiving a reply with MainActivity stopped and checked visibility after resuming. It verified that an older card and a newly received one were still in the inbox after review. Chromium and WebKit each ran 31 scenarios. A local standby sender saved and reopened the received contact. An invalid receipt produced no success message and the saved copy remained available. Seven focus on clipboard transfers, including non-Pixel to Pixel, a denied write, a 95,000-character message and Pixel-to-Pixel rejection. The controller simulated mobile browser identities and clipboard responses. These checks used a local harness. Physical NFC timing, manufacturer-specific behavior, the live relay and on-device copy permissions remain to be checked.

PresentationTest checks all theme, glow, feedback and motion setting combinations, invalid stored values and pulse selection. ExchangeTest checks the order of communication events and the optional color in encrypted envelopes. The Node script checks all four Android colors against the CSS.

## Phone checklist

- On the Pixel launcher, check both the standard and themed icon. Check the round mask for white margins. In Look & feel, switch languages, close and reopen the app, then select Follow phone. Verify that your personal card, background profile and files still use their original names.
- Change the receiving browser language before submitting a reply and again after receiving a photo. Confirm that drafts and downloads remain available.
- Install over 0.14 without uninstalling. Check existing cards, active background profile and Gallery shortcut. Open Look & feel and try all four themes, colors and patterns. Play the preview, then reopen the app. Verify that Off silences transfer effects, Reduce motion preserves the status and AMOLED keeps the page background black.
- Tap from Gallery with a photo. Check for a read pulse before the receiver opens the page, then a moving card, byte progress and a check after acknowledgment. Interrupt the connection and verify a failure never plays a success effect.
- Send a card with a nondefault glow, return a contact in the browser and check the matching glow and return animation. Repeat in dark mode and with reduced motion on the receiving phone. A background response should still go to Inbox.


- Install over 0.11.1 with the old automatic Quick Share option enabled. Check the selected profile and approved background card. From Gallery, choose Share → Twinwave. After any sender review the app should show Ready to tap. In Automatic mode, the NDEF record must be an HTTPS URI.
- Open the link on Huawei Chrome with a recognized model and with a hidden model. Check automatic delivery for a contact, a single photo and a batch. A hidden model should trigger no model question and no automatic Tap assist. Repeat with the approved background card.
- Separately select More options → Paired tap on two supported Twinwave installations. Check both Quick Share screens and peer approval. Return to a new Gallery share and verify that the next tap uses an HTTPS link again.
- Set up two profiles with different designs, numbers and photos. Reopen Twinwave and check the most recently selected profile.
- Share one picture from Google Photos with the app closed. Confirm the name and thumbnail. Share a multi-selection while the activity already exists. Check that the new photo count is correct, the previous card is absent, and canceling sends nothing.
- With the phones on different networks, open the link on an unlocked iPhone and a non-Pixel Android. Check media previews, download an original, verify the resulting file and test QR fallback. Check the card, social links and returned details separately.
- In a browser on a Pixel that reports its model, check that opening a second Pixel’s invitation ends without a card or file. A browser may display an NFC prompt before Twinwave can classify it.
- Approve Work for background use and select Personal in the foreground. Verify that Work remains approved until you confirm the switch. Check that editing the approved card requires reapproval. Lock the phone, restart, unlock and verify the restart setting.
- Try a closed link, a denied URI grant, interrupted network, more than 20 files and a selection over 128 MiB. Verify that an incomplete delivery is never displayed as confirmed.
- Check optional Google access only after registering the new package and certificate. Real NFC timing, the system share menu, background behavior, Google authorization and the native iOS build require device testing.
