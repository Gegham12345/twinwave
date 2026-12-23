package app.twinwave

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.nfc.NfcAdapter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.Channel
import android.os.*
import app.twinwave.core.*
import kotlinx.coroutines.*
import java.util.UUID

// A swipe is a display preference. It must never launch or stop a service.
class StatusDismissed : BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        StandbyService.current?.dismissCard(intent.getStringExtra("run"))
    }
}

// UI, service state and APDUs all run on the main thread. Host and relay IO
// run in cancellable worker jobs. Restarts require a persisted user request.
class StandbyService : Service() {
    companion object {
        const val START = "app.twinwave.STANDBY"
        private const val STOP = "app.twinwave.STOP"
        private const val NEXT = "app.twinwave.NEXT"
        private const val ONGOING = 364
        var current: StandbyService? = null
            private set
    }
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private val uid = UUID.randomUUID().toString()
    private val statusCard=StatusCard(uid)
    private var gate: StandbyGate? = null
    private var page: ExchangePage.Verified? = null
    private var host: PageHost? = null
    private var worker: Job? = null
    private var refresh: Job? = null
    private var deadline: Job? = null
    private var live: Exchange? = null
    private var popup: AssistWindow? = null
    fun cancelPopup() {
        popup?.close()
        popup=null
        AutoOpen.dismiss(this)
    }
    private var ending = false
    private lateinit var choice: ApprovedCard
    private val mgr get() = getSystemService(NotificationManager::class.java)
    // Hold an ordinary same-app binding during standby so Android can create
    // the HCE component before a reader arrives. Only Android NFC handles APDUs.
    private var prebound=false
    private val nfcBinding=object:ServiceConnection {
        override fun onServiceConnected(name:ComponentName,binder:IBinder) = Unit
        override fun onServiceDisconnected(name:ComponentName) = Unit
        override fun onBindingDied(name:ComponentName) { releaseBinding() }
        override fun onNullBinding(name:ComponentName) { releaseBinding() }
    }
    private fun warmBinding() {
        if (prebound || ending) return
        val target=Intent(this,TapService::class.java).setAction(android.nfc.cardemulation.HostApduService.SERVICE_INTERFACE)
        prebound=runCatching { bindService(target,nfcBinding,Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!prebound) runCatching { unbindService(nfcBinding) }
    }
    private fun releaseBinding() {
        if (prebound) runCatching { unbindService(nfcBinding) }
        prebound=false
    }
    private val connectivity get()=getSystemService(ConnectivityManager::class.java)
    private val restored=Channel<Unit>(Channel.CONFLATED)
    private var online=false
    private var rebind=true
    private fun hasInternet():Boolean = runCatching {
        val caps=connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)==true &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
    }.getOrDefault(false)
    private val networkChange=object:ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network:Network, capabilities:NetworkCapabilities) = reconcile()
        override fun onLost(network:Network) = reconcile()
        private fun reconcile() {
            if (ending) return
            val available=hasInternet()
            if (online==available) return
            online=available
            if (!online) gate?.lock()
            else if (preparing) restored.trySend(Unit)
            checkReady()
        }
    }
    private var preparing = false
    private var qrRequested = false
    private val nfcChange = object: BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action==NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED ||
                    intent.action==NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED) {
                refreshCard()
                return
            }
            if (intent.action==Intent.ACTION_SCREEN_OFF) cancelPopup()
            if (intent.action==NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) rebind=true
            if (intent.action==Intent.ACTION_SCREEN_OFF || (intent.action==NfcAdapter.ACTION_ADAPTER_STATE_CHANGED &&
                    intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE,-1)!=NfcAdapter.STATE_ON)) gate?.lock()
            checkReady()
        }
    }
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START,null -> if (current==null && !ending) {
                val cause=if (intent==null) ResumePolicy.Event.PROCESS
                    else intent.getStringExtra("restore")?.let { ResumePolicy.Event.valueOf(it) }
                current=this
                try {
                    BackgroundMode.channels(this)
                    update("Checking NFC…")
                    val saved=BackgroundMode.load(this)
                    if (saved==null || !BackgroundMode.requested(this) ||
                            (cause!=null && !BackgroundMode.canRestore(this,cause))) {
                        end("Check the approved card and background settings.")
                        return START_NOT_STICKY
                    }
                    choice=saved
                    BackgroundMode.enabled=true
                    BackgroundMode.setRequested(this,true)
                    mgr.cancel(366)
                    warmBinding()
                    online=hasInternet()
                    runCatching { connectivity.registerDefaultNetworkCallback(networkChange,Handler(Looper.getMainLooper())) }
                    val filter=IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED).apply {
                        addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
                        addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
                        addAction(Intent.ACTION_SCREEN_OFF)
                        addAction(Intent.ACTION_SCREEN_ON)
                        addAction(Intent.ACTION_USER_PRESENT)
                    }
                    if (Build.VERSION.SDK_INT>=33) registerReceiver(nfcChange,filter,RECEIVER_NOT_EXPORTED)
                    else registerReceiver(nfcChange,filter)
                    checkReady()
                    // Some NFC broadcasts are sent from a privileged process. Also
                    // reconcile on unlock and periodically while the screen is on.
                    scope.launch {
                        while (isActive) {
                            delay(30000L)
                            if (BackgroundMode.unlocked(this@StandbyService)) checkReady()
                        }
                    }
                    BackgroundMode.tileChanged(this)
                } catch (_: Exception) {
                    end("Android could not start background exchange. Check NFC and app battery settings.")
                }
            }
            STOP -> if (intent.getStringExtra("uid")==uid) {
                BackgroundMode.setRequested(this,false)
                end()
            }
            NEXT -> if (intent.getStringExtra("uid")==uid) {
                if (intent.getStringExtra("transfer")==transferId) nextTap()
            }
        }
        if (current===this && !ending && BackgroundMode.requested(this)) return START_STICKY
        stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun validPage() = page?.let { it.refreshAt-System.currentTimeMillis() in 1L..83_000_000L }==true

    fun onForegroundReleased() {
        // Android clears the activity's priority as it pauses. Check the
        // surviving non-payment route again as soon as that transition settles.
        scope.launch {
            delay(180)
            if (!ending && !TapService.foreground && !BackgroundMode.priority) checkReady()
        }
    }

    fun checkReady() {
        if (ending || !::choice.isInitialized) return
        warmBinding()
        if (live!=null || gate?.busy==true) {
            // Keep routing alive for reader reconnects after an adapter restart.
            if (!BackgroundMode.responsePending && BackgroundMode.unlocked(this)) {
                if (rebind) rebind=!NfcRoute.standby(this,true)
                NfcRoute.checkStandby(this)
            }
            return
        }
        BackgroundMode.ready=false
        if (!BackgroundMode.unlocked(this)) {
            gate?.lock()
            BackgroundMode.detail="New taps require an awake, unlocked phone."
            update("Unlock your phone to share")
            return
        }
        online=hasInternet()
        if (rebind) rebind=!NfcRoute.standby(this,true)
        val route=NfcRoute.checkStandby(this)
        if (route==NfcRoute.State.OFF || route==NfcRoute.State.FAILED) rebind=true
        BackgroundMode.detail=when (route) {
            NfcRoute.State.OFF -> "NFC is off. Twinwave will check again automatically."
            NfcRoute.State.FAILED -> "Could not register the NFC link. Toggle NFC or use QR."
            NfcRoute.State.CHECK_PRIORITY -> "Android may route taps to another app. Try Tap assist."
            NfcRoute.State.READY -> "NFC link registered with Android."
        }
        if (!online) {
            update("Waiting for internet · Sharing paused")
            return
        }
        if (preparing) return
        gate?.prewarm()
        if (!validPage() || gate==null) { prepare();return }
        when (route) {
            NfcRoute.State.OFF -> update("NFC off · Turn it on or use QR")
            NfcRoute.State.FAILED -> update("NFC unavailable · Retrying automatically")
            NfcRoute.State.CHECK_PRIORITY -> update("Check NFC priority · Try Tap assist")
            NfcRoute.State.READY -> {
                BackgroundMode.ready=true
                update("Ready to tap while unlocked · Auto assist on")
            }
        }
    }

    // Called from the approval dialog on the same main thread as the HCE service.
    fun switchProfile(next:ApprovedCard):Boolean {
        if(ending || live!=null || gate?.busy==true || !BackgroundMode.unlocked(this)) return false
        worker?.cancel()
        host?.close()
        gate?.close()
        gate=null
        preparing=false
        cancelPopup()
        BackgroundMode.approve(this,next)
        BackgroundMode.setRequested(this,true)
        BackgroundMode.problem=""
        BackgroundMode.recent="Profile switched"
        choice=next
        prepare()
        return true
    }

    private fun prepare() {
        if (ending || preparing || live!=null || gate?.busy==true) return
        preparing=true
        BackgroundMode.ready=false
        update("Preparing the exchange page…")
        refresh?.cancel()
        gate?.close()
        gate=null
        page=null
        host?.close()
        val publisher=PageHost()
        host=publisher
        worker=scope.launch {
            var backoff=15000L
            while (isActive && !ending) {
                try {
                    val ready = withContext(Dispatchers.IO) {
                        ExchangePage.prepare(this@StandbyService,publisher,choice.page)
                    }
                    if (ending) return@launch
                    page=ready
                    gate=StandbyGate(choice.card,ready.url,factory={ c,p,t ->
                        Exchange.staged(c,p,t).sender(isPixelPhone())
                    }) { swap ->
                        // Return the last APDU to Android before doing any UI, haptic or relay work.
                        val fromQr=qrRequested
                        scope.launch startTransfer@{
                            if (gate?.owns(swap)!=true || ending) return@startTransfer
                            if (live!=null && live!==swap) {
                                cancelPopup()
                                live=null
                                deadline?.cancel()
                                worker?.cancel()
                                BackgroundMode.inFlight=false
                                BackgroundMode.responsePending=false
                            }
                            delay(350L)
                            begin(swap,fromQr)
                        }
                    }.apply { prewarm() }
                    preparing=false
                    checkReady()
                    refresh=scope.launch {
                        delay((ready.refreshAt-System.currentTimeMillis()-240000L).coerceAtLeast(30000L))
                        if (live==null && gate?.busy!=true) prepare()
                    }
                    return@launch
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    if (ending) return@launch
                    update("Page unavailable · Retrying automatically")
                    withTimeoutOrNull(backoff) { restored.receive() }
                    backoff=(backoff*2).coerceAtMost(15*60000L)
                }
            }
        }
    }
    fun respond(apdu: ByteArray): ByteArray {
        // Check the real lock state on every command, irrespective of the status card.
        val select=Type4Tag.selectsApplication(apdu)
        val allowed=!ending && online && validPage() && BackgroundMode.unlocked(this)
        val result=gate?.respond(apdu,allowed) ?: return byteArrayOf(0x69,0x85.toByte())
        if (select && result.firstOrNull()==0x90.toByte()) {
            val currentGate=gate
            scope.launch {
                if (currentGate!==gate || ending) return@launch
                BackgroundMode.recent=if (gate?.busy==true) "NFC reconnected" else "NFC detected · Reading link"
                delay(500)
                if (currentGate===gate && !ending) currentGate?.prewarm()
            }
        }
        return result
    }
    fun disconnected() { gate?.disconnected() }
    fun assist(showQr:Boolean):String? {
        if (ending || !online || !validPage()) return null
        qrRequested=showQr
        return try {
            gate?.assist(BackgroundMode.unlocked(this),showQr)
        } finally { qrRequested=false }
    }
    private var transferId = ""
    private fun begin(x: Exchange, fromQr:Boolean) {
        if (ending || gate?.owns(x)!=true) return
        if (!BackgroundMode.unlocked(this)) {
            gate?.finish(x)
            checkReady()
            return
        }
        cancelPopup()
        live=x
        BackgroundMode.linkVersion++
        BackgroundMode.inFlight=true
        BackgroundMode.ready=false
        BackgroundMode.responsePending=false
        BackgroundMode.recent=if (fromQr) "QR created" else "NFC link read · Awaiting delivery"
        transferId=UUID.randomUUID().toString()
        update(if (fromQr) "Scan the QR code to exchange" else "Link read · Open the link on their phone")
        val style=WaveStyle.read(this)
        x.presentation(style.glow)
        if (!fromQr) WaveStyle.play(this,style,Moment.READ)
        if (!fromQr) scope.launch {
            delay(5000)
            if (live===x && !BackgroundMode.responsePending) update("No banner? Separate the phones and tap again")
            delay(10000)
            if (live===x && !BackgroundMode.responsePending) update("Tap again for a fresh link or use QR")
        }
        val stored=java.util.concurrent.atomic.AtomicBoolean()
        val saveGrant=ContactAuto.capture(this,!fromQr)
        if(!fromQr && BackgroundMode.oneTap(this)) x.enableTapReturn()
        x.confirmReplies(BackgroundMode.inbox(this)) { saved ->
            stored.set(true)
            scope.launch {
                BackgroundMode.recent="Contact received"
                // A late reply has its own review screen. The short "sent"
                // ticket may have expired or been dismissed by this point.
                val currentTap=live===x && !ending && gate?.owns(x)==true && !fromQr
                if(currentTap)ContactAuto.received(this@StandbyService,saved.card,saveGrant,x.nativePeer,saved.id)
                if(currentTap && x.nativePeer) cancelPopup()
                ReplyReview.arrived(this@StandbyService,saved.id,x.nativePeer,currentTap)
                runCatching { WaveStyle.play(this@StandbyService,WaveStyle.read(this@StandbyService),Moment.RETURNED) }
            }
        }
        deadline=scope.launch {
            delay((x.expiresAt-System.currentTimeMillis()).coerceIn(1L,Exchange.SECONDS*1000L))
            finish(x,if(stored.get())"Contact received" else "Exchange timed out")
        }
        val publisher=host ?: return
        val site=page ?: return
        val automatic=AssistWindow(AutoOpen.enabled(this) && site.template=="exchange.html",!fromQr,
            BackgroundMode.priority || (TapService.foreground && TapService.manual))
        popup=automatic
        if (AutoOpen.enabled(this) && site.template!="exchange.html")
            BackgroundMode.detail="Update your hosted exchange.html to enable automatic Tap assist."
        worker=scope.launch {
            var delivered=false
            try {
                val reply=withContext(Dispatchers.IO) {
                    // The invitation has no contact data. Recheck the page before sending.
                    publisher.verify(site.url,assets.open(site.template).use { it.readBytes() },
                        x.readerUrl.substringBefore('#').substringAfter("?tap="))
                    val sent:()->Unit = {
                        scope.launch {
                            if (live===x && !ending && gate?.owns(x)==true) {
                                delivered=true
                                WaveStyle.play(this@StandbyService,WaveStyle.read(this@StandbyService),Moment.SENT)
                                gate?.delivered(x)
                                BackgroundMode.responsePending=true
                                BackgroundMode.recent="Card delivered · Waiting for a reply"
                                update("Your card was sent · Waiting for a reply")
                            }
                        }
                    }
                    if (!automatic.requested) x.run(sent)
                    else x.runWithAssist(sent) {
                        scope.launch receipt@{
                            if (ending || live!==x || gate?.owns(x)!=true || popup!==automatic) return@receipt
                            if (automatic.show(SystemClock.elapsedRealtime(),true,
                                    BackgroundMode.responsePending,BackgroundMode.unlocked(this@StandbyService),
                                    AutoOpen.enabled(this@StandbyService),
                                    BackgroundMode.priority || (TapService.foreground && TapService.manual))) {
                                AutoOpen.present(this@StandbyService,scope,transferId,automatic)
                            }
                        }
                    }
                }
                if (live!==x || ending || gate?.owns(x)!=true) return@launch
                cancelPopup()
                finish(x,if(reply!=null)"Contact received" else "They kept your card")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                finish(x, if (e is UnsupportedPhone) "Declined or unsupported · Nothing shared" else if (delivered) "No reply saved" else "Exchange interrupted")
            }
        }
    }
    fun nextTap() {
        live?.let { finish(it,"Previous link closed") }
    }

    private fun finish(x: Exchange, text: String) {
        if (live!==x || ending || gate?.owns(x)!=true) return
        cancelPopup()
        live=null
        deadline?.cancel()
        gate?.finish(x)
        worker?.cancel()
        BackgroundMode.inFlight=false
        BackgroundMode.responsePending=false
        BackgroundMode.recent=text
        if ((page?.refreshAt ?: 0L)-System.currentTimeMillis()<=240000L) prepare()
        else checkReady()
    }

    private fun activity(target: Class<*>, code: Int): PendingIntent = PendingIntent.getActivity(
        this,code,Intent(this,target).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun action(cmd:String,label:String,id:Int):Notification.Action {
        val intent=Intent(this,StandbyService::class.java).setAction(cmd).putExtra("uid",uid)
            .putExtra("transfer",transferId)
        val tap=PendingIntent.getService(this,id,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(null,label,tap).build()
    }
    fun dismissCard(runId:String?) {
        statusCard.swipe(runId)
        BackgroundMode.statusDismissed=statusCard.dismissed
    }

    fun refreshCard() {
        if (!ending && current===this && BackgroundMode.status.isNotBlank()) update(BackgroundMode.status)
    }

    private fun update(text:String) {
        if (ending) return
        val changed=text!=BackgroundMode.status
        val localized=Words(this).message(text)
        val post=statusCard.decide(localized,BackgroundMode.refreshAlerts(this).status)
        BackgroundMode.statusDismissed=statusCard.dismissed
        // In-app status and the Quick Settings tile are independent of Android
        // notification display, including when all notifications are denied.
        BackgroundMode.status=text
        if (changed && post!=StatusCard.Post.START_FOREGROUND) BackgroundMode.tileChanged(this)
        if (post==StatusCard.Post.NONE) return
        val b=Notification.Builder(this,BackgroundMode.CHANNEL)
            .setSmallIcon(R.drawable.tap_icon).setContentTitle(Words(this)(R.string.tw_twinwave_background_exchange))
            .setContentText(localized).setStyle(Notification.BigTextStyle().bigText(localized))
            .setContentIntent(activity(MainActivity::class.java,10)).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true).setOngoing(true).setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (!BackgroundMode.responsePending)
            b.addAction(Notification.Action.Builder(null,Words(this)(R.string.tw_tap_assist),activity(TapAssistActivity::class.java,14)).build())
        if (live!=null) b.addAction(action(NEXT,Words(this)(R.string.tw_next_tap),12))
        else {
            val settings=PendingIntent.getActivity(this,16,
                BackgroundMode.channelSettings(this,BackgroundMode.CHANNEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null,Words(this)(R.string.tw_hide_card),settings).build())
        }
        val swipe=PendingIntent.getBroadcast(this,15,
            Intent(this,StatusDismissed::class.java).setAction("app.twinwave.DISMISS.$uid").putExtra("run",uid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        b.addAction(action(STOP,Words(this)(R.string.tw_stop),11)).setDeleteIntent(swipe)
        if (post==StatusCard.Post.START_FOREGROUND) {
            // Android requires a valid notification even with a blocked channel.
            startForeground(ONGOING,b.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else runCatching { mgr.notify(ONGOING,b.build()) }
    }

    fun end(error:String="") {
        if (ending) return
        ending=true
        if (current === this) {
            cancelPopup()
            current=null
            gate?.close()
            live=null
            gate=null
            scope.cancel()
            host?.close()
            NfcRoute.standby(this,false)
            BackgroundMode.ready=false
            BackgroundMode.detail=""
            BackgroundMode.inFlight=false
            BackgroundMode.responsePending=false
            BackgroundMode.enabled=false
            BackgroundMode.statusDismissed=false
            BackgroundMode.status=""
            BackgroundMode.problem=error
            BackgroundMode.tileChanged(this)
        }
        releaseBinding()
        runCatching { unregisterReceiver(nfcChange) }
        runCatching { connectivity.unregisterNetworkCallback(networkChange) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() { end();super.onDestroy() }
}
