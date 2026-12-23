package app.twinwave

import app.twinwave.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.*
import javax.net.ssl.*

class CoreTest {
    @Test fun appleGroupsToPeople() {
        val apple = """
            BEGIN:VCARD
            VERSION:3.0
            N:Sargsyan;Գեղամ;;;
            FN:Գեղամ Սարգսյան
            item1.TEL;type=CELL;type=VOICE;type=pref:+1-202-555-0125
            item1.X-ABLabel:_$!<Mobile>!${'$'}_
            item3.EMAIL;type=INTERNET:hello@example.test
            item3.X-ABLabel:Studio
            ADR;TYPE=home:;;14\, Test St;Yerevan;;;Armenia
            BDAY;X-APPLE-OMIT-YEAR=1604:1604-02-29
            NOTE:Line one\nLine two
             \, continued
            END:VCARD
        """.trimIndent()
        val c = VCard.decode(apple)
        assertEquals("mobile", c.phones.single().label)
        assertEquals("Studio", c.emails.single().label)
        assertEquals("--02-29", c.birthday)
        assertEquals("Line one\nLine two, continued", c.note)
        val j = People.create(c)
        assertEquals("Գեղամ",j.getJSONArray("names").getJSONObject(0).getString("givenName"))
        assertEquals("14, Test St",j.getJSONArray("addresses").getJSONObject(0).getString("streetAddress"))
        assertFalse(j.getJSONArray("birthdays").getJSONObject(0).getJSONObject("date").has("year"))
    }
    @Test fun googleToBothVersions() {
        val p = JSONObject("""{"names":[{"displayName":"Ada Lovelace","givenName":"Ada","familyName":"Lovelace"}],
          "emailAddresses":[{"value":"a@example.test","type":"work"}],
          "phoneNumbers":[{"value":"+12025550123","type":"mobile"},{"value":"555","type":"desk"}]}""")
        val c = People.read(p).copy(note = "📷 Երևան,;\n\\".repeat(45),birthday="1996-02-29",company="A;B")
        for (version in listOf("3.0","4.0")) {
            val v = VCard.encode(c,version)
            assertTrue(v.split("\r\n").all { it.toByteArray().size <= 75 })
            assertEquals(c, VCard.decode(v))
        }
    }
    @Test fun uriPhoneAndNoFn() {
        val v = "BEGIN:VCARD\nVERSION:4.0\nN:Smith;Alex;;;\nTEL;TYPE=\"cell,voice\";VALUE=uri:tel:+12345\nEND:VCARD"
        val card = VCard.decode(v)
        assertEquals("Alex Smith", card.display)
        assertEquals(Entry("+12345","mobile"), card.phones.single())
        assertTrue(runCatching { VCard.decode(v + "\n" + v) }.isFailure)
    }
    @Test fun limits() {
        assertEquals("x.txt",safeName("../a\\x.txt"))
        assertEquals("shared.bin",safeName(".."))
        assertTrue(runCatching { Item("a",LIMIT+1,"text/plain") }.isFailure)
        assertTrue(runCatching { pipe(ByteArrayInputStream(byteArrayOf()),ByteArrayOutputStream(),42) {} }.isFailure)
        assertTrue(runCatching { DataInputStream(byteArrayOf(1,0,0,0).inputStream()).frame() }.isFailure)
    }

