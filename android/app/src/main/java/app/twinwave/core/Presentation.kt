package app.twinwave.core

enum class ThemeMode(val label:String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark"), BLACK("AMOLED")
}
enum class Glow(val label:String,val hex:Long) {
    MINT("Mint",0xff76f6c0), SKY("Sky",0xff84d6ff), IRIS("Iris",0xffc2a6ff), CORAL("Coral",0xffffaa89)
}
enum class Touch(val label:String) {
    OFF("Off"), SOFT("Soft"), WAVE("Wave"), FIRM("Firm")
}
enum class Pulse { NONE, TICK, CLICK, DOUBLE, HEAVY }
enum class Moment { IDLE, READY, READ, SENDING, SENT, RETURNED, COMPLETE }

data class Presentation(
    val theme:ThemeMode=ThemeMode.SYSTEM, val glow:Glow=Glow.MINT,
    val touch:Touch=Touch.WAVE, val reduce:Boolean=false
) {
    companion object {
        fun restore(theme:String?,glow:String?,touch:String?,reduce:Boolean)=Presentation(
            ThemeMode.entries.find { it.name==theme } ?: ThemeMode.SYSTEM,
            Glow.entries.find { it.name==glow } ?: Glow.MINT,
            Touch.entries.find { it.name==touch } ?: Touch.WAVE,reduce)
    }

    // A delivery pulse requires a confirmed event. Bytes written, a QR reveal
    // or a tag read alone never imply that a contact or a file was delivered.
    fun pulse(moment:Moment):Pulse {
        if (touch==Touch.OFF || moment==Moment.IDLE || moment==Moment.SENDING) return Pulse.NONE
        if (moment==Moment.READY) return Pulse.TICK
        return when(touch) {
            Touch.SOFT -> Pulse.TICK
            Touch.WAVE -> if(moment==Moment.READ) Pulse.CLICK else Pulse.DOUBLE
            Touch.FIRM -> if(moment==Moment.READ) Pulse.CLICK else Pulse.HEAVY
            Touch.OFF -> Pulse.NONE
        }
    }
}
