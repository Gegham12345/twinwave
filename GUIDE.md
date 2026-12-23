# Twinwave 0.18

Use your Pixel 9 to share text, links, contacts or media with a nearby Huawei, another Android phone or an iPhone. Both phones need internet. The recipient can use a mobile browser without installing Twinwave, sharing a Wi-Fi network or enabling AirDrop.

## Install the update

Install **Twinwave.apk** (0.18, build 24) over the supplied **0.11, 0.11.1, 0.11.2, 0.12, 0.12.1, 0.13, 0.14, 0.14.1, 0.15, 0.16, 0.16.1, 0.17 or 0.18 build 23** APK. The original signing key authorized the new release key. Android can reuse the existing profiles and settings under the same application ID. Choose **Update**. If a conflict appears or Android asks you to uninstall, cancel and keep the existing app. A locally signed copy might use a different key. Open the updated app once and check your cards and preferences. The former automatic Quick Share setting is ignored. Browser-compatible transfers may prepare a new blank page after updating. Start a fresh tap instead of reusing an old link.

If you still use **0.10** alone, the old APK has a different certificate and application ID. Use the separate [0.11.1 USB migration kit instructions](migration/START-HERE.txt), then install 0.18. Keep the old app installed until you have reviewed the copied data. The helper can disable it while retaining its data. You can also transfer one card at a time from 0.10 using My cards → Select → Share menu → Twinwave 0.18 → Save as profile. Turn off background sharing in 0.10 to prevent NFC conflicts.

## Auto-save to Google Contacts

1. Update both Android phones in place. Sign into the desired Google account on each phone. Turn on Contacts sync and allow it to finish before testing.
2. On the Twinwave home screen below **Background exchange**, turn on **Auto-save to Google Contacts**. Allow Contacts access, choose your Google account and select **Enable**. Each phone can choose independently. A separate Google Cloud project is unnecessary for auto-save.
3. Keep **One-tap exchange** on for both approved background cards. Unlock both phones and tap. The first recipient and the sender who receives a reply each see their own save result. Leave the phones unlocked while the check runs.

Twinwave checks contacts visible on the device across accounts. A matching phone number, email or public social link skips creation. Uncertain name matches, conflicting details and cards without a usable identifier need review. Existing contacts are never edited. Tapping twice can leave two exchange records in the Twinwave inbox, but the second matching card should not create a second Google contact.

**Saved to Google Contacts** means Android confirmed the contact under the selected Google account. Google sync then propagates it. Cloud-only entries that have not synced to the device, simultaneous changes on another device or completely different contact details can escape matching. Let sync finish before the first tap. Phones without Google Contacts sync can still use the contact editor.

The setting applies to new app-to-app NFC contacts, including a manually returned card. Browser and QR replies, photo and file transfers, clipboard shares, imported vCards and earlier inbox items are excluded. Disabling auto-save preserves existing entries. It also leaves the sharing controls unchanged.

## One-tap exchange on two Android phones

1. Install the update on both phones and open Twinwave once. Keep any existing link approval. Choose the contact you want to share under **Background exchange** and turn it on. If you already use this feature, check the name beside the switch.
2. On each phone, turn on **One-tap exchange**, review the card and choose **Enable**. To see returned cards immediately when minimized, keep **Auto-open Tap assist** and Android’s **Display over other apps** enabled.
3. Unlock the phones, make sure NFC and internet are on and bring their backs together once. You can leave the apps in the background. Accept any Android NFC prompt. The receiving app shows the incoming card, sends its approved card back and displays **Cards exchanged** after confirmation.

![One-tap confirmation with Google auto-save and sample cards on a simulated Android device](docs/one-tap.png)

Twinwave skips the two return buttons on eligible taps. Anyone nearby with a compatible app can receive the approved details by tapping your unlocked phone. Use a card you are comfortable sharing. Turn off **One-tap exchange** to review replies manually. To stop offering the initial card too, turn off **Background exchange**. Changing the approved card requires new approval.

Both phones can review the cards. With auto-save off, use **Save in Contacts**. A returned background card also stays in the sender’s envelope. If the first phone has auto-save off, save the incoming card before tapping **Done** to keep a copy.

