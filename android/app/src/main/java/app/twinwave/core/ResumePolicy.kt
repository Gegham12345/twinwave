package app.twinwave.core

/** Persist intent separately from liveness. Never infer it from a stored card. */
object ResumePolicy {
    enum class Event { BOOT, UPDATE, PROCESS }
    fun allowed(event:Event, requested:Boolean, afterRestart:Boolean, hasCard:Boolean,
                userStorageReady:Boolean, sameBoot:Boolean):Boolean {
        if (!requested || !hasCard || !userStorageReady) return false
        return when(event) {
            Event.BOOT -> afterRestart
            Event.UPDATE, Event.PROCESS -> sameBoot || afterRestart
        }
    }
}
