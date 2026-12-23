package app.twinwave

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.twinwave.core.Exchange

// Read once from a foreground button press. Never follow a URI or read an attached Intent.
internal fun clipboardText(context:Context):String = runCatching {
    val clip=context.getSystemService(ClipboardManager::class.java)?.primaryClip
    clip?.takeIf { it.itemCount>0 }?.getItemAt(0)?.text?.toString().orEmpty()
}.getOrDefault("")

@Composable
internal fun ClipboardButton(m:WaveModel) {
    val context=LocalContext.current
    val tr=uiWords()
    val palette=MaterialTheme.colorScheme
    Surface(onClick={m.beginText(clipboardText(context))},modifier=Modifier.fillMaxWidth(),
        color=palette.primaryContainer,shape=RoundedCornerShape(22.dp)) {
        Row(Modifier.padding(horizontal=18.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Symbol(Glyph.CLIPBOARD,dp=24)
            Column(Modifier.weight(1f)) {
                Text(tr(R.string.tw_clipboard),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                Text(tr(R.string.tw_clipboard_sub),style=MaterialTheme.typography.bodyMedium)
            }
            Text("›",style=MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
internal fun ClipboardEditor(m:WaveModel,text:String) {
    val tr=uiWords()
    val palette=MaterialTheme.colorScheme
    val font=MaterialTheme.typography
    val wide=Modifier.fillMaxWidth()
    var custom by remember { mutableStateOf(false) }
    var direct by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf("") }
    val verified=Exchange.pageUrl(page)
    val valid=remember(text){ Exchange.validText(text) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(20.dp,14.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Row(wide,verticalAlignment=Alignment.CenterVertically) {
                Symbol(Glyph.CLIPBOARD,tint=palette.primary,dp=26)
                Spacer(Modifier.width(10.dp))
                Text(tr(R.string.tw_clipboard),Modifier.weight(1f),style=font.titleLarge,fontWeight=FontWeight.Bold)
                TextButton(onClick=m::closeText){Text(tr(R.string.tw_cancel))}
            }
            Text(tr(R.string.tw_share_text),style=font.headlineLarge,fontWeight=FontWeight.Bold)
            OutlinedTextField(value=text,onValueChange=m::updateText,modifier=wide,
                shape=RoundedCornerShape(22.dp),minLines=4,maxLines=8,
                placeholder={Text(tr(R.string.tw_paste_text))},
                isError=text.isNotBlank() && !valid,
                textStyle=font.bodyLarge.copy(textDirection=androidx.compose.ui.text.style.TextDirection.Content))
            if(m.error.isNotBlank() || (text.isNotBlank() && !valid))
                Text(if(m.error.isNotBlank())tr.message(m.error) else tr(R.string.tw_choose_a_shorter_message),
                    style=font.bodyMedium,color=palette.error)
            Text(tr(R.string.tw_clipboard_privacy),style=font.bodyMedium)
            AppOnlyChoice(direct){direct=it}
            if(custom && !direct) {
                OutlinedTextField(value=page,onValueChange={page=it},modifier=wide,
                    label={Text(tr(R.string.tw_your_https_page_url))},singleLine=true)
                Text(tr(R.string.tw_host_the_0_14_exchange),style=font.bodySmall)
            }
            Button(onClick={m.prepareExchange(if(custom && !direct)verified else null,direct)},
                enabled=valid && (direct || !custom || verified!=null),modifier=wide.heightIn(min=56.dp)) {
                Symbol(Glyph.MARK)
                Spacer(Modifier.width(10.dp))
                Text(tr(R.string.tw_ready_to_tap),style=font.titleMedium)
            }
            if(!direct) {
            Text(tr(R.string.tw_the_link_lasts_3_minutes_both),style=font.bodySmall,color=palette.onSurfaceVariant)
            if(!custom)Text(tr(R.string.tw_twinwave_publishes_or_reuses_a_blank),style=font.bodySmall,color=palette.onSurfaceVariant)
            TextButton(onClick={custom=!custom},modifier=wide) { Text(if(custom)tr(R.string.tw_use_here_now) else tr(R.string.tw_use_my_own_page)) }
            }
        }
    }
}
