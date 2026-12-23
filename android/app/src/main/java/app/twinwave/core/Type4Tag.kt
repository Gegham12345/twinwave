package app.twinwave.core

import java.util.BitSet

/** Read-only NFC Forum Type 4 tag. Only used by a user-enabled sharing mode. */
class Type4Tag private constructor(record: ByteArray, private val onRead: () -> Unit) {
    companion object {
        const val AID = "D2760000850101"
        private val app = byteArrayOf(0xD2.toByte(),0x76,0,0,0x85.toByte(),1,1)
        // Accept SELECT by DF name with or without Le, including no-FCI P2.
        fun selectsApplication(cmd: ByteArray): Boolean =
            cmd.size in 12..13 && cmd[0].toInt()==0 && cmd[1].toInt()==-92 && cmd[2].toInt()==4 &&
            (cmd[3].toInt()==0 || cmd[3].toInt()==12) && cmd[4].toInt()==app.size &&
            app.indices.all { cmd[5+it]==app[it] }
        // Mapping 2.0, MLe 255, MLc 255, E104, max file size 1024, read-only.
        private val cc = byteArrayOf(0,15,0x20,0,0xff.toByte(),0,0xff.toByte(),
            4,6,0xe1.toByte(),4,4,0,0,0xff.toByte())
        private fun record(type: Char, payload: ByteArray): ByteArray {
            require(payload.size in 1..255)
            return byteArrayOf(0xd1.toByte(),1,payload.size.toByte(),type.code.toByte()) + payload
        }
        const val QUICK_MIME="application/vnd.app.twinwave.quickshare"
        const val APP_MIME="application/vnd.app.twinwave.transfer"
        const val APP_MARKER:Byte=0x15
        // Compatibility fixture for tests of the previously released 0.15 pair.
        internal fun legacyPair(url:String,onRead:()->Unit):Type4Tag {
            NativeInvite.packet(url)
            val type=APP_MIME.toByteArray(Charsets.US_ASCII)
            val header=byteArrayOf(0x92.toByte(),type.size.toByte(),1)+type+APP_MARKER
            val uri=uriRecord(url)
            uri[0]=0x51
            return Type4Tag(header+uri,onRead)
        }
        fun direct(packet:String,onRead:()->Unit):Type4Tag {
            val type=APP_MIME.toByteArray(Charsets.US_ASCII)
            val data=packet.toByteArray(Charsets.US_ASCII)
            require(data.size in 1..160)
            return Type4Tag(byteArrayOf(0xd2.toByte(),type.size.toByte(),data.size.toByte())+type+data,onRead)
        }
        fun quick(onRead:()->Unit):Type4Tag {
            // Short MIME record. No link, file names, credentials or contact details.
            val type=QUICK_MIME.toByteArray(Charsets.US_ASCII)
            return Type4Tag(byteArrayOf(0xd2.toByte(),type.size.toByte(),1)+type+byteArrayOf(1),onRead)
        }
        fun browser(url: String, onRead: () -> Unit = {})=Type4Tag(uriRecord(url),onRead)
        private fun uriRecord(url:String):ByteArray {
            // NFC Forum URI RTD. 0x03 and 0x04 compress http:// and https://.
            val prefix = when {
                url.startsWith("https://") -> 4
                url.startsWith("http://") -> 3
                else -> error("Expected a web URL")
            }
            val rest = url.substringAfter("://")
            require(rest.isNotBlank() && rest.none(Char::isWhitespace))
            return record('U', byteArrayOf(prefix.toByte()) + rest.toByteArray())
        }
    }
    private val file = byteArrayOf((record.size shr 8).toByte(),record.size.toByte()) + record
    private val read = BitSet(file.size)
    private var appSelected = false
    private var selected = 0
    private var announced = false

    fun reset() {
        appSelected = false
        selected = 0
        read.clear()
    }
    private fun sw(status: Int = 0x9000) = byteArrayOf((status shr 8).toByte(),status.toByte())
    fun respond(command: ByteArray): ByteArray {
        fun byte(i: Int) = command[i].toInt() and 255
        if (command.size < 4) return sw(0x6700)
        if (byte(0) != 0) return sw(0x6e00)
        if (byte(1) == 0xa4) {
            selected = 0
            if (byte(2) == 4) reset()
            if (command.size < 5 || command.size !in (5+byte(4))..(6+byte(4))) return sw(0x6700)
            if (byte(2) == 4) {
                if (!command.copyOfRange(5,5+byte(4)).contentEquals(app)) return sw(0x6a82)
                appSelected = true
                return sw()
            }
            // SELECT by file ID, or SELECT EF directly below the current DF.
            if (!appSelected || (byte(2) != 0 && byte(2) != 2) || byte(4) != 2 || byte(5) != 0xe1 || byte(6) !in 3..4)
                return sw(0x6a82)
            selected = byte(6)
            return sw()
        }
        if (byte(1) == 0xd6) return sw(0x6982)
        if (byte(1) != 0xb0) return sw(0x6d00)
        if (command.size != 5) return sw(0x6700)
        val from = (byte(2) shl 8) or byte(3)
        val count = if (byte(4) == 0) 256 else byte(4)
        val bytes = when (selected) { 3 -> cc; 4 -> file; else -> return sw(0x6986) }
        if (from >= bytes.size) return sw(0x6b00)
        val to = minOf(from+count,bytes.size)
        val response = bytes.copyOfRange(from,to) + sw()
        if (selected == 4 && !announced) {
            read.set(from,to)
            if (read.nextClearBit(2) >= file.size) {
                announced = true
                onRead()
            }
        }
        return response
    }
}
