package app.twinwave.core

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Parse the NFC invitation locally. Never open, request, or follow its page URL. */
class NativeInvite private constructor(
    internal val route:String, internal val key:SecretKeySpec, val deadline:Long,
    val fromPixel:Boolean, val textOnly:Boolean
) {
    companion object {
        const val HELLO:Byte=0x14
        fun browserPacket(link:String):String {
            val prefix="twinwave://receive/"
            require(link.length<=160 && link.startsWith(prefix+"T4A"))
            val path=link.substring(prefix.length)
            require(path.length>9 && path[8]=='/' && '#' !in path)
            val packet=path.replaceFirst('/','#')
            require(pattern.matches(packet))
            return packet
        }
        private val pattern=Regex("T4([PA])[A-Za-z0-9_-]{5}#tw1[.]([A-Za-z0-9_-]{32})[.]([A-Za-z0-9_-]{43})[.]([0-9]{13})(?:[.]([cp]))?")
        fun packet(url:String):String {
            require(url.length<=260)
            val host=url.substringBefore("?tap=")
            require(Exchange.pageUrl(host)==host)
            return url.substringAfter("?tap=","").also { require(pattern.matches(it)) }
        }
        fun parse(packet:String,now:Long=System.currentTimeMillis()):NativeInvite {
            require(packet.length in 90..128)
            val m=requireNotNull(pattern.matchEntire(packet)).groupValues
            val expires=m[4].toLong()
            require(expires>now && expires-now<=360_000L)
            val raw=Base64.getUrlDecoder().decode(m[3])
            require(raw.size==32)
            return NativeInvite(m[2],SecretKeySpec(raw,"AES"),expires,m[1]=="P",m[5].isNotEmpty())
        }
    }
}

sealed interface Arrival {
    class Contact(val card:Card,val tapReturn:Boolean=false):Arrival
    class Text(val value:String):Arrival
    class Files(val batch:List<Payload>):Arrival
}

/** Receiver for the same one-use envelope used by the browser. The relay origin
 * is fixed here. A tag cannot direct a network request to an arbitrary host. */