An unrecognized NFC handoff, a normal web link, a QR code or an older peer uses manual replies. An invitation that takes more than 30 seconds to deliver also uses manual replies. Browsers, iPhones, photos, files and clipboard messages never trigger an automatic return. Pixel-to-Pixel sharing stays excluded.

## See a returned contact on the sending phone

1. Update both Android phones over 0.17 and open Twinwave once on each. Keep your existing `*.here.now` link selection.
2. On each phone that should show a reply while minimized, enable **Auto-open Tap assist** under **Background exchange**. Allow **Display over other apps** when prompted. Skip this step if already enabled. Leave both phones unlocked.
3. Tap once with a contact ready. The card rises into view on the receiving phone. With one-tap exchange off, the recipient chooses **Share my card back**, reviews the selected profile and taps **Send this card**. **Done** alone shares nothing.
4. The sender can see the returned card even after the five-second delivery confirmation disappears. When auto-save is off, choose **Save in Contacts** to add the card to the address book. **Done** closes the review.

If Android prevents automatic opening, tap the reply notification or open the envelope in Twinwave to review the saved background reply. If you started the exchange manually, wait until delivery is confirmed before pressing Home. Keep the app running during the three-minute invitation. Back and **Stop waiting** cancel the wait. Browser and QR replies keep their existing review flow. **Reduce motion** skips the rising animation.

![Returned card saved to a simulated Google account in an Android test with a sample profile](docs/received.png)

## Automatic taps

Install 0.18 over 0.17 on both Android phones. No uninstall is needed. On the sending phone, use **Automatic**, the default for every new exchange. Twinwave ignores the old **Open Twinwave first** preference. Background cards, Gallery shortcuts, clipboard and ordinary shares use the same HTTPS tap format. No app check or recipient choice is required on the sender.

### One-time setup on the receiving Android

1. Open Twinwave. Under Clipboard, tap **Set up links** (Կարգավորել հղումները).
2. In Android, turn on **Open supported links**. Tap **Add link**, select `*.here.now` and confirm. Android may use a different label. The wildcard covers changing temporary addresses. The app registers only the exact path `/twinwave/tap` on these hosts.
3. Return to Twinwave. The setup panel disappears when Android reports approval. Set up both devices if each will receive. If Android reports NFC launches blocked, use **Open NFC settings** in the app.

![One-time link setup in an Android test layout](docs/links.png)

### Try it

Unlock both phones. Turn on NFC and internet. Use a fresh **Exchange contact** or tap with an approved **Background exchange** card. If Android shows a link notification, tap it. A linked receiver can open Twinwave with the app closed. On an Android phone without Twinwave or an iPhone, the website can receive the same tap. No settings change is needed when switching recipients.

If your Android build has no link selector, leave Twinwave at **Ready to receive** before tapping for native delivery. An unlinked or browser-forced URL may open the browser even with Twinwave installed. The link handler applies to the standard here.now route. Custom hosting and a verified root-page fallback still support browsers. Pixel-to-Pixel sharing stays excluded.

## Get a contact back from an iPhone

1. Check the envelope at the top of Twinwave. Your **Contact inbox** may already contain the previous reply. In Armenian, look for **Ստացված կոնտակտներ**. The update flags existing replies once for review.
2. For a fresh exchange, use **Automatic** and use your approved background card. Keep the Pixel unlocked for the tap. Have the other person open the new invitation on their iPhone, fill in the details they want to share and tap **Share my contact**. Keep the page open through confirmation.
3. After **Contact sent**, open the **New contact received** banner or the envelope on the Pixel. Select **Save in Contacts** and choose an account. The reply stays in the private Twinwave inbox until removed. It does not automatically appear in Google Contacts.

If you get **No confirmation**, check the inbox first. A reply can arrive even if Safari loses its connection while waiting for confirmation. If the inbox is empty, start a new tap when both phones are online. An expired session cannot recover a reply that never reached the phone.

The envelope badge and banner work with notifications off. They clear after opening the inbox. A background tap can also show a short message on the unlocked Pixel when reply alerts are disabled. Replies to exchanges started on the open sharing screen still appear there for review.

![Incoming contact banner in the Armenian test layout](docs/reply.png)

## Tap between two Android phones

Install 0.18 on both phones. Unlock both, turn on NFC and connect each to the internet. Mobile data on one phone and Wi-Fi on the other is fine. Keep the sender on screen for this walkthrough. Use a Pixel and a different Android brand, or two non-Pixel Androids. The app skips Pixel-to-Pixel sharing.

