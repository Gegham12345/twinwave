package app.twinwave

import android.graphics.Bitmap
import android.app.Activity
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import app.twinwave.core.Moment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import app.twinwave.core.Payload
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun qr(text: String): ImageBitmap {
    val matrix = QRCodeWriter().encode(text,BarcodeFormat.QR_CODE,720,720)
    val pixels = IntArray(720*720) { if (matrix[it%720,it/720]) 0xff000000.toInt() else -1 }
    return Bitmap.createBitmap(pixels,720,720,Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
fun WaveHome(owner: Activity, m: WaveModel, auth: (GoogleAction)->Unit, start: (Boolean)->Unit,
             photo: ()->Unit, file: ()->Unit, export: ()->Unit,
             keepAwake: (Boolean)->Unit, tap: (Boolean)->Unit) {
    val context = LocalContext.current
    val phase = m.phase
    val scroll = rememberScrollState()
    val unread by produceState(0,BackgroundMode.inboxVersion) {
        value=withContext(Dispatchers.IO) { BackgroundMode.unseenReplies(context) }
    }
    fun openInbox()=owner.startActivity(Intent(owner,InboxActivity::class.java))
    val milestone=when {
        phase==Phase.DONE && m.receiving -> Moment.RETURNED
        phase==Phase.DONE && m.exchanging -> Moment.SENT
        phase==Phase.DONE -> Moment.COMPLETE
        phase==Phase.WEB_LIVE && m.waitingReply -> Moment.SENT
        phase==Phase.MOVING || (phase==Phase.WEB_LIVE && m.browserConnected) -> Moment.SENDING
        (phase==Phase.WEB_LIVE || phase==Phase.QUICK_TAP) && m.tagRead -> Moment.READ
        phase in listOf(Phase.WEB_TAP,Phase.WEB_LIVE,Phase.QUICK_TAP,Phase.INVITE,Phase.MATCH) -> Moment.READY
        else -> Moment.IDLE
    }
    val wide=Modifier.fillMaxWidth()
    val action=wide.heightIn(min=55.dp)
    var extras by remember { mutableStateOf(false) }
    val text=m.textDraft
    BackHandler(text!=null && !m.session) { m.closeText() }
    BackHandler(m.session) { m.cancelSession() }
    DisposableEffect(m.session) {
        keepAwake(m.session)
        onDispose { keepAwake(false) }
    }
    LaunchedEffect(phase,m.waitingReply,m.selected,text!=null) { scroll.scrollTo(0) }
    var last by rememberSaveable { mutableStateOf(Moment.IDLE) }
    LaunchedEffect(milestone) {
        if(last!=milestone) WaveStyle.play(context,WaveStyle.read(context),milestone)
        last=milestone
    }
    LaunchedEffect(phase,m.tagRead){
        if(phase==Phase.QUICK_TAP && m.tagRead) m.openQuick(owner)
    }
    val auto=m.exchangeConsent && m.gallery && m.autoGallery && !m.busy
    LaunchedEffect(auto) { if(auto && !m.session) m.prepareExchange(null) }
    TwinTheme(owner) {
        val tr=uiWords()
        val colors=MaterialTheme.colorScheme
        val motion=LocalMotion.current
        if(text!=null && phase==Phase.IDLE) { ClipboardEditor(m,text);return@TwinTheme }
        if(m.styling) { Appearance { m.styling=false };return@TwinTheme }
        val draft=m.draft
        if(draft!=null){ CardEditor(m,draft);return@TwinTheme }
        if(m.bookOpen){ CardList(m);return@TwinTheme }
        val font=MaterialTheme.typography
        val card=m.card
        val profile=m.cards.firstOrNull { it.id==m.chosenId }
        val batch=m.files
        val done=phase==Phase.DONE
        val radius by animateDpAsState(if(m.session)36.dp else 22.dp,
            if(motion)MaterialTheme.motionScheme.defaultSpatialSpec() else snap(),label="card radius")
        val elevation by animateDpAsState(if(m.session)7.dp else 0.dp,
            if(motion)MaterialTheme.motionScheme.fastSpatialSpec() else snap(),label="lift")
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                val background=BackgroundMode.enabled && BackgroundMode.inFlight && !m.manual && phase==Phase.IDLE
                EdgeWaves(when {
                    background && BackgroundMode.responsePending -> Moment.SENT
                    background -> Moment.READ
                    else -> milestone
                })
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(19.dp,12.dp),
                    verticalArrangement=Arrangement.spacedBy(13.dp)) {
                    Row(wide,verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).background(colors.primary,RoundedCornerShape(18.dp,18.dp,7.dp,18.dp)),
                            contentAlignment=Alignment.Center) { Symbol(Glyph.MARK,null,colors.onPrimary,27) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Twinwave",style=font.titleLarge,letterSpacing=(-.8).sp,fontWeight=FontWeight.Bold)
                            if(m.listening && !m.session) Text(tr(R.string.tw_native_listening),
                                style=font.labelMedium,color=colors.primary)
                        }
                        if(!m.session && !done) {
                            IconButton(onClick=::openInbox,enabled=!m.busy){
                                BadgedBox(badge={
                                    if(unread>0)Badge { Text(if(unread>99)"99+" else unread.toString()) }
                                }) { Symbol(Glyph.INBOX,tr(R.string.tw_contact_inbox)) }
                            }
                            FilledTonalIconButton(onClick={m.styling=true},enabled=!m.busy) { Symbol(Glyph.TUNE,tr(R.string.tw_look_feel)) }
                        } else if(m.session && phase!=Phase.OPENING && m.viaInternet) {
                            Text("%d:%02d".format(m.seconds/60,m.seconds%60),style=font.labelLarge,color=colors.onSecondaryContainer,
                                modifier=Modifier.background(colors.secondaryContainer,RoundedCornerShape(50)).padding(13.dp,7.dp))
                        }
                    }
                    if(m.blockedNfcLaunch && android.os.Build.VERSION.SDK_INT>=36 && !m.session && !done) {
                        Surface(wide,shape=RoundedCornerShape(20.dp),color=colors.errorContainer) {
                            Column(Modifier.padding(16.dp,12.dp)) {
                                Text(tr(R.string.tw_nfc_launch_blocked),style=font.bodyMedium)
                                TextButton(onClick={
                                    runCatching { owner.startActivity(Intent(android.nfc.NfcAdapter.ACTION_CHANGE_TAG_INTENT_PREFERENCE)) }
                                        .onFailure { runCatching {owner.startActivity(Intent(android.provider.Settings.ACTION_NFC_SETTINGS))} }
                                }) { Text(tr(R.string.tw_nfc_launch_settings)) }
                            }
                        }
                    }
                    if(unread>0 && !m.session && !done && !m.busy) {
                        Surface(onClick=::openInbox,modifier=wide,color=colors.primaryContainer,
                            shape=RoundedCornerShape(24.dp,24.dp,10.dp,24.dp)) {
                            Row(Modifier.padding(horizontal=18.dp,vertical=15.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)) {
                                Symbol(Glyph.INBOX,dp=26)
                                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                                    Text(if(unread==1)tr(R.string.tw_new_contact_received)
                                        else tr(R.string.tw_contact_inbox)+" · "+unread,
                                        style=font.titleMedium,fontWeight=FontWeight.Bold)
                                    Text(tr(R.string.tw_review_and_save_in_contacts),style=font.bodyMedium)
                                }
                                Text("›",style=font.headlineMedium)
                            }
                        }
                    }
                    if(m.busy || phase==Phase.OPENING) {
                        if (motion) LinearProgressIndicator(wide)
                        else Text(if(m.busy)tr(R.string.tw_loading) else tr(R.string.tw_preparing_the_invitation),style=font.bodySmall)
                    }
                    if(m.error.isNotBlank())Surface(wide,color=colors.errorContainer,shape=RoundedCornerShape(18.dp)) {
                        Row(Modifier.padding(start=14.dp,top=6.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(tr.message(m.error),modifier=Modifier.weight(1f),style=font.bodyMedium)
                            TextButton(onClick={m.error=""}){Text(tr(R.string.tw_ok))}
                        }
                    }
                    val title=when(phase) {
                        Phase.QUICK_TAP -> if(m.nfcAvailable)tr(R.string.tw_tap_for_quick_share) else "Quick Share"
                        Phase.OPENING -> tr(R.string.tw_getting_ready)
                        Phase.WEB_TAP -> if(m.nfcAvailable)tr(R.string.tw_ready_to_tap) else if(m.appOnly)tr(R.string.tw_native_nfc) else tr(R.string.tw_ready_to_scan)
                        Phase.WEB_LIVE -> when {
                            m.waitingReply -> tr(R.string.tw_card_delivered)
                            m.count>0 -> if(m.count>=m.total)tr(R.string.tw_confirming) else tr(R.string.tw_sending)
                            m.browserConnected -> tr(R.string.tw_sending)
                            m.showLink -> tr(R.string.tw_scan_to_open)
                            m.appOnly -> tr(R.string.tw_native_connecting)
                            else -> tr(R.string.tw_open_the_link)
                        }
                        Phase.INVITE -> tr(R.string.tw_scan_to_connect)
                        Phase.MATCH -> tr(R.string.tw_check_the_code)
                        Phase.MOVING -> if(m.receiving)tr(R.string.tw_receiving) else tr(R.string.tw_sending)
                        Phase.DONE -> if(text!=null)tr(R.string.tw_text_delivered) else if(m.receiving)tr(R.string.tw_received) else if(m.exchanging)tr(R.string.tw_card_shared) else tr(R.string.tw_delivered)
                        else -> if(batch.isNotEmpty())tr(R.string.tw_your_selection) else if(card!=null)tr(R.string.tw_your_card) else tr(R.string.tw_share_by_tap)
                    }
                    if(m.session || done || batch.isNotEmpty()) {
                        if(milestone!=Moment.IDLE && !m.showLink && phase!=Phase.INVITE && phase!=Phase.MATCH)
                            Portal(milestone,wide.height(if(done || m.waitingReply)190.dp else 142.dp),batch.isNotEmpty(),text!=null)
                        Text(title,style=font.displaySmall,fontWeight=FontWeight.Bold,letterSpacing=(-1.35).sp)
                    } else if(!m.busy) {
                        Row(wide,verticalAlignment=Alignment.CenterVertically) {
                            Text(title,modifier=Modifier.weight(1f),style=font.headlineLarge,
                                fontWeight=FontWeight.Bold,letterSpacing=(-1.25).sp)
                            TextButton(onClick={m.error="";m.bookOpen=true}){
                                Symbol(Glyph.CONTACT,dp=19)
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.tw_profiles))
                            }
                        }
                    }
                    if(m.session) {
                        Surface(wide,shape=RoundedCornerShape(radius.coerceAtLeast(0.dp)),color=colors.primaryContainer,
                            shadowElevation=elevation.coerceAtLeast(0.dp)) {
                            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                val info=when(phase) {
                                    Phase.QUICK_TAP -> if(m.nfcAvailable)
                                        tr(R.string.tw_paired_mode_needs_twinwave_0_11)
                                        else tr(R.string.tw_open_quick_share_below_or_turn)
                                    Phase.OPENING -> tr(R.string.tw_keep_twinwave_in_view_while_the)
                                    Phase.WEB_TAP -> if(m.appOnly)tr(R.string.tw_native_touch)
                                        else if(!m.nfcAvailable)tr(R.string.tw_use_the_qr_code_when_nfc)
                                        else tr(R.string.tw_unlock_both_phones_touch_the_other)
                                    Phase.WEB_LIVE -> when {
                                        m.nativePeer && m.waitingReply -> tr(R.string.tw_native_wait)
                                        m.nativePeer -> tr(R.string.tw_keep_both_phones_online_until_delivery)
                                        m.appOnly -> tr(R.string.tw_native_connecting)
                                        m.waitingReply -> tr(R.string.tw_waiting_for_their_reply_they_can)
                                        m.count>0 || m.browserConnected -> tr(R.string.tw_keep_both_phones_online_until_delivery)
                                        m.showLink -> tr(R.string.tw_scan_with_the_other_phone_s)
                                        else -> tr(R.string.tw_on_the_other_phone_open_the)
                                    }
                                    Phase.INVITE -> tr(R.string.tw_use_the_twinwave_companion_on_the)
                                    Phase.MATCH -> tr(R.string.tw_confirm_this_code_on_both_phones,m.code)
                                    else -> m.current?.name.orEmpty()
                                }
                                Text(info,style=font.titleMedium)
                                if((m.showLink || phase==Phase.INVITE) && m.invite.isNotBlank()){
                                    val link=m.invite
                                    val bitmap by produceState<ImageBitmap?>(null,link){
                                        value=withContext(Dispatchers.Default){qr(link)}
                                    }
                                    bitmap?.let { Image(it,tr(R.string.tw_private_invitation),wide.aspectRatio(1f)) }
                                }
                                if((phase==Phase.WEB_LIVE && m.count>0) || phase==Phase.MOVING){
                                    val bytes=if(m.viaInternet)m.total else m.current?.size ?: 1L
                                    val progress=(m.count.toFloat()/bytes.coerceAtLeast(1L)).coerceIn(0f,1f)
                                    LinearProgressIndicator(progress={progress},modifier=wide.height(8.dp))
                                    Text("${(100*progress).toInt()}% · "+tr(R.string.tw_1_s_of_2_s,Formatter.formatFileSize(context,m.count),Formatter.formatFileSize(context,bytes)),style=font.labelLarge)
                                }
                                if(phase==Phase.QUICK_TAP){
                                    Selection(batch)
                                    Text(tr(R.string.tw_for_a_phone_without_twinwave_use),style=font.bodyMedium)
                                }
                                if(m.viaInternet && !m.waitingReply){
                                    MovingPreview(m.browserConnected) {
                                        Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                            if(text!=null) {
                                                Text(tr(R.string.tw_clipboard),style=font.labelLarge)
                                                Text(text.take(512).let { if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1) else it },
                                                    maxLines=4,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                    style=font.bodyLarge)
                                            } else if(batch.isNotEmpty())Selection(batch)
                                            else card?.let { ProfilePreview(it) }
                                        }
                                    }
                                }
                            }
                        }
                        if(phase==Phase.QUICK_TAP){
                            Button(onClick={m.openQuick(owner)},modifier=action){Text(tr(R.string.tw_open_quick_share_now))}
                            OutlinedButton(onClick=m::useBrowser,modifier=action){Text(tr(R.string.tw_use_standard_tap_link))}
                        }
                        if(phase==Phase.WEB_TAP && m.appOnly) {
                            AppOnlyChoice(m.appOnly){m.reviewAutomaticRoute()}
                        }
                        if(!m.appOnly && phase in listOf(Phase.WEB_TAP,Phase.WEB_LIVE) && !m.showLink && !m.browserConnected && !m.waitingReply && m.count==0L)
                            FilledTonalButton(onClick=m::revealQR,modifier=action){Text(tr(R.string.tw_show_qr_code))}
                        if(phase==Phase.MATCH)Button(onClick=m::allow,modifier=action){Text(tr(R.string.tw_allow_transfer))}
                        OutlinedButton(onClick=m::cancelSession,modifier=wide){Text(if(m.waitingReply)tr(R.string.tw_stop_waiting) else tr(R.string.tw_cancel))}
                    } else if(done) {
                        when {
                            text!=null && m.nativePeer -> Text(tr(R.string.tw_native_delivered))
                            text!=null -> Text(tr(R.string.tw_text_arrived))
                            m.receiving -> {
                                if(card!=null) {
                                    RisingContactCard(card)
                                    ContactActions(m.contactSave?.outcome) {
                                        Text(tr(R.string.tw_review_the_details_and_choose_your))
                                        Button(onClick={if(!openContactEditor(context,card))m.error="Couldn’t open Contacts. Save a copy to import later."},modifier=action){Text(tr(R.string.tw_save_in_contacts))}
                                        TextButton(onClick={auth(GoogleAction.CREATE)},enabled=!m.saved){Text(if(m.saved)tr(R.string.tw_saved) else tr(R.string.tw_save_through_google))}
                                    }
                                }
                                TextButton(onClick=export){Text(tr(R.string.tw_save_copy))}
                            }
                            m.exchanging -> Text(tr(R.string.tw_they_kept_your_card_without_sending))
                            m.nativePeer && m.viaInternet -> Text(tr(R.string.tw_native_delivered))
                            else -> Text(tr(R.string.tw_the_receiver_confirmed_delivery_they_can))
                        }
                        Button(onClick={if(text!=null)m.closeText() else m.home()},modifier=action){Text(tr(R.string.tw_done))}
                    } else if(!m.busy) {
                        if(batch.isNotEmpty()){
                            Surface(wide,color=colors.surfaceContainerHigh,shape=RoundedCornerShape(26.dp)){
                                Column(Modifier.padding(18.dp)){Selection(batch)}
                            }
                            Button(onClick=m::useBrowser,modifier=action){Text(tr(R.string.tw_tap_to_share))}
                            Text(tr(R.string.tw_the_other_phone_opens_a_link),style=font.bodyMedium)
                            TextButton(onClick=m::home,modifier=wide){Text(tr(R.string.tw_clear_selection))}
                        } else {
                            if(m.cards.isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                m.cards.forEach { person->
                                    val label=person.card.look.label.ifBlank { person.card.display }
                                    FilterChip(selected=m.chosenId==person.id,onClick={m.choose(person)},label={Text(label)})
                                }
                                AssistChip(onClick={m.edit()},label={Text(tr(R.string.tw_new))})
                            }
                            if(card!=null) {
                                key(m.chosenId,card) {
                                    val reveal=remember { Animatable(if(motion)0f else 1f) }
                                    LaunchedEffect(motion) {
                                        if(motion)reveal.animateTo(1f,spring(dampingRatio=.72f,stiffness=215f)) else reveal.snapTo(1f)
                                    }
                                    Box(Modifier.graphicsLayer {
                                        translationY=(1f-reveal.value)*13.dp.toPx()
                                        scaleX=.957f+.043f*reveal.value
                                        scaleY=scaleX
                                    }) { ProfilePreview(card) }
                                }
                                if(m.exchangeCard!=null) Button(onClick={m.exchangeConsent=true},modifier=action,shape=RoundedCornerShape(18.dp,32.dp,32.dp,18.dp)){
                                    Symbol(Glyph.MARK)
                                    Spacer(Modifier.width(10.dp))
                                    Text(tr(R.string.tw_exchange_contact),style=font.titleMedium)
                                }
                                else Text(tr(R.string.tw_add_a_name_and_a_phone))
                                FlowRow(wide,horizontalArrangement=Arrangement.SpaceEvenly) {
                                    TextButton(onClick={if(profile==null)m.importProfile() else m.edit(profile)}){Text(if(profile==null)tr(R.string.tw_save_as_profile) else tr(R.string.tw_edit_profile))}
                                    TextButton(onClick=export){Text(tr(R.string.tw_save_copy))}
                                    if(profile==null)TextButton(onClick=m::home){Text(tr(R.string.tw_close))}
                                }
                            } else {
                                Surface(wide,color=colors.primaryContainer,shape=RoundedCornerShape(32.dp,32.dp,10.dp,32.dp)){
                                    Column(Modifier.padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                        Canvas(wide.height(80.dp).clip(RoundedCornerShape(16.dp))) { ribbon(colors.onPrimaryContainer,.92f,-.12f) }
                                        Text(tr(R.string.tw_meet_in_one_tap),style=font.headlineSmall,fontWeight=FontWeight.Bold)
                                        Text(tr(R.string.tw_share_with_an_iphone_or_another))
                                        Button(onClick={m.edit()},modifier=action){Text(tr(R.string.tw_create_contact_card))}
                                        TextButton(onClick=file,modifier=wide,colors=ButtonDefaults.textButtonColors(contentColor=colors.onPrimaryContainer)){Text(tr(R.string.tw_import_a_saved_card))}
                                    }
                                }
                            }
                        }
                        Row(wide.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            ShareTile(tr(R.string.tw_photos_videos),Glyph.PHOTO,Modifier.weight(1.27f),photo)
                            ShareTile(tr(R.string.tw_files),Glyph.FILE,Modifier.weight(1f),file)
                        }
                        if(batch.isEmpty()) {
                            ClipboardButton(m)
                            if(!m.linksEnabled)ReceiveLinkSetup(owner)
                            BackgroundPanel(m,owner)
                            GoogleSavePanel(owner)
                        }
                        TextButton(onClick={extras=!extras},modifier=wide){Text(if(extras)tr(R.string.tw_fewer_options) else tr(R.string.tw_more_options))}
                        if(extras){
                            TextButton(onClick={m.styling=true}) { Symbol(Glyph.TUNE);Spacer(Modifier.width(10.dp));Text(tr(R.string.tw_look_feel)) }
                            if(batch.isNotEmpty()){
                                OutlinedButton(onClick={m.openQuick(owner)},modifier=wide){Text(tr(R.string.tw_open_quick_share))}
                                Text(tr(R.string.tw_only_use_paired_mode_if_both),style=font.bodySmall)
                                TextButton(onClick=m::armPairedQuick){Text(tr(R.string.tw_paired_tap_two_twinwave_apps))}
                            }
                            if(!app.twinwave.core.QuickBatch.skipDevice(android.os.Build.MANUFACTURER,android.os.Build.MODEL)){
                                TextButton(onClick={
                                    if(!QuickShare.receive(owner))m.error="Open Quick Share → Receive in Quick Settings, or use Tap to share on the sender."
                                }){Text(tr(R.string.tw_open_quick_share_receive))}
                            }
                            TextButton(onClick={auth(GoogleAction.PROFILE)}){Text(tr(R.string.tw_load_google_card))}
                            if(card!=null) TextButton(onClick={auth(GoogleAction.CREATE)},enabled=!m.saved){Text(if(m.saved)tr(R.string.tw_saved) else tr(R.string.tw_save_to_google_contacts))}
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Text(tr(R.string.tw_double_tap_the_back_to_start),Modifier.weight(1f))
                                Switch(checked=m.gesture,onCheckedChange=tap)
                            }
                            if(m.galleryConfigured) Row(verticalAlignment=Alignment.CenterVertically){
                                Text(tr(R.string.tw_go_straight_to_ready_to_tap),Modifier.weight(1f))
                                Switch(checked=m.autoGallery,onCheckedChange=m::rememberGalleryPreference)
                            }
                            if(m.selected!=null && batch.size<=1) TextButton(onClick={start(false)}){Text(if(card==null)tr(R.string.tw_send_to_paired_ios_app_over) else tr(R.string.tw_send_full_vcard_to_paired_ios))}
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
                }
            }
        }
        if(m.exchangeConsent && !auto && !m.busy && !m.session)ExchangeConsent(m)
        if(m.account.isNotEmpty())AlertDialog(onDismissRequest=m::dismissSave,
            title={ Text(tr(R.string.tw_create_a_new_contact)) },
            text={ Text((m.card?.display ?: "") + "\n" + m.account + "\n\n"+tr(R.string.tw_existing_contacts_won_t_be_merged)) },
            confirmButton={ TextButton(onClick=m::saveGoogle) { Text(tr(R.string.tw_create)) } },
            dismissButton={ TextButton(onClick=m::dismissSave) { Text(tr(R.string.tw_cancel)) } })
    }
}