class NativeTransfer(
    private val invite:NativeInvite,
    transport:OkHttpClient=shared,
    private val now:()->Long=System::currentTimeMillis
):Closeable {
    companion object {
        private val shared by lazy { OkHttpClient() }
        private val random=SecureRandom()
        private const val MAX_BOX=393216
        private fun readCard(o:JSONObject):Card {
            val raw=o.get("vcard") as String
            require(raw.toByteArray().size<=MAX_BOX)
            return Exchange.publicCard(VCard.decode(raw))
        }
        internal fun parseReply(plain:ByteArray,automatic:()->Unit={}):ReceivedCard? {
            val obj=JSONObject(plain.decodeToString(throwOnInvalidSequence=true))
            if(obj.getString("action")=="skip")return null
            require(obj.getString("action")=="profile")
            val card=readCard(obj)
            if(obj.opt("automatic")==true)automatic()
            return ReceivedCard(card,VCard.encode(card).toByteArray())
        }
    }
    private val client=transport.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).cache(null).cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(15,TimeUnit.SECONDS).readTimeout(180,TimeUnit.SECONDS).build()
    private val started=AtomicBoolean()
    private val canReply=AtomicBoolean()
    private var tapReturn=false
    private val closed=AtomicBoolean()
    @Volatile private var call:Call?=null
    private fun active() {
        if(closed.get() || now()>=invite.deadline)throw IOException("Invitation closed")
    }
    private fun crypt(kind:String,mode:Int,nonce:ByteArray,bytes:ByteArray):ByteArray {
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode,invite.key,GCMParameterSpec(128,nonce))
        c.updateAAD("Twinwave/1/${invite.route}/$kind".toByteArray())
        return c.doFinal(bytes)
    }
    private fun <T> request(kind:String,body:ByteArray?=null,limit:Long=180_000L,read:(ResponseBody)->T):T {
        active()
        val req=Request.Builder().url("https://ppng.io/${invite.route}-$kind")
            .header("Cache-Control","no-store").header("Accept-Encoding","identity")
        if(body!=null)req.post(body.toRequestBody("application/octet-stream".toMediaType()))
        val op=client.newCall(req.build())
        op.timeout().timeout((invite.deadline-now()).coerceIn(1,limit),TimeUnit.MILLISECONDS)
        call=op
        active()
        return op.execute().use { response->
            require(response.code==200)
            read(requireNotNull(response.body)).also { active() }
        }
    }
    private fun send(kind:String,plain:ByteArray,limit:Long=180_000L):ByteArray {
        val iv=ByteArray(12).also(random::nextBytes)
        val data=iv+crypt(kind,Cipher.ENCRYPT_MODE,iv,plain)
        require(data.size<=MAX_BOX)
        request(kind,data,limit) {
            require(!it.source().request(8193))
            val report=it.source().readUtf8()
            require(report.contains("received successfully",true) &&
                !report.contains("aborted",true) && !report.contains("[ERROR]",true))
        }
        return iv
    }
    fun receive(area:File,pixel:Boolean,glow:(Glow)->Unit={},progress:(Long,Long)->Unit={_,_->}):Arrival {
        check(started.compareAndSet(false,true))
        if(pixel && invite.fromPixel) {
            runCatching { send("hello",byteArrayOf(0)) }
            throw UnsupportedPhone()
        }
        send("hello",byteArrayOf(NativeInvite.HELLO))
        val box=request("card") {
            require(it.contentLength()<=MAX_BOX && !it.source().request(MAX_BOX+1L))
            it.source().readByteArray()
        }
        require(box.size in 29..MAX_BOX)
        val plain=crypt("card",Cipher.DECRYPT_MODE,box.copyOf(12),box.copyOfRange(12,box.size))
        val data=JSONObject(plain.decodeToString(throwOnInvalidSequence=true))
        require(listOf("text","files","vcard").count { data.has(it) }==1)
        require(invite.textOnly==data.has("text"))
        glow(Glow.entries.find { it.name==data.optString("glow") } ?: Glow.MINT)
        if(data.has("text")) {
            val value=data.get("text") as String
            require(Exchange.validText(value))
            send("received",byteArrayOf(1))
            return Arrival.Text(value)
        }
        if(data.has("files"))return files(area,data,progress)
        val result=Arrival.Contact(readCard(data),data.opt("tapReturn")==true)
        send("received",byteArrayOf(1))
        tapReturn=result.tapReturn
        canReply.set(true)
        return result
    }
    private fun files(area:File,data:JSONObject,progress:(Long,Long)->Unit):Arrival.Files {
        val list=data.getJSONArray("files")
        require(list.length() in 1..Exchange.MAX_FILES)
        val items=(0 until list.length()).map {
            val o=list.getJSONObject(it)
            val n=o.get("size")
            require(n is Int || n is Long)
            Item.from(o).also { item-> require(item.size in 1..Exchange.MAX_MEDIA) }
        }
        val total=items.sumOf { it.size }
        require(total<=Exchange.MAX_MEDIA)
        val dir=File(area,UUID.randomUUID().toString())
        check(dir.mkdirs())
        try {
            require(dir.usableSpace>=total+32L*1024*1024)
            val batch=items.mapIndexed { i,item->Payload(item,File(dir,"$i.part")) }
            var done=0L
            progress(done,total)
            request("media") { body->
                val source=body.source()
                batch.forEachIndexed { i,file->
                    var left=file.item.size
                    var index=0
                    file.file.outputStream().buffered().use { out->
                        while(left>0) {
                            active()
                            val len=minOf(left,Exchange.FRAME.toLong())
                            val plainBytes=crypt("media/$i/$index",Cipher.DECRYPT_MODE,
                                source.readByteArray(12),source.readByteArray(len+16))
                            require(plainBytes.size.toLong()==len)
                            out.write(plainBytes)
                            left-=len
                            done+=len
                            index++
                            progress(done,total)
                        }
                    }
                }
                require(source.exhausted() && done==total)
            }
            send("received",byteArrayOf(1))
            return Arrival.Files(batch)
        } catch(e:Exception) {
            dir.deleteRecursively()
            throw e
        }
    }
    fun reply(card:Card?) = returnCard(card,false)

    /** Caller supplies only the locally preapproved card after checking this tap. */
    fun replyAutomatically(card:Card) = returnCard(card,true)

    private fun returnCard(card:Card?,automatic:Boolean) {
        check(!automatic || (tapReturn && card!=null))
        check(canReply.compareAndSet(true,false))
        val result=if(card==null)JSONObject().put("action","skip")
            else JSONObject().put("action","profile").put("vcard",VCard.encode(Exchange.publicCard(card)))
        if(automatic)result.put("automatic",true)
        val sent=send("reply",result.toString().toByteArray(),if(card==null)4_000L else 180_000L)
        if(automatic) {
            // Confirm this exact return with the other app, not just the relay.
            val receipt=request("accepted",limit=8_000L) {
                require(!it.source().request(41))
                it.source().readByteArray()
            }
            require(receipt.size==40 && crypt("accepted",Cipher.DECRYPT_MODE,
                receipt.copyOf(12),receipt.copyOfRange(12,40)).contentEquals(sent))
        }
    }
    override fun close() {
        closed.set(true)
        call?.cancel()
    }
}
