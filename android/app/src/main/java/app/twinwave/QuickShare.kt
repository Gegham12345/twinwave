package app.twinwave

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import app.twinwave.core.*

object QuickShare {
    private const val GMS="com.google.android.gms"
    private const val NEARBY="com.google.android.gms.SHARE_NEARBY"
    private const val RECEIVE="com.google.android.gms.RECEIVE_NEARBY"

    @Suppress("DEPRECATION")
    private fun handlers(a:Activity,intent:Intent)=a.packageManager.queryIntentActivities(
        Intent(intent).setPackage(GMS),PackageManager.MATCH_DEFAULT_ONLY
    ).map { it.activityInfo }.filter { it.exported && it.enabled && it.packageName==GMS &&
        (it.permission.isNullOrEmpty() || a.checkSelfPermission(it.permission)==PackageManager.PERMISSION_GRANTED) }

    fun send(owner:Activity,files:List<Payload>):Boolean {
        if(files.isEmpty() || files.any { !it.file.isFile })return false
        return runCatching {
            val uris=ArrayList<Uri>()
            files.forEach { uris.add(FileProvider.getUriForFile(owner,owner.packageName+".files",it.file)) }
            val mime=QuickBatch.type(files.map { it.item })
            val send=Intent(if(uris.size>1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
                type=mime
                if(uris.size>1)putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris)
                else putExtra(Intent.EXTRA_STREAM,uris.first())
                clipData=ClipData.newUri(owner.contentResolver,Words(owner)(R.string.tw_twinwave_selection),uris.first()).also { clip->
                    uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            // Only hand off directly to a matching Google Quick Share handler.
            // The user still picks the peer inside Quick Share.
            val nearby=handlers(owner,Intent(NEARBY).setType("text/plain")).map { it.name }.toSet()
            val direct=handlers(owner,send).firstOrNull {
                it.name in nearby || it.name.contains(".nearby.sharing.",true) || it.name.contains("quickshare",true)
            }
            if(direct!=null){
                val target=Intent(send).setComponent(ComponentName(direct.packageName,direct.name))
                if(runCatching { owner.startActivity(target) }.isSuccess)return true
            }
            val chooser=Intent.createChooser(send,Words(owner)(R.string.tw_choose_quick_share)).apply {
                putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,arrayOf(ComponentName(owner,MainActivity::class.java)))
            }
            owner.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    fun receive(a:Activity):Boolean=runCatching {
        val intent=Intent(RECEIVE).setPackage(GMS).setType("*/*")
        if(handlers(a,intent).isEmpty())return false
        a.startActivity(intent)
        true
    }.getOrDefault(false)
}

class LegacyQuickReceiveActivity: QuickReceiveActivity()

open class QuickReceiveActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val valid=runCatching {
            val msg=IntentCompat.getParcelableArrayExtra(intent,NfcAdapter.EXTRA_NDEF_MESSAGES,NdefMessage::class.java)
                ?.singleOrNull() as? NdefMessage
            val record=msg?.records?.singleOrNull()
            val tag=IntentCompat.getParcelableExtra(intent,NfcAdapter.EXTRA_TAG,android.nfc.Tag::class.java)
            tag!=null && intent.action==NfcAdapter.ACTION_NDEF_DISCOVERED && intent.type==Type4Tag.QUICK_MIME &&
                record?.toMimeType()==Type4Tag.QUICK_MIME && record.payload.contentEquals(byteArrayOf(1)) &&
                BackgroundMode.unlocked(this)
        }.getOrDefault(false)
        if(!valid || QuickBatch.skipDevice(Build.MANUFACTURER,Build.MODEL)) { finish();return }
        TapService.pauseAfterQuick()
        if(QuickShare.receive(this)) { finish();return }
        setContent {
            TwinTheme(this) {
                val tr=uiWords()
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().padding(28.dp),verticalArrangement=Arrangement.spacedBy(16.dp,Alignment.CenterVertically)) {
                        Text(tr(R.string.tw_open_quick_share),style=MaterialTheme.typography.headlineMedium)
                        Text(tr(R.string.tw_if_your_phone_has_quick_share))
                        Text(tr(R.string.tw_if_quick_share_is_unavailable_ask))
                        Button(onClick={ finish() }){ Text(tr(R.string.tw_close)) }
                    }
                }
            }
        }
    }
}
