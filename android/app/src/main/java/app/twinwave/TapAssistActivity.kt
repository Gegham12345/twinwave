package app.twinwave

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.ui.text.style.TextAlign
import app.twinwave.core.AssistWindow
import app.twinwave.core.Moment
import kotlinx.coroutines.delay
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Manual retry and short, post-delivery confirmation share the same activity.
 * The automatic path never presents an invitation or restarts NFC. */
class TapAssistActivity : ComponentActivity() {
    private val automatic get()=intent.hasExtra(AutoOpen.EXTRA)
    private var ticket:AutoOpen.Ticket?=null
    private val route by lazy { NfcRoute(this) }
    private var resumedForTap by mutableStateOf(false)
    private var preferred by mutableStateOf(false)
    private var link by mutableStateOf<String?>(null)
    private var hint by mutableStateOf("")

    override fun onResume() {
        super.onResume()
        if (automatic) {
            val t=ticket
            if (t==null || !AutoOpen.valid(this,t)) { finish();return }
            AutoOpen.appeared(this,t)
            return
        }
        val service=StandbyService.current
        if (service==null || !BackgroundMode.unlocked(this)) { finish();return }
        BackgroundMode.priority=true
        preferred=route.preferStandby()
        service.checkReady()
        resumedForTap=true
    }
    override fun onPause() {
        if (automatic) {
            AutoOpen.dismiss(this,ticket)
            if (!isFinishing) finish()
            super.onPause()
            return
        }
        resumedForTap=false
        link=null
        BackgroundMode.priority=false
        route.release()
        StandbyService.current?.onForegroundReleased()
        super.onPause()
    }
    private fun requestLink(create:Boolean) {
        link=StandbyService.current?.assist(create)
        hint=if (create && link==null) "Wait until the page is ready, then try again." else ""
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        if (automatic) {
            val t=AutoOpen.active
            if (t==null || t.id!=intent.getStringExtra(AutoOpen.EXTRA) || !AutoOpen.valid(this,t)) {
                finish();return
            }
            ticket=t
            setContent {
                val valid=AutoOpen.active===t && BackgroundMode.responsePending && BackgroundMode.enabled
                LaunchedEffect(valid) {
                    if (valid) delay(t.window.remaining(SystemClock.elapsedRealtime()))
                    finish()
                }
                if (valid) TwinTheme(this) {
                    BriefConfirmation(t) { finish() }
                }
            }
            return
        }
        setContent {
            val enabled=BackgroundMode.enabled
            val sent=BackgroundMode.responsePending
            val exchange=BackgroundMode.inFlight
            LaunchedEffect(resumedForTap,enabled,sent,exchange,BackgroundMode.linkVersion) {
                if (!enabled) finish()
                if (!resumedForTap || !enabled || sent || !exchange) link=null
                else requestLink(false)
            }
            TwinTheme(this) {
                val tr=uiWords()
                val colors=MaterialTheme.colorScheme
                Surface(modifier=Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(16.dp)) {
                        if(link==null)Portal(if(sent)Moment.SENT else if(exchange)Moment.READ else Moment.READY,Modifier.fillMaxWidth().height(150.dp))
                        Text(tr(R.string.tw_tap_assist),style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
                        Surface(shape=RoundedCornerShape(28.dp),color=colors.tertiaryContainer) {
                            Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text(tr.message(BackgroundMode.status),style=MaterialTheme.typography.titleMedium)
                                Text(tr.message(BackgroundMode.recent),style=MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (!sent) {
                            Text(if (preferred) tr(R.string.tw_keep_both_phones_unlocked_touch_the)
                                else tr(R.string.tw_nfc_priority_unavailable_use_the_qr))
                            val url=link
                            if (url!=null) key(url) {
                                val bitmap by produceState<ImageBitmap?>(null) {
                                    value=withContext(Dispatchers.Default) { qr(url) }
                                }
                                Text(tr(R.string.tw_no_banner_scan_with_the_other),fontWeight=FontWeight.SemiBold)
                                bitmap?.let { Image(it,tr(R.string.tw_private_exchange_qr_code),Modifier.sizeIn(maxWidth=310.dp).fillMaxWidth().aspectRatio(1f)) }
                                if (preferred) OutlinedButton(onClick={requestLink(false)}) { Text(tr(R.string.tw_retry_nfc_for_15_seconds)) }
                            } else {
                                Text(tr(R.string.tw_showing_a_code_starts_a_private))
                                Button(onClick={requestLink(true)},modifier=Modifier.fillMaxWidth()) { Text(tr(R.string.tw_show_qr_code)) }
                            }
                            if (hint.isNotEmpty()) Text(tr.message(hint),color=colors.error)
                        } else Text(tr(R.string.tw_the_card_was_delivered_you_can))
                        TextButton(onClick={finish()}) { Text(tr(R.string.tw_done)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BriefConfirmation(t:AutoOpen.Ticket,close:()->Unit) {
    val tr=uiWords()
    val colors=MaterialTheme.colorScheme
    val remaining=remember { t.window.remaining(SystemClock.elapsedRealtime()) }
    val progress=remember { Animatable(remaining.toFloat()/AssistWindow.LENGTH_MS) }
    if(LocalMotion.current) LaunchedEffect(t) { progress.animateTo(0f,tween(remaining.toInt(),easing=LinearEasing)) }
    Surface(Modifier.fillMaxSize(),color=colors.surface) {
        Box(Modifier.safeDrawingPadding().padding(24.dp),contentAlignment=Alignment.Center) {
            Column(modifier=Modifier.widthIn(max=380.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(18.dp)) {
                Text(tr(R.string.tw_twinwave_tap_assist),style=MaterialTheme.typography.titleMedium,color=colors.primary)
                Portal(Moment.SENT,Modifier.fillMaxWidth().height(195.dp))
                Text(tr(R.string.tw_card_opened),style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold,
                    textAlign=TextAlign.Center)
                Text(tr(R.string.tw_they_can_share_back_now_twinwave),
                    style=MaterialTheme.typography.bodyLarge,textAlign=TextAlign.Center,color=colors.onSurfaceVariant)
                if(LocalMotion.current) LinearProgressIndicator(progress={progress.value},modifier=Modifier.fillMaxWidth())
                FilledTonalButton(onClick=close,modifier=Modifier.fillMaxWidth()) { Text(tr(R.string.tw_close_now)) }
            }
        }
    }
}
