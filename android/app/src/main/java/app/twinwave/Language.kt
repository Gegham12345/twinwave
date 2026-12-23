package app.twinwave

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.core.content.edit
import app.twinwave.core.Card
import java.util.Locale

internal object AppLanguage {
    val choices=linkedMapOf("hy" to "Հայերեն", "en" to "English", "ru" to "Русский",
        "uk" to "Українська","kk" to "Қазақша")
    var changes by mutableIntStateOf(0)
        private set
    fun selection(c:Context):String {
        val tag=if(Build.VERSION.SDK_INT>=33)
            c.getSystemService(LocaleManager::class.java).applicationLocales.get(0)?.language
        else c.getSharedPreferences("language",0).getString("code",null)
        return tag?.takeIf { it in choices }.orEmpty()
    }
    fun change(c:Context,tag:String) {
        require(tag.isEmpty() || tag in choices)
        if(Build.VERSION.SDK_INT>=33) {
            c.getSystemService(LocaleManager::class.java).applicationLocales=LocaleList.forLanguageTags(tag)
        } else c.getSharedPreferences("language",0).edit { putString("code",tag) }
        changes++
        BackgroundMode.channels(c)
        BackgroundMode.tileChanged(c)
        StandbyService.current?.refreshCard()
    }
    fun resolve(c:Context):String {
        val preferred=selection(c)
        if(preferred.isNotEmpty())return preferred
        val system=if(Build.VERSION.SDK_INT>=33)c.getSystemService(LocaleManager::class.java).systemLocales
            else c.resources.configuration.locales
        for(i in 0 until system.size())system[i].language.takeIf { it in choices }?.let { return it }
        return "en"
    }
}

@Composable
internal fun uiWords():Words {
    val c=LocalContext.current
    return remember(c,LocalConfiguration.current,AppLanguage.changes) { Words(c) }
}

@Composable
internal fun LanguagePicker() {
    val c=LocalContext.current
    val tr=uiWords()
    val selected=remember(tr){AppLanguage.selection(c)}
    var opened by remember { mutableStateOf(false) }
    val options=linkedMapOf("" to tr(R.string.tw_follow_phone)).apply { putAll(AppLanguage.choices) }
    val name=tr(R.string.tw_language)
    Surface(onClick={opened=true},shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal=17.dp,vertical=15.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            Text(options.getValue(selected),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
            Text("›",style=MaterialTheme.typography.titleLarge)
        }
    }
    if(opened)AlertDialog(onDismissRequest={opened=false},title={ Text(name) },text={
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
            options.forEach { (tag,label) ->
                Row(Modifier.fillMaxWidth().heightIn(min=52.dp)
                    .selectable(selected==tag,role=Role.RadioButton,onClick={
                        opened=false
                        if(selected!=tag)AppLanguage.change(c,tag)
                    }).padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(selected=tag==selected,onClick=null)
                    Spacer(Modifier.width(16.dp))
                    Text(label,style=MaterialTheme.typography.bodyLarge)
                }
            }
        }
    },confirmButton={TextButton(onClick={opened=false}) { Text(tr(R.string.tw_cancel)) }})
}

