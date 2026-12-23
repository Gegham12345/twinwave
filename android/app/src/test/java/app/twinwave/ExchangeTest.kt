package app.twinwave

import app.twinwave.core.*
import app.twinwave.core.Address
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class ExchangeTest {
    private val card = Card("Example Person",phones=listOf(Entry("+12025550123","mobile")),
        emails=listOf(Entry("test@example.org","home")),company="Example",title="Designer",
        addresses=listOf(Address(listOf("Private Road"))),note="Do not send",
        birthday="2000-01-01",urls=listOf(Entry("https://example.org/private")))
    private val page = "https://sample.example/"
    private val answer = """{"action":"share","name":"Անի Արամյան","phone":"+374 00 000 000","email":"ani@example.test"}"""
    private fun respond(r:Request,data:ByteArray,code:Int=200) = Response.Builder().request(r)
        .protocol(Protocol.HTTP_1_1).code(code).message("Test").body(data.toResponseBody()).build()
    private fun bytes(req:Request):ByteArray = Buffer().also{req.body!!.writeTo(it)}.readByteArray()

    @Test fun allowlistAndInvitation() {
        val c = Exchange.publicCard(card)
        assertEquals("Designer",c.title)
        assertEquals("Example",c.company)
        assertTrue(c.note.isEmpty() && c.addresses.isEmpty() && c.urls.isEmpty() && c.birthday.isEmpty())
        val a=Exchange(c,page)
        val b=Exchange(c,page)
        assertNotEquals(a.url,b.url)
        assertFalse(a.url.contains("Person"))
        assertEquals(page,a.url.substringBefore("#"))
        assertTrue(a.url.substringAfter('#').matches(Regex("tw1[.][A-Za-z0-9_-]{32}[.][A-Za-z0-9_-]{43}[.][0-9]{13}")))
        Type4Tag.browser(a.url)
        assertTrue(runCatching { Exchange.publicCard(Card("No way to reply")) }.isFailure)
        a.close(); b.close()
    }
    @Test fun encryptedTwoWayWithOneInvitation() {
        lateinit var swap:Exchange
        val calls = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            val (_,route,token) = swap.url.substringAfter('#').split('.')
            assertFalse(r.url.toString().contains(token))
            assertEquals("ppng.io",r.url.host)
            assertEquals("https",r.url.scheme)
            val key = SecretKeySpec(Base64.getUrlDecoder().decode(token),"AES")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            calls.add(r.method)
            if (r.url.encodedPath.endsWith("-hello")) respond(r,hello(swap)) else if (r.method == "PUT") {
                assertEquals("/$route-card",r.url.encodedPath)
                val box = bytes(r)
                cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,box.copyOf(12)))
                cipher.updateAAD("Twinwave/1/$route/card".toByteArray())
                val json = JSONObject(cipher.doFinal(box,12,box.size-12).decodeToString())
                assertEquals("IRIS",json.getString("glow"))
                assertFalse(json.has("touch") || json.has("theme") || json.has("reduce"))
                assertFalse(json.getString("vcard").contains("IRIS"))
                val c = VCard.decode(json.getString("vcard"))
                assertEquals("Example Person",c.display)
                assertEquals("",c.note)
                assertEquals("test@example.org",c.emails.single().value)
                assertFalse(json.toString().contains("Private Road"))
                respond(r,"[INFO] received successfully".toByteArray())
            } else {
                assertEquals("/$route-reply",r.url.encodedPath)
                cipher.init(Cipher.ENCRYPT_MODE,key)
                cipher.updateAAD("Twinwave/1/$route/reply".toByteArray())
                respond(r,cipher.iv+cipher.doFinal(answer.toByteArray()))
            }
        }.build()
        swap=Exchange(card,page,client)
        val url=swap.readerUrl
        swap.presentation(Glow.IRIS) { calls.add("connected") }
        assertEquals(url,swap.readerUrl)
        assertTrue(calls.isEmpty())
        val contact = requireNotNull(swap.run {calls.add("delivered")})
        assertEquals("Անի Արամյան",contact.card.display)
        assertEquals("ani@example.test",VCard.decode(contact.bytes.decodeToString()).emails.single().value)
        assertTrue(runCatching { swap.run {} }.isFailure)
        assertEquals(listOf("GET","connected","PUT","delivered","GET"),calls)
    }
    @Test fun declineAndValidateReply() {
        assertNull(Exchange.decodeReply("""{"action":"skip","name":"Nobody"}""".toByteArray()))
        for (wrong in listOf("invalid","{}", """{"action":"share","name":"Test","phone":"","email":""}""",
            answer.replace("ani@example.test","invalid"),answer.replace("share","auto"),
            answer.replace("Անի Արամյան","A".repeat(201)))) {
            assertThrows(BadContact::class.java) { Exchange.decodeReply(wrong.toByteArray()) }
        }
    }
    /** Simulate an iPhone reply, including a broken long poll or a vanished browser. */
    private fun browserReturn(inboxMode:Boolean=true,dropReceipt:Boolean=false,
                              brokenFolder:Boolean=false,skip:Boolean=false,interrupt:Boolean=false) {
        val root=java.nio.file.Files.createTempDirectory("tw-reply").toFile()
        try {
            val dest=java.io.File(root,"inbox")
            if(brokenFolder)dest.writeText("not a folder")
            val store=if(inboxMode) PersonalCards(dest) else null
            val events=mutableListOf<String>()
            var reads=0
            lateinit var swap:Exchange
            lateinit var replyIv:ByteArray
            val client=OkHttpClient.Builder().addInterceptor { chain->
                val req=chain.request()
                val (_,route,token)=swap.url.substringAfter('#').split('.')
                val key=SecretKeySpec(Base64.getUrlDecoder().decode(token),"AES")
                val cipher=Cipher.getInstance("AES/GCM/NoPadding")
                val kind=req.url.encodedPath.removePrefix("/$route-")
                val aad="Twinwave/1/$route/$kind".toByteArray()
                val uploaded="received successfully".toByteArray()
                when(kind) {
                    "hello" -> respond(req,hello(swap))
                    "reply" -> {
                        if(++reads==1 && interrupt)throw java.io.IOException("lost connection")
                        cipher.init(Cipher.ENCRYPT_MODE,key)
                        cipher.updateAAD(aad)
                        replyIv=cipher.iv
                        val value=if(skip)"""{"action":"skip"}""" else answer
                        respond(req,replyIv+cipher.doFinal(value.toByteArray()))
                    }
                    "card","accepted" -> {
                        val box=bytes(req)
                        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,box.copyOf(12)))
                        cipher.updateAAD(aad)
                        val plain=cipher.doFinal(box,12,box.size-12)
                        if(kind=="card"){
                            assertEquals(if(inboxMode)"inbox" else "screen",
                                JSONObject(plain.decodeToString()).getString("replyReceipt"))
                        } else {
                            assertArrayEquals(replyIv,plain)
                            if(inboxMode) assertEquals("Անի Արամյան",PersonalCards(dest).all().single().card.display)
                            events.add("receipt")
                            if(dropReceipt)throw java.io.IOException("browser closed")
                        }
                        respond(req,uploaded)
                    }
                    else->error("unexpected path")
                }
            }.build()
            swap=Exchange(card,page,client).confirmReplies(store){events.add("stored")}
            val result=runCatching { swap.run {events.add("delivered")} }
            assertEquals(if(interrupt)2 else 1,reads)
            if(skip || brokenFolder) {
                assertEquals(listOf("delivered"),events)
                if(skip)assertNull(result.getOrThrow()) else assertTrue(result.isFailure)
                assertTrue(PersonalCards(dest).all().isEmpty())
            } else {
                assertEquals("Անի Արամյան",result.getOrThrow()!!.card.display)
                assertEquals(if(inboxMode)listOf("delivered","stored","receipt") else listOf("delivered","receipt"),events)
                if(inboxMode) {
                    val saved=PersonalCards(dest).all().single()
                    assertEquals("+374 00 000 000",saved.card.phones.single().value)
                    assertEquals("ani@example.test",saved.card.emails.single().value)
                } else assertFalse(dest.exists())
            }
        } finally {root.deleteRecursively()}
    }
    @Test fun waitForInboxBeforeWebReceipt()=browserReturn()
    @Test fun missingBrowserKeepsSavedReply()=browserReturn(dropReceipt=true)
    @Test fun failedInboxWriteCannotConfirm()=browserReturn(brokenFolder=true)
    @Test fun declinedReplyHasNoReceipt()=browserReturn(skip=true)
    @Test fun interruptedReplyPollSavesOnce()=browserReturn(interrupt=true)
    @Test fun foregroundReceiptDoesNotCreateInboxCopy()=browserReturn(inboxMode=false)
    @Test fun closedOrExpiredNeverContactRelay() {
        var clock=1797000000000L
        var calls=0
        val client=OkHttpClient.Builder().addInterceptor {
            calls++
            respond(it.request(),ByteArray(0))
        }.build()
        val a=Exchange(card,page,client){clock}
        val b=Exchange(card,page,client){clock}
        a.close()
        assertTrue(runCatching { a.run {} }.isFailure)
        clock+=180001L
        assertTrue(runCatching { b.run {} }.isFailure)
        assertEquals(0,calls)
    }
    @Test fun receiptWithoutValidReplyNeverCreatesContact() {
        for (reply in listOf(ByteArray(100),ByteArray(9000),answer.toByteArray())) {
            var sent=false
            lateinit var exchange:Exchange
            val client = OkHttpClient.Builder().addInterceptor {
                respond(it.request(), if(it.request().url.encodedPath.endsWith("-hello")) hello(exchange) else if (it.request().method == "PUT") "received successfully".toByteArray() else reply)
            }.build()
            exchange=Exchange(card,page,client)
            assertTrue(runCatching { exchange.run {sent=true} }.isFailure)
            assertTrue(sent)
        }
    }
    private val template = ("<head><meta name=\"twinwave\" content=\"exchange-1\">"+" ".repeat(2100)+"</head><body></body>").toByteArray()

    @Test fun publishOneBlankAssetThenVerify() {
        val sent = mutableListOf<String>()
        val finalUrl=PageHost.API+"/quiet-example/finalize"
        val host="https://quiet-example.here.now/"
        val upload="https://bucket.r2.cloudflarestorage.com/asset?signature=test"
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            val r=chain.request()
            sent.add(r.method)
            val reply=when(r.url.toString()) {
                PageHost.API -> {
                    val json=JSONObject(bytes(r).decodeToString())
                    assertTrue(json.getBoolean("spaMode"))
                    assertEquals(template.size,json.getJSONArray("files").getJSONObject(0).getInt("size"))
                    """{"slug":"quiet-example","anonymous":true,"siteUrl":"$host","upload":{"versionId":"v1","finalizeUrl":"$finalUrl","uploads":[{"url":"$upload","method":"PUT","path":"index.html","headers":{"Content-Type":"text/html; charset=utf-8"}}]}}""".toByteArray()
                }
                upload -> { assertArrayEquals(template,bytes(r)); ByteArray(0) }
                finalUrl -> """{"success":true,"siteUrl":"$host"}""".toByteArray()
                host -> template.decodeToString().replace("</head>","<meta property=\"og:title\" content=\"Twinwave\"/></head>").toByteArray()
                else -> error("Unexpected destination")
            }
            respond(r,reply)
        }.build()
        PageHost(client).use { p ->
            assertEquals(host,p.publish(template))
            p.verify(host,template)
        }
        assertEquals(listOf("POST","PUT","POST","GET"),sent)
    }
    @Test fun automaticPathCheckedBeforeUseAndRootFallbackVerifiedSeparately() {
        val root="https://wave-11.here.now/"
        val route=TapLinks.endpoint(root)
        for (mode in listOf("ok","404","modified","both-invalid")) {
            val visits=mutableListOf<String>()
            val client=OkHttpClient.Builder().addInterceptor { chain->
                val r=chain.request()
                val link=r.url.toString()
                visits.add(link)
                when {
                    link==route && mode=="404" -> respond(r,ByteArray(0),404)
                    mode=="both-invalid" || (link==route && mode=="modified") -> respond(r,"bad".toByteArray())
                    else -> respond(r,template)
                }
            }.build()
            PageHost(client).use {host->
                if(mode=="both-invalid")assertThrows(IllegalArgumentException::class.java){host.verifiedRoute(root,template)}
                else assertEquals(if(mode=="ok")route else root,host.verifiedRoute(root,template))
                assertEquals(if(mode=="ok")listOf(route) else listOf(route,root),visits)
            }
        }
    }
    @Test fun requireMatchingTemplateAndHttps() {
        for (url in listOf("http://test.test","https://name@test.test","https://test.test/#a","https://test.test/?key=x"))
            assertNull(Exchange.pageUrl(url))
        val other=template.decodeToString().replace("</head>","<script></script></head>")
        val client = OkHttpClient.Builder().addInterceptor {respond(it.request(),other.toByteArray())}.build()
        assertThrows(IllegalArgumentException::class.java) { PageHost(client).verify(page,template) }
    }
    private fun hello(x:Exchange,bit:Byte=1,kind:String="hello"):ByteArray {
        val (_,route,key)=x.url.substringAfter('#').split('.')
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,SecretKeySpec(Base64.getUrlDecoder().decode(key),"AES"))
        c.updateAAD("Twinwave/1/$route/$kind".toByteArray())
        return c.iv+c.doFinal(byteArrayOf(bit))
    }
    @Test fun clipboardIsInlineAndAcknowledgedOnce() {
        val sample="   Բարև 🌱\r\nПривіт! Сәлем! <i>plain text</i>\nhttps://example.org/?x=a&y=2  "
        lateinit var x:Exchange
        val calls=mutableListOf<String>()
        val client=OkHttpClient.Builder().addInterceptor {
            val r=it.request()
            val kind=r.url.encodedPath.substringAfterLast('-')
            calls.add(kind)
            assertFalse(r.url.toString().contains("example.org"))
            when(kind) {
                "hello","received" -> respond(r,hello(x,1,kind))
                "card" -> {
                    val (_,route,key)=x.url.substringAfter('#').split('.')
                    val box=bytes(r)
                    val cipher=Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(Base64.getUrlDecoder().decode(key),"AES"),
                        GCMParameterSpec(128,box.copyOf(12)))
                    cipher.updateAAD("Twinwave/1/$route/card".toByteArray())
                    val body=JSONObject(cipher.doFinal(box,12,box.size-12).decodeToString())
                    assertEquals(sample,body.getString("text"))
                    assertEquals("SKY",body.getString("glow"))
                    assertEquals(2,body.length())
                    respond(r,"received successfully".toByteArray())
                }
                else -> error("Unexpected endpoint")
            }
        }.build()
        x=Exchange(null,page,client)
        for(pixel in listOf(true,false)) {
            val url=x.textReaderUrl(pixel)
            assertFalse(url.contains("example.org"))
            assertEquals(x.readerUrl+if(pixel)".p" else ".c",url)
            Type4Tag.browser(url)
        }
        x.presentation(Glow.SKY)
        assertTrue(calls.isEmpty())
        x.sendText(sample)
        assertThrows(IllegalStateException::class.java){x.sendText(sample)}
        assertEquals(listOf("hello","card","received"),calls)
    }
    @Test fun clipboardRejectsInvalidMessagesBeforeConnecting() {
        var calls=0
        val client=OkHttpClient.Builder().addInterceptor { calls++;error("Unexpected request") }.build()
        for(input in listOf("", " \n\t", "abc\u0000", "x".repeat(100001), "\u0001".repeat(100000))) {
            assertThrows(IllegalArgumentException::class.java){ Exchange(null,page,client).sendText(input) }
        }
        assertTrue(Exchange.validText("x".repeat(100000)))
        assertFalse(Exchange.validText("\uD83D"))
        assertThrows(IllegalStateException::class.java){Exchange(card,page,client).sendText("Hello")}
        assertEquals(0,calls)
    }
    @Test fun clipboardNeedsBothPositiveSignals() {
        for(reject in listOf("hello","received")) {
            val calls=mutableListOf<String>()
            lateinit var x:Exchange
            val client=OkHttpClient.Builder().addInterceptor {
                val r=it.request()
                val kind=r.url.encodedPath.substringAfterLast('-')
                calls.add(kind)
                respond(r,if(kind=="card") "received successfully".toByteArray() else hello(x,if(kind==reject)0 else 1,kind))
            }.build()
            x=Exchange(null,page,client)
            assertThrows(java.io.IOException::class.java){x.sendText("sample")}
            assertEquals(if(reject=="hello")listOf("hello") else listOf("hello","card","received"),calls)
        }
    }
    @Test fun filteredOrMalformedHelloNeverReleasesContent() {
        for(mode in 0..3) for(media in listOf(true,false)) {
            lateinit var x:Exchange
            val requests=mutableListOf<String>()
            val client=OkHttpClient.Builder().addInterceptor {
                val r=it.request()
                requests.add(r.method+" "+r.url.encodedPath.substringAfterLast('-'))
                respond(r,when(mode) {0->hello(x,0);1->hello(x,2);2->hello(x,1,"assist");else->byteArrayOf(1)})
            }.build()
            x=Exchange(if(media)null else card,page,client)
            x.presentation(Glow.CORAL){requests.add("premature connection")}
            val f=java.io.File.createTempFile("twin","jpg")
            try {
                f.writeText("private")
                val err=runCatching {
                    if(media)x.sendMedia(listOf(Payload(Item(f.name,f.length(),"image/jpeg"),f))){}
                    else x.run { fail("Data leaked") }
                }.exceptionOrNull()
                assertNotNull(err)
                if(mode<2)assertTrue(err is UnsupportedPhone)
                assertEquals(listOf("GET hello"),requests)
            }finally { f.delete() }
        }
    }
    @Test fun privateLabelAndPublicProfiles() {
        val dir=java.nio.file.Files.createTempDirectory("profiles").toFile()
        try {
            val book=PersonalCards(dir)
            val look=Look("Ember","My work","/9j/2Q==",listOf(Entry("@demo","Instagram"),Entry("+374 00 123456","WhatsApp")))
            val d=Draft(given="Անի",mobile="+12345678",look=look,note="private")
            val a=book.save(d)
            val b=book.save(d.copy(look=Look(label="Home")))
            val saved=PersonalCards(dir).all()
            assertTrue(saved.containsAll(listOf(a,b)))
            assertEquals(a.card,Draft.from(a.card).build())
            val public=Exchange.publicCard(a.card)
            assertEquals("https://instagram.com/demo",public.look.links.first().value)
            assertEquals("https://wa.me/37400123456",public.look.links.last().value)
            for(v in listOf("3.0","4.0")){
                val text=VCard.encode(public,v)
                assertFalse(text.contains("My work") || text.contains("private"))
                assertEquals(public,VCard.decode(text))
            }
            for(value in listOf("https://evil.test/user","@foo/bar","javascript:alert(1)","../abc")){
                assertTrue(runCatching { Look.link("Instagram",value) }.isFailure)
            }
        } finally { dir.deleteRecursively() }
    }
    @Test fun multiFileFramesAndFinalBrowserConfirmation() {
        val dir=java.nio.file.Files.createTempDirectory("media").toFile()
        try {
            val files=listOf(10, Exchange.FRAME*2+31, Exchange.FRAME).mapIndexed { i,n ->
                val f=dir.resolve("photo-$i.jpg")
                f.writeBytes(ByteArray(n){(it%251).toByte()})
                Payload(Item(f.name,n.toLong(),"image/jpeg"),f)
            }
            for(success in listOf(true,false)) {
                lateinit var x:Exchange
                val calls=mutableListOf<String>()
                val client=OkHttpClient.Builder().addInterceptor { chain->
                    val r=chain.request()
                    val (_,route,token)=x.url.substringAfter('#').split('.')
                    val key=SecretKeySpec(Base64.getUrlDecoder().decode(token),"AES")
                    val endpoint=r.url.encodedPath.substringAfterLast('-')
                    calls.add(endpoint)
                    fun decrypt(data:ByteArray,kind:String):ByteArray {
                        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,data.copyOf(12)))
                        cipher.updateAAD("Twinwave/1/$route/$kind".toByteArray())
                        return cipher.doFinal(data,12,data.size-12)
                    }
                    val ok="received successfully".toByteArray()
                    when(endpoint) {
                        "hello" -> respond(r,hello(x))
                        "card" -> {
                            val obj=JSONObject(decrypt(bytes(r),"card").decodeToString())
                            assertEquals(if(success)setOf("files","glow") else setOf("files"),obj.keys().asSequence().toSet())
                            if(success)assertEquals("SKY",obj.getString("glow"))
                            val list=obj.getJSONArray("files")
                            assertEquals(files.size,list.length())
                            files.forEachIndexed { i,f-> assertEquals(f.item,Item.from(list.getJSONObject(i))) }
                            respond(r,ok)
                        }
                        "media" -> {
                            val raw=bytes(r)
                            assertTrue(r.body!!.isOneShot())
                            assertEquals(raw.size.toLong(),r.body!!.contentLength())
                            val stream=Buffer().write(raw)
                            files.forEachIndexed { i,f->
                                val plain=Buffer()
                                var part=0
                                while(plain.size<f.item.size){
                                    val n=minOf(Exchange.FRAME.toLong(),f.item.size-plain.size)
                                    plain.write(decrypt(stream.readByteArray(n+28),"media/$i/$part"))
                                    part++
                                }
                                assertArrayEquals(f.file.readBytes(),plain.readByteArray())
                            }
                            assertTrue(stream.exhausted())
                            respond(r,ok)
                        }
                        "received" -> respond(r,hello(x,if(success)1 else 0,"received"))
                        else -> error("Unexpected request")
                    }
                }.build()
                x=Exchange(null,page,client)
                if(success)x.presentation(Glow.SKY)
                val progress=mutableListOf<Long>()
                assertEquals(success,runCatching { x.sendMedia(files,progress::add) }.isSuccess)
                assertEquals(files.sumOf { it.item.size },progress.last())
                assertTrue(progress.zipWithNext().all { it.first<it.second })
                assertEquals(listOf("hello","card","media","received"),calls)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun rejectExcessOrEmptyMediaBeforeNetworking() {
        val client=OkHttpClient.Builder().addInterceptor { error("No requests allowed") }.build()
        val file=java.io.File.createTempFile("test","bin")
        try {
            val item=Payload(Item(file.name,0,"application/octet-stream"),file)
            for(list in listOf(listOf(item),List(21){item},emptyList())){
                val x=Exchange(null,page,client)
                assertThrows(IllegalArgumentException::class.java){ x.sendMedia(list){} }
            }
        }finally { file.delete() }
    }
}
