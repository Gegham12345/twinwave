# Twinwave 0.18

Signed release for Android 12 and later. Build 24 keeps the features and data format of 0.18 build 23.

- Exchange approved contact cards with one NFC tap between two Android phones running Twinwave.
- Optionally save new contacts to a Google account. Twinwave checks visible contacts for matching phone numbers, email addresses and public profile links. Uncertain matches need review.
- Share photos, files and clipboard text. Recipients without the Android app can open a browser invitation.
- Choose a profile, portrait, visual style and social links. The interface supports five languages.

## Install or update

Download **Twinwave.apk** below. On a phone with the supplied 0.18 test build (23) or a supported earlier version, choose **Update**. Cancel if Android asks you to uninstall or reports a package conflict. Uninstalling erases the app’s local data.

The app keeps its application ID. Its previous signing key authorized a dedicated release key using Android’s signing certificate rotation. The signing history allows the new key to inherit installed data. For version 0.10, follow the separate migration instructions in GUIDE.md.

After the update, open Twinwave and check your cards and settings. If you want automatic saving, enable **Auto-save to Google Contacts** and select a syncing account. No new OAuth configuration is needed for this feature.

## Verification

The release passed APK signature and alignment checks. All 127 unit tests passed. An Android 15 framework simulation checked the old and new signing identities and installed-data authorization. A physical upgrade, live NFC and Google sync still need device testing.

| Android build | Value |
| --- | --- |
| Application ID | `app.twinwave.next` |
| Version code | `24` |
| File | `Twinwave.apk` |
| APK SHA-256 | `f3c05eae285c57b3932c5e4a8adf841425aa4d048c2a1aecd9905690490b1da9` |
| Release certificate SHA-256 | `8d19b36274ee464a5c94f197efec35a8601735f2a26a5d9c66bbcb79d2a629d8` |
| Previous certificate SHA-256 | `b4d01e43e516af699697e2069e6603bc716db2937011ab22bf9891c0946b5a46` |
