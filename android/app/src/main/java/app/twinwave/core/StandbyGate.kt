package app.twinwave.core

import java.io.Closeable

/**
 * Main-thread state for the NFC service. A staged exchange has no deadline yet.
 * RF selection activates a private record. Only a full read or explicit QR
 * request may submit it. The same record survives brief interruptions.
 */
class StandbyGate(
    card: Card,
    private val page: String,
    private val now: () -> Long = System::currentTimeMillis,
    private val factory: (Card,String,()->Long) -> Exchange = { c,p,t -> Exchange.staged(c,p,t) },
    private val onRead: (Exchange) -> Unit
) : Closeable {
    companion object {
        const val RETRY_MS = 15_000L
        private const val READ_MS = 8_000L
    }
    private val approved=Exchange.publicCard(card)
    private inner class Scan(val exchange: Exchange, val issued:Long) {
        val tag=exchange.browserTag { start(this) }
    }
    private var spare:Exchange?=null
    private var reading:Scan?=null
    private var live:Scan?=null
    private var enabled=true
    private var claimed=false
    private var lockedSinceRead=false
    private var separated=false
    private var needsSelect=true
    private var retryUntil=0L
    private var cooldown=0L
    val busy get()=live!=null
    private fun delivered()=claimed || live?.exchange?.receiptConfirmed==true
    val pendingLink:String? get() {
        val s=live ?: return null
        return if (enabled && !delivered() && now() in s.issued until s.exchange.expiresAt)
            s.exchange.readerUrl else null
    }
    /** Invoke between taps, not in processCommandApdu. No keys are persisted. */
    fun prewarm() {
        if (enabled && spare==null && !delivered()) spare=factory(approved,page,now)
    }
    private fun make(time:Long): Scan {
        val x=spare ?: factory(approved,page,now)
        spare=null
        return Scan(x,time).also { reading=it }
    }
    private fun abandonScan() {
        reading?.exchange?.close()
        reading=null
    }
    private fun start(scan:Scan) {
        if (!enabled || reading!==scan || delivered()) return
        // Merely selecting another tag cannot replace an outstanding link.
        // A delivery receipt arriving on the IO thread always protects its reply.
        if (live?.exchange?.replaceIfWaiting()==false) {
            abandonScan()
            return
        }
        reading=null
        live=scan
        separated=false
        lockedSinceRead=false
        retryUntil=now()+RETRY_MS
        onRead(scan.exchange)
    }
    private fun denied()=byteArrayOf(0x69,0x85.toByte())
    fun respond(command:ByteArray, unlocked:Boolean):ByteArray {
        if (!enabled || !unlocked) { lock();return denied() }
        val time=now()
        if (time<cooldown || delivered()) return denied()
        if (needsSelect) {
            if (!Type4Tag.selectsApplication(command)) return denied()
            needsSelect=false
        }
        val current=live
        if (current!=null) {
            if (time !in current.issued until current.exchange.expiresAt) return denied()
            if (time<retryUntil) {
                if (lockedSinceRead) return denied()
                if (Type4Tag.selectsApplication(command)) separated=false
                return current.tag.respond(command)
            }
            // A later physical tap gets new credentials. Never rotate a link
            // during one continuous read or while someone's reply is pending.
            if (!separated) return denied()
        }
        val partial=reading
        if (partial!=null && time-partial.issued !in 0L..READ_MS) abandonScan()
        if (reading==null) {
            if (!Type4Tag.selectsApplication(command)) return denied()
            make(time)
        }
        val response=reading!!.tag.respond(command)
        return if (delivered()) denied() else response
    }
    /** The visible QR fallback never quietly starts another transfer. */
    fun assist(unlocked:Boolean,showQr:Boolean):String? {
        if (!enabled || !unlocked || delivered() || now()<cooldown) return null
        if (live==null && showQr) { abandonScan();start(make(now())) }
        val url=pendingLink ?: return null
        abandonScan()
        lockedSinceRead=false
        retryUntil=now()+RETRY_MS
        return url
    }
    fun owns(x:Exchange)=enabled && live?.exchange===x
    fun delivered(x:Exchange) {
        if (owns(x)) { claimed=true;abandonScan();live?.tag?.reset() }
    }
    fun disconnected() {
        // Reset selection and byte coverage, but keep the issued record stable
        // if a reader immediately selects again after losing the field.
        needsSelect=true
        reading?.tag?.reset()
        live?.tag?.reset()
        if (live!=null) separated=true
    }
    fun lock() {
        abandonScan()
        live?.tag?.reset()
        lockedSinceRead=true
        needsSelect=true
        separated=live!=null
    }
    fun finish(x:Exchange) {
        if (!owns(x)) return
        abandonScan()
        live=null
        needsSelect=true
        claimed=false
        cooldown=now()+1800L
        x.close()
    }
    override fun close() {
        enabled=false
        abandonScan()
        spare?.close()
        spare=null
        live?.exchange?.close()
        live=null
    }
}
