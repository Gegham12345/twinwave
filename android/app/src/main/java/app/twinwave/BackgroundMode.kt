package app.twinwave

import android.app.*
import android.content.*
import android.graphics.drawable.Icon
import android.nfc.NfcAdapter
import android.os.Build
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.compose.runtime.*
import androidx.core.content.edit
import app.twinwave.core.*
import java.io.File

data class ApprovedCard(val card: Card, val source: String?, val page: String?, val resume:Boolean=true)

class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> ResumePolicy.Event.BOOT
            Intent.ACTION_MY_PACKAGE_REPLACED -> ResumePolicy.Event.UPDATE
            else -> return
        }
        BackgroundMode.restore(context,event)
    }
}

object BackgroundMode {
    const val CHANNEL = "tap_status"
    const val REPLIES = "tap_replies"
    const val INBOX_ID = 365
    var status by mutableStateOf("")
    var problem by mutableStateOf("")
    var detail by mutableStateOf("")
    var priority by mutableStateOf(false)
    var linkVersion by mutableIntStateOf(0)
    var inFlight by mutableStateOf(false)
    var responsePending by mutableStateOf(false)
    var ready by mutableStateOf(false)
    var recent by mutableStateOf("No NFC read yet")
    var configVersion by mutableIntStateOf(0)
    var inboxVersion by mutableIntStateOf(0)
    var setupOpen by mutableStateOf(false)
    var enabled by mutableStateOf(false)
    var alerts by mutableStateOf(AlertChoices(false,false,false))
        private set
    var statusDismissed by mutableStateOf(false)

    fun inbox(c: Context) = PersonalCards(File(c.noBackupFilesDir,"background-inbox"))
    private fun inboxPrefs(c:Context)=c.getSharedPreferences("reply-review",Context.MODE_PRIVATE)
    // The inbox files are authoritative, including replies from earlier installations.
    // Keep names, phone numbers and email addresses out of preferences and alerts.
    fun unseenReplies(c:Context):Int {
        val seen=inboxPrefs(c).getStringSet("seen",emptySet()).orEmpty()
        return inbox(c).all().count { it.id !in seen }
    }
    fun reviewed(c:Context,visible:List<PersonalCard>) {
        val ids=visible.map { it.id }.toSet()
        inboxPrefs(c).edit { putStringSet("seen",ids) }
    }
    fun reviewedOne(c:Context,id:String) {
        val p=inboxPrefs(c)
        val seen=p.getStringSet("seen",emptySet()).orEmpty()
        if(id !in seen) {
            p.edit { putStringSet("seen",seen+id) }
            inboxVersion++
        }
    }
    private fun prefs(c: Context) = c.getSharedPreferences("approved-card",Context.MODE_PRIVATE)
    // approve() clears these preferences when the background card is replaced.
    fun oneTapApproval(c:Context):String? =
        if(enabled && requested(c))prefs(c).getString("one-tap",null) else null
    fun oneTap(c:Context)=oneTapApproval(c)!=null
    fun setOneTap(c:Context,on:Boolean,reviewed:ApprovedCard) {
        if(on && (!enabled || !requested(c) || reviewed!=load(c)))return
        prefs(c).edit {
            if(on)putString("one-tap",java.util.UUID.randomUUID().toString())
            else remove("one-tap")
        }
        configVersion++
    }
    fun source(c: Context, @Suppress("UNUSED_PARAMETER") version:Int=configVersion)=prefs(c).getString("source",null)
    fun load(c: Context): ApprovedCard? = runCatching {
        val p = prefs(c)
        val encoded = p.getString("card",null) ?: return null
        val page = p.getString("page",null)
        if (page != null) require(Exchange.pageUrl(page)==page)
        ApprovedCard(Exchange.publicCard(VCard.decode(encoded)),p.getString("source",null),page,p.getBoolean("restart",true))
    }.getOrNull()

