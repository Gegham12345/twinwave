package app.twinwave

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.twinwave.core.*

@Composable
internal fun ReceiveLinkSetup(owner:android.app.Activity) {
    val tr=uiWords()
    val colors=MaterialTheme.colorScheme
    val font=MaterialTheme.typography
    Surface(modifier=Modifier.fillMaxWidth(),color=colors.tertiaryContainer,shape=RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(start=16.dp,end=16.dp,top=14.dp,bottom=6.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(tr(R.string.tw_link_title),style=font.titleMedium,fontWeight=FontWeight.Bold)
            Text(tr(R.string.tw_link_setup),style=font.bodySmall)
            FilledTonalButton(onClick={
                val app="package:${owner.packageName}".toUri()
                runCatching { owner.startActivity(android.content.Intent(
                    android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,app)) }
                    .onFailure { runCatching { owner.startActivity(android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,app)) } }
            },modifier=Modifier.align(Alignment.End),
                colors=ButtonDefaults.filledTonalButtonColors(containerColor=colors.surface,contentColor=colors.onSurface)) {
                Text(tr(R.string.tw_link_settings))
            }
        }
    }
}

@Composable
internal fun AppOnlyChoice(checked:Boolean,change:(Boolean)->Unit) {
    val tr=uiWords()
    val color=MaterialTheme.colorScheme
    Surface(color=if(checked)color.secondaryContainer else color.surfaceContainerHigh,
        shape=RoundedCornerShape(20.dp),modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(tr(if(checked)R.string.tw_native_only else R.string.tw_route_auto),style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)
                Text(tr(if(checked)R.string.tw_native_only_tip else R.string.tw_native_auto_tip),style=MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick={change(!checked)},modifier=Modifier.widthIn(max=110.dp)) {
                Text(tr(if(checked)R.string.tw_auto_action else R.string.tw_only_action),
                    style=MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun ReceiptScreen(m:ReceiveModel,finish:()->Unit) {
    val ctx=LocalContext.current
    val tr=uiWords()
    val data=m.result
    val font=MaterialTheme.typography
    val colors=MaterialTheme.colorScheme
    val wide=Modifier.fillMaxWidth()
    val action=wide.heightIn(min=54.dp)
    val pending=m.replyState==ReplyState.OFFER
    val replying=m.replyState==ReplyState.SENDING
    fun leave() {
        if(pending)m.reply(null,finish) else finish()
    }
    BackHandler { if(!m.saving)leave() }
    val moment=when {
        m.failure!=0->Moment.IDLE
        replying->Moment.SENDING
        m.replyState==ReplyState.SENT->Moment.SENT
        data!=null->Moment.RETURNED
        m.glow!=null->Moment.SENDING
        else->Moment.READ
    }
    var previous by rememberSaveable {mutableStateOf(Moment.IDLE)}
    LaunchedEffect(moment) {
        if(moment!=previous)WaveStyle.play(ctx,WaveStyle.read(ctx),moment)
        previous=moment
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            EdgeWaves(moment)
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(22.dp,18.dp),
                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Row(wide,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Symbol(Glyph.MARK,tint=colors.primary,dp=28)
                    Text("Twinwave",style=font.titleLarge,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    if(m.awaiting || pending)Text("%d:%02d".format(m.seconds/60,m.seconds%60),style=font.titleSmall)
                }
                if(m.failure==0)Portal(moment,wide.height(if(data==null)210.dp else 126.dp),
                    data is Arrival.Files || m.total>0,data is Arrival.Text)
                Text(tr(when {
                    m.failure!=0 -> R.string.tw_native_stopped
                    data==null -> R.string.tw_receiving
                    m.replyState==ReplyState.SENT -> R.string.tw_native_exchanged
                    else -> R.string.tw_received
                }),style=font.headlineLarge,fontWeight=FontWeight.Bold)
                when(data) {
                    null->{
                        if(m.failure!=0)Text(tr(m.failure))
                        else if(m.total>0) {
                            LinearProgressIndicator(progress={m.progress.toFloat()/m.total},modifier=wide.height(8.dp))
                            Text(tr(R.string.tw_1_s_of_2_s,Formatter.formatFileSize(ctx,m.progress),Formatter.formatFileSize(ctx,m.total)))
                        } else {
                            Text(tr(R.string.tw_native_connecting))
                            if(LocalMotion.current)LinearProgressIndicator(wide)
                        }
                    }
                    is Arrival.Text->{
                        var copied by remember {mutableStateOf(false)}
                        Surface(wide,color=colors.secondaryContainer,shape=RoundedCornerShape(24.dp)) {
                            SelectionContainer {
                                Text(data.value,modifier=Modifier.heightIn(max=290.dp).verticalScroll(rememberScrollState()).padding(18.dp),
                                    style=font.bodyLarge)
                            }
                        }
                        Button(onClick={
                            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Twinwave",data.value))
                            copied=true
                        },modifier=action) {
                            Symbol(if(copied)Glyph.CHECK else Glyph.CLIPBOARD)
                            Spacer(Modifier.width(9.dp))
                            Text(tr(if(copied)R.string.tw_native_copied else R.string.tw_native_copy))
                        }
                        val link=remember(data){ data.value.trim().takeIf { it.length<=4096 && it.none { ch->ch.isWhitespace()||ch.isISOControl() } }
                            ?.let { runCatching {java.net.URI(it)}.getOrNull() }
                            ?.takeIf { it.scheme?.lowercase() in listOf("http","https") && it.host!=null && it.userInfo==null } }
                        if(link!=null)OutlinedButton(onClick={
                            runCatching {ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,link.toString().toUri()))}
                        },modifier=wide){ Text(tr(R.string.tw_open_the_link)) }
                    }
                    is Arrival.Files->{
                        Surface(wide,color=colors.surfaceContainerHigh,shape=RoundedCornerShape(24.dp)){
                            Column(Modifier.padding(17.dp)) {
                                Selection(data.batch)
                                data.batch.drop(1).forEach { Text(it.item.name,style=font.bodyMedium) }
                            }
                        }
                        Button(onClick={m.save(data.batch)},enabled=!m.saving && !m.saved,modifier=action) {
                            Text(tr(if(m.saved)R.string.tw_saved else if(m.saving)R.string.tw_loading else R.string.tw_native_save))
                        }
                        if(m.saved)Text(tr(R.string.tw_native_saved))
                        if(m.saveError)Text(tr(R.string.tw_native_save_failed),color=colors.error)
                    }
                    is Arrival.Contact->{
                        var error by remember { mutableStateOf(false) }
                        var choosing by remember { mutableStateOf(false) }
                        RisingContactCard(data.card)
                        m.automaticName?.let { name->
                            if(m.replyState==ReplyState.SENT || replying) {
                                Row(wide,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                    if(replying)CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
                                    else Symbol(Glyph.CHECK,tint=colors.primary,dp=20)
                                    Text(tr(if(replying)R.string.tw_one_tap_sending else R.string.tw_one_tap_sent,name),
                                        style=font.bodyMedium,color=colors.primary)
                                }
                            }
                        }
                        ContactActions(m.contactSave?.outcome) {
                            Button(onClick={error=!openContactEditor(ctx,data.card)},modifier=action,enabled=!replying) {
                                Text(tr(R.string.tw_save_in_contacts))
                            }
                        }
                        if(error)Text(tr(R.string.tw_native_contacts_error),color=colors.error)
                        if(pending && m.profiles.isNotEmpty()) {
                            FilledTonalButton(onClick={choosing=true},modifier=action){Text(tr(R.string.tw_native_return))}
                            if(choosing) {
                                var selected by remember { mutableStateOf(m.profiles.first()) }
                                val card=Exchange.publicCard(selected.card)
                                AlertDialog(onDismissRequest={choosing=false},title={Text(tr(R.string.tw_native_return))},
                                    text={
                                        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                                            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                                m.profiles.forEach { p->
                                                    FilterChip(p.id==selected.id,{selected=p},{Text(p.card.look.label.ifBlank {p.card.display})})
                                                }
                                            }
                                            ProfilePreview(card)
                                            Text(tr.preview(card),style=font.bodyMedium)
                                        }
                                    },confirmButton={Button(onClick={choosing=false;m.reply(selected)}) {Text(tr(R.string.tw_native_send))}},
                                    dismissButton={TextButton(onClick={choosing=false}){Text(tr(R.string.tw_cancel))}})
                            }
                        }
                        when(m.replyState) {
                            ReplyState.SENDING->if(m.automaticName==null)Text(tr(R.string.tw_sending))
                            ReplyState.FAILED->Text(tr(R.string.tw_native_reply_failed))
                            ReplyState.EXPIRED->Text(tr(R.string.tw_native_expired))
                            else->Unit
                        }
                    }
                }
                TextButton(onClick={leave()},enabled=!m.saving && !replying,modifier=wide) {
                    Text(tr(if(data==null && m.failure==0)R.string.tw_cancel else R.string.tw_done))
                }
            }
        }
    }
}
