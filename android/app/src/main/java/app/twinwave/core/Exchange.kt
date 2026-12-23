package app.twinwave.core

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import okio.BufferedSink
import java.io.Closeable
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BadContact(val help: String) : IOException(help)
class ReceivedCard(val card: Card, val bytes: ByteArray)
class UnsupportedPhone : IOException()

/** App-free exchange. Neither the AES key nor the invitation fragment is sent
 * in a normal HTTP request. Both participants must trust the page provider.
 */
class Exchange private constructor(
    card: Card?, page: String, transport: OkHttpClient,
    private val clock: () -> Long, waitForTap: Boolean
) : Closeable {
    constructor(card:Card?, page:String, transport:OkHttpClient=shared,
        clock:()->Long=System::currentTimeMillis) : this(card,page,transport,clock,false)
    companion object {
        // No network I/O, countdown or public link until a real NFC or QR request.
        @JvmStatic fun staged(card:Card,page:String,clock:()->Long,transport:OkHttpClient=shared) =
            Exchange(card,page,transport,clock,true)

        private const val RELAY="https://ppng.io"
        private fun confirmed(text: String) =
            text.contains("received successfully",true) && !text.contains("aborted",true) && !text.contains("[ERROR]",true)
        const val SECONDS = 180
        const val MAX_FILES = 20
        const val MAX_TEXT = 100_000
        // Also bound the JSON representation for control-heavy text. Leave room for glow and GCM.
        fun validText(text:String):Boolean =
            text.length in 1..MAX_TEXT && text.isNotBlank() && '\u0000' !in text &&
            runCatching { JSONObject.quote(text).encodeToByteArray(throwOnInvalidSequence=true).size <= 393000 }.getOrDefault(false)
        const val MAX_MEDIA = 128L * 1024 * 1024
        const val FRAME = 256 * 1024
        private val shared by lazy { OkHttpClient() }
        private val rng = SecureRandom()
        private fun random(n: Int) = ByteArray(n).also(rng::nextBytes)
        private fun token(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        fun pageUrl(raw: String): String? {
            val u = raw.trim().toHttpUrlOrNull() ?: return null
            if (!u.isHttps || u.username.isNotEmpty() || u.password.isNotEmpty() || u.fragment != null ||
                u.query != null || u.toString().length > 144) return null
            return u.toString()
        }
        fun publicCard(c: Card): Card {
            fun plain(s: String) = s.filterNot(Char::isISOControl).trim()
            fun list(source: List<Entry>) = source.map {
                Entry(plain(it.value), when (it.label.lowercase()) {
                    "home","mobile","work","fax","pager" -> it.label.lowercase()
                    else -> "other"
                })
            }.filter { it.value.isNotEmpty() }.distinct()
            val full = plain(c.display)
            val parts = c.name.take(5).map(::plain)
            val rendered = listOf(3,1,2,0,4).mapNotNull(parts::getOrNull).filter(String::isNotBlank).joinToString(" ")
            // Do not leak a hidden legal name behind a different display name.
            val name = if (rendered == full) parts else listOf("",full,"","","")
            val card = Card(full,name,phones=list(c.phones),emails=list(c.emails),
                company=plain(c.company),title=plain(c.title),look=c.look.checked().copy(label=""))
            require(card.display.length in 1..256 && card.title.length <= 256 && card.company.length <= 256)
            val fields=card.phones.size + card.emails.size
            require(fields<=16 && (fields>0 || card.look.links.isNotEmpty()))
            require((card.phones+card.emails).all { it.value.length <= 256 })
            return card
        }
        internal fun decodeReply(bytes:ByteArray): ReceivedCard? {
            try {
                require(bytes.size <= 4096)
                val obj = JSONObject(bytes.decodeToString(throwOnInvalidSequence=true))
                if (obj.getString("action") == "skip") return null
                require(obj.getString("action") == "share")
                fun field(k:String) = (obj.get(k) as String).trim()
                val name = field("name")
                val phone = field("phone")
                val email = field("email")
                require(name.length in 1..200 && (phone.isNotBlank() || email.isNotBlank()))
                require(email.length <= 240)
                val card = Draft(given=name,mobile=phone,email=email).build()
                return ReceivedCard(card,VCard.encode(card).toByteArray())
            } catch (_: Exception) {
                throw BadContact("Check their name and number or email, then start a fresh exchange.")
            }
        }
    }
    private val route = token(random(24))
    private val raw = random(32)
    private val key = SecretKeySpec(raw,"AES")
    private val base = requireNotNull(pageUrl(page))
    private val fragment = "#tw1." + route + "." + token(raw) + "."
    private var fromPixel=false
    var nativePeer=false
        private set
    private var appsOnly=false
    private var tapReturn=false
    /** Set only on a complete NFC contact read. Never set for QR. */
    fun enableTapReturn()=apply {
        check(content!=null && !started.get())
        tapReturn=true
    }
    private var webReceipt=false
    private var inbox:PersonalCards?=null
    private var onStored:((PersonalCard)->Unit)?=null
    /** Configure before the handoff. A background receipt requires a readable inbox file. */
    fun confirmReplies(destination:PersonalCards?=null,stored:(PersonalCard)->Unit={})=apply {
        check(content!=null && !started.get())
        webReceipt=true
        inbox=destination
        onStored=stored
    }
    fun sender(pixel:Boolean,onlyApps:Boolean=false)=apply {
        check(!started.get())
        fromPixel=pixel
        appsOnly=onlyApps
    }
    // Eight URL-safe query characters as before. The tag version is a routing
    // hint only. All transfer secrets and the one-time route stay in the fragment.
    private val readerPrefix by lazy { base + "?tap=" + (if(fromPixel)"T4P" else "T4A") +
        token(random(4)).take(5) + fragment }
    private val until by lazy { clock() + SECONDS * 1000L }
    init { if (!waitForTap) until }
    val url by lazy { base + fragment + until }
    val readerUrl by lazy { readerPrefix + until }
    // The last fragment segment marks a clipboard invitation. A Pixel receiver
    // can open a text invitation from another brand. Regular invitations are unchanged.
    fun textReaderUrl(fromPixel:Boolean):String {
        check(content==null)
        return readerUrl + if(fromPixel) ".p" else ".c"
    }
    // NFC and QR both carry a fresh HTTPS link, for media as well as contacts.
    fun browserTag(onRead:()->Unit)=Type4Tag.browser(readerUrl,onRead)
    internal val expiresAt get()=until
    // The relay callback runs on an IO thread. Resolve a receipt racing a new
    // complete read here, before either result gets posted to the UI thread.
    private enum class Delivery { WAITING, CONFIRMED, REPLACED }
    private val delivery=AtomicReference(Delivery.WAITING)
    internal val receiptConfirmed get()=delivery.get()==Delivery.CONFIRMED
    internal fun confirmReceipt()=delivery.compareAndSet(Delivery.WAITING,Delivery.CONFIRMED)
    internal fun replaceIfWaiting():Boolean {
        if (!delivery.compareAndSet(Delivery.WAITING,Delivery.REPLACED)) return false
        close()
        return true
    }
    private val client by lazy { transport.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES).cache(null)
        .connectTimeout(15,TimeUnit.SECONDS).readTimeout(SECONDS.toLong(),TimeUnit.SECONDS)
        .callTimeout(SECONDS.toLong(),TimeUnit.SECONDS).build() }
    private val content = card?.let(::publicCard)
    private val started = AtomicBoolean()
    private val closed = AtomicBoolean()
    @Volatile private var call: Call? = null
    @Volatile private var assistCall: Call? = null

    private fun crypt(mode: Int, kind: String, iv: ByteArray, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode,key,GCMParameterSpec(128,iv))
        cipher.updateAAD("Twinwave/1/$route/$kind".toByteArray())
        return cipher.doFinal(bytes)
    }
    private var glow=Glow.MINT
    private var connected:(()->Unit)?=null
    fun presentation(color:Glow, onConnected:(()->Unit)?=null) {
        check(!started.get())
        glow=color
        connected=onConnected
    }
    private fun JSONObject.tint()=apply {
        // Mint is implicit for compatibility with existing one-field media manifests.
        if(glow!=Glow.MINT)put("glow",glow.name)
    }
    private fun offer(requestAssist:Boolean): ByteArray {
        val content = requireNotNull(content)
        val bytes = JSONObject().tint().put("name",content.display)
            .put("style",content.look.style).put("photo",content.look.jpeg)
            .put("links",JSONArray(content.look.links.map { JSONObject().put("name",it.label).put("url",it.value) }))
            .put("job",listOf(content.title,content.company).filter(String::isNotBlank).joinToString(" · "))
            .put("phones",JSONArray(content.phones.map { it.value }))
            .put("emails",JSONArray(content.emails.map { it.value }))
            .put("vcard",VCard.encode(content)).apply {
                if(requestAssist) put("assist",true)
                if(nativePeer && tapReturn)put("tapReturn",true)
                if(webReceipt && !nativePeer)put("replyReceipt",if(inbox!=null)"inbox" else "screen")
            }.toString().toByteArray()
        val iv = random(12)
        return (iv + crypt(Cipher.ENCRYPT_MODE,"card",iv,bytes)).also { require(it.size <= 393216) }
    }
    private fun ensureOpen() {
        if (closed.get() || clock() >= until) throw IOException("Session closed")
    }
    private fun request(kind: String, data: ByteArray? = null, stream:RequestBody? = null): ByteArray {
        ensureOpen()
        val req = Request.Builder().url(RELAY+"/$route-$kind")
            .header("Cache-Control","no-store").header("Accept-Encoding","identity")
        if (stream!=null) req.put(stream) else if (data!=null) req.put(data.toRequestBody("application/octet-stream".toMediaType()))
        val op = client.newCall(req.build())
        if(kind=="accepted")op.timeout().timeout(8,TimeUnit.SECONDS)
        call = op
        ensureOpen()
        op.execute().use { response ->
            val b = response.body ?: throw IOException()
            val cap=if(nativePeer && kind=="reply")393216L else 8192L
            if (response.code != 200 || b.contentLength()>cap || b.source().request(cap+1))
                throw IOException("No transfer")
            val result = b.source().readByteArray()
            ensureOpen()
            return result
        }
    }

    // Classification is a compatibility preference, not device attestation.
    // No outgoing payload (even file names) before the authenticated hello.
    private fun signal(kind:String):Boolean {
        val box=request(kind)
        require(box.size==29)
        val value=crypt(Cipher.DECRYPT_MODE,kind,box.copyOf(12),box.copyOfRange(12,29)).single()
        if(kind=="hello") {
            nativePeer=value==NativeInvite.HELLO
            if(nativePeer)return true
            if(appsOnly)return false
        }
        return value==1.toByte()
    }
    private fun awaitPhone() {
        if (!signal("hello")) throw UnsupportedPhone()
        connected?.invoke()
    }

    /** One inline message, with no file manifest, attachment, or contact reply. */
    fun sendText(text:String) {
        check(content==null && started.compareAndSet(false,true))
        try {
            require(validText(text))
            val info=JSONObject().tint().put("text",text).toString().encodeToByteArray(throwOnInvalidSequence=true)
            require(info.size<=393216-28)
            awaitPhone()
            val nonce=random(12)
            val receipt=request("card",nonce+crypt(Cipher.ENCRYPT_MODE,"card",nonce,info))
            if (!confirmed(receipt.decodeToString()) || !signal("received"))
                throw IOException("No browser confirmation")
        } finally { close() }
    }

    fun sendMedia(files:List<Payload>, progress:(Long)->Unit) {
        check(content==null && started.compareAndSet(false,true))
        try {
            require(files.size in 1..MAX_FILES)
            require(files.all { it.item.size in 1..MAX_MEDIA && it.file.length()==it.item.size })
            require(files.sumOf { it.item.size } <= MAX_MEDIA)
            val list=JSONArray()
            for ((item,_) in files) list.put(JSONObject().put("name",item.name)
                .put("type",item.type.take(128)).put("size",item.size))
            val info=JSONObject().tint().put("files",list).toString().toByteArray()
            require(info.size<=65536)
            awaitPhone()
            val nonce=random(12)
            val report=request("card",nonce + crypt(Cipher.ENCRYPT_MODE,"card",nonce,info))
            if (!confirmed(report.decodeToString())) throw IOException()
            val body=object:RequestBody() {
                override fun isOneShot()=true
                override fun contentType()="application/octet-stream".toMediaType()
                override fun contentLength()=files.sumOf { it.item.size + 28L*((it.item.size+FRAME-1)/FRAME) }
                override fun writeTo(sink:BufferedSink) {
                    var sent=0L
                    files.forEachIndexed { i,file ->
                        file.file.inputStream().use { source ->
                            var left=file.item.size
                            var index=0
                            while(left>0) {
                                ensureOpen()
                                val bytes=ByteArray(minOf(left,FRAME.toLong()).toInt())
                                var offset=0
                                while (offset<bytes.size) {
                                    val n=source.read(bytes,offset,bytes.size-offset)
                                    if(n<1) throw IOException()
                                    offset+=n
                                }
                                val iv=random(12)
                                sink.write(iv).write(crypt(Cipher.ENCRYPT_MODE,"media/$i/$index",iv,bytes))
                                index++
                                left-=offset
                                sent+=offset
                                progress(sent)
                            }
                        }
                    }
                }
            }
            if (!confirmed(request("media",stream=body).decodeToString()) || !signal("received"))
                throw IOException("No browser confirmation")
        } finally { close() }
    }

    // Optional one-byte browser decision. It is independent from the reply:
    // a missing or malformed signal must never delay contact exchange.
    private fun listenForAssist(onEligible:()->Unit) {
        if (closed.get() || !receiptConfirmed) return
        val request=Request.Builder().url(RELAY+"/$route-assist")
            .header("Cache-Control","no-store").header("Accept-Encoding","identity").build()
        val op=client.newCall(request)
        op.timeout().timeout(9,TimeUnit.SECONDS)
        assistCall=op
        if (closed.get()) { op.cancel();return }
        op.enqueue(object:Callback {
            override fun onFailure(call:Call,e:IOException) = Unit
            override fun onResponse(call:Call,response:Response) {
                val allowed=runCatching {
                    response.use {
                        val body=it.body ?: return@use false
                        if (it.code!=200 || body.contentLength()>29 || body.source().request(30)) return@use false
                        val box=body.source().readByteArray()
                        if (box.size!=29) return@use false
                        val bit=crypt(Cipher.DECRYPT_MODE,"assist",box.copyOf(12),box.copyOfRange(12,29))
                        bit.contentEquals(byteArrayOf(1))
                    }
                }.getOrDefault(false)
                if (allowed && !closed.get() && clock()<until) onEligible()
            }
        })
    }

    fun run(sent:()->Unit):ReceivedCard?=exchange(sent,null)
    fun runWithAssist(sent:()->Unit, onEligible:()->Unit):ReceivedCard?=exchange(sent,onEligible)

    // Resume an interrupted long poll only. Never repeat an upload or reprocess
    // a reply that reached validation. The original invitation deadline applies.
    private fun waitForReply():ByteArray {
        var retries=0
        while(true) {
            try { return request("reply") }
            catch(e:IOException) {
                if(!webReceipt || nativePeer || retries>=3 || until-clock()<2000)throw e
                ensureOpen()
                Thread.sleep(300L shl retries++)
            }
        }
    }
    private fun acceptReply(replyIv:ByteArray) {
        // Bind the receipt to the exact reply. A relay status alone is insufficient.
        val iv=random(12)
        val envelope=iv+crypt(Cipher.ENCRYPT_MODE,"accepted",iv,replyIv)
        request("accepted",envelope)
    }

    /** A null return is an explicit decision to keep only the Pixel card. */
    private fun exchange(sent:()->Unit, onEligible:(()->Unit)?):ReceivedCard? {
        check(started.compareAndSet(false,true))
        try {
            awaitPhone()
            val report = request("card",offer(onEligible!=null && !nativePeer))
            if (!confirmed(report.decodeToString())) throw IOException("Unconfirmed delivery")
            if (nativePeer && !signal("received")) throw IOException("No app confirmation")
            if (!confirmReceipt()) throw IOException("Session replaced")
            sent()
            // Native peers already confirmed the decoded card on "received".
            // Only browsers need the separate device eligibility signal.
            if (onEligible!=null) runCatching {
                if (nativePeer) onEligible() else listenForAssist(onEligible)
            }
            val box = waitForReply()
            require(box.size in 29..(if(nativePeer)393216 else 4124))
            val plain = crypt(Cipher.DECRYPT_MODE,"reply",box.copyOfRange(0,12),box.copyOfRange(12,box.size))
            var automatic=false
            val result = if(nativePeer) NativeTransfer.parseReply(plain) { automatic=true } else decodeReply(plain)
            require(!automatic || tapReturn)
            ensureOpen()
            if(result!=null) {
                inbox?.let { destination->
                    val committed=destination.saveReply(result)
                    runCatching { onStored?.invoke(committed) }
                }
                // Receipt loss cannot discard a reply already committed.
                if(automatic || (webReceipt && !nativePeer))runCatching { acceptReply(box.copyOf(12)) }
            }
            return result
        } finally { close() }
    }
    override fun close() {
        closed.set(true)
        call?.cancel()
        assistCall?.cancel()
    }
}