1. On the receiving phone, open the Twinwave home screen. Look for **Ready to receive** under the name. Close any draft or selection first.
2. On the sender, choose **Clipboard**, **Exchange contact**, or select photos or files. Review the selection and choose **Ready to tap**.
3. Bring the backs together near the NFC antennas. When the receiver opens, separate the phones. The screen edges glow during the exchange. The receiver can copy text, save files, or save a contact. To reply manually when one-tap exchange is off, choose **Share my card back**, review a saved profile and confirm. No second tap is required. **Done** declines a pending manual reply.
4. For another test, put the receiving app in the background after link setup. Start a fresh exchange. Accept any system prompt. Compare with the foreground result.

The optional **App only** action in review restricts that exchange to two Android installations, without a website or QR code. It uses a three-minute invitation and an encrypted transfer via ppng.io. A phone without the receiver can show “New tag” in this mode. Leave **Automatic** selected for everyday sharing.

**Look & feel → Play tap effect** previews the edge glow. Your glow color leads the animation on both phones. Each phone respects its own Reduce motion and tap feedback settings. The two devices respond to exchange events, so their timing depends on network latency.

Photos, videos and other files go into the Twinwave subfolder of Pictures, Movies and Downloads respectively when saved. The receiver uses temporary private storage before saving. Check free space on both devices. You can share up to 20 files and 128 MiB per exchange.

![Home after link setup in an Android test layout](docs/ready.png)

## Share clipboard text

1. Copy some text or a link. Open **Twinwave → Clipboard**. You can also select text in another app and choose **Share → Twinwave**.
2. Review or edit the message. Remove anything private such as a password or verification code. Press **Ready to tap**.
3. With both phones unlocked and online, touch the backs together or use **Show QR code**. Keep Twinwave open on the sender.
4. On the receiving phone, open the invitation, tap **Copy** and paste into any app. A standalone web address also offers **Open link**. If the browser denies clipboard access, press and hold the text and choose **Copy**.
5. **Text delivered** means the receiving app or page received the text. The receiver decides whether to copy it. Tap **Done** to return to your card.

The home button reads one snapshot of the clipboard on demand. You can type or paste when there is no plain text available. Only the reviewed message is sent. The Gallery shortcut cannot skip text review. Background exchange continues to use the previously approved contact. Text sharing requires the foreground sender. Choosing an actual .txt file in Files still shares a file.

## Choose your language

Open the sliders in the upper right and tap **Look & feel → Language**. For Armenian, the path is **Ձևավորում → Լեզու**. **Follow phone** picks the first supported system language and falls back to English. You can also select Հայերեն, English, Русский, Українська or Қазақша. On Android 13 and later, this setting is shared with Android’s app language control.

The receiving page follows the recipient’s browser. The language menu at the top changes the current page without restarting the exchange. Contact details, custom profile names, filenames and the contents of your reply stay as entered.

The launcher icon now uses a full teal background and mint waves. Your launcher controls its outer shape and may apply the phone’s themed icon colors.

## Make it yours

Tap the sliders in the upper right to open **Look & feel**. Changes are saved on this phone as you go. **Play tap effect** previews the wave and vibration locally without creating an invitation.

- **Theme** follows the system by default. Choose Light, Dark or AMOLED for a fixed appearance. AMOLED uses black backgrounds and dark raised panels. Controls use your Android dynamic colors.
- **Transfer glow** offers Mint, Sky, Iris and Coral. The chosen shade travels inside the encrypted transfer so the receiving page can match the effect. Your profile’s design and saved vCard stay the same.
- **Tap feedback** offers Soft, Wave, Firm and Off. Wave uses one click when a tag is read and a double click on delivery. The exact effect depends on device and system settings. Off silences Twinwave transfer effects. Android may still play its own NFC or notification feedback.
- **Reduce motion** replaces the moving waves, card and success animation with still indicators. On iPhone and Huawei, the receiving page follows that phone’s own color scheme and reduced-motion preference. The browser needs no companion app.

The Pixel pulses as the other phone reads the invitation. The card moves when the receiving browser connects. The check appears when the card transfer completes or the receiving browser acknowledges all media. A recipient can still decide whether to save a copy or reply. Each phone follows its own transfer events, so network speed affects the timing between screens.

