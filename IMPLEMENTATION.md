# Code guide

Android code lives under android/app/src/main/java/app/twinwave. The application uses Kotlin, Compose Material 3, a lifecycle ViewModel and a process-local NFC service. The companion-free receiver lives in android/app/src/main/assets/exchange.html.

## 1. Read an Android share

The manifest registers ACTION_SEND and ACTION_SEND_MULTIPLE on MainActivity. receiveShare handles cold launches and onNewIntent, accepts content URIs with read grants, checks ClipData if a stream extra is absent, and directs shared text to a foreground editor. A readable attachment takes priority over its caption. A consumed intent is cleared. Saving state and launch history are checked to avoid sending a stale selection again.

Clipboard.kt reads the first text item only on a user tap. WaveModel holds the editable draft in memory, including across configuration changes. An open draft temporarily takes precedence over the selected card or media. The sender can cancel, retry or edit before arming a fresh exchange. Once the receiver acknowledges delivery, the model drops the original text and retains an empty marker for the success screen. Done or closing the editor releases the marker. Text never uses FileProvider, the selection cache, a profile, Quick Share, automatic Gallery setup or background NFC.

WaveModel.pickMany stages files under a random app-private cache directory and checks actual bytes as it copies. A single vCard opens for review. A file batch clears the card selection and suspends foreground use of the background card. For browser transfers, first use presents an approval dialog. With the gallery preference enabled, the next share can go straight to preparing an invitation. The user can cancel before touching phones. HCE reads and QR requests are the only triggers for the actual transfer.

### Quick Share

Gallery shares default to a browser-compatible invitation, including after an update with the old Quick Share preference enabled. Only the explicit paired action under More options calls WaveModel.armPairedQuick and enters QUICK_TAP without publishing a page. Type4Tag.quick emits a MIME record containing only a version byte. A complete read triggers the sending UI once. QuickShare.kt matches an exported Google Play services sharing handler or hands off to the Android share menu. It grants temporary read access to the selected content URIs. Handed-off files remain eligible for the normal age-based cleanup so later selections do not truncate an ongoing transfer.

A receiving installation handles the NFC MIME record in a dedicated activity, checks the unlocked state, validates the record and skips a local Google Pixel. On Android 17 and later the receiving activity requires the system NFC dispatch permission. The receiver requests Google's RECEIVE_NEARBY UI. The user still controls peer selection and acceptance. The sender cannot determine whether the receiving device handled the record.

## 2. Create and switch profiles

CardScreens.kt handles editor fields and the photo picker. Portrait.kt decodes a bounded, orientation-aware image, center-crops it and writes a fresh JPEG up to 48 KiB. ProfilePreview.kt supplies colors, shapes, portrait and initials. The receiver has the same four themes. Profile.kt validates labels, photo data and social handles, limiting them to known network origins.

PersonalCards.kt stores each profile atomically in private storage under its own UUID. WaveModel keeps the current ID in preferences. BackgroundMode stores a separate approved snapshot. StandbyService.switchProfile cancels stale preparation and rebuilds the invitation with the approved selection. It refuses a change while a read is pending or a transfer is active. Editing or removing the source invalidates its authorization.

## 3. Convert contacts

Google.kt requests a People API profile or creates a contact following consent. Card.kt maps People fields and encodes folded UTF-8 vCards. The 3.0 photo is an inline JPEG, and 4.0 uses a data URI. Social links are grouped URL fields with X-ABLabel. The editor label is only serialized for local storage. Exchange.publicCard constructs the approved subset. ContactEditor.kt opens the system contact editor with structured rows for the user to review.

## 4. Route NFC and QR

MainActivity and NfcRoute register a temporary Type 4 AID and prefer the foreground sender. On compatible Android releases the sender requests listen-only operation while foregrounded. TapService dispatches the selected session, with a separate StandbyGate for approved background taps. Type4Tag.kt tracks complete reads even when the reader requests fragments. Exchange.browserTag builds a standard NFC URI record from readerUrl for contacts and files. StandbyGate uses the same helper. QR and NFC share the eligibility check. The page accepts mobile Android browsers without a model prompt. Only a known eligible phone can trigger Tap assist. BackTap is a foreground accelerometer gesture that opens the same flow.

### Automatic app receiver

Normally MainActivity uses NativeNfc reader mode on the idle home screen and releases the reader before sending. With One-tap exchange active, idle phones use scoped foreground dispatch and leave polling and host card emulation available together. WaveModel and StandbyGate both emit standard HTTPS tags. ExchangePage verifies the default here.now transfer path and falls back to a separately checked root when necessary. The app ignores any saved nfc-app-first value. A new template cache keeps old pages out of new exchanges.

MainActivity checks DomainVerificationManager on resume. ReceiveLinkSetup opens Android’s per-app link settings. BrowserTapActivity accepts ACTION_VIEW for a narrowly scoped HTTPS path or the earlier custom handoff. LegacyAppTapActivity and AppTapActivity handle matching NDEF tags and prior MIME records. TapLinks validates the scoped URL and NativeInvite parses the bounded packet. NativeDispatch routes once per invitation to private ReceiveActivity. App only remains an explicit private transfer option.

NativeTransfer receives and acknowledges the same protected envelopes, stages files in private cache and parses a public vCard. ReceiveModel owns cancellation, progress, remaining time and the optional reply. ReceiptScreen provides explicit copy, contact editor and profile selection actions. Files are published through MediaStore pending rows only after copying. A receipt confirms successful validation before the user chooses what to keep.

## 5. Display delivery

Home.kt drives the invitation, QR fallback, spring motion, haptics and byte progress. Exchange.kt authenticates a compatibility signal before sending. File delivery requires confirmation from the receiving app or page. A contact can be kept or returned through the same invitation. The browser collects only user-approved return fields. AutoOpen and TapAssistActivity implement the optional short confirmation on the sending phone.

