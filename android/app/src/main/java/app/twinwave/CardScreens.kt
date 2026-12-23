package app.twinwave

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.twinwave.core.*

@Composable
private fun CardInput(label: String, text: String, keyboard: KeyboardType = KeyboardType.Text,
                      multiline: Boolean = false, changed: (String) -> Unit) {
    OutlinedTextField(
        value = text, onValueChange = { if (it.length <= (if (multiline) 1000 else 256)) changed(it) },
        label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp), singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        keyboardOptions = KeyboardOptions(
            capitalization = if (keyboard == KeyboardType.Text && !multiline)
                KeyboardCapitalization.Words else KeyboardCapitalization.None, keyboardType = keyboard
        )
    )
}

@Composable
fun CardEditor(m: WaveModel, d: Draft) {
    val tr=uiWords()
    val colors = MaterialTheme.colorScheme
    val font = MaterialTheme.typography
    fun update(fields: Draft) { if (!m.busy) { m.draft = fields; m.error = "" } }
    val validation = remember(d) { runCatching {
        val profile=d.build()
        require(profile.phones.isNotEmpty() || profile.emails.isNotEmpty() || profile.look.links.isNotEmpty()) {
            "Add a phone number, email or social link."
        }
    }.exceptionOrNull()?.message }
    val picker=rememberLauncherForActivityResult(PickVisualMedia()) { it?.let(m::portrait) }
    val name = (d.given.trim()+" "+d.family.trim()).trim().ifBlank { d.company.trim() }
    BackHandler { m.quitEditor() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal=20.dp)) {
            FlowRow(Modifier.fillMaxWidth(),itemVerticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton(onClick=m::quitEditor,enabled=!m.busy) { Text(tr(R.string.tw_cancel)) }
                Text(if (m.editId == null) tr(R.string.tw_new_card) else tr(R.string.tw_edit_card),style=font.titleLarge,fontWeight=FontWeight.Bold)
                Button(onClick=m::saveDraft,enabled=!m.busy && validation==null) { Text(tr(R.string.tw_save)) }
            }
            if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (m.error.isNotBlank()) Text(tr.message(m.error),color=colors.error)
            if (validation != null && d != Draft()) Text(tr.message(validation),color=colors.error,style=font.bodySmall)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical=14.dp),
                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                ProfilePreview(app.twinwave.core.Card(name.ifBlank { tr(R.string.tw_your_name) },
                    phones=listOf(d.mobile,d.workPhone).filter(String::isNotBlank).map { Entry(it) },
                    emails=listOf(d.email,d.workEmail).filter(String::isNotBlank).map { Entry(it) },
                    company=d.company,title=d.role,look=d.look))
                Designs(d.look) { update(d.copy(look=it)) }
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick={picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))},enabled=!m.busy) {
                        Text(if(d.look.jpeg.isEmpty())tr(R.string.tw_add_picture) else tr(R.string.tw_change_picture))
                    }
                    if(d.look.jpeg.isNotEmpty())TextButton(onClick={update(d.copy(look=d.look.copy(jpeg="")))}) { Text(tr(R.string.tw_remove)) }
                }
                CardInput(tr(R.string.tw_profile_label_only_you_see_this),d.look.label) {
                    if(it.length<=28)update(d.copy(look=d.look.copy(label=it)))
                }
                Text(tr(R.string.tw_contact_details),style=font.titleMedium,fontWeight=FontWeight.Bold)
                CardInput(tr(R.string.tw_first_name),d.given) { update(d.copy(given=it)) }
                CardInput(tr(R.string.tw_last_name),d.family) { update(d.copy(family=it)) }
                CardInput(tr(R.string.tw_mobile),d.mobile,KeyboardType.Phone) { update(d.copy(mobile=it)) }
                CardInput(tr(R.string.tw_personal_email),d.email,KeyboardType.Email) { update(d.copy(email=it)) }
                Text(tr(R.string.tw_work_and_other_details),style=font.titleMedium,fontWeight=FontWeight.SemiBold,
                    modifier=Modifier.padding(top=10.dp))
                CardInput(tr(R.string.tw_company),d.company) { update(d.copy(company=it)) }
                CardInput(tr(R.string.tw_job_title),d.role) { update(d.copy(role=it)) }
                CardInput(tr(R.string.tw_work_phone),d.workPhone,KeyboardType.Phone) { update(d.copy(workPhone=it)) }
                CardInput(tr(R.string.tw_work_email),d.workEmail,KeyboardType.Email) { update(d.copy(workEmail=it)) }
                Text(tr(R.string.tw_social_links),style=font.titleMedium,fontWeight=FontWeight.Bold)
                Text(tr(R.string.tw_choose_a_network_and_add_your),style=font.bodyMedium)
                var extra by remember { mutableStateOf(emptySet<String>()) }
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Look.networks.keys.forEach { label ->
                        val enabled=label in extra || d.look.links.any { it.label==label }
                        FilterChip(selected=enabled,onClick={
                            if(enabled){
                                extra=extra-label
                                update(d.copy(look=d.look.copy(links=d.look.links.filterNot { it.label==label })))
                            } else extra=extra+label
                        },label={Text(if(enabled) "$label ×" else "+ $label")})
                    }
                }
                Look.networks.keys.filter { label->label in extra || d.look.links.any { it.label==label } }.forEach { label->
                    val value=d.look.links.find { it.label==label }?.value.orEmpty()
                    CardInput(if(label=="WhatsApp") tr(R.string.tw_whatsapp_country_code) else tr(R.string.tw_1_s_handle_or_url,label),value,
                        if(label=="WhatsApp")KeyboardType.Phone else KeyboardType.Uri) { input->
                        val links=d.look.links.filterNot { it.label==label } + Entry(input,label)
                        update(d.copy(look=d.look.copy(links=links)))
                    }
                }
                Text(tr(R.string.tw_only_in_the_full_vcard_export),style=font.titleMedium,fontWeight=FontWeight.Bold)
                CardInput(tr(R.string.tw_website),d.site,KeyboardType.Uri) { update(d.copy(site=it)) }
                CardInput(tr(R.string.tw_note),d.note,multiline=true) { update(d.copy(note=it)) }
                Text(tr(R.string.tw_saved_privately_on_this_phone_sharing),
                    style=font.bodySmall,color=colors.onSurfaceVariant)
                Button(onClick=m::saveDraft,enabled=!m.busy && validation==null,
                    modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) { Text(tr(R.string.tw_save_and_select_card)) }
                Spacer(Modifier.height(15.dp))
            }
        }
    }
}

