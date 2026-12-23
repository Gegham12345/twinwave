// Test-only 0.10 protocol fixture, excluded from the installed app.
package app.twinwave.core

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A single browser GET paired to a single foreground PUT via Piping Server.
 * No request (even a preflight) until the user opts in and either a complete
 * tag read or the explicit QR action triggers send(). HTTPS ends at the relay.
 */
class InternetShare(
    private val data: Payload,
    origin: String = DEFAULT,
    transport: OkHttpClient = shared
) : Closeable {
    companion object {
        const val DEFAULT = "https://ppng.io"
        private val shared by lazy { OkHttpClient() }
        private val rng = SecureRandom()

        // Only a bare HTTPS origin is supported. Reject credentials, query, fragment,
        // custom paths and ambiguous spellings in the user-visible approval dialog.
        fun canonical(raw: String): String? {
            val s = raw.trim()
            if (!s.matches(Regex("https://[A-Za-z0-9.-]+(:[0-9]{1,5})?/?"))) return null
            val u = s.toHttpUrlOrNull() ?: return null
            if (!u.isHttps || u.host.length > 120 || u.host.isEmpty()) return null
            return u.toString().removeSuffix("/")
        }
        internal fun confirmed(text: String): Boolean =
            text.contains("received successfully",true) && !text.contains("aborted",true) &&
                !text.contains("[ERROR]",true)
    }
    private val format = requireNotNull(BrowserHost.format(data.item)) { "Choose a photo or contact." }
    val relay = requireNotNull(canonical(origin)) { "Enter a plain HTTPS server address." }
    private val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(rng::nextBytes))
    val url = relay + "/" + key + "/" + format.name
    private val client = transport.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .cookieJar(CookieJar.NO_COOKIES).cache(null)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS).callTimeout(125, TimeUnit.SECONDS).build()
    private val closed = AtomicBoolean()
    private val started = AtomicBoolean()
    @Volatile private var call: Call? = null

    fun send(onProgress: (Long) -> Unit) {
        check(started.compareAndSet(false,true) && !closed.get()) { "This transfer has ended." }
        require(data.item.size > 0 && data.file.length() == data.item.size) { "Select the file again." }
        val body = object : RequestBody() {
            override fun contentType() = format.mime.toMediaType()
            override fun contentLength() = data.item.size
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                data.file.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    var stamp = System.nanoTime()
                    while (total < contentLength()) {
                        if (closed.get()) throw IOException("Canceled")
                        val n = input.read(buf,0,minOf(buf.size.toLong(),contentLength()-total).toInt())
                        if (n < 0) throw EOFException("Input ended early")
                        sink.write(buf,0,n)
                        total += n
                        val now = System.nanoTime()
                        if (now-stamp > 80_000_000L) { onProgress(total); stamp = now }
                    }
                    sink.flush()
                    onProgress(total)
                }
            }
        }
        val request = Request.Builder().url(url)
            .header("Content-Disposition","inline; filename=\"" + format.name + "\"")
            .header("Cache-Control","no-store").put(body).build()
        val transfer = client.newCall(request)
        call = transfer
        try {
            if (closed.get()) { transfer.cancel(); throw IOException("Canceled") }
            transfer.execute().use { response ->
                if (response.code != 200) throw IOException("Relay declined transfer")
                val source = response.body?.source() ?: throw IOException("No result")
                if (source.request(8193)) throw IOException("Unexpected response")
                val report = source.readUtf8()
                if (closed.get() || !confirmed(report)) throw IOException("Missing transfer confirmation")
            }
        } finally { close() }
    }

    override fun close() {
        closed.set(true)
        call?.cancel()
    }
}
