package app.twinwave.core

/** Android owns channel visibility. These preferences never authorize an exchange. */
data class AlertChoices(val app:Boolean, val statusChannel:Boolean, val repliesChannel:Boolean) {
    val status get() = app && statusChannel
    val replies get() = app && repliesChannel
}

/** One instance per foreground service. Never suppress startForeground.
 * Swiping away a visible card suppresses further updates for this service
 * run. A user who turns its Android channel back on gets the current status.
 */
class StatusCard(private val runId:String) {
    enum class Post { START_FOREGROUND, UPDATE, NONE }

    private var started=false
    private var enabled=false
    private var last:String?=null
    var dismissed=false
        private set

    fun swipe(id:String?) {
        if (id==runId && started && enabled) dismissed=true
    }
    fun decide(text:String,allowed:Boolean):Post {
        val restored=allowed && !enabled
        if (restored) dismissed=false
        enabled=allowed
        val changed=text!=last
        last=text
        if (!started) {
            started=true
            return Post.START_FOREGROUND
        }
        if (dismissed || !enabled || (!restored && !changed)) return Post.NONE
        return Post.UPDATE
    }
}
