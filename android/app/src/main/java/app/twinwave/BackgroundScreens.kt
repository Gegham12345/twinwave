package app.twinwave

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import app.twinwave.core.*
import kotlinx.coroutines.*

@Composable
fun BackgroundPanel(m: WaveModel, owner: Activity) {
    val tr=uiWords()
    val version=BackgroundMode.configVersion
    val approved=remember(version) { BackgroundMode.load(owner) }
    val on=BackgroundMode.enabled
    val card=if (m.receiving && m.phase==Phase.DONE) null else m.exchangeCard
    var candidate by remember { mutableStateOf<ApprovedCard?>(null) }
    var options by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val currentName=m.cards.firstOrNull { it.id==approved?.source }?.card?.look?.label.orEmpty()
    val selectedName=m.cards.firstOrNull { it.id==m.chosenId }?.card?.look?.label.orEmpty()
    fun enable(profile:ApprovedCard) {
        if(BackgroundMode.enabled) {
            if(StandbyService.current?.switchProfile(profile)!=true)
                BackgroundMode.problem="Finish the current exchange before switching profiles."
            return
        }
        BackgroundMode.approve(owner,profile)
        BackgroundMode.start(owner)
    }
    DisposableEffect(candidate) {
        BackgroundMode.setupOpen=candidate!=null
        onDispose { BackgroundMode.setupOpen=false }
    }
    val palette=MaterialTheme.colorScheme
    val issue=BackgroundMode.problem
    if (on || approved!=null || card!=null || issue.isNotEmpty()) {
        Surface(shape=RoundedCornerShape(22.dp),color=if (on) palette.tertiaryContainer else palette.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),
                verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr(R.string.tw_background_exchange),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                        Text(when {
                            on -> currentName.ifBlank { approved?.card?.display.orEmpty() }+(" · "+tr(R.string.tw_on))
                            approved!=null -> currentName.ifBlank { approved.card.display }+(" · "+tr(R.string.tw_off))
                            else -> tr(R.string.tw_tap_without_opening_twinwave)
                        },style=MaterialTheme.typography.bodyMedium)
                    }
                    Switch(checked=on,onCheckedChange={ checked ->
                        if (!checked) BackgroundMode.stop(owner)
                        else candidate=card?.let { ApprovedCard(it,m.chosenId,approved?.page,approved?.resume ?: true) } ?: approved
                    },enabled=on || approved!=null || card!=null)
                }
                if(on && card!=null && approved!=null && (approved.source!=m.chosenId || approved.card!=card)){
                    Text(tr(R.string.tw_background_sharing_still_uses_1_s,currentName.ifBlank { approved.card.display }),style=MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick={candidate=ApprovedCard(card,m.chosenId,approved.page,approved.resume)},
                        enabled=!BackgroundMode.inFlight,modifier=Modifier.fillMaxWidth()) {
                        Text(tr(R.string.tw_switch_background_to_1_s,selectedName.ifBlank { card.display }))
                    }
                }
                if (on) {
                    Text(tr.message(BackgroundMode.status),style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold)
                    if (BackgroundMode.detail.isNotEmpty()) Text(tr.message(BackgroundMode.detail),style=MaterialTheme.typography.bodySmall)
                    if(expanded) Text(tr(R.string.tw_auto_assist_prepares_the_link_before),style=MaterialTheme.typography.bodySmall)
                    Text(tr.message(BackgroundMode.recent),style=MaterialTheme.typography.bodySmall)
                    if (!BackgroundMode.responsePending) FilledTonalButton(onClick={
                        owner.startActivity(Intent(owner,TapAssistActivity::class.java))
                    },modifier=Modifier.fillMaxWidth()) { Text(tr(R.string.tw_tap_assist_or_qr)) }
                    if (BackgroundMode.inFlight) OutlinedButton(onClick={
                        StandbyService.current?.nextTap()
                    },modifier=Modifier.fillMaxWidth()) { Text(tr(R.string.tw_next_tap_end_current_exchange)) }
                }
                if (issue.isNotEmpty()) {
                    Text(tr.message(issue),color=palette.error,style=MaterialTheme.typography.bodyMedium)
                }
                if (approved!=null) {
                    if(on) {
                        OneTapSetting(owner,approved,version)
                        AutoOpenSetting(owner,version)
                    }
                    TextButton(onClick={expanded=!expanded}) { Text(if(expanded)tr(R.string.tw_hide_background_settings) else tr(R.string.tw_background_settings)) }
                    if(expanded) {
                    StatusCardControls(owner)
                    if(!on) AutoOpenSetting(owner,version)
                    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr(R.string.tw_resume_after_restart),style=MaterialTheme.typography.titleSmall)
                            Text(tr(R.string.tw_after_first_unlock_only_if_sharing),style=MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked=approved.resume,onCheckedChange={ BackgroundMode.setRestart(owner,it) })
                    }
                    if (approved.resume && owner.getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted) {
                        Text(tr(R.string.tw_android_restricts_background_activity_allow_background),
                            color=palette.error,style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={
                            owner.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.fromParts("package",owner.packageName,null)))
                        }) { Text(tr(R.string.tw_open_app_settings)) }
                    }
                    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton(onClick={BackgroundMode.askTile(owner)}) { Text(tr(R.string.tw_add_quick_settings_tile)) }
                        TextButton(onClick={options=!options}) { Text(if(options)tr(R.string.tw_less) else tr(R.string.tw_manage)) }
                    }
                    if (options) {
                        Text(tr.preview(approved.card),style=MaterialTheme.typography.bodyMedium)
                        Text(approved.page ?: tr(R.string.tw_blank_page_hosted_on_here_now),style=MaterialTheme.typography.labelMedium)
                        if (on) Text(tr(R.string.tw_turn_off_sharing_before_changing_the))
                        if (!on && card!=null) OutlinedButton(onClick={
                            candidate=ApprovedCard(card,m.chosenId,approved.page,approved.resume)
                        },modifier=Modifier.fillMaxWidth()) { Text(tr(R.string.tw_use_selected_card)) }
                        TextButton(onClick={BackgroundMode.forget(owner);options=false}) { Text(tr(R.string.tw_forget_background_card)) }
                    }
                    }
                }
            }
        }
    }
    val profile=candidate ?: return
    var restart by remember(profile) { mutableStateOf(profile.resume) }
    var custom by remember(profile) { mutableStateOf(profile.page!=null) }
    var page by remember(profile) { mutableStateOf(profile.page.orEmpty()) }
    val valid=Exchange.pageUrl(page)
    AlertDialog(
        onDismissRequest={candidate=null},
        title={ Text(tr(R.string.tw_ready_in_the_background)) },
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.tw_while_your_phone_is_awake_and),fontWeight=FontWeight.SemiBold)
                ProfilePreview(profile.card)
                profile.card.look.links.forEach { Text(it.value,style=MaterialTheme.typography.bodyMedium) }
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Text(tr(R.string.tw_resume_after_restart),Modifier.weight(1f),fontWeight=FontWeight.Bold)
                    Switch(checked=restart,onCheckedChange={restart=it})
                }
                Text(tr(R.string.tw_if_left_on_sharing_resumes_after))
                Text(tr(R.string.tw_twinwave_remembers_this_copy_for_the))
                Text(tr(R.string.tw_hiding_notifications_keeps_sharing_on_lock))
                if (!custom) Text(tr(R.string.tw_while_enabled_twinwave_publishes_and_refreshes))
                else OutlinedTextField(value=page,onValueChange={ page=it },label={Text(tr(R.string.tw_your_https_page_url))},singleLine=true)
                Text(tr(R.string.tw_trust_the_page_host_both_phones))
                TextButton(onClick={custom=!custom}) { Text(if(custom)tr(R.string.tw_use_here_now) else tr(R.string.tw_use_my_own_page)) }
            }
        },
        confirmButton={
            Button(onClick={
                val item=profile.copy(page=if(custom) valid else null,resume=restart)
                candidate=null
                enable(item)
            },enabled=!custom || valid!=null) { Text(if(on)tr(R.string.tw_switch_profile) else tr(R.string.tw_enable_background)) }
        },
        dismissButton={ TextButton(onClick={candidate=null}) { Text(tr(R.string.tw_cancel)) } }
    )
}

