// Test-only 0.10 protocol fixture, excluded from the installed app.
package app.twinwave.core

import okhttp3.*
import java.io.Closeable
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class ReturnMode(val form: String) { FILE("file"), TEXT("text") }


/** Only the form URL goes in the tag. Reading it cannot fetch the Pixel's selection.
 * The Piping Server form uses POST multipart, and the server returns its first part
 * to a single waiting GET. Never open a browser-supplied filename or URI on Android.
 */
class InternetReceive(
    val mode: ReturnMode,
    origin: String = InternetShare.DEFAULT,
    transport: OkHttpClient = shared
) : Closeable {
    companion object {
        const val SECONDS = 180
        private val shared by lazy { OkHttpClient() }
        private val rng = SecureRandom()
        private const val FILE_HELP = "Choose one .vcf contact in version 3.0 or 4.0. Start a new request to retry."
        private const val TEXT_HELP = "Start again and enter a name, then a phone or email, each on a separate line."
        private fun typed(text: String): Card {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            require(lines.size in 2..3)
            val (emails, phones) = lines.drop(1).partition { '@' in it }
            require(emails.size <= 1 && phones.size <= 1)
            val phone = phones.firstOrNull().orEmpty().replace('\u00a0',' ').replace('\u202f',' ')
                .replace('\u2011','-').replace('\u2013','-')
            return Draft(given=lines.first(),mobile=phone,email=emails.firstOrNull().orEmpty()).build()
        }
        internal fun parse(mode: ReturnMode, data: ByteArray): ReceivedCard {
            try {
                val s = data.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
                require('\u0000' !in s)
                val c = if (mode == ReturnMode.TEXT) typed(s) else VCard.decode(s)
                // Keep Android's preview and the native contact editor well within IPC limits.
                val count = c.phones.size + c.emails.size + c.urls.size + c.addresses.size
                require(count <= 64 && c.display.length <= 512 && c.name.all { it.length <= 512 })
                require(c.preview().length <= 32000)
                return ReceivedCard(c,if (mode == ReturnMode.FILE) data else VCard.encode(c).toByteArray())
            } catch (_: Exception) {
                throw BadContact(if (mode == ReturnMode.FILE) FILE_HELP else TEXT_HELP)
            }
        }
    }

    val relay = requireNotNull(InternetShare.canonical(origin))
    private val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(rng::nextBytes))
    // "path" is resolved relative to the relay root by its built-in upload form.
    val url = relay + "/noscript?path=" + key + "&mode=" + mode.form
    private val client = transport.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES).cache(null)
        .connectTimeout(15,TimeUnit.SECONDS).readTimeout(SECONDS.toLong(),TimeUnit.SECONDS)
        .callTimeout(SECONDS.toLong(),TimeUnit.SECONDS).build()
    private val started = AtomicBoolean()
    private val closed = AtomicBoolean()
    @Volatile private var call: Call? = null

    fun receive(): ReceivedCard {
        check(started.compareAndSet(false,true) && !closed.get())
        val request = Request.Builder().url(relay + "/" + key).get()
            .header("Cache-Control","no-store, no-cache").header("Accept-Encoding","identity").build()
        val transfer = client.newCall(request)
        call = transfer
        try {
            if (closed.get()) throw IOException("Canceled")
            transfer.execute().use { res ->
                if (res.code != 200) throw IOException("Transfer unavailable")
                val body = res.body ?: throw IOException("Missing response")
                val max = if (mode == ReturnMode.FILE) VCard.MAX_BYTES.toLong() else 4096L
                if (body.contentLength() > max || body.source().request(max + 1))
                    throw BadContact(if (mode == ReturnMode.FILE)
                        "Card over 4 MiB. Try again without the contact photo." else TEXT_HELP)
                val bytes = body.source().readByteArray()
                if (body.contentLength() >= 0 && bytes.size.toLong() != body.contentLength())
                    throw IOException("Incomplete transfer")
                val contact = parse(mode,bytes)
                if (closed.get()) throw IOException("Canceled")
                return contact
            }
        } finally { close() }
    }

    override fun close() {
        closed.set(true)
        call?.cancel()
    }
}
