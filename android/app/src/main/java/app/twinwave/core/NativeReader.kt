package app.twinwave.core

/** Read the small Type 4 NDEF file emitted by Twinwave. No remote URLs are opened. */
object NativeReader {
    fun read(transceive:(ByteArray)->ByteArray):ByteArray {
        fun command(vararg bytes:Int):ByteArray {
            val result=transceive(ByteArray(bytes.size){ bytes[it].toByte() })
            require(result.size in 2..258 && result[result.size-2]==0x90.toByte() && result.last()==0.toByte())
            return result.copyOf(result.size-2)
        }
        command(0,0xa4,4,0,7,0xd2,0x76,0,0,0x85,1,1,0)
        command(0,0xa4,0,0x0c,2,0xe1,4)
        val len=command(0,0xb0,0,0,2)
        require(len.size==2)
        val size=((len[0].toInt() and 255) shl 8) or (len[1].toInt() and 255)
        require(size in 4..320)
        val record=ByteArray(size)
        var i=0
        while(i<size) {
            val n=minOf(224,size-i)
            val part=command(0,0xb0,(i+2) shr 8,(i+2) and 255,n)
            require(part.size==n)
            part.copyInto(record,i)
            i+=n
        }
        return record
    }
}