class InboxActivity : ComponentActivity() {
    private var showing by mutableStateOf(false)
    override fun onResume() { super.onResume();showing=true }
    override fun onPause() { showing=false;super.onPause() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            TwinTheme(this) {
                val tr=uiWords()
                val scheme=MaterialTheme.colorScheme
                val box=remember { BackgroundMode.inbox(this) }
                val scope=rememberCoroutineScope()
                var items by remember { mutableStateOf<List<PersonalCard>?>(null) }
                var error by remember { mutableStateOf("") }
                var remove by remember { mutableStateOf<PersonalCard?>(null) }
                val version=BackgroundMode.inboxVersion
                LaunchedEffect(version,showing) {
                    if(!showing)return@LaunchedEffect
                    val loaded=withContext(Dispatchers.IO){ box.all() }
                    if(showing && version==BackgroundMode.inboxVersion) {
                        items=loaded
                        BackgroundMode.reviewed(this@InboxActivity,loaded)
                        ReplyReview.seen(this@InboxActivity)
                    }
                }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                        .padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                        TextButton(onClick={ finish() }) { Text(tr(R.string.tw_done)) }
                        Text(tr(R.string.tw_contact_inbox),style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
                        if(ContactAuto.destination(this@InboxActivity)==null)
                            Text(tr(R.string.tw_review_each_reply_before_saving_choose))
                        if (error.isNotEmpty()) Text(tr.message(error),color=scheme.error)
                        if (items==null) LinearProgressIndicator()
                        if (items?.isEmpty()==true) Text(tr(R.string.tw_new_replies_from_background_exchanges_will))
                        for (person in items.orEmpty()) key(person.id) {
                            Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(25.dp),color=scheme.primaryContainer) {
                                Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                                    if(person.id==items?.firstOrNull()?.id)RisingContactCard(person.card)
                                    else ProfilePreview(person.card)
                                    ContactActions(ContactAuto.result(this@InboxActivity,person.id)) {
                                        Button(onClick={
                                            if (!openContactEditor(this@InboxActivity,person.card))
                                                error="Couldn’t open a contact editor on this device."
                                        },modifier=Modifier.fillMaxWidth()) { Text(tr(R.string.tw_save_in_contacts)) }
                                    }
                                    TextButton(onClick={remove=person}) { Text(tr(R.string.tw_remove_from_inbox)) }
                                }
                            }
                        }
                    }
                }
                remove?.let { person ->
                    AlertDialog(onDismissRequest={remove=null},title={Text(tr(R.string.tw_remove_this_reply))},
                        text={Text(person.card.display)},confirmButton={
                            TextButton(onClick={
                                remove=null
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO){box.remove(person.id)}
                                        ContactAuto.remove(this@InboxActivity,person.id)
                                        BackgroundMode.inboxVersion++
                                    } catch (_:Exception) {error="Couldn’t remove this reply."}
                                }
                            }) { Text(tr(R.string.tw_remove)) }
                        },dismissButton={TextButton(onClick={remove=null}) {Text(tr(R.string.tw_cancel))}})
                }
            }
        }
    }
}