@Composable
internal fun Selection(files:List<Payload>){
    val tr=uiWords()
    val context=LocalContext.current
    val first=files.first()
    if(first.item.type.startsWith("image/")){
        val image by produceState<ImageBitmap?>(null,first){
            value=withContext(Dispatchers.IO) {
                runCatching {
                    android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(first.file)) { d,info,_->
                        val size=maxOf(info.size.width,info.size.height)
                        d.setTargetSampleSize(((size+639)/640).coerceAtLeast(1))
                    }.asImageBitmap()
                }.getOrNull()
            }
        }
        image?.let { Image(it,tr(R.string.tw_first_photo),Modifier.fillMaxWidth().heightIn(max=170.dp).clip(RoundedCornerShape(18.dp))) }
    }
    Text(first.item.name+if(files.size>1)(" "+tr(R.string.tw_1_d_more,files.size-1)) else "",style=MaterialTheme.typography.titleMedium)
    Text(Formatter.formatFileSize(context,files.sumOf { it.item.size }),style=MaterialTheme.typography.bodySmall)
}

@Composable
private fun ShareTile(label:String,glyph:Glyph,modifier:Modifier,open:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val photo=glyph==Glyph.PHOTO
    Surface(onClick=open,modifier=modifier.fillMaxHeight().heightIn(min=80.dp),
        color=if(photo)colors.secondaryContainer else colors.tertiaryContainer,
        shape=if(photo)RoundedCornerShape(25.dp,10.dp,25.dp,25.dp) else RoundedCornerShape(10.dp,25.dp,25.dp,25.dp)) {
        Column(Modifier.padding(16.dp,12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Symbol(glyph)
            Text(label,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
        }
    }
}
