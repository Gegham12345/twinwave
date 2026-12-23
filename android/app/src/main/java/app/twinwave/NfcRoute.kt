package app.twinwave

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.os.Build
import app.twinwave.core.Type4Tag

// Keep the public Type 4 AID out of the static service declaration. Release the
// temporary foreground preference when a sheet opens or a session ends.
class NfcRoute(private val activity: Activity) {
    enum class State { OFF, FAILED, CHECK_PRIORITY, READY }
    companion object {
        // A registration may disappear across an NFC restart. Only repair our
        // own non-payment AID. A routing conflict needs a user's foreground action.
        fun checkStandby(context:Context):State = runCatching {
            val nfc=NfcAdapter.getDefaultAdapter(context) ?: return State.FAILED
            if (!nfc.isEnabled) return State.OFF
            val mgr=CardEmulation.getInstance(nfc)
            val owner=ComponentName(context,TapService::class.java)
            fun present() = mgr.getAidsForService(owner,CardEmulation.CATEGORY_OTHER)
                ?.any { it.equals(Type4Tag.AID,ignoreCase=true) } == true
            if (!present() && (!standby(context,true) || !present())) return State.FAILED
            if (mgr.isDefaultServiceForAid(owner,Type4Tag.AID)) State.READY else State.CHECK_PRIORITY
        }.getOrDefault(State.FAILED)

        fun standby(context: Context, enabled: Boolean): Boolean = runCatching {
            val nfc = NfcAdapter.getDefaultAdapter(context) ?: return false
            val mgr = CardEmulation.getInstance(nfc)
            val owner = ComponentName(context,TapService::class.java)
            val other = CardEmulation.CATEGORY_OTHER
            if (enabled) nfc.isEnabled && mgr.registerAidsForService(owner,other,
                listOf("F0545741564501",Type4Tag.AID))
            else TapService.tag != null || mgr.removeAidsForService(owner,other)
        }.getOrDefault(false)
    }
    private val service = ComponentName(activity,TapService::class.java)
    private val adapter = runCatching { NfcAdapter.getDefaultAdapter(activity) }.getOrNull()
    private val manager = adapter?.let { runCatching { CardEmulation.getInstance(it) }.getOrNull() }
    private var routed = false
    private var pollingChanged = false
    private val category = CardEmulation.CATEGORY_OTHER

    private var assisted=false
    // Main screen or QR fallback is already visible. Never launch UI from NFC.

    fun preferStandby(keepPolling:Boolean=false):Boolean {
        if (assisted && routed && (!keepPolling || !pollingChanged)) return true
        if(keepPolling && pollingChanged)release()
        val nfc=adapter ?: return false
        val routing=manager ?: return false
        if (StandbyService.current==null || !standby(activity,true)) return false
        routed=true
        val preferred=runCatching { routing.setPreferredService(activity,service) }.getOrDefault(false)
        if (!keepPolling && Build.VERSION.SDK_INT>=35) runCatching {
            nfc.setDiscoveryTechnology(activity,NfcAdapter.FLAG_READER_DISABLE,NfcAdapter.FLAG_LISTEN_KEEP)
            pollingChanged=true
        }
        assisted=preferred || pollingChanged
        return assisted
    }
    fun cleanupStale() {
        if (StandbyService.current != null) return
        runCatching {
            if (manager?.getAidsForService(service,category)?.contains(Type4Tag.AID) == true)
                manager.removeAidsForService(service,category)
        }
    }
    fun arm(tag: Type4Tag): Boolean {
        if (routed && TapService.tag === tag) return true
        release()
        val nfc = adapter ?: return false
        val routing = manager ?: return false
        return runCatching {
            if (!nfc.isEnabled || !routing.registerAidsForService(service, category,
                    listOf("F0545741564501", Type4Tag.AID))) return false
            routed = true
            TapService.tag = tag
            runCatching { routing.setPreferredService(activity,service) }
            if (Build.VERSION.SDK_INT >= 35) {
                runCatching {
                    nfc.setDiscoveryTechnology(activity,NfcAdapter.FLAG_READER_DISABLE,NfcAdapter.FLAG_LISTEN_KEEP)
                    pollingChanged = true
                }
            }
            true
        }.getOrElse { release(); false }
    }
    fun release() {
        TapService.tag?.reset()
        TapService.tag = null
        if (!routed) return
        if (pollingChanged && Build.VERSION.SDK_INT >= 35)
            runCatching { adapter?.resetDiscoveryTechnology(activity) }
        pollingChanged = false
        assisted=false
        runCatching { manager?.unsetPreferredService(activity) }
        if (StandbyService.current == null) runCatching { manager?.removeAidsForService(service,category) }
        routed = false
    }
}