@Composable
fun CardList(m: WaveModel) {
    val tr=uiWords()
    var removing by remember { mutableStateOf<PersonalCard?>(null) }
    fun back() { if (!m.busy) { m.bookOpen=false; m.error="" } }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(20.dp),verticalArrangement=Arrangement.spacedBy(13.dp)) {
            TextButton(onClick=::back,enabled=!m.busy) { Text(tr(R.string.tw_back_to_share)) }
            Text(tr(R.string.tw_my_cards),style=MaterialTheme.typography.displaySmall,fontWeight=FontWeight.Bold)
            Text(tr(R.string.tw_these_cards_live_on_this_phone))
            Button(onClick={ m.edit() },enabled=!m.busy,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) {
                Text(tr(R.string.tw_create_contact_card))
            }
            if (m.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (m.error.isNotBlank()) Text(tr.message(m.error),color=MaterialTheme.colorScheme.error)
            m.cards.forEach { person ->
                Surface(modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(26.dp),
                    color=MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(person.card.look.label.ifBlank { tr.message(person.card.look.style) }+if(m.chosenId==person.id)(" · "+tr(R.string.tw_selected)) else "",
                            style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.Bold)
                        ProfilePreview(person.card)
                        val details = (person.card.look.links+person.card.urls).joinToString("\n") { it.value }
                        if (details.isNotBlank()) Text(details,style=MaterialTheme.typography.bodyMedium)
                        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                            itemVerticalAlignment=Alignment.CenterVertically) {
                            FilledTonalButton(onClick={m.choose(person)},enabled=!m.busy) { Text(tr(R.string.tw_select)) }
                            TextButton(onClick={m.edit(person)},enabled=!m.busy) { Text(tr(R.string.tw_edit)) }
                            TextButton(onClick={removing=person},enabled=!m.busy) {
                                Text(tr(R.string.tw_delete),color=MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
    removing?.let { person ->
        AlertDialog(onDismissRequest={removing=null},title={ Text(tr(R.string.tw_delete_this_card)) },
            text={ Text(tr(R.string.tw_remove_1_s_from_twinwave_on,person.card.display)) },
            confirmButton={ TextButton(onClick={ removing=null; m.remove(person) }) { Text(tr(R.string.tw_delete)) } },
            dismissButton={ TextButton(onClick={removing=null}) { Text(tr(R.string.tw_cancel)) } })
    }
}

@Composable
fun ExchangeConsent(m: WaveModel) {
    val tr=uiWords()
    val card=m.exchangeCard
    if(card==null && m.files.isEmpty())return
    var custom by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf("") }
    var automatic by remember { mutableStateOf(true) }
    var direct by remember { mutableStateOf(false) }
    val verified=Exchange.pageUrl(page)
    fun close() { m.exchangeConsent=false }
    AlertDialog(onDismissRequest=::close,title={Text(if(card==null)tr(R.string.tw_share_by_tap) else tr(R.string.tw_exchange_contact))},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(card!=null){
                    ProfilePreview(card)
                    card.look.links.forEach { Text(it.value,style=MaterialTheme.typography.bodyMedium) }
                    Text(tr(R.string.tw_they_can_keep_your_card_and))
                } else {
                    m.files.forEach { Text(it.item.name,fontWeight=FontWeight.SemiBold) }
                    Text(tr(R.string.tw_only_these_files_will_be_shared))
                }
                AppOnlyChoice(direct){direct=it}
                if(!direct) {
                Text(tr(R.string.tw_the_link_lasts_3_minutes_both))
                if(!custom) Text(tr(R.string.tw_twinwave_publishes_or_reuses_a_blank))
                else {
                    OutlinedTextField(value=page,onValueChange={page=it},label={Text(tr(R.string.tw_your_https_page_url))},singleLine=true)
                    Text(tr(R.string.tw_host_the_0_14_exchange))
                }
                if(m.gallery && !custom) Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(checked=automatic,onCheckedChange={automatic=it})
                    Text(tr(R.string.tw_next_time_go_straight_to_ready))
                }
                TextButton(onClick={custom=!custom}) { Text(if(custom)tr(R.string.tw_use_here_now) else tr(R.string.tw_use_my_own_page)) }
                }
            }
        },confirmButton={
            Button(onClick={
                if(m.gallery && !direct)m.rememberGalleryPreference(automatic && !custom)
                m.prepareExchange(if(custom && !direct)verified else null,direct)
            },enabled=direct || !custom || verified!=null){Text(tr(R.string.tw_ready_to_tap))}
        },dismissButton={TextButton(onClick=::close){Text(tr(R.string.tw_cancel))}})
}