## Share photos with Huawei Chrome

1. In Gallery or Google Photos, select one or more items. Choose **Share → Twinwave 0.18**. For a selection made inside Twinwave, choose **Tap to share**.
2. If the sender sees a review, check the files, leave the shortcut checked for future Gallery shares and press **Ready to tap**. You can change the shortcut under **More options**.
3. Wait for **Ready to tap**. Keep Twinwave in front. With both phones unlocked and NFC on, hold their NFC areas together. Open any system link prompt on the Huawei. The page loads automatically even if Chrome hides the model. The recipient can save an original from the page.
4. If the reader misses the tap, use **Show QR code**. Both options use the same invitation.

A selection supports 1–20 nonempty files up to 128 MiB in total. The invitation lasts three minutes. The media transfer excludes your contact. Files keep embedded metadata, including any location data.

### Optional Quick Share

**More options → Open Quick Share** starts a separate Android transfer. Choose the receiver in Quick Share. **Paired tap · Two Twinwave apps** requires Twinwave 0.11.1 or later on both phones and working Google Quick Share. Only this explicit mode emits the Quick Share tag. A phone without a handler may show “New tag” in paired mode. Choose **Use standard tap link** on the sender and tap again. Standard Gallery and contact taps continue to use an HTTPS invitation.

## Profiles and two-way exchange

Open **Profiles → Create contact card**. Pick Lagoon, Dusk, Ember or Ink, add a picture and a private label such as Work, then add the details you want to share. Supported links are Instagram, LinkedIn, Telegram, WhatsApp, GitHub and X. Use a profile handle or canonical profile URL. WhatsApp takes a number with its country code. The in-app picture picker produces a square JPEG without the original metadata.

Tap a profile chip on the home screen to select it. Your choice survives a restart. **Exchange contact** previews the fields the other person will see. The page shows the design and offers **Save contact** and **Share yours**. The receiving phone can use its contact picker if available, browser autofill, or enter the fields it chooses. A reply needs a name plus a phone or email. They can skip sending a reply.

The themed design appears in Twinwave and the browser. Native Contacts controls its own layout. The shared vCard includes the picture and labeled social URLs. The private label stays on the phone. Website and notes belong to the full export, which you can create with **Save copy**. For a reply during an in-app exchange, check the auto-save result or choose **Save in Contacts** if auto-save is off. Background replies go to **Inbox**.

## Sharing while unlocked

The open, idle home screen prioritizes receiving. To send an approved card from standby, leave Twinwave in the background. **Background exchange** has its own approved profile. Selecting another profile does not replace it automatically. Use **Switch background to…** to review and approve the change when no exchange is in progress. Editing or deleting the approved profile clears its approval. Enable the updated profile again after reviewing it.

Use **Auto-open Tap assist** beneath the approved card to control automatic opening. Open **Background settings** for status controls, the Quick Settings tile and optional restart after first unlock. Stop sharing from the app or tile. Hiding the status notification is separate from stopping the service. Availability depends on Android settings, battery restrictions, the NFC controller and internet access. Force-stopping the app prevents automatic restoration until it is opened again.

## Limits and privacy

In browser mode NFC provides the invitation before the browser reports compatibility. A Pixel may still show the NFC prompt. The supplied page skips tablets and desktops. It skips recognized Pixel-to-Pixel transfers. A Pixel can receive contacts, files or clipboard text from a different Android brand with a new invitation. An Android phone in mobile mode with a hidden or unrecognized model can receive the content without a model question. It cannot trigger automatic Tap assist. This includes a Pixel if its browser hides all Pixel identifiers. QR uses the same filter. This check is a preference and can be imitated. Keep invitations private and disable background sharing when you do not want nearby readers to request your card.

The browser page is unchanged from 0.16.1. If your custom page is older, use the included exchange.html. The default page is a generic public template hosted temporarily by here.now. Contact details and file contents are sent separately through ppng.io. The host serves the script that handles the secret, so use a host you trust. A self-hosted option is available in the approval dialog. See [Protocol](PROTOCOL.md) for the trust assumptions.

- [Setup and building](SETUP.md)
- [Code guide](IMPLEMENTATION.md)
- [Transfer protocol](PROTOCOL.md)
- [Tests and phone checklist](TESTING.md)
