package app.twinwave

import app.twinwave.core.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ReturnTest {
    private val apple = ("BEGIN:VCARD\r\nVERSION:3.0\r\nN:Արամյան;Անի;;;\r\nFN:Անի Արամյան\r\n" +
        "item1.TEL;type=CELL;type=VOICE;type=pref:+1-202-555-0123\r\n" +
        "item1.X-ABLabel:_$!<Mobile>!\$_\r\nitem2.EMAIL;type=INTERNET:ani@example.test\r\n" +
        "item2.X-ABLabel:Studio\r\nPHOTO;ENCODING=b;TYPE=JPEG:/9j/\r\n 2Q==\r\nEND:VCARD\r\n").toByteArray()

    private fun server(bytes: ByteArray, code: Int = 200, unknownSize: Boolean = false, inspect: (Request)->Unit = {}) =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            inspect(request)
            val body = if (unknownSize) object: ResponseBody() {
                val buf = Buffer().write(bytes)
                override fun contentLength() = -1L
                override fun contentType() = null
                override fun source() = buf
            } else bytes.toResponseBody()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Test").body(body)
                .header("Location","https://redirect.example/")
                .header("Content-Disposition","form-data; name=bad; filename=../../bad.txt")
                .build()
        }.build()
    private fun receive(bytes: ByteArray, mode: ReturnMode = ReturnMode.FILE, unknown: Boolean = false) =
        InternetReceive(mode,transport=server(bytes,unknownSize=unknown)).receive()

    @Test fun privateFormAndSingleWaitingGet() {
        var calls = 0
        var get: Request? = null
        val s = InternetReceive(ReturnMode.FILE,"https://relay.example:9443/",server(apple) {
            calls++
            get = it
        })
        val form = s.url.toHttpUrl()
        assertEquals("/noscript",form.encodedPath)
        assertEquals("file",form.queryParameter("mode"))
        val key = requireNotNull(form.queryParameter("path"))
        assertTrue(key.matches(Regex("[A-Za-z0-9_-]{43}")))
        assertNotEquals(key,InternetReceive(ReturnMode.FILE).url.toHttpUrl().queryParameter("path"))
        assertEquals(0,calls)
        s.receive()
        assertEquals("https://relay.example:9443/"+key,get!!.url.toString())
        assertEquals("GET",get.method)
        assertNull(get.body)
        assertTrue(runCatching { s.receive() }.isFailure)
        assertEquals(1,calls)
    }
    @Test fun appleFilePreservesOriginalAndProducesGoogleFields() {
        val r = receive(apple,unknown=true)
        assertArrayEquals(apple,r.bytes)
        val person = People.create(r.card)
        assertEquals("Անի",person.getJSONArray("names").getJSONObject(0).getString("givenName"))
        assertEquals("mobile",person.getJSONArray("phoneNumbers").getJSONObject(0).getString("type"))
        assertEquals("Studio",person.getJSONArray("emailAddresses").getJSONObject(0).getString("type"))
        assertEquals("ani@example.test",r.card.emails.single().value)
    }
    @Test fun v4WithUris() {
        val card = "BEGIN:VCARD\nVERSION:4.0\nFN:Alex Test\nTEL;VALUE=uri:tel:+12025550123\nEMAIL:mailto:alex@example.test\nEND:VCARD"
        val r=receive(card.toByteArray())
        assertEquals("+12025550123",r.card.phones.single().value)
        assertEquals("alex@example.test",r.card.emails.single().value)
    }
    @Test fun textModeMakesVCardWithoutExport() {
        fun text(s:String)=receive(s.toByteArray(),ReturnMode.TEXT)
        val r=text("Անի Արամյան\r\n+1\u00a0202\u2011555-0123\r\nani@example.test\n")
        assertEquals("Անի Արամյան",r.card.display)
        assertEquals("+1 202-555-0123",r.card.phones.single().value)
        assertEquals(r.card,VCard.decode(r.bytes.decodeToString()))
        assertTrue(text("Alex\ntest@example.org").card.phones.isEmpty())
        assertTrue(text("Alex\n+12025550123").card.emails.isEmpty())
        assertEquals("text",InternetReceive(ReturnMode.TEXT).url.toHttpUrl().queryParameter("mode"))
    }
    @Test fun rejectsBrokenOrExtraCardsAndUnusableText() {
        for (bad in listOf(apple+apple,byteArrayOf(),apple.copyOf(80),byteArrayOf(0xff.toByte())+apple,
            "<html>offline</html>".toByteArray(),"BEGIN:VCARD\nVERSION:3.0\nEND:VCARD".toByteArray())) {
            assertThrows(BadContact::class.java) { receive(bad) }
        }
        for (bad in listOf("Name","Name\nwrong","A\na@example.test\nb@example.test","A\n123\n456",
            "A\n+123\nNOTE:foo","A\n123\nuser@x.org\nextra","A\u0000\n123")) {
            assertThrows(BadContact::class.java) { receive(bad.toByteArray(),ReturnMode.TEXT) }
        }
    }
    @Test fun limitsAlsoApplyWithoutContentLength() {
        for (unknown in listOf(true,false)) {
            assertThrows(BadContact::class.java) { receive(ByteArray(VCard.MAX_BYTES+1),unknown=unknown) }
            assertThrows(BadContact::class.java) { receive(ByteArray(4097),ReturnMode.TEXT,unknown) }
        }
        val longCard = VCard.encode(Card("Name",note="a".repeat(32001)))
        assertThrows(BadContact::class.java) { receive(longCard.toByteArray()) }
    }
    @Test fun noRedirectsNoDeliveryOnFailureOrCancellation() {
        for (status in listOf(302,403,502)) {
            var calls = 0
            val s = InternetReceive(ReturnMode.FILE,transport=server(apple,status) {calls++})
            assertTrue(runCatching { s.receive() }.isFailure)
            assertEquals(1,calls)
        }
        val s = InternetReceive(ReturnMode.FILE,transport=server(apple) { fail("network after close") })
        s.close()
        assertTrue(runCatching { s.receive() }.isFailure)
        assertThrows(IllegalArgumentException::class.java) { InternetReceive(ReturnMode.FILE,"http://relay.example") }
    }
    @Test fun cancelBeforeResponsePreventsPreview() {
        val request = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val s = InternetReceive(ReturnMode.FILE,transport=server(apple) {
            request.countDown()
            resume.await(3,TimeUnit.SECONDS)
        })
        var result: Result<ReceivedCard>? = null
        val worker = thread { result = runCatching { s.receive() } }
        assertTrue(request.await(3,TimeUnit.SECONDS))
        s.close()
        resume.countDown()
        worker.join(3000)
        assertTrue(result?.isFailure == true)
    }
    @Test fun nfcEncodesTheUploadPageForEachMode() {
        for (mode in ReturnMode.entries) {
            val url = InternetReceive(mode,"https://"+"a".repeat(60)+"."+"b".repeat(56)+".cc:9443").url
            var hits=0
            val tag=Type4Tag.browser(url) {hits++}
            fun send(s:String)=tag.respond(s.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            send("00A4040007D276000085010100")
            send("00A4000C02E104")
            send("00B0000002")
            assertEquals(0,hits)
            val data=send("00B0000000")
            assertEquals(4,data[6].toInt())
            assertEquals(url,"https://"+data.copyOfRange(7,data.size-2).decodeToString())
            assertEquals(1,hits)
        }
    }
}
