package app.twinwave.core

// ISO 7816-4, short APDUs. No NDEF or payment AID is claimed.
class Apdu {
    private val select = byteArrayOf(0,0xA4.toByte(),4,0,7,0xF0.toByte(),0x54,0x57,0x41,0x56,0x45,1)
    private val read = byteArrayOf(0x80.toByte(),0xCA.toByte(),0,0,0)
    private val ok = byteArrayOf(0x90.toByte(),0)
    private var selected: String? = null
    fun reset() { selected = null }
    fun respond(command: ByteArray, invitation: String?): ByteArray {
        if (invitation == null || invitation.toByteArray().size > 255) {
            reset()
            return byteArrayOf(0x69,0x85.toByte())
        }
        if (command.contentEquals(select) || command.contentEquals(select + 0.toByte())) {
            selected = invitation
            return ok.clone()
        }
        if (selected == invitation && command.contentEquals(read)) return invitation.toByteArray() + ok
        return byteArrayOf(0x6A,0x82.toByte())
    }
}
