# App-free transfer protocol

1. On approval the sender prepares the bundled static exchange.html page. It verifies the served template, allowing the host to append preview meta tags before the closing head. The sender generates a random 24-byte route and a 32-byte session key. The URL fragment contains tw1, the unpadded base64url route, the key and the expiration in milliseconds, separated by dots. Each standard foreground or background invitation uses a standard NDEF HTTPS URI with a fresh tap query so a new session reloads the page. No payload goes into the NFC record.
2. A complete NFC read or QR request starts the exchange. The receiving page removes the fragment from visible history, checks expiration and tests for an iPhone or mobile Android browser. The supplied script declines tablets, desktops and recognized Pixel pairs. A Pixel can receive an invitation marked T4A from another brand. For older links without a valid sender marker the Pixel accepts only a clipboard invitation marked c. An Android mobile browser with an unresolved model may receive content without an extra question. This can include a Pixel that conceals its model. The page suppresses Tap assist for that case and limits the model lookup to 1.2 seconds. The page sends an encrypted one-byte decision on the hello endpoint. If it is missing, malformed, unauthenticated or negative the sender releases no file metadata, contact or media.
3. The sender PUTs an encrypted JSON envelope on the card endpoint. The browser GETs the matching route. Contact data includes display name, job, phone and email lists, approved links, design, JPEG, vCard and an optional request for a display confirmation. The card envelope is capped at 384 KiB. After delivery, the receiver can POST an encrypted reply with action skip, or share with name, phone and email. The reply plaintext is capped at 4096 bytes. The optional assist signal is separate from the reply.
4. A media envelope contains a files list with names, sizes and MIME types plus an optional glow color. File bytes travel on a separate media endpoint. Each file starts its own sequence of 256 KiB plaintext frames with a possibly shorter last frame. A frame adds 28 bytes. The decoder checks lengths, file ordering, authentication and stream termination before offering downloads. It acknowledges completion with a positive received signal. This confirms arrival at the page. Saving to Photos or Files remains the recipient’s choice.
5. Invitations expire after 180 seconds. After a confirmed native NFC contact, minimizing the sender keeps the remaining reply window alive while the process runs. Explicit cancellation, expiration and clearing the activity’s ViewModel end that wait. Other foreground transfers stop when the sender leaves. Background sessions use a separate gate and reject new taps when locked. A reread can replace an undelivered invitation after 15 seconds. A delivered contact cannot be replaced while its reply is pending.

## Browser return receipts in 0.14.1

For a browser contact exchange, replyReceipt in the encrypted card names the expected destination. The foreground sender uses screen to acknowledge a validated contact in memory. The background sender uses inbox and requires a successful, atomic local save and a read-back of the name, phone numbers and email addresses. No positive receipt is sent for an invalid contact, failed save or explicit decline.

The phone sends a 40-byte box at the accepted endpoint under the existing session key and endpoint-specific additional data. The 12-byte plaintext is the nonce from the accepted reply. The browser verifies the box and the match to its own submission before showing Contact sent. A missing or incorrect receipt leaves the outcome unconfirmed. A closed browser cannot roll back a saved card. The sender may reconnect the waiting reply GET after transient I/O failure, at most three times within the original deadline. The sender never automatically resubmits personal data.

## Automatic routing in 0.16

A standard tap contains one short NDEF URI record, using RTD_URI with prefix 0x04 for HTTPS. The default publisher enables SPA routing so the same blank asset can be checked at the exact path `/twinwave/tap`. If that check fails, Twinwave verifies the root separately before allowing a browser fallback. The invitation host is temporary. The one-time route and session key stay in the fragment.

The OS chooses how to open the link. The sender does not inspect installed apps. The app registers ACTION_VIEW and ACTION_NDEF_DISCOVERED for HTTPS under `*.here.now` with the exact path above. Android can require a one-time supported-link association and an explicit prompt for an NFC web link. Android reader mode on the idle home screen reads the tag directly. If the scoped page reaches a browser it starts the normal exchange without an app chooser.

Native cold launches validate the publisher hostname, route, query, packet syntax and expiry. NFC launches also compare the OS URI with the NDEF payload. The app does not navigate to incoming URLs. A matching URL does not prove the sender’s identity. Review incoming content before saving or replying. NativeDispatch suppresses duplicate sessions in memory. The 0.15 MIME marker plus URI pair, app-only short record and legacy Chrome custom scheme remain supported for reception. An older or custom page may still offer manual handoff.

## Native Android reception

The normal HTTPS NDEF invitation still works with the browser. A foreground Twinwave reader uses ISO-DEP to read the same Type 4 record. The eight-character tap query starts with T4P for a Pixel or T4A for another Android, followed by five random URL-safe characters. The page host can see this coarse class hint when the browser requests the page. Only the fragment contains the route and key. The native reader checks the invitation syntax locally and never fetches the page. It only connects to the fixed relay host.

In Twinwave only mode, the single NDEF MIME record application/vnd.app.twinwave.transfer carries the same tap value, hash sign and fragment fields without a page host. The Android receiver checks the unlock state and tag, rejects malformed or expired records and suppresses duplicate routes in memory. The sender requires the encrypted hello byte 0x14. The standard mode also accepts the browser response 0x01. An identified Pixel receiver declines a Pixel sender. These markers express compatibility only. Anyone who reads the NFC invitation gets a bearer secret. Keep phones close to the intended recipient and cancel unused sessions.

