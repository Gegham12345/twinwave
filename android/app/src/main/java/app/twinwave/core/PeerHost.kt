package app.twinwave.core

import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import java.io.*
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

const val LIMIT = 8L * 1024 * 1024 * 1024

fun safeName(raw: String): String = raw.substringAfterLast('/').substringAfterLast('\\')
    .replace(Regex("[\\p{Cc}\\p{Cf}:]"), "_").trim(' ','.')
    .let { name -> if (name.toByteArray().size <= 220) name else "shared." +
        name.substringAfterLast('.', "bin").take(12).filter(Char::isLetterOrDigit) }
    .ifBlank { "shared.bin" }

data class Item(val name: String, val size: Long, val type: String) {
    init { require(size in 0..LIMIT) { "Choose a file up to 8 GiB" } }
    fun json() = JSONObject().put("name",name).put("size",size).put("type",type)
    companion object {
        fun from(j: JSONObject): Item {
            val type = j.getString("type")
            require(type.matches(Regex("[A-Za-z0-9.+_-]{1,64}/[A-Za-z0-9.+_-]{1,100}")))
            return Item(safeName(j.getString("name")), j.getLong("size"), type)
        }
    }
}
data class Payload(val item: Item, val file: File)

internal fun DataInputStream.frame(): JSONObject {
    val n = readInt()
    require(n in 1..16384) { "Invalid control frame" }
    return JSONObject(ByteArray(n).also { readFully(it) }.toString(Charsets.UTF_8))
}
internal fun DataOutputStream.frame(j: JSONObject) {
    val bytes = j.toString().toByteArray()
    require(bytes.size in 1..16384)
    writeInt(bytes.size)
    write(bytes)
    flush()
}
internal fun pipe(source: InputStream, sink: OutputStream, size: Long, progress: (Long) -> Unit) {
    val buf = ByteArray(128 * 1024)
    var count = 0L
    var tick = System.nanoTime()
    while (count < size) {
        val n = source.read(buf, 0, minOf(buf.size.toLong(), size-count).toInt())
        if (n < 0) throw EOFException("The transfer stopped early")
        sink.write(buf,0,n)
        count += n
        val now = System.nanoTime()
        if (now - tick > 60_000_000) { progress(count); tick = now }
    }
    sink.flush()
    progress(count)
}

// One instance per invitation. A valid hello consumes the invitation even if the user refuses.
class PeerHost(private val address: InetAddress, private val outbound: Payload?, private val directory: File) : Closeable {
    private val stopped = AtomicBoolean()
    private val decision = CompletableFuture<Boolean>()
    @Volatile private var server: SSLServerSocket? = null
    @Volatile private var client: SSLSocket? = null
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private val secret = b64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
    fun decide(accept: Boolean) { decision.complete(accept) }
    override fun close() {
        stopped.set(true)
        decision.complete(false)
        runCatching { server?.close() }
        runCatching { client?.close() }
    }

    interface Events {
        fun invite(text: String)
        fun match(code: String, item: Item)
        fun start(item: Item)
        fun progress(bytes: Long)
    }

    fun run(events: Events, lifetimeMs: Long = 120_000): Payload? {
        val leaf = HeldCertificate.Builder().ecdsa256().commonName("Twinwave")
            .duration(2,TimeUnit.HOURS).addSubjectAlternativeName(address.hostAddress!!).build()
        val pin = b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(leaf.certificate.encoded))
        val context = HandshakeCertificates.Builder().heldCertificate(leaf).build().sslContext()
        val listener = context.serverSocketFactory.createServerSocket(0, 2, address) as SSLServerSocket
        server = listener
        try {
            listener.enabledProtocols = arrayOf("TLSv1.3")
            check(!stopped.get())
            val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(lifetimeMs)
            events.invite(listOf("TW1",address.hostAddress,listener.localPort,secret,pin,
                if (outbound == null) "U" else "D").joinToString("|"))
            while (!stopped.get()) {
                val remaining = TimeUnit.NANOSECONDS.toMillis(until-System.nanoTime()).toInt()
                if (remaining <= 0) break
                listener.soTimeout = minOf(1000, remaining)
                val socket = try { listener.accept() as SSLSocket } catch (_: SocketTimeoutException) { continue }
                client = socket
                var consumed = false
                try {
                    socket.use { s ->
                        check(!stopped.get())
                        s.soTimeout = minOf(5000, remaining)
                        s.startHandshake()
                        val input = DataInputStream(BufferedInputStream(s.inputStream, 128*1024))
                        val output = DataOutputStream(BufferedOutputStream(s.outputStream, 128*1024))
                        val hello = input.frame()
                        if (System.nanoTime() >= until || !MessageDigest.isEqual(secret.toByteArray(),
                                hello.getString("token").toByteArray())) return@use
                        consumed = true
                        listener.close()
                        val code = hello.getString("code")
                        require(code.matches(Regex("[0-9]{6}")))
                        val item = outbound?.item ?: Item.from(hello.getJSONObject("item"))
                        events.match(code, item)
                        check(decision.get(60,TimeUnit.SECONDS)) { "Declined" }
                        s.soTimeout = 60_000
                        if (outbound == null) {
                            directory.mkdirs()
                            require(directory.usableSpace > item.size + 32L*1024*1024) { "Insufficient storage" }
                        }
                        output.frame(JSONObject().put("ready",true).put("item",item.json()))
                        events.start(item)
                        if (outbound != null) {
                            outbound.file.inputStream().use { pipe(it,output,item.size,events::progress) }
                            check(input.frame().getBoolean("ok")) { "Peer did not acknowledge receipt" }
                            return null
                        }
                        val dir = File(directory, java.util.UUID.randomUUID().toString())
                        check(dir.mkdir()) { "Could not create private inbox" }
                        val file = File(dir, item.name)
                        try {
                            file.outputStream().buffered(128*1024).use { pipe(input,it,item.size,events::progress) }
                            output.frame(JSONObject().put("ok",true))
                            return Payload(item,file)
                        } catch (t: Throwable) {
                            dir.deleteRecursively()
                            throw t
                        }
                    }
                } catch (e: Exception) {
                    if (consumed || stopped.get()) throw e
                    // A bad hello or an unrelated LAN probe must not consume the valid invitation.
                } finally { client = null }
            }
            throw SocketTimeoutException("Pairing expired. Start a new session.")
        } finally { close() }
    }
}