    fun approve(c: Context, profile: ApprovedCard) {
        val limited = Exchange.publicCard(profile.card)
        prefs(c).edit {
            clear()
            putString("card",VCard.encode(limited))
            putString("source",profile.source)
            putString("page",profile.page)
            putBoolean("restart",profile.resume)
        }
        configVersion++
    }
    fun invalidate(c: Context, source: String) {
        if (prefs(c).getString("source",null)==source) {
            forget(c)
            problem = "Your background card changed. Review it before enabling background exchange again."
        }
    }
    fun forget(c: Context) {
        stop(c)
        AutoOpen.set(c,false)
        prefs(c).edit { clear() }
        configVersion++
        problem = ""
    }
    fun channels(c: Context) {
        val mgr=c.getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(NotificationChannel(CHANNEL,Words(c)(R.string.tw_background_exchange),NotificationManager.IMPORTANCE_LOW).apply {
            description=Words(c)(R.string.tw_ongoing_sharing_status_and_shortcuts_turning)
            setShowBadge(false)
        })
        mgr.createNotificationChannel(NotificationChannel(REPLIES,Words(c)(R.string.tw_contact_replies),NotificationManager.IMPORTANCE_DEFAULT))
    }
    fun refreshAlerts(c:Context):AlertChoices {
        val mgr=c.getSystemService(NotificationManager::class.java)
        val result=AlertChoices(mgr.areNotificationsEnabled(),
            mgr.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE,
            mgr.getNotificationChannel(REPLIES)?.importance!=NotificationManager.IMPORTANCE_NONE)
        alerts=result
        return result
    }
    fun channelSettings(c:Context,channel:String)=Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID,channel)

    fun openChannel(activity:Activity,channel:String?) {
        channels(activity)
        val app=Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,activity.packageName)
        if (channel!=null && refreshAlerts(activity).app) {
            if (runCatching { activity.startActivity(channelSettings(activity,channel)) }.isSuccess) return
        }
        runCatching { activity.startActivity(app) }.onFailure {
            problem="Open Pixel Settings → Apps → Twinwave → Notifications."
        }
    }
    fun unlocked(c: Context): Boolean {
        val key=c.getSystemService(KeyguardManager::class.java)
        return c.getSystemService(PowerManager::class.java).isInteractive &&
            !key.isKeyguardLocked && !key.isDeviceLocked
    }
    fun setRestart(c:Context, on:Boolean) {
        prefs(c).edit { putBoolean("restart",on) }
        configVersion++
    }
    private fun boot(c:Context) = runCatching {
        Settings.Global.getInt(c.contentResolver,Settings.Global.BOOT_COUNT,-1)
    }.getOrDefault(-1)
    fun requested(c:Context) = prefs(c).getBoolean("requested",false)
    fun setRequested(c:Context, wanted:Boolean) {
        val n=boot(c)
        prefs(c).edit { putBoolean("requested",wanted); putInt("boot",n) }
    }
    fun canRestore(c:Context, event:ResumePolicy.Event):Boolean {
        if (!c.getSystemService(UserManager::class.java).isUserUnlocked) return false
        val p=prefs(c)
        val n=boot(c)
        return ResumePolicy.allowed(event,requested(c),p.getBoolean("restart",false),load(c)!=null,
            true, n>=0 && n==p.getInt("boot",-1))
    }
    fun restore(c: Context, event:ResumePolicy.Event) {
        if (enabled || !canRestore(c,event)) return
        start(c,event)
    }
    fun start(c:Context, restore:ResumePolicy.Event?=null):Boolean {
        if (enabled) return true
        channels(c)
        if (restore!=null && !canRestore(c,restore)) return false
        val failure = when {
            load(c)==null -> "Choose a contact and approve its background details first."
            !prefs(c).contains("restart") -> "Open Twinwave and review the restart switch once after updating."
            restore==null && !unlocked(c) -> "Unlock your Pixel to enable background exchange."
            NfcAdapter.getDefaultAdapter(c)==null -> "This device needs NFC to enable background exchange."
            else -> null
        }
        if (failure!=null) { problem=failure;return false }
        problem=""
        if (restore==null) setRequested(c,true)
        return try {
            val command=Intent(c,StandbyService::class.java).setAction(StandbyService.START)
            if (restore!=null) command.putExtra("restore",restore.name)
            check(c.startForegroundService(command)!=null)
            true
        } catch (_:RuntimeException) {
            if (restore==null) setRequested(c,false)
            problem="Android blocked background start. Tap the Twinwave tile or start in the app."
            if (restore!=null) showRestartHelp(c)
            false
        }
    }
    private fun showRestartHelp(c:Context) {
        if (!refreshAlerts(c).status) return
        val launch=PendingIntent.getActivity(c,25,Intent(c,MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val alert=Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.tap_icon)
            .setContentTitle(Words(c)(R.string.tw_twinwave_needs_attention)).setContentText(Words(c)(R.string.tw_android_blocked_restart_open_twinwave_to))
            .setContentIntent(launch).setAutoCancel(true).build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(366,alert) }
    }
    fun stop(c:Context) {
        setRequested(c,false)
        StandbyService.current?.end()
        c.stopService(Intent(c,StandbyService::class.java))
    }
    fun tileChanged(c: Context) {
        runCatching { TileService.requestListeningState(c,ComponentName(c,ExchangeTile::class.java)) }
    }
    fun askTile(activity:Activity) {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching {
                activity.getSystemService(StatusBarManager::class.java).requestAddTileService(
                    ComponentName(activity,ExchangeTile::class.java),"Twinwave",
                    Icon.createWithResource(activity,R.drawable.tap_icon),activity.mainExecutor) { answer ->
                    if (answer < 0 || answer >= 1000) problem="Use the pencil in Quick Settings to add Twinwave."
                }
            }.onFailure { problem="Use the pencil in Quick Settings to add Twinwave." }
        } else problem="Use the pencil in Quick Settings to add Twinwave."
    }
}

class ExchangeTile : TileService() {
    override fun onStartListening() { super.onStartListening(); render() }
    private fun render() {
        val on=BackgroundMode.enabled
        val words=Words(this)
        qsTile?.apply {
            state=if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label="Twinwave"
            subtitle=if (on) (if (BackgroundMode.ready) words(R.string.tw_ready) else if (BackgroundMode.inFlight) words(R.string.tw_exchanging) else words(R.string.tw_waiting)) else if (BackgroundMode.load(this@ExchangeTile)==null) words(R.string.tw_set_up) else words(R.string.tw_off)
            contentDescription=words(R.string.tw_twinwave_background_exchange_1_s,subtitle?.toString().orEmpty())
            updateTile()
        }
    }
    override fun onClick() {
        super.onClick()
        if (BackgroundMode.enabled) {
            BackgroundMode.stop(this)
            render()
            return
        }
        if (isLocked) unlockAndRun { enable() } else enable()
    }
    private fun enable() {
        if (!BackgroundMode.start(this)) {
            // The tile is an explicit user action. Only open the UI if setup or
            // a device-specific start restriction needs attention.
            val open=Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val setup=PendingIntent.getActivity(this,8,open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (Build.VERSION.SDK_INT>=34) startActivityAndCollapse(setup)
            else runCatching { setup.send() }
        }
        render()
    }
}