The native receiver acknowledges a validated card, text or complete batch with received before the sender considers it delivered. Contact replies carry action profile and a filtered vCard, or action skip. The encrypted native response is bounded to 384 KiB to fit a portrait. File frames are authenticated before being written to private temporary storage. Failed transfers remove the partial batch. Saving to Contacts requires a user action unless the user enabled automatic saving for native NFC cards. Copying, opening a link and choosing a manual reply require a user action. The Android reader requests no browser Tap assist signal. From 0.16.1, the sender uses the native delivery acknowledgment to trigger eligible Tap assist feedback. A returned profile can open separately on the sender after local storage succeeds.

## One-tap contact returns in 0.17

Only a native contact offer after a complete NFC read can carry the optional boolean tapReturn. A standby sender needs one-tap approval. An explicitly prepared contact counts as permission to offer that contact. QR and browser offers omit this flag. It advertises support for the reply receipt and cannot authorize disclosure on the receiver.

The receiver requires its own approved snapshot, an active background sharing choice, local evidence of the NFC read, an unlocked visible receiver and a live one-use invitation. Local permission lasts under 30 seconds and ends on pause. Missing checks keep the manual flow. A matching NFC record is a proximity signal and does not authenticate the other phone, its owner or the software they run. The feature is intended only for public contact details.

An automatic reply adds the boolean automatic to a normal profile response. The sender validates it and, for a standby exchange, commits the card to the private inbox. It responds on accepted with the same receipt format as a browser return. The returner waits up to eight seconds for the authenticated receipt matching its own reply IV. Receipt failure leaves the incoming card visible and reports incomplete confirmation. No reply is retried automatically.

## Clipboard messages

For reviewed text only, the sender adds a final dot-separated fragment field. The value p denotes a Pixel sender and c denotes a non-Pixel sender and permits reception on a Pixel. Both NFC and QR carry the same URL. These markers are compatibility hints, never identity or authorization checks. An identified Pixel still declines a p invitation.

After the normal hello signal, sendText uses the existing encrypted card endpoint to send one JSON object with text and optional glow. Only those keys are permitted on a clipboard invitation. Input must contain nonblank text, at most 100,000 UTF-16 units, no NUL and a JSON-quoted UTF-8 value no larger than 393,000 bytes. The receiver uses textContent and never renders the message as markup. It acknowledges display with the existing encrypted received signal. This path sends no file metadata, attachment bytes, saved profile, assist request or contact reply.

The recipient must tap Copy before a clipboard write is attempted. If denied or unavailable, selectable text remains visible. A single HTTP or HTTPS address without embedded credentials may be opened explicitly. No link preview is fetched. The invitation expiry limits transfer initiation and cannot revoke content already displayed or copied.

## Visual feedback

The optional glow field is an enum in the encrypted contact, clipboard or media JSON. The page recognizes SKY, IRIS and CORAL and uses MINT for the default or any other value. The color stays out of the invitation and vCard. A fixed CSS palette maps the token to a color. Local theme, motion and haptics preferences stay on each device.

The existing positive hello event starts the outgoing animation. Content appears after the receiver opens the encrypted data. The recipient sees the reply check only on a successful response. Animation and vibration require no new transport messages and never delay transfer or acknowledgment.

## Transport and trust

Routes use HTTPS on ppng.io with a path formed by the route, a hyphen and the endpoint name. Boxes use AES-256-GCM, a fresh 12-byte nonce, ciphertext and a 16-byte authentication tag. Additional data is the UTF-8 string Twinwave/1/ROUTE/KIND. KIND is hello, card, assist, reply, accepted, received or media/I/J for zero-based file and frame indices. The browser and sender use the same envelope conventions.

The page host supplies executable code and must be trusted. The sender’s template check cannot prove the receiver was served identical code. The relay can observe connection metadata, timing, paths and sizes. A person with the full link has the session secret and can imitate the browser decision. The compatibility filter is not device authentication. No phone model is submitted by the classifier itself. The browser makes normal network requests to the page and relay.

The browser holds decrypted files in temporary memory. Saving or forwarding makes copies which cannot be revoked by closing the session. The app caches selected files privately, removes prior selections during normal use and sweeps abandoned staging directories older than one day on a later startup. Saved profiles and inbox entries persist until deleted.

## Optional native LAN

The separate Swift receiver uses the TW1 invitation, a temporary TLS 1.3 listener, certificate pin, random token, a displayed comparison code and explicit approval. Use it only with the paired companion. Its protocol is implemented in PeerHost.kt and Wire.swift.


## Android Quick Share

Only a deliberate choice of Paired tap enables the Quick Share NFC record. This record is a short NDEF MIME record of type application/vnd.app.twinwave.quickshare with the single byte 0x01. It contains no file names, URL, keys or sender identity. Google Quick Share manages the transfer outside Twinwave, including device discovery, visibility and acceptance. A standard web browser cannot substitute for the receiving NFC activity. See the [Quick Share integration reference](https://chromium.googlesource.com/external/github.com/google/nearby/+/refs/heads/upstream/main/sharing/android/).


## Google Contacts in 0.18

Automatic contact creation changes no network messages. Android’s Google account name stays on the receiving phone. Each installation decides whether to save a validated native card. The other party cannot turn this feature on or choose a destination account. The exchange confirmation means the other Twinwave accepted the contact. It says nothing about the other phone’s Contacts Provider or Google sync status.
