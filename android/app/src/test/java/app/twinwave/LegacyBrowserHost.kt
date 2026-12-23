// Test-only 0.10 protocol fixture, excluded from the installed app.
package app.twinwave.core

import java.io.*
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** Exactly one selected item, explicit opt-in, on a trusted LAN. Plain HTTP, no cloud service. */
class BrowserHost(private val address: InetAddress, private val payload: Payload) : Closeable {
    data class Format(val mime: String, val name: String, val card: Boolean = false)
    companion object {
        fun format(item: Item): Format? {
            val ext = item.name.substringAfterLast('.', "").lowercase()
            val type = item.type.lowercase()
            if (ext == "vcf" || type in setOf("text/vcard","text/x-vcard"))
                return Format("text/vcard; charset=utf-8","Contact.vcf",true)
            return when (type) {
                "image/jpeg", "image/jpg" -> Format("image/jpeg","Photo.jpg")
                "image/png" -> Format("image/png","Photo.png")
                "image/avif" -> Format("image/avif","Photo.avif")
                "image/webp" -> Format("image/webp","Photo.webp")
                "image/gif" -> Format("image/gif","Photo.gif")
                "image/heic" -> Format("image/heic","Photo.heic")
                "image/heif" -> Format("image/heif","Photo.heif")
                else -> null
            }
        }
    }
    private val format = requireNotNull(format(payload.item)) { "Use Quick Share for this file." }
    private val random = SecureRandom()
    private fun token() = Base64.getUrlEncoder().withoutPadding().encodeToString(
        ByteArray(24).also(random::nextBytes))
    private val path = "/" + token()
    private val stopped = AtomicBoolean()
    private val approved = CompletableFuture<Boolean>()
    @Volatile private var listener: ServerSocket? = null
    @Volatile private var current: Socket? = null
    fun decide(allow: Boolean) { approved.complete(allow) }
    override fun close() {
        stopped.set(true)
        approved.complete(false)
        runCatching { listener?.close() }
        runCatching { current?.close() }
    }

    private data class Request(val method: String, val target: String)
    // One request per connection. No file paths, uploads, proxies or request bodies.
    private fun request(socket: Socket, authority: String): Request? {
        val input = socket.getInputStream().buffered()
        val start = System.nanoTime()
        val data = ByteArray(16384)
        var n = 0
        while (true) {
            if (n == data.size || System.nanoTime()-start > 3_000_000_000L) return null
            val b = input.read()
            if (b == -1 || b == 0) return null
            data[n++] = b.toByte()
            if (n >= 4 && data[n-4] == 13.toByte() && data[n-3] == 10.toByte()
                && data[n-2] == 13.toByte() && data[n-1] == 10.toByte()) break
        }
        val lines = String(data,0,n-4,Charsets.ISO_8859_1).split("\r\n")
        val line = lines.first().split(' ')
        if (line.size != 3 || line[2] !in listOf("HTTP/1.0","HTTP/1.1")) return null
        var found = false
        for (header in lines.drop(1)) {
            if (!header.contains(':') || header.first().isWhitespace()) return null
            val v = header.substringAfter(':').trim()
            when (header.substringBefore(':').trim().lowercase()) {
                "host" -> { if (found || v != authority) return null; found = true }
                "origin" -> if (v != "http://" + authority) return null
                "transfer-encoding", "expect" -> return null
                "content-length" -> if (v != "0") return null
            }
        }
        if (!found) return null
        return Request(line[0],line[1])
    }

    private fun headers(out: OutputStream, status: String, type: String, length: Long, file: String? = null) {
        val head = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(type).append("\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            if (file != null) append("Content-Disposition: inline; filename=\"").append(file).append("\"\r\n")
            append("Connection: close\r\nCache-Control: no-store, private\r\n")
            append("Referrer-Policy: same-origin\r\nX-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\nX-Robots-Tag: noindex, nofollow\r\n")
            append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.US_ASCII))
    }

    private fun page(out: OutputStream, status: String, html: String, head: Boolean = false) {
        val bytes = html.toByteArray()
        headers(out,status,"text/html; charset=utf-8",bytes.size.toLong())
        if (!head) out.write(bytes)
        out.flush()
    }
    private data class Ticket(val ip: InetAddress, val code: String)

    fun run(events: PeerHost.Events, lifetimeMs: Long = 120000) {
        require(address.isSiteLocalAddress || address.isLoopbackAddress)
        check(payload.file.length() == payload.item.size)
        val server = ServerSocket(0,6,address)
        listener = server
        try {
            check(!stopped.get())
            val authority = requireNotNull(address.hostAddress) + ":" + server.localPort
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(lifetimeMs)
            val tickets = linkedMapOf<String,Ticket>()
            events.invite("http://" + authority + path)
            while (!stopped.get()) {
                val ms = (deadline-System.nanoTime())/1_000_000L
                if (ms <= 0) break
                server.soTimeout = minOf(ms,1000).toInt()
                val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                current = socket
                var claimed = false
                try {
                    socket.use { s ->
                        check(!stopped.get())
                        s.soTimeout = minOf(ms,2500).toInt()
                        val r = request(s,authority)
                        val out = s.getOutputStream().buffered(32768)
                        if (System.nanoTime() >= deadline) return@use
                        if (r != null && r.target == path && (r.method == "HEAD" || r.method == "GET")) {
                            val target = path + "/" + token() + "/" + format.name
                            val code = String.format(Locale.ROOT,"%06d",random.nextInt(1_000_000))
                            if (r.method == "GET") {
                                if (tickets.size >= 8) tickets.remove(tickets.keys.first())
                                tickets[target] = Ticket(s.inetAddress,code)
                            }
                            page(out,"200 OK",BrowserPage.render(format.card,target,code), r.method == "HEAD")
                            return@use
                        }
                        val ticket = if (r?.method == "POST") tickets[r.target] else null
                        if (ticket == null || s.inetAddress != ticket.ip) {
                            page(out,"404 Not Found","This invitation is unavailable.",r?.method == "HEAD")
                            return@use
                        }
                        claimed = true
                        server.close()
                        events.match(ticket.code,payload.item)
                        val allow = try { approved.get(45, TimeUnit.SECONDS) } catch (_: TimeoutException) { false }
                        if (!allow || stopped.get()) {
                            page(out,"403 Forbidden","The sender did not approve. Ask for a new invitation.")
                            throw IOException("Transfer declined or timed out.")
                        }
                        payload.file.inputStream().use { source ->
                            events.start(payload.item)
                            headers(out,"200 OK",format.mime,payload.item.size,format.name)
                            pipe(source,out,payload.item.size,events::progress)
                        }
                        return
                    }
                } catch (e: IOException) {
                    if (claimed || stopped.get()) throw e
                    // Browsers can speculatively connect and close without sending a request.
                } finally { current = null }
            }
            throw SocketTimeoutException("Link expired. Start a new browser share.")
        } finally { close() }
    }
}
