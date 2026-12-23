package app.twinwave.core

/** A single NFC exchange can show one short confirmation. All times monotonic. */
class AssistWindow(enabled:Boolean, fromNfc:Boolean, manualOpen:Boolean) {
    companion object { const val LENGTH_MS=5_000L }
    val requested=enabled && fromNfc && !manualOpen
    private var closed=!requested
    private var shownAt:Long?=null

    fun show(now:Long, eligible:Boolean, waitingForReply:Boolean, unlocked:Boolean,
             stillEnabled:Boolean, manualOpen:Boolean):Boolean {
        if (closed || shownAt!=null) return false
        if (!eligible || !waitingForReply || !unlocked || !stillEnabled || manualOpen) {
            close()
            return false
        }
        shownAt=now
        return true
    }
    fun remaining(now:Long):Long {
        val start=shownAt ?: return 0
        val elapsed=now-start
        return if (!closed && elapsed in 0 until LENGTH_MS) LENGTH_MS-elapsed else 0
    }
    fun close() { closed=true }
}
