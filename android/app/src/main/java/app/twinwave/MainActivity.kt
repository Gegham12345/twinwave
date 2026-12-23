package app.twinwave

import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import app.twinwave.core.Exchange
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.activity.viewModels
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity

class MainActivity : ComponentActivity() {
    private val model by viewModels<WaveModel>()
    private val route by lazy { NfcRoute(this) }
    private val appReader by lazy { NativeNfc(this) }
    internal fun readyForAppTap()=TapService.foreground && model.phase==Phase.IDLE &&
        model.files.isEmpty() && model.textDraft==null && model.draft==null && !model.styling &&
        !model.bookOpen && !model.busy && !model.exchangeConsent && model.account.isEmpty() &&
        model.authAction==null && !BackgroundMode.setupOpen && !BackgroundMode.priority && !BackgroundMode.inFlight
    private fun bothWays():Boolean=readyForAppTap() && !model.manual && BackgroundMode.enabled &&
        BackgroundMode.oneTap(this)
    private fun applyRoute() {
        if(!TapService.foreground)return
        val tag=model.tag
        if(bothWays()) {
            // Retain normal polling alongside the approved background card.
            route.preferStandby(keepPolling=true)
            model.listening=appReader.bothWays() || model.linksEnabled
            return
        }
        model.listening=readyForAppTap() && appReader.start()
        if(model.listening)return
        appReader.stop()
        if(tag!=null)model.nfcAvailable=route.arm(tag)
        else if(!model.manual && BackgroundMode.enabled)route.preferStandby()
    }
    private val taps by lazy { BackTap(this) {
        if (model.gesture) model.onBackTap()
    } }
    private var pendingReceive = false
    private val local = registerForActivityResult(RequestPermission()) { ok ->
        if (ok) model.start(pendingReceive)
        else model.error = "Allow local network access or use the share sheet."
    }
    private val photo = registerForActivityResult(PickMultipleVisualMedia(Exchange.MAX_FILES)) {
        if(it.isNotEmpty()) model.pickMany(it)
    }
    private val file = registerForActivityResult(OpenDocument()) { it?.let(model::pick) }
    private val export = registerForActivityResult(CreateDocument("*/*")) { it?.let(model::export) }
    private val oauth = registerForActivityResult(StartIntentSenderForResult()) { result ->
        runCatching {
            finishAuth(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(result.data))
        }.onFailure { failAuth() }
    }
    private fun failAuth() {
        model.authAction = null
        model.error = "Google authorization incomplete. Check consent, app ID, SHA-1 and test account."
    }
    private fun finishAuth(result: AuthorizationResult) {
        val action = model.authAction ?: return
        model.authAction = null
        val token = result.accessToken
        if (token.isNullOrBlank()) failAuth() else model.authorized(action,token)
    }
    private fun authorize(action: GoogleAction) {
        if (model.authAction != null || model.busy) return
        model.authAction = action
        val request = AuthorizationRequest.builder().setRequestedScopes(Google.scopes(action)).build()
        Identity.getAuthorizationClient(this).authorize(request)
            .addOnSuccessListener { result ->
                runCatching {
                    if (result.hasResolution()) oauth.launch(IntentSenderRequest.Builder(result.pendingIntent!!).build())
                    else finishAuth(result)
                }.onFailure { failAuth() }
            }.addOnFailureListener { failAuth() }
    }
    private fun open(receive: Boolean) {
        pendingReceive = receive
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
            local.launch(permission)
        else model.start(receive)
    }
    private fun receiveShare(input:Intent) {
        if(input.action!=Intent.ACTION_SEND && input.action!=Intent.ACTION_SEND_MULTIPLE)return
        // Avoid replay from the recent-apps list or a subsequent configuration change.
        setIntent(Intent(this,MainActivity::class.java))
        runCatching {
            val streams=when(input.action) {
                Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(input,Intent.EXTRA_STREAM,Uri::class.java))
                else -> IntentCompat.getParcelableArrayListExtra(input,Intent.EXTRA_STREAM,Uri::class.java).orEmpty()
            }
            val uris=if(streams.isNotEmpty())streams else input.clipData?.let { clip ->
                require(clip.itemCount<=Exchange.MAX_FILES)
                (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
            }.orEmpty()
            require(uris.size<=Exchange.MAX_FILES)
            for(uri in uris){
                require(uri.scheme=="content" && uri.authority?.substringAfterLast('@')!=packageName+".files")
                require(checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED)
            }
            // An attachment wins over a caption. Never read the system clipboard on app launch.
            val text=if(uris.isEmpty() && input.type?.startsWith("text/",ignoreCase=true)==true)
                (input.getCharSequenceExtra(Intent.EXTRA_TEXT)
                    ?: input.clipData?.takeIf { it.itemCount==1 }?.getItemAt(0)?.text)?.toString() else null
            require(uris.isNotEmpty() || !text.isNullOrBlank())
            model.pickMany(uris.distinct(),true,input.type,text)
        }.onFailure { model.error="Can’t open that share. Pick up to 20 readable items from Photos or Files." }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveShare(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingReceive = savedInstanceState?.getBoolean("receive") ?: false
        BackgroundMode.channels(this)
        route.cleanupStale()
        if(savedInstanceState==null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY==0)
            receiveShare(intent)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val tag = model.tag
            DisposableEffect(model.manual) {
                TapService.manual=model.manual
                onDispose { TapService.manual=false }
            }
            val automatic=BackgroundMode.enabled && !model.manual && tag==null
            DisposableEffect(tag,automatic,readyForAppTap(),BackgroundMode.configVersion) {
                applyRoute()
                onDispose { appReader.stop();route.release() }
            }
            WaveHome(this, model, ::authorize, ::open, { photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) },
                { file.launch(arrayOf("*/*")) }, { model.selected?.let { export.launch(it.item.name) } },
                { active ->
                    if (active) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }, { on -> model.gesture = on; if (on) taps.start() else taps.stop() })
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("receive",pendingReceive)
        super.onSaveInstanceState(outState)
    }
    override fun onResume() {
        super.onResume()
        model.linksEnabled=runCatching {
            val state=getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java)
                ?.getDomainVerificationUserState(packageName)
            val value=state?.hostToStateMap?.get(app.twinwave.core.TapLinks.DOMAIN)
            state?.isLinkHandlingAllowed==true && (value==android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                value==android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_VERIFIED)
        }.getOrDefault(false)
        TapService.manual=model.manual
        TapService.foreground = true
        BackgroundMode.inboxVersion++
        if(Build.VERSION.SDK_INT>=36) {
            model.blockedNfcLaunch=runCatching {
                android.nfc.NfcAdapter.getDefaultAdapter(this)?.isTagIntentAllowed==false
            }.getOrDefault(false)
        }
        BackgroundMode.refreshAlerts(this)
        StandbyService.current?.refreshCard()
        applyRoute()
        if (model.gesture) taps.start()
    }
    override fun onPause() {
        taps.stop()
        model.listening=false
        appReader.stop()
        TapService.foreground = false
        route.release()
        StandbyService.current?.onForegroundReleased()
        super.onPause()
    }
    override fun onStop() {
        // An acknowledged app-to-app NFC contact is already delivered. Let
        // just its bounded reply wait survive Home. Back still cancels it.
        if (!isChangingConfigurations && model.session && (isFinishing || !model.awaitingNativeReturn))
            model.cancelSession()
        super.onStop()
    }
}
