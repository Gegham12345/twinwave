package app.twinwave

import android.app.*
import android.content.*
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.core.content.edit
import app.twinwave.core.AssistWindow
import kotlinx.coroutines.*

/** A normal, private activity for an opted-in, unlocked sender. This never draws
 * an overlay, wakes the device, intercepts input or changes the default wallet. */
object AutoOpen {
    const val EXTRA="app.twinwave.TEMPORARY_ASSIST"
    private const val CHANNEL="tap_confirmations"
    private const val ID=367
    private fun prefs(c:Context)=c.getSharedPreferences("tap-assist-ui",Context.MODE_PRIVATE)
    fun enabled(c:Context)=prefs(c).getBoolean("enabled",false)
    fun set(c:Context,on:Boolean) {
        prefs(c).edit { putBoolean("enabled",on) }
        if (!on) {
            StandbyService.current?.cancelPopup()
            dismiss(c)
        }
        BackgroundMode.configVersion++
    }
    class Ticket(val id:String,val window:AssistWindow) {
        var visible=false
    }
    var active by mutableStateOf<Ticket?>(null)
        private set

    fun dismiss(c:Context,ticket:Ticket?=active) {
        if (ticket==null || ticket!==active) return
        ticket.window.close()
        active=null
        c.getSystemService(NotificationManager::class.java).cancel(ID)
    }

    fun valid(c:Context,t:Ticket):Boolean = active===t && enabled(c) &&
        BackgroundMode.enabled && BackgroundMode.responsePending && BackgroundMode.unlocked(c) &&
        t.window.remaining(SystemClock.elapsedRealtime())>0

    fun present(c:Context, scope:CoroutineScope, id:String, window:AssistWindow) {
        if (active!=null) return
        val t=Ticket(id,window)
        active=t
        if (!valid(c,t)) { dismiss(c,t);return }
        val launched=if (Settings.canDrawOverlays(c) || TapService.foreground) runCatching {
            c.startActivity(Intent(c,TapAssistActivity::class.java).putExtra(EXTRA,id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_HISTORY))
            true
        }.getOrDefault(false) else false
        scope.launch {
            // Android can silently suppress a background start. Never try to
            // start it twice. A short private notification uses the same deadline.
            if (launched) delay(950)
            if (!t.visible && valid(c,t)) runCatching { notifyBriefly(c,t) }
            delay(t.window.remaining(SystemClock.elapsedRealtime()))
            dismiss(c,t)
        }
    }
    private fun notifyBriefly(c:Context,t:Ticket) {
        val mgr=c.getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(NotificationChannel(CHANNEL,Words(c)(R.string.tw_tap_confirmations),
            NotificationManager.IMPORTANCE_HIGH).apply { setSound(null,null);enableVibration(false) })
        if (!mgr.areNotificationsEnabled() ||
            mgr.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE) return
        val remaining=t.window.remaining(SystemClock.elapsedRealtime())
        if (remaining<=0) return
        val n=Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.tap_icon)
            .setContentTitle(Words(c)(R.string.tw_tap_assist_card_opened)).setContentText(Words(c)(R.string.tw_waiting_for_a_reply))
            .setCategory(Notification.CATEGORY_STATUS).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setTimeoutAfter(remaining).setOnlyAlertOnce(true).build()
        mgr.notify(ID,n)
    }
    fun appeared(c:Context,t:Ticket) {
        if (active!==t) return
        t.visible=true
        c.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