// Status and validation messages can outlive an activity. Resolve the original
// message when rendered. Never translate a personal name, file name or vCard.
internal class Words(c:Context) {
    private val res=c.createConfigurationContext(Configuration(c.resources.configuration).apply {
        setLocale(Locale.forLanguageTag(AppLanguage.resolve(c)))
    }).resources
    operator fun invoke(@StringRes id:Int,vararg args:Any):String=res.getString(id,*args)
    private fun get(@StringRes id:Int)=res.getString(id)
    fun message(value:String):String=when(value) {
        "No NFC read yet" -> get(R.string.tw_no_nfc_read_yet)
        "Your background card changed. Review it before enabling background exchange again." -> get(R.string.tw_your_background_card_changed_review_it)
        "Open Pixel Settings → Apps → Twinwave → Notifications." -> get(R.string.tw_open_pixel_settings_apps_twinwave_notifications)
        "Choose a contact and approve its background details first." -> get(R.string.tw_choose_a_contact_and_approve_its)
        "Open Twinwave and review the restart switch once after updating." -> get(R.string.tw_open_twinwave_and_review_the_restart)
        "Unlock your Pixel to enable background exchange." -> get(R.string.tw_unlock_your_pixel_to_enable_background)
        "This device needs NFC to enable background exchange." -> get(R.string.tw_this_device_needs_nfc_to_enable)
        "Android blocked background start. Tap the Twinwave tile or start in the app." -> get(R.string.tw_android_blocked_background_start_tap_the)
        "Use the pencil in Quick Settings to add Twinwave." -> get(R.string.tw_use_the_pencil_in_quick_settings)
        "Off" -> get(R.string.tw_off)
        "Finish the current exchange before switching profiles." -> get(R.string.tw_finish_the_current_exchange_before_switching)
        "Use selected card" -> get(R.string.tw_use_selected_card)
        "Couldn’t open a contact editor on this device." -> get(R.string.tw_couldn_t_open_a_contact_editor)
        "Couldn’t remove this reply." -> get(R.string.tw_couldn_t_remove_this_reply)
        "Open Settings → Special app access → Display over other apps → Twinwave." -> get(R.string.tw_open_settings_special_app_access_display)
        "Add a phone number, email or social link." -> get(R.string.tw_add_a_phone_number_email_or)
        "Couldn’t open Contacts. Save a copy to import later." -> get(R.string.tw_couldn_t_open_contacts_save_a)
        "Open Quick Share → Receive in Quick Settings, or use Tap to share on the sender." -> get(R.string.tw_open_quick_share_receive_in_quick)
        "Allow local network access or use the share sheet." -> get(R.string.tw_allow_local_network_access_or_use)
        "Google authorization incomplete. Check consent, app ID, SHA-1 and test account." -> get(R.string.tw_google_authorization_incomplete_check_consent_app)
        "Can’t open that share. Pick up to 20 readable items from Photos or Files." -> get(R.string.tw_can_t_open_that_share_pick)
        "Choose a portrait or square image." -> get(R.string.tw_choose_a_portrait_or_square_image)
        "Try a different photo." -> get(R.string.tw_try_a_different_photo)
        "Dusk" -> get(R.string.tw_dusk)
        "Ember" -> get(R.string.tw_ember)
        "Ink" -> get(R.string.tw_ink)
        "Checking NFC…" -> get(R.string.tw_checking_nfc)
        "Check the approved card and background settings." -> get(R.string.tw_check_the_approved_card_and_background)
        "Android could not start background exchange. Check NFC and app battery settings." -> get(R.string.tw_android_could_not_start_background_exchange)
        "New taps require an awake, unlocked phone." -> get(R.string.tw_new_taps_require_an_awake_unlocked)
        "Unlock your phone to share" -> get(R.string.tw_unlock_your_phone_to_share)
        "NFC is off. Twinwave will check again automatically." -> get(R.string.tw_nfc_is_off_twinwave_will_check)
        "Could not register the NFC link. Toggle NFC or use QR." -> get(R.string.tw_could_not_register_the_nfc_link)
        "Android may route taps to another app. Try Tap assist." -> get(R.string.tw_android_may_route_taps_to_another)
        "NFC link registered with Android." -> get(R.string.tw_nfc_link_registered_with_android)
        "Waiting for internet · Sharing paused" -> get(R.string.tw_waiting_for_internet_sharing_paused)
        "NFC off · Turn it on or use QR" -> get(R.string.tw_nfc_off_turn_it_on_or)
        "NFC unavailable · Retrying automatically" -> get(R.string.tw_nfc_unavailable_retrying_automatically)
        "Check NFC priority · Try Tap assist" -> get(R.string.tw_check_nfc_priority_try_tap_assist)
        "Ready to tap while unlocked · Auto assist on" -> get(R.string.tw_ready_to_tap_while_unlocked_auto)
        "Profile switched" -> get(R.string.tw_profile_switched)
        "Preparing the exchange page…" -> get(R.string.tw_preparing_the_exchange_page)
        "Page unavailable · Retrying automatically" -> get(R.string.tw_page_unavailable_retrying_automatically)
        "NFC reconnected" -> get(R.string.tw_nfc_reconnected)
        "NFC detected · Reading link" -> get(R.string.tw_nfc_detected_reading_link)
        "QR created" -> get(R.string.tw_qr_created)
        "NFC link read · Awaiting delivery" -> get(R.string.tw_nfc_link_read_awaiting_delivery)
        "Scan the QR code to exchange" -> get(R.string.tw_scan_the_qr_code_to_exchange)
        "Link read · Open the link on their phone" -> get(R.string.tw_link_read_open_the_link_on)
        "No banner? Separate the phones and tap again" -> get(R.string.tw_no_banner_separate_the_phones_and)
        "Tap again for a fresh link or use QR" -> get(R.string.tw_tap_again_for_a_fresh_link)
        "Exchange timed out" -> get(R.string.tw_exchange_timed_out)
        "Update your hosted exchange.html to enable automatic Tap assist." -> get(R.string.tw_update_your_hosted_exchange_html_to)
        "Card delivered · Waiting for a reply" -> get(R.string.tw_card_delivered_waiting_for_a_reply)
        "Your card was sent · Waiting for a reply" -> get(R.string.tw_your_card_was_sent_waiting_for)
        "Contact received" -> get(R.string.tw_contact_received)
        "They kept your card" -> get(R.string.tw_they_kept_your_card)
        "Declined or unsupported · Nothing shared" -> get(R.string.tw_declined_or_unsupported_nothing_shared)
        "No reply saved" -> get(R.string.tw_no_reply_saved)
        "Exchange interrupted" -> get(R.string.tw_exchange_interrupted)
        "Previous link closed" -> get(R.string.tw_previous_link_closed)
        "Wait until the page is ready, then try again." -> get(R.string.tw_wait_until_the_page_is_ready)
        "Could not complete that action" -> get(R.string.tw_could_not_complete_that_action)
        "Card too large to preview. Save the original file." -> get(R.string.tw_card_too_large_to_preview_save)
        "Choose an item from Photos or Files." -> get(R.string.tw_choose_an_item_from_photos_or)
        "File unavailable. Choose it again." -> get(R.string.tw_file_unavailable_choose_it_again)
        "Choose up to 128 MiB in total and check free space." -> get(R.string.tw_choose_up_to_128_mib_in)
        "Empty files can’t be shared." -> get(R.string.tw_empty_files_can_t_be_shared)
        "Finish the current action, then share again." -> get(R.string.tw_finish_the_current_action_then_share)
        "Choose a shorter message." -> get(R.string.tw_choose_a_shorter_message)
        "Choose 1–20 items to share." -> get(R.string.tw_choose_1_20_items_to_share)
        "Open one contact card at a time." -> get(R.string.tw_open_one_contact_card_at_a)
        "Can’t open this item. Choose it again from Photos or Files." -> get(R.string.tw_can_t_open_this_item_choose)
        "Quick Share tap expired. Choose it again to retry." -> get(R.string.tw_quick_share_tap_expired_choose_it)
        "Couldn’t open Quick Share. Choose Tap to share instead." -> get(R.string.tw_couldn_t_open_quick_share_choose)
        "Couldn’t prepare the exchange page. Check internet access and try again." -> get(R.string.tw_couldn_t_prepare_the_exchange_page)
        "Your card was sent. The return window has closed." -> get(R.string.tw_your_card_was_sent_the_return)
        "No card received in time. Request a new link." -> get(R.string.tw_no_card_received_in_time_request)
        "Share timed out. Start a fresh tap." -> get(R.string.tw_share_timed_out_start_a_fresh)
        "The other phone declined or is unsupported. Nothing was sent." -> get(R.string.tw_the_other_phone_declined_or_is)
        "Your card was sent. Check the other phone for a reply." -> get(R.string.tw_your_card_was_sent_check_the)
        "Transfer not confirmed. Check both connections and try another tap." -> get(R.string.tw_transfer_not_confirmed_check_both_connections)
        "Join the same private Wi-Fi as the iPhone. The Pixel must be a Wi-Fi client." -> get(R.string.tw_join_the_same_private_wi_fi)
        "One-hour limit reached" -> get(R.string.tw_one_hour_limit_reached)
        "Peer timed out. Check Wi-Fi and try again." -> get(R.string.tw_peer_timed_out_check_wi_fi)
        "No name or email returned. Choose a saved vCard instead." -> get(R.string.tw_no_name_or_email_returned_choose)
        "Too many structured contact fields" -> get(R.string.tw_too_many_structured_contact_fields)
        "vCard exceeds 4 MiB" -> get(R.string.tw_vcard_exceeds_4_mib)
        "Choose one complete vCard" -> get(R.string.tw_choose_one_complete_vcard)
        "Too many contact parameters" -> get(R.string.tw_too_many_contact_parameters)
        "Use a UTF-8 vCard 3.0 or 4.0" -> get(R.string.tw_use_a_utf_8_vcard_3)
        "Legacy vCard encoding unsupported" -> get(R.string.tw_legacy_vcard_encoding_unsupported)
        "Card has no name, company, email or phone" -> get(R.string.tw_card_has_no_name_company_email)
        "Check their name and number or email, then start a fresh exchange." -> get(R.string.tw_check_their_name_and_number_or)
        "Choose a file up to 8 GiB" -> get(R.string.tw_choose_a_file_up_to_8)
        "Invalid control frame" -> get(R.string.tw_invalid_control_frame)
        "The transfer stopped early" -> get(R.string.tw_the_transfer_stopped_early)
        "Declined" -> get(R.string.tw_declined)
        "Insufficient storage" -> get(R.string.tw_insufficient_storage)
        "Peer did not acknowledge receipt" -> get(R.string.tw_peer_did_not_acknowledge_receipt)
        "Could not create private inbox" -> get(R.string.tw_could_not_create_private_inbox)
        "Pairing expired. Start a new session." -> get(R.string.tw_pairing_expired_start_a_new_session)
        "Remove control characters or shorten a field." -> get(R.string.tw_remove_control_characters_or_shorten_a)
        "Enter a name or company." -> get(R.string.tw_enter_a_name_or_company)
        "Check the phone numbers." -> get(R.string.tw_check_the_phone_numbers)
        "Check the email addresses." -> get(R.string.tw_check_the_email_addresses)
        "Enter a website such as example.com." -> get(R.string.tw_enter_a_website_such_as_example)
        "This card was removed." -> get(R.string.tw_this_card_was_removed)
        "Cannot open the card folder." -> get(R.string.tw_cannot_open_the_card_folder)
        "System" -> get(R.string.tw_system)
        "Light" -> get(R.string.tw_light)
        "Dark" -> get(R.string.tw_dark)
        "Mint" -> get(R.string.tw_mint)
        "Sky" -> get(R.string.tw_sky)
        "Iris" -> get(R.string.tw_iris)
        "Coral" -> get(R.string.tw_coral)
        "Soft" -> get(R.string.tw_soft)
        "Wave" -> get(R.string.tw_wave)
        "Firm" -> get(R.string.tw_firm)
        "Lagoon" -> get(R.string.tw_lagoon)
        "Use a WhatsApp number with country code." -> get(R.string.tw_use_a_whatsapp_number_with_country)
        "Check your profile name and design." -> get(R.string.tw_check_your_profile_name_and_design)
        "Choose a smaller photo." -> get(R.string.tw_choose_a_smaller_photo)
        else -> when {
            value.startsWith("People API returned ") -> invoke(R.string.tw_people_api_returned_1_s_check,value.removePrefix("People API returned ").substringBefore('.'))
            value.startsWith("Check the ") && value.endsWith(" handle or profile link.") ->
                invoke(R.string.tw_check_the_1_s_handle_or,value.removePrefix("Check the ").removeSuffix(" handle or profile link."))
            else -> value
        }
    }
    fun preview(card:Card):String {
        fun label(raw:String)=when(raw.lowercase(Locale.ROOT)) {
            "mobile","cell" -> get(R.string.tw_mobile)
            "home" -> get(R.string.tw_home)
            "work" -> get(R.string.tw_work)
            "other" -> get(R.string.tw_other)
            "fax" -> get(R.string.tw_fax)
            "pager" -> get(R.string.tw_pager)
            else -> raw
        }
        return card.copy(phones=card.phones.map { it.copy(label=label(it.label)) },
            emails=card.emails.map { it.copy(label=label(it.label)) }).preview()
    }
}