@Composable
private fun OneTapSetting(owner:Activity,approved:ApprovedCard,version:Int) {
    val tr=uiWords()
    val enabled=remember(version){ BackgroundMode.oneTap(owner) }
    var review by remember(version) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=8.dp)) {
            Text(tr(R.string.tw_one_tap),style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)
            Text(tr(R.string.tw_one_tap_hint,approved.card.display),style=MaterialTheme.typography.bodySmall)
        }
        Switch(checked=enabled,onCheckedChange={
            if(it)review=true else BackgroundMode.setOneTap(owner,false,approved)
        })
    }
    if(review)AlertDialog(onDismissRequest={review=false},
        title={Text(tr(R.string.tw_one_tap))},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.tw_one_tap_consent))
                ProfilePreview(approved.card)
                Text(tr.preview(approved.card),style=MaterialTheme.typography.bodyMedium)
                approved.card.look.links.forEach { Text(it.value,style=MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton={Button(onClick={
            BackgroundMode.setOneTap(owner,true,approved)
            review=false
        }){Text(tr(R.string.tw_enable))}},
        dismissButton={TextButton(onClick={review=false}){Text(tr(R.string.tw_cancel))}})
}

@Composable
private fun AutoOpenSetting(owner:Activity,version:Int) {
    val tr=uiWords()
    val enabled=remember(version) { AutoOpen.enabled(owner) }
    var explain by remember { mutableStateOf(false) }
    var granted by remember { mutableStateOf(Settings.canDrawOverlays(owner)) }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        granted=Settings.canDrawOverlays(owner)
    }
    fun settings() {
        val intent=Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            android.net.Uri.fromParts("package",owner.packageName,null))
        runCatching { request.launch(intent) }.onFailure {
            runCatching { request.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
                .onFailure { BackgroundMode.problem="Open Settings → Special app access → Display over other apps → Twinwave." }
        }
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=10.dp)) {
            Text(tr(R.string.tw_auto_open_tap_assist),style=MaterialTheme.typography.titleSmall)
            Text(when {
                enabled && !granted && !BackgroundMode.alerts.app -> tr(R.string.tw_allow_display_over_other_apps_for)
                enabled && !granted -> tr(R.string.tw_brief_notification_only_allow_display_over)
                else -> tr(R.string.tw_after_a_recognized_phone_opens_your)
            },style=MaterialTheme.typography.bodySmall)
        }
        Switch(checked=enabled,onCheckedChange={ if (it) explain=true else AutoOpen.set(owner,false) })
    }
    if (enabled && !granted) TextButton(onClick={settings()}) { Text(tr(R.string.tw_allow_display_over_other_apps)) }
    if (explain) AlertDialog(onDismissRequest={explain=false},
        title={ Text(tr(R.string.tw_open_tap_assist_for_5_seconds)) },
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(tr(R.string.tw_after_an_nfc_tap_the_other))
                Text(tr(R.string.tw_identified_pixels_are_skipped_other_mobile))
                Text(tr(R.string.tw_android_s_display_over_other_apps))
            }
        },
        confirmButton={ Button(onClick={
            explain=false
            AutoOpen.set(owner,true)
            granted=Settings.canDrawOverlays(owner)
            if (!granted) settings()
        }) { Text(if (granted) tr(R.string.tw_enable) else tr(R.string.tw_enable_and_open_settings)) } },
        dismissButton={ TextButton(onClick={explain=false}) { Text(tr(R.string.tw_cancel)) } })
}

