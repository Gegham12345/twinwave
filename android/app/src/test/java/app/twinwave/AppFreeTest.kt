package app.twinwave

import app.twinwave.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.*
import java.nio.file.Files
import java.util.concurrent.*

class AppFreeTest {
    private fun hex(value: String) = value.replace(" ","").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun Type4Tag.x(cmd: String): ByteArray {
        val r = respond(hex(cmd))
        assertArrayEquals(hex("9000"),r.copyOfRange(r.size-2,r.size))
        return r.copyOfRange(0,r.size-2)
    }
    private fun select(t: Type4Tag) {
        t.x("00 A4 04 00 07 D2760000850101 00")
        t.x("00A4000C02E103")
        val cc = t.x("00B000000F")
        assertArrayEquals(hex("000F2000FF00FF0406E104040000FF"),cc)
        t.x("00A4000C02E104")
    }
    @Test fun ordinaryPhotoAndContactTapsAreAlwaysHttpsUris() {
        val urls=mutableSetOf<String>()
        for (card in listOf(null,Card("Ari",phones=listOf(Entry("+12025550123"))),null)) {
            Exchange(card,"https://example.test/").use { exchange ->
                var reads=0
                val tag=exchange.browserTag { reads++ }
                select(tag)
                val first=tag.x("00B0000010")
                assertEquals(0,reads)
                val full=first+tag.x("00B0001000")
                assertEquals(1,reads)
                assertArrayEquals(hex("D101"),full.copyOfRange(2,4))
                assertArrayEquals(hex("5504"),full.copyOfRange(5,7))
                val url="https://"+full.copyOfRange(7,full.size).decodeToString()
                assertEquals(exchange.readerUrl,url)
                assertTrue(url.startsWith("https://example.test/?tap="))
                assertTrue(urls.add(url.substringBefore('#')))
                assertFalse(url.contains(Type4Tag.QUICK_MIME))
                tag.x("00B0000000")
                assertEquals(1,reads)
            }
        }
    }

    @Test fun quickTapContainsOnlyMimeAndVersionAndFiresOnce() {
        var seen=0
        val t=Type4Tag.quick { seen++ }
        select(t)
        val head=t.x("00B0000005")
        assertEquals(0,seen)
        val rest=t.x("00B0000500")
        assertEquals(1,seen)
        val mime=Type4Tag.QUICK_MIME.toByteArray()
        val expected=byteArrayOf(0xd2.toByte(),mime.size.toByte(),1)+mime+byteArrayOf(1)
        assertArrayEquals(byteArrayOf(0,expected.size.toByte())+expected,head+rest)
        t.reset()
        select(t)
        t.x("00B0000000")
        assertEquals(1,seen)
    }
    @Test fun mimeAndPixelSelection() {
        fun mime(vararg types:String)=QuickBatch.type(types.map { Item("test",10,it) })
        assertEquals("image/jpeg",mime("image/jpeg"))
        assertEquals("image/*",mime("image/jpeg","image/heic"))
        assertEquals("*/*",mime("image/jpeg","video/mp4"))
        assertTrue(QuickBatch.skipDevice("Google","Pixel 9 Pro"))
        assertFalse(QuickBatch.skipDevice("HUAWEI","JAD-LX9"))
        assertThrows(IllegalArgumentException::class.java){ mime() }
    }
    @Test fun ndefURLAndFragmentedRead() {
        val url = "http://192.168.1.27:35432/token-aBc"
        var count = 0
        val t = Type4Tag.browser(url) { count++ }
        select(t)
        val length = t.x("00B0000002")
        val first = t.x("00B0000206")
        assertEquals(0,count)
        val last = t.x("00B0000800")
        val record = first+last
        assertEquals(record.size,length[1].toInt())
        assertArrayEquals(hex("D101"),record.copyOfRange(0,2))
        assertEquals(record.size-4,record[2].toInt())
        assertArrayEquals(hex("5503"),record.copyOfRange(3,5))
        assertEquals(url,"http://"+record.copyOfRange(5,record.size).decodeToString())
        assertEquals(1,count)
        t.x("00B0000000")
        assertEquals(1,count)
        t.reset()
        assertArrayEquals(hex("6986"), t.respond(hex("00b0000002")))
    }
    @Test fun secureLinkTriggersAfterRead() {
        var seen = false
        val t = Type4Tag.browser("https://example.test/") { seen = true }
        select(t)
        assertFalse(seen)
        val data = t.x("00B0000000")
        assertTrue(seen)
        assertEquals('U'.code,data[5].toInt())
        assertEquals(4,data[6].toInt())
        assertFalse(data.decodeToString().contains("http"))
    }
    @Test fun readOnlyAndMalformedNfc() {
        val t = Type4Tag.browser("https://example.test/") { fail("no read expected") }
        assertArrayEquals(hex("6a82"),t.respond(hex("00A4040007F0545741564501")))
        assertArrayEquals(hex("6a82"),t.respond(hex("00A4000C02E104")))
        select(t)
        assertArrayEquals(hex("6982"),t.respond(hex("00D600000100")))
        assertArrayEquals(hex("6b00"),t.respond(hex("00B00F0004")))
        for (cmd in listOf("00","00B00000","00A4000C02E1","00A4040007D2760000"))
            assertArrayEquals(hex("6700"), t.respond(hex(cmd)))
    }

