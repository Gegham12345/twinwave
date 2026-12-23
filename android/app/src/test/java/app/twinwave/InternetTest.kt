package app.twinwave

import app.twinwave.core.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class InternetTest {
    private val full = Draft("Անի","Սարգսյան","+374 00 000 000","+1 (202) 555-0169",
        "ani@example.test","work@example.test","A, B; Co","Designer",
        "https://example.test/portfolio","Line one\nLine two, with ; and \\")
    @Test fun userCardRoundTrip() {
        val card = full.build()
        val text = VCard.encode(card)
        assertTrue(text.contains("VERSION:3.0\r\n"))
        assertTrue(text.contains("FN:Անի Սարգսյան\r\n"))
        assertEquals(full,Draft.from(VCard.decode(text)))
        assertEquals("https://example.org",Draft(company="Studio",site="example.org").build().urls.single().value)
        assertEquals("Studio",Draft(company="Studio").build().display)
    }
    @Test fun badDraftIsRejectedBeforeSaving() {
        for (d in listOf(Draft(),full.copy(email="test"),full.copy(mobile="abc"),
            full.copy(site="javascript:alert(1)"),full.copy(site="https://user:pass@example.org"),
            full.copy(given="First\r\nNOTE:oops"),full.copy(note="x".repeat(1001)))) {
            assertTrue(runCatching { d.build() }.isFailure)
        }
    }
    @Test fun privateCollectionSurvivesRestartAndEdits() {
        val dir = Files.createTempDirectory("cards").toFile()
        try {
            val store = PersonalCards(dir)
            val a = store.save(full)
            val b = store.save(full.copy(given="Second"))
            assertNotEquals(a.id,b.id)
            assertEquals(2,PersonalCards(dir).all().size)
            val edit = store.save(full.copy(given="Changed"),a.id)
            assertEquals(a.id,edit.id)
            assertTrue(runCatching { store.save(Draft(),a.id) }.isFailure)
            assertEquals("Changed",PersonalCards(dir).all().single { it.id == a.id }.card.name[1])
            assertTrue(runCatching { store.remove("../outside") }.isFailure)
            store.remove(a.id)
            assertEquals(b,PersonalCards(dir).all().single())
            assertTrue(runCatching { store.save(full,a.id) }.isFailure)
            assertEquals(1,dir.listFiles()!!.size)
        } finally { dir.deleteRecursively() }
    }
    @Test fun httpsOnly() {
        assertEquals("https://ppng.io", InternetShare.canonical(" https://ppng.io/ "))
        assertEquals("https://example.org:8443",InternetShare.canonical("https://example.org:8443"))
        listOf("http://example.test","https://example.org/a","https://abc@host.com",
            "https://example.org?x=1","https://example.org#id","https://example.org:65536","file:///a")
            .forEach { assertNull(InternetShare.canonical(it)) }
    }

    private fun payloadTest(block: (Payload) -> Unit) {
        val temp = File.createTempFile("private",".vcf")
        try {
            temp.writeText(VCard.encode(full.build()))
            block(Payload(Item("Real Private Name.vcf",temp.length(),"text/vcard"),temp))
        } finally { temp.delete() }
    }
    private fun fake(code:Int=200, result:String="received successfully", onPut: (Request) -> Unit) =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            onPut(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("Test").header("Location","https://elsewhere.example/")
                .body(result.toResponseBody()).build()
        }.build()

    @Test fun noDataUntilSendAndNoReplay() = payloadTest { payload ->
        var puts = 0
        val client = fake { r ->
            puts++
            assertEquals("PUT",r.method)
            assertEquals("relay.example",r.url.host)
            assertEquals("inline; filename=\"Contact.vcf\"",r.header("Content-Disposition"))
            assertFalse(r.url.toString().contains("Private"))
            val b = r.body!!
            assertTrue(b.isOneShot())
            assertEquals("text/vcard; charset=utf-8",b.contentType().toString())
            val bytes = Buffer()
            b.writeTo(bytes)
            assertArrayEquals(payload.file.readBytes(),bytes.readByteArray())
        }
        val session = InternetShare(payload,"https://relay.example",client)
        assertEquals(0,puts)
        val other = InternetShare(payload,"https://relay.example",client)
        assertNotEquals(other.url,session.url)
        other.close()
        assertTrue(runCatching { other.send {} }.isFailure)
        assertEquals(0,puts)
        var progress = 0L
        session.send { progress = it }
        assertEquals(1,puts)
        assertEquals(payload.item.size,progress)
        assertTrue(runCatching { session.send {} }.isFailure)
        assertEquals(1,puts)
    }
    @Test fun rejectsUnsupportedOrUnconfirmedTransfers() = payloadTest { payload ->
        assertTrue(runCatching { InternetShare(payload.copy(item=Item("a.html",5,"text/html"))) }.isFailure)
        for ((status,text) in listOf(307 to "received successfully", 500 to "error", 200 to "waiting",
            200 to "received successfully but aborted",200 to ("x".repeat(8193)+" received successfully"))) {
            var requests=0
            val share=InternetShare(payload,"https://relay.example",fake(status,text) { requests++ })
            assertTrue(runCatching { share.send {} }.isFailure)
            assertEquals(1,requests)
        }
    }
    @Test fun linkFromARealNdefRead() = payloadTest { payload ->
        val url = InternetShare(payload).url
        var reads = 0
        val tag = Type4Tag.browser(url) { reads++ }
        fun send(s:String) = tag.respond(s.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        send("00A4040007D276000085010100")
        send("00A4000C02E104")
        send("00B0000002")
        assertEquals(0,reads)
        val data=send("00B0000000")
        assertEquals(4,data[6].toInt())
        assertEquals(url,"https://"+data.copyOfRange(7,data.size-2).decodeToString())
        send("00B0000000")
        assertEquals(1,reads)
    }
}
