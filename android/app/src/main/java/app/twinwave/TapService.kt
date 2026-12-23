package app.twinwave

import android.content.Context
import android.hardware.*
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import kotlin.math.abs
import app.twinwave.core.Apdu
import app.twinwave.core.Type4Tag

class TapService : HostApduService() {
    companion object {
        @Volatile var tag: Type4Tag? = null
        @Volatile var invitation: String? = null
        @Volatile var foreground = false
        @Volatile var manual = false
        @Volatile private var quietUntil=0L
        fun pauseAfterQuick() { quietUntil=android.os.SystemClock.elapsedRealtime()+4000L }
    }
    private val channel = Apdu()
    override fun processCommandApdu(command: ByteArray, extras: Bundle?): ByteArray {
        if(NativeDispatch.receiving)return byteArrayOf(0x69,0x85.toByte())
        if(android.os.SystemClock.elapsedRealtime()<quietUntil && tag==null)
            return byteArrayOf(0x69,0x85.toByte())
        if (BackgroundMode.priority) StandbyService.current?.let { return it.respond(command) }
        if (foreground && (manual || tag != null || invitation != null))
            return tag?.respond(command) ?: channel.respond(command,invitation)
        val standby = StandbyService.current
        if (standby != null) return standby.respond(command)
        return channel.respond(command,null)
    }
    override fun onDeactivated(reason: Int) { channel.reset(); tag?.reset(); StandbyService.current?.disconnected() }
}

// Optional foreground impulse detector. It arms the session but never approves a peer.
class BackTap(context: Context, private val trigger: () -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private var previous: Float? = null
    private var last = 0L
    private var blocked = 0L
    fun start() {
        manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            manager.registerListener(this,it,SensorManager.SENSOR_DELAY_GAME)
        }
    }
    fun stop() { manager.unregisterListener(this); previous = null; last = 0 }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    override fun onSensorChanged(event: SensorEvent) {
        val z = event.values[2]
        val delta = abs(z - (previous ?: z))
        previous = z
        val ms = event.timestamp / 1_000_000L
        if (ms < blocked || delta < 11f || ms-last < 125) return
        if (last > 0 && ms-last <= 425) {
            blocked = ms + 1800
            last = 0
            trigger()
        } else last = ms
    }
}