    private class Listener : PeerHost.Events {
        val offered = CompletableFuture<URI>()
        val matched = CompletableFuture<String>()
        var bytes = -1L
        override fun invite(text: String) { offered.complete(URI(text)) }
        override fun match(code: String, item: Item) { matched.complete(code) }
        override fun start(item: Item) { bytes = 0 }
        override fun progress(bytes: Long) { this.bytes = bytes }
    }
    private val local = InetAddress.getByName("127.0.0.1")
    private fun request(u: URI, method: String, path: String=u.path, host: String=u.authority,
                        extra: String=""): ByteArray = Socket(local,u.port).use { sock ->
        sock.soTimeout=5000
        val head = method+" "+path+" HTTP/1.1\r\nHost: "+host+"\r\n"+extra+"Content-Length: 0\r\n\r\n"
        sock.getOutputStream().write(head.toByteArray())
        sock.getInputStream().readBytes()
    }
    private fun delivery(card: Boolean, allow: Boolean) {
        val body = if (card) VCard.encode(Card("Alex Rivera")).toByteArray()
            else ByteArray(3145729) { (it % 229).toByte() }
        val file = Files.createTempFile("private","tmp").toFile().apply { writeBytes(body) }
        val item = Item(if (card) "Secret.vcf" else "Secret.heic",file.length(),if (card) "text/vcard" else "image/heic")
        val host = BrowserHost(local,Payload(item,file))
        val l = Listener()
        try {
            val task = CompletableFuture.supplyAsync { host.run(l,10_000) }
            val u = l.offered.get(2,TimeUnit.SECONDS)
            assertEquals("http",u.scheme)
            assertTrue(request(u,"HEAD").decodeToString().endsWith("\r\n\r\n"))
            assertTrue(request(u,"GET","/").decodeToString().contains("404 Not Found"))
            assertTrue(request(u,"GET",host="evil.test").decodeToString().contains("404 Not Found"))
            val html = request(u,"GET").decodeToString()
            assertTrue(html.contains("200 OK"))
            assertTrue(html.contains("Cache-Control: no-store"))
            assertTrue(html.contains("Referrer-Policy: same-origin")) // WebKit sends Origin null with no-referrer.
            assertFalse(html.contains("Secret"))
            assertFalse(html.contains("Alex Rivera"))
            val target = Regex("action=\"([^\"]+)\"").find(html)!!.groupValues[1]
            val digits = Regex("<b>([0-9]{6})</b>").find(html)!!.groupValues[1]
            assertTrue(request(u,"GET",target).decodeToString().contains("404 Not Found"))
            assertTrue(request(u,"POST",target,extra="Origin: https://evil.test\r\n").decodeToString().contains("404 Not Found"))
            assertFalse(l.matched.isDone)
            val download = CompletableFuture.supplyAsync {
                request(u,"POST",target,extra="Origin: http://"+u.authority+"\r\n")
            }
            assertEquals(digits,l.matched.get(3,TimeUnit.SECONDS))
            assertFalse(download.isDone)
            assertEquals(-1L,l.bytes)
            host.decide(allow)
            val response = download.get(5,TimeUnit.SECONDS)
            val header = response.take(800).toByteArray().decodeToString().substringBefore("\r\n\r\n")
            if (allow) {
                task.get(5,TimeUnit.SECONDS)
                assertTrue(header.contains("200 OK"))
                assertTrue(header.contains("Content-Type: "+item.type))
                assertTrue(header.contains("Content-Length: "+item.size))
                assertArrayEquals(body,response.copyOfRange(header.toByteArray().size+4,response.size))
                assertEquals(item.size,l.bytes)
            } else {
                assertTrue(header.contains("403 Forbidden"))
                assertFalse(response.decodeToString().contains("Alex Rivera"))
                assertTrue(runCatching { task.get(3,TimeUnit.SECONDS) }.exceptionOrNull() is ExecutionException)
            }
            assertTrue(runCatching { request(u,"GET") }.isFailure)
        } finally { host.close(); file.delete() }
    }
    @Test fun cardByBrowser() = delivery(true,true)
    @Test fun imageByBrowser() = delivery(false,true)
    @Test fun declinedLink() = delivery(true,false)
    @Test fun expiryAndContentLimits() {
        assertNull(BrowserHost.format(Item("photo.svg",3,"image/svg+xml")))
        assertNull(BrowserHost.format(Item("a.html",2,"text/html")))
        val f = Files.createTempFile("empty",".vcf").toFile()
        val host = BrowserHost(local,Payload(Item("empty.vcf",0,"text/vcard"),f))
        try {
            val l = Listener()
            assertTrue(runCatching { host.run(l,50) }.exceptionOrNull() is SocketTimeoutException)
            assertTrue(runCatching { request(l.offered.get(),"GET") }.isFailure)
        } finally { f.delete() }
    }
}