    private val localhost = InetAddress.getByName("127.0.0.1")
    private open class Listener: PeerHost.Events {
        val invitation = CompletableFuture<String>()
        var sent = -1L
        override fun invite(text: String) { invitation.complete(text) }
        override fun match(code: String,item: Item) { error("Unexpected match") }
        override fun start(item: Item) {}
        override fun progress(bytes: Long) { sent = bytes }
    }
    private fun dial(parts: List<String>): SSLSocket {
        val pin = parts[4]
        val trust = object: X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = error("client")
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
                val digest = MessageDigest.getInstance("SHA-256").digest(chain.first().encoded)
                check(Base64.getUrlEncoder().withoutPadding().encodeToString(digest) == pin)
            }
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null,arrayOf(trust),null)
        return (context.socketFactory.createSocket(parts[1],parts[2].toInt()) as SSLSocket).apply {
            soTimeout = 5000
            startHandshake()
        }
    }
    private fun transfer(upload: Boolean, bytes: ByteArray) {
        val root = Files.createTempDirectory("wave").toFile()
        val data = File(root,"photo.heic").apply { writeBytes(bytes) }
        val meta = Item(data.name,data.length(),"image/heic")
        val server = PeerHost(localhost,if (upload) null else Payload(meta,data),root)
        val listener = object: Listener() {
            override fun match(code: String, item: Item) {
                check(code == "431729" && item == meta)
                server.decide(true)
            }
        }
        try {
            val task = CompletableFuture.supplyAsync { server.run(listener, 12000) }
            val p = listener.invitation.get(8,TimeUnit.SECONDS).split('|')
            assertEquals(if (upload) "U" else "D",p.last())
            dial(p).use { bad ->
                DataOutputStream(bad.outputStream).frame(JSONObject().put("token","bad"))
                assertEquals(-1,bad.inputStream.read())
            }
            dial(p).use { s ->
                val o = DataOutputStream(s.outputStream)
                val i = DataInputStream(s.inputStream)
                val swift = System.getenv("TWINWAVE_SWIFT_PEER")
                if (swift != null) {
                    // Use an RFC1918 stand-in for loopback in the Swift parser. TLS stays on loopback.
                    val raw = p.toMutableList().apply { set(1,"192.168.2.10") }.joinToString("|")
                    val process = ProcessBuilder(swift,raw,data.absolutePath)
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
                    val from = DataInputStream(process.inputStream)
                    val to = DataOutputStream(process.outputStream)
                    fun relay(src: DataInputStream, dst: DataOutputStream) {
                        val n = src.readInt()
                        check(n in 1..16384)
                        dst.writeInt(n)
                        pipe(src,dst,n.toLong()) {}
                    }
                    try {
                        relay(from,o)
                        relay(i,to)
                        if (upload) { pipe(from,o,data.length()) {}; relay(i,to) }
                        else { pipe(i,to,data.length()) {}; relay(from,o) }
                        assertTrue(process.waitFor(3,TimeUnit.SECONDS))
                        assertEquals(0,process.exitValue())
                    } finally { process.destroyForcibly() }
                    return@use
                }
                o.frame(JSONObject().put("token",p[3]).put("code","431729").put("item",meta.json()))
                assertTrue(i.frame().getBoolean("ready"))
                if (upload) {
                    o.write(bytes); o.flush()
                    assertTrue(i.frame().getBoolean("ok"))
                } else {
                    val result = ByteArray(bytes.size)
                    i.readFully(result)
                    assertArrayEquals(bytes,result)
                    o.frame(JSONObject().put("ok",true))
                }
            }
            val incoming = task.get(6,TimeUnit.SECONDS)
            if (upload) assertArrayEquals(bytes,incoming!!.file.readBytes()) else assertNull(incoming)
            assertEquals(data.length(),listener.sent)
            assertTrue(runCatching { dial(p) }.isFailure)
        } finally { server.close(); root.deleteRecursively() }
    }
    @Test fun send() = transfer(false,ByteArray(2_400_005) { (it % 251).toByte() })
    @Test fun receive() = transfer(true,ByteArray(3_100_123) { (it % 239).toByte() })
    @Test fun emptyFile() = transfer(true,byteArrayOf())
    @Test(expected = SocketTimeoutException::class) fun expires() {
        PeerHost(localhost,null,File(".")).run(Listener(),50)
    }

    @Test fun nfcNeedsLiveSelection() {
        val channel = Apdu()
        val select = byteArrayOf(0, -92, 4, 0, 7, -16, 84, 87, 65, 86, 69, 1)
        val read = byteArrayOf(-128,-54,0,0,0)
        val success = byteArrayOf(-112,0)
        assertFalse(channel.respond(select,null).contentEquals(success))
        assertEquals(2, channel.respond(read,"abc").size)
        assertArrayEquals(success,channel.respond(select + 0.toByte(),"abc"))
        assertArrayEquals("abc".toByteArray()+success,channel.respond(read,"abc"))
        assertEquals(2,channel.respond(read,"replacement").size)
        channel.reset()
        assertEquals(2,channel.respond(read,"abc").size)
    }
    @Test fun partialUploadIsRemoved() {
        val dir = Files.createTempDirectory("partial").toFile()
        val host = PeerHost(localhost,null,dir)
        val listener = object: Listener() {
            override fun match(code: String, item: Item) { host.decide(true) }
        }
        try {
            val task = CompletableFuture.supplyAsync { host.run(listener, 10000) }
            val p = listener.invitation.get(6,TimeUnit.SECONDS).split('|')
            dial(p).use { s ->
                val o = DataOutputStream(s.outputStream)
                o.frame(JSONObject().put("token",p[3]).put("code","431729")
                    .put("item",Item("cut.mov",500000,"video/quicktime").json()))
                assertTrue(DataInputStream(s.inputStream).frame().getBoolean("ready"))
                o.write(byteArrayOf(1,2,3))
                o.flush()
            }
            val problem = runCatching { task.get(6,TimeUnit.SECONDS) }.exceptionOrNull()
            assertTrue(problem is ExecutionException && problem.cause is IOException)
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { host.close(); dir.deleteRecursively() }
    }
    @Test fun rejectAndCancel() {
        val host = PeerHost(localhost,null,File("."))
        val listener = object: Listener() {
            override fun match(code: String, item: Item) { host.decide(false) }
        }
        try {
            val task = CompletableFuture.supplyAsync { host.run(listener,10000) }
            val p = listener.invitation.get(6,TimeUnit.SECONDS).split('|')
            dial(p).use { s ->
                DataOutputStream(s.outputStream).frame(JSONObject().put("token",p[3]).put("code","000001")
                    .put("item",Item("one.txt",4,"text/plain").json()))
                assertEquals(-1,s.inputStream.read())
            }
            val problem = runCatching { task.get(6,TimeUnit.SECONDS) }.exceptionOrNull()
            assertEquals("Declined", problem?.cause?.message)
        } finally { host.close() }
    }
}