The old standalone HTTP and public upload classes are retained only as test fixtures in the test source set. They are excluded from the APK. PeerHost and the Swift project support the optional paired LAN path.

### Confirm a background reply

StandbyService sets Exchange.confirmReplies with its existing private inbox. PersonalCards.saveReply commits the complete validated public card and reads it back. Only then does the sender publish an encrypted receipt for the browser. The service posts the receipt alert independently of confirmation delivery. WaveModel uses the foreground receipt and keeps its temporary review flow. The standard browser script is still the same across languages.

Home counts readable inbox cards whose random identifiers are absent from the reviewed set. The first run includes earlier inbox entries. A visible InboxActivity marks its loaded snapshot as reviewed. ReplyActivity marks only its own card after the activity resumes and renders it. The identifiers contain no contact fields. Deleting a reply and saving to the system address book remain separate actions.

## 6. Customize the exchange

- core/Presentation.kt holds the independent theme, glow, haptic pattern and motion preferences. Style.kt stores these in a dedicated preferences file and supplies the dynamic Material theme to each activity. Look & feel previews a local sequence of events.
- Aura.kt draws a spring-driven perimeter with a moving sweep gradient, a feathered blur layer and a narrow rim behind the content. Both activities use the same component. The motion preference disables it.
- Home.kt maps exchange state into Moment values. Waves.kt draws the animated card, top-edge waves, folded ribbon and spring checkmark. The sender waits for a positive peer hello before treating an open as a connection. The new callback posts to the main thread and checks the attempt ID. Late callbacks cannot revive an old transfer.
- StandbyService triggers background haptics after NFC processing and delivery. The confirmation screen consumes the existing eligibility decision and deadline. The browser uses SVG, CSS and the phone’s media queries for its effects. The optional glow token uses an explicit allowlist.

After editing the script in exchange.html, refresh its SHA-256 CSP value. Check it with node tests/check-assist.mjs and change the page cache version in ExchangePage.kt before release. A custom host must serve the revised template unchanged.

## Language and launcher resources

Language.kt resolves the phone preference or an explicit choice, using LocaleManager on Android 13 and later and an app preference on Android 12. Messages live in res/values/messages.xml and matching values-hy, values-ru, values-uk and values-kk directories. Android app bundles keep all five translations together. The picker is in Look & feel. Only labels and status messages are translated. Profile data, social networks, protocol identifiers, filenames and stored appearance choices retain their values.

In assets/exchange.html the catalog is keyed by English labels, with translations in the order hy, ru, uk, kk. The picker updates text nodes and placeholders in place. The selected language lives in the current page and is never sent to the sender. ExchangePage uses a fresh template cache for this version. After editing the inline script, update the content security policy hash and run both language and browser classifier checks.

Both Android launcher entries use the adaptive twinwave icon with wave_field behind waves. The same foreground supplies the alpha mask for themed icons. The small status icon remains separate.


## Returned cards in 0.16.1

Exchange uses native delivery confirmation for Tap assist. Browser sessions still use the browser eligibility signal. StandbyService receives the committed inbox entry from confirmReplies. The short delivery indication can expire independently. ReplyReview passes just the stored UUID into a private, secure ReplyActivity. A background launch needs a current native NFC exchange, an unlocked phone, no conflicting transfer, opt-in and overlay permission. If the review screen fails to appear, an enabled private notification opens the saved card. Browser and QR exchanges never request this automatic review.

After a confirmed manual native contact transfer, MainActivity allows the existing ViewModel to finish its bounded reply wait when minimized. A minimized reply is copied into the inbox. Foreground review stays in the sharing screen. RisingContactCard reuses the selected profile design on both sides and honors reduced motion.


## One-tap exchange in 0.17

BackgroundMode ties the opt-in to a random identifier stored beside the approved snapshot. Replacing the snapshot clears it. The switch is available while background exchange is active. Turning that service off also suspends automatic replies. The choice survives normal restarts with the approved card.

NativeDispatch passes a single in-memory OneTap permission to the private receiver. Direct reader callbacks use the record read by ISO-DEP. On a dispatched tag, the cached Type 4 record must agree with the invitation. Intent extras carrying an opt-in flag are ignored. Ordinary links use manual review. The receiver checks the route, deadline, device state and current approval before using the exact background snapshot. A paused activity revokes its permission. No other saved card is substituted.

Automatic replies use the existing private inbox on the background sender. The receiving screen displays the first card. When automatic saving is off, the recipient chooses whether to add it to Contacts. A manual return still uses the existing profile chooser. An automatic return waits for a matching application receipt.


## Automatic contact saving in 0.18

The user grants Contacts access and chooses a Google account with the Android account chooser. ContactAuto captures a random settings generation on a native NFC invitation. A changed or disabled account invalidates a pending grant. ReceiveModel, WaveModel and StandbyService submit validated public contacts independently of the screen lifecycle. The provider write is separate from the exchange receipt. A save failure never causes re-transmission. Inbox status records use only the entry ID and outcome.

GoogleBook checks the visible account, permissions and sync state. ContactMatch streams the phone, email, social URL and name rows on this device. Phone comparisons include normalized Android numbers and regional E.164 formatting when available. It never uses a short suffix as proof. A name alone can request review. One matching aggregate blocks insertion, and matches across multiple aggregates request review.

All check-and-insert calls share a process lock. A batch first asserts the row count of the scanned types, then inserts a single raw contact scoped to the selected Google account and references that row for all public fields. The saved account is checked before reporting success. Failed or uncertain operations are never automatically repeated. The count assertion detects additions or removals that change the count. It cannot cover concurrent modifications with unchanged counts or remote changes awaiting sync.
