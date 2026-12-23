package app.twinwave.core

import java.util.concurrent.atomic.AtomicBoolean

/** Local permission for a single NFC invitation, never encoded in a link.
 * Any change to the approved profile, pause, or timeout revokes this tap. */
class OneTap private constructor(private val route:String, private val approval:String, private val started:Long) {
    companion object {
        const val WINDOW_MS=30_000L
        fun begin(invite:NativeInvite,nearby:Boolean,approval:String?,now:Long):OneTap? =
            if(nearby && !invite.textOnly && !approval.isNullOrBlank()) OneTap(invite.route,approval,now) else null
    }
    private val unused=AtomicBoolean(true)
    fun revoke() { unused.set(false) }
    fun claim(invite:NativeInvite,arrival:Arrival,current:String?,unlocked:Boolean,visible:Boolean,
              now:Long,wallTime:Long):Boolean {
        if(!unused.compareAndSet(true,false))return false
        return visible && unlocked && current==approval && invite.route==route &&
            arrival is Arrival.Contact && arrival.tapReturn &&
            now-started in 0L until WINDOW_MS && wallTime<invite.deadline
    }
}