@Composable
private fun StatusCardControls(owner:Activity) {
    val tr=uiWords()
    val alerts=BackgroundMode.alerts
    val swiped=BackgroundMode.statusDismissed
    val palette=MaterialTheme.colorScheme
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        BackgroundMode.refreshAlerts(owner)
        StandbyService.current?.refreshCard()
    }
    Surface(shape=RoundedCornerShape(18.dp),color=palette.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(when {
                !alerts.status -> tr(R.string.tw_status_card_off)
                swiped -> tr(R.string.tw_status_card_dismissed)
                else -> tr(R.string.tw_ongoing_notification)
            },style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            Text(when {
                !alerts.app -> tr(R.string.tw_sharing_works_with_notifications_off_check)
                !alerts.status -> tr(R.string.tw_use_the_twinwave_tile_or_the)
                swiped -> tr(R.string.tw_hidden_until_the_service_restarts_turn)
                else -> tr(R.string.tw_turn_off_the_background_exchange_category)
            },style=MaterialTheme.typography.bodySmall,color=palette.onSurfaceVariant)
            if (alerts.app) {
                TextButton(onClick={ BackgroundMode.openChannel(owner,BackgroundMode.CHANNEL) }) {
                    Text(if (alerts.status) tr(R.string.tw_hide_status_card) else tr(R.string.tw_status_card_settings))
                }
                if (!alerts.replies) TextButton(onClick={ BackgroundMode.openChannel(owner,BackgroundMode.REPLIES) }) {
                    Text(tr(R.string.tw_contact_reply_alerts_are_off_settings))
                }
            } else {
                TextButton(onClick={
                    if (Build.VERSION.SDK_INT>=33 &&
                        owner.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED &&
                        !owner.getSharedPreferences("notice-ui",Activity.MODE_PRIVATE).getBoolean("asked",false)) {
                        owner.getSharedPreferences("notice-ui",Activity.MODE_PRIVATE).edit { putBoolean("asked",true) }
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else BackgroundMode.openChannel(owner,null)
                }) { Text(tr(R.string.tw_allow_contact_notifications)) }
            }
        }
    }
}
