package app.twinwave

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.twinwave.core.Moment
import app.twinwave.core.ReplyPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The service may finish before Android launches an activity. Only the local
 * inbox UUID crosses this boundary. The contact is reloaded from private storage. */
internal object ReplyReview {
    const val EXTRA="app.twinwave.INBOX_ITEM"
    private var pending:String?=null

    private fun review(c:Context,id:String)=Intent(c,ReplyActivity::class.java)
        .putExtra(EXTRA,id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)

    fun arrived(context:Context,id:String,native:Boolean,nfc:Boolean) {
        val c=context.applicationContext
        BackgroundMode.inboxVersion++
        pending=id
        val foreground=BackgroundMode.priority || (TapService.foreground && !TapService.manual)
        val launch=ReplyPolicy.shouldOpen(native,nfc,BackgroundMode.unlocked(c),foreground,
            AutoOpen.enabled(c),Settings.canDrawOverlays(c),
            NativeDispatch.receiving || (TapService.foreground && TapService.manual))
        val requested=launch && runCatching {
            c.startActivity(review(c,id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        // Android can suppress background launches without throwing. A private
        // alert still leads to the exact card when the screen wasn't displayed.
        Handler(Looper.getMainLooper()).postDelayed({
            if(pending==id)runCatching { alert(c,id,native) }
        },if(requested)1200L else 0L)
    }

    private fun alert(c:Context,id:String,native:Boolean) {
        val words=Words(c)
        if (!BackgroundMode.refreshAlerts(c).replies) {
            if(BackgroundMode.unlocked(c)) Toast.makeText(c,
                words(R.string.tw_contact_received)+" · "+words(R.string.tw_contact_inbox),
                Toast.LENGTH_LONG).show()
            return
        }
        val target=if(native)review(c,id) else Intent(c,InboxActivity::class.java)
        val action=PendingIntent.getActivity(c,13,target,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n=Notification.Builder(c,BackgroundMode.REPLIES)
            .setContentTitle(words(R.string.tw_new_contact_received))
            .setContentText(words(if(ContactAuto.result(c,id)==null)R.string.tw_review_and_save_in_contacts else R.string.tw_contact_inbox))
            .setSmallIcon(R.drawable.tap_icon).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(action).setAutoCancel(true).build()
        c.getSystemService(NotificationManager::class.java).notify(BackgroundMode.INBOX_ID,n)
    }
    fun seen(c:Context,id:String?=null) {
        if(id!=null && pending!=null && pending!=id)return
        pending=null
        c.getSystemService(NotificationManager::class.java).cancel(BackgroundMode.INBOX_ID)
    }
}

/** A returned card remains on screen until the user leaves. It is independent
 * of Tap assist's five-second delivery confirmation. */
class ReplyActivity:ComponentActivity() {
    private var itemId by mutableStateOf<String?>(null)
    private var resumed by mutableStateOf(false)
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        itemId=intent.getStringExtra(ReplyReview.EXTRA)
    }
    override fun onResume() {
        super.onResume()
        if(!BackgroundMode.unlocked(this)) { finish();return }
        resumed=true
    }
    override fun onPause() { resumed=false;super.onPause() }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        itemId=intent.getStringExtra(ReplyReview.EXTRA)
        setContent {
            TwinTheme(this) {
                Surface(Modifier.fillMaxSize()) {
                    val id=itemId
                    if(id==null) { LaunchedEffect(Unit){finish()} }
                    else key(id) { Review(id) }
                }
            }
        }
    }

    @Composable
    private fun Review(id:String) {
        val tr=uiWords()
        val font=MaterialTheme.typography
        val colors=MaterialTheme.colorScheme
        val box=remember {BackgroundMode.inbox(this)}
        val person by produceState<app.twinwave.core.PersonalCard?>(null,id) {
            value=withContext(Dispatchers.IO) { box.find(id) }
            if(value==null)finish()
        }
        val contact=person ?: return
        LaunchedEffect(id,resumed) {
            if(resumed && BackgroundMode.unlocked(this@ReplyActivity)) {
                withFrameNanos { }
                if(!resumed || !BackgroundMode.unlocked(this@ReplyActivity))return@LaunchedEffect
                BackgroundMode.reviewedOne(this@ReplyActivity,id)
                ReplyReview.seen(this@ReplyActivity,id)
            }
        }
        val wide=Modifier.fillMaxWidth()
        var error by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize()) {
            EdgeWaves(Moment.RETURNED)
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(22.dp,18.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Row(wide,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Symbol(Glyph.MARK,tint=colors.primary,dp=28)
                    Text("Twinwave",style=font.titleLarge,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TextButton(onClick={finish()}) { Text(tr(R.string.tw_done)) }
                }
                Portal(Moment.RETURNED,wide.height(136.dp))
                Text(tr(R.string.tw_contact_received),style=font.headlineLarge,fontWeight=FontWeight.Bold)
                RisingContactCard(contact.card)
                ContactActions(ContactAuto.result(this@ReplyActivity,id)) {
                    Button(onClick={error=!openContactEditor(this@ReplyActivity,contact.card)},modifier=wide.heightIn(min=54.dp)) {
                        Text(tr(R.string.tw_save_in_contacts))
                    }
                }
                if(error)Text(tr(R.string.tw_native_contacts_error),color=colors.error)
                OutlinedButton(onClick={
                    startActivity(Intent(this@ReplyActivity,InboxActivity::class.java))
                    finish()
                },modifier=wide.heightIn(min=50.dp)) { Text(tr(R.string.tw_contact_inbox)) }
            }
        }
    }
}
