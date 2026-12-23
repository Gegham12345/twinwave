package app.twinwave

import app.twinwave.core.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.*

class NativeTest {
    private val page="https://example.test/"
    private val alice=Card("Alice",phones=listOf(Entry("+12025550121","mobile")),note="do not send")
    private val bob=Card("Բոբ",emails=listOf(Entry("bob@example.test","home")),company="Studio",
        look=Look("Dusk","private",links=listOf(Look.link("GitHub","demo"))))
    // One writer, one reader, no recorded link or outside network access.
    private class Relay(val cut:Boolean=false,val badAck:Boolean=false) {
        val paths=ConcurrentHashMap<String,SynchronousQueue<ByteArray>>()
        val client=OkHttpClient.Builder().addInterceptor { chain->
            val request=chain.request()
            check(request.url.host=="ppng.io" && request.url.isHttps && request.url.query==null)
            val name=request.url.encodedPath
            val pipe=paths.computeIfAbsent(name){ SynchronousQueue() }
            val bytes=if(request.method=="GET")requireNotNull(pipe.poll(8,TimeUnit.SECONDS)) else {
                val buffer=Buffer()
                requireNotNull(request.body).writeTo(buffer)
                val body=buffer.readByteArray()
                val payload=when {
                    cut && name.endsWith("-media")->body.copyOf(body.size-1)
                    badAck && name.endsWith("-accepted")->body.copyOf().apply { this[0]=(this[0]+1).toByte() }
                    else->body
                }
                check(pipe.offer(payload,8,TimeUnit.SECONDS))
                "received successfully".toByteArray()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(bytes.toResponseBody()).build()
        }.build()
    }
    private fun pair(card:Card?=null,clip:Boolean=false,direct:Boolean=false,cut:Boolean=false,
                     send:(Exchange)->Unit,read:(NativeTransfer,File)->Unit) {
        val area=Files.createTempDirectory("twinwave-native").toFile()
        val relay=Relay(cut)
        val sender=Exchange(card,page,relay.client).sender(true,direct)
        sender.presentation(Glow.IRIS)
        val url=if(clip)sender.textReaderUrl(true) else sender.readerUrl
        var reads=0
        val tag=if(direct)Type4Tag.direct(NativeInvite.packet(url)){reads++} else Type4Tag.browser(url){reads++}
        val bytes=NativeReader.read(tag::respond)
        assertEquals(1,reads)
        assertArrayEquals(bytes,NativeReader.read(tag::respond))
        assertEquals(1,reads)
        val packet=if(direct)bytes.copyOfRange(3+Type4Tag.APP_MIME.length,bytes.size).decodeToString()
            else NativeInvite.packet("https://"+bytes.copyOfRange(5,bytes.size).decodeToString())
        assertTrue(!packet.contains("Alice") && packet==NativeInvite.packet(url))
        val client=NativeTransfer(NativeInvite.parse(packet),relay.client)
        val pool=Executors.newSingleThreadExecutor()
        val result=pool.submit { send(sender) }
        try {
            read(client,area)
            result.get(12,TimeUnit.SECONDS)
            assertTrue(sender.nativePeer)
        } finally {
            sender.close()
            client.close()
            pool.shutdownNow()
            area.deleteRecursively()
        }
    }
    @Test fun nativeContactReturnIncludesChosenPublicFieldsOnly() {
        pair(alice,send={x->
            val r=requireNotNull(x.run {})
            assertEquals("Բոբ",r.card.display)
            assertEquals("Studio",r.card.company)
            assertEquals("Dusk",r.card.look.style)
            assertEquals(bob.look.links,r.card.look.links)
            assertFalse(r.bytes.decodeToString().contains("private"))
        }) { client,area->
            val c=client.receive(area,false,{assertEquals(Glow.IRIS,it)}) as Arrival.Contact
            assertEquals("Alice",c.card.display)
            assertEquals("",c.card.note)
            client.reply(bob)
            assertThrows(IllegalStateException::class.java){client.reply(null)}
        }
    }
    @Test fun oneTapBetweenBrandsWaitsForTheExactStoredReplyInBothDirections() {
        for(pixel in listOf(false,true)) {
            val relay=Relay()
            val dir=Files.createTempDirectory("paired").toFile()
            val book=PersonalCards(dir)
            val pool=Executors.newSingleThreadExecutor()
            val first=if(pixel)alice else bob
            val other=if(pixel)bob else alice
            var active:Exchange?=null
            try {
                StandbyGate(first,route,factory={c,p,t->Exchange.staged(c,p,t,relay.client).sender(pixel)}) {
                    active=it.enableTapReturn().confirmReplies(book)
                }.use { gate->
                    gate.prewarm()
                    val link=singleUri(NativeReader.read { gate.respond(it,true) })
                    gate.disconnected()
                    val x=requireNotNull(active)
                    val job=pool.submit<ReceivedCard?> { x.run {} }
                    val invite=NativeInvite.parse(TapLinks.packet(link))
                    val token=OneTap.begin(invite,true,"approved",10)!!
                    NativeTransfer(invite,relay.client).use { peer->
                        val arrival=peer.receive(dir,!pixel) as Arrival.Contact
                        assertEquals(first.display,arrival.card.display)
                        assertTrue(token.claim(invite,arrival,"approved",true,true,500,System.currentTimeMillis()))
                        peer.replyAutomatically(other)
                        assertEquals(other.display,book.all().single().card.display)
                        assertThrows(IllegalStateException::class.java){peer.replyAutomatically(other)}
                    }
                    val replied=job.get(10,TimeUnit.SECONDS)!!
                    assertEquals(other.display,replied.card.display)
                    assertEquals("",replied.card.note)
                    assertEquals("",replied.card.look.label)
                    assertEquals(other.look.links,replied.card.look.links)
                    assertEquals(1,relay.paths.keys.count{ it.endsWith("-accepted") })
                }
            } finally {pool.shutdownNow();dir.deleteRecursively()}
        }
    }
    @Test fun oneTapRejectsMissingPermissionsDifferentCardsExpiredOrHidden() {
        val invite=Exchange(alice,route).use { NativeInvite.parse(TapLinks.packet(it.readerUrl)) }
        val offered=Arrival.Contact(alice,true)
        assertNull(OneTap.begin(invite,false,"enabled",5))
        assertNull(OneTap.begin(invite,true,null,5))
        assertNull(OneTap.begin(invite,true,"",5))
        fun valid(key:String?="enabled",awake:Boolean=true,visible:Boolean=true,
                  at:Long=1000,wall:Long=invite.deadline-1,item:Arrival=offered)=
            OneTap.begin(invite,true,"enabled",5)!!.claim(invite,item,key,awake,visible,at,wall)
        assertTrue(valid())
        assertFalse(valid(key="switched"))
        assertFalse(valid(key=null))
        assertFalse(valid(awake=false))
        assertFalse(valid(visible=false))
        assertFalse(valid(at=4))
        assertFalse(valid(at=5+OneTap.WINDOW_MS))
        assertFalse(valid(wall=invite.deadline))
        assertFalse(valid(item=Arrival.Contact(bob)))
        assertFalse(valid(item=Arrival.Text("Hello")))
        assertFalse(valid(item=Arrival.Files(emptyList())))
    }
    @Test fun oneTapCannotBeReplayedOrMovedAcrossInvitations() {
        fun make()=Exchange(alice,route).use { NativeInvite.parse(TapLinks.packet(it.readerUrl)) }
        val a=make()
        val b=make()
        fun token()=OneTap.begin(a,true,"abc",100)!!
        fun consume(t:OneTap,inv:NativeInvite=a)=t.claim(inv,Arrival.Contact(alice,true),"abc",true,true,201,a.deadline-10)
        assertFalse(consume(token(),b))
        val used=token()
        assertTrue(consume(used))
        assertFalse(consume(used))
        assertFalse(consume(token().apply { revoke() }))
        val msg=Exchange(null,route).use { NativeInvite.parse(TapLinks.packet(it.textReaderUrl(false))) }
        assertNull(OneTap.begin(msg,true,"abc",0))
    }
    @Test fun manualReturnStillWorksWithAnOldSenderOrQr() {
        pair(alice,send={ x->assertEquals(bob.display,x.run {}?.card?.display) }) { peer,dir->
            val got=peer.receive(dir,false) as Arrival.Contact
            assertFalse(got.tapReturn)
            assertThrows(IllegalStateException::class.java){peer.replyAutomatically(bob)}
            peer.reply(bob)
        }
    }
    @Test fun oneTapOfferAllowsManualDeclineAndManualSelection() {
        for(card in listOf(null,bob))pair(alice,direct=true,send={x->
            assertEquals(card?.display,x.enableTapReturn().run {}?.card?.display)
        }) { peer,dir->
            assertTrue((peer.receive(dir,false) as Arrival.Contact).tapReturn)
            peer.reply(card)
        }
    }
    @Test fun relaySuccessAloneCannotConfirmAnAutomaticReply() {
        val relay=Relay(badAck=true)
        val dir=Files.createTempDirectory("receipt").toFile()
        val pool=Executors.newSingleThreadExecutor()
        try {
            Exchange(alice,route,relay.client).enableTapReturn().confirmReplies(PersonalCards(dir)).use { x->
                val job=pool.submit<ReceivedCard?> { x.run {} }
                NativeTransfer(NativeInvite.parse(TapLinks.packet(x.readerUrl)),relay.client).use { peer->
                    peer.receive(dir,false)
                    assertTrue(runCatching {peer.replyAutomatically(bob)}.isFailure)
                    assertThrows(IllegalStateException::class.java){peer.replyAutomatically(bob)}
                }
                assertEquals(bob.display,job.get(10,TimeUnit.SECONDS)!!.card.display)
                assertEquals(bob.display,PersonalCards(dir).all().single().card.display)
            }
        } finally {pool.shutdownNow();dir.deleteRecursively()}
    }
    private fun pairedUri(data:ByteArray):String {
        val n=Type4Tag.APP_MIME.length
        assertArrayEquals(byteArrayOf(0x92.toByte(),n.toByte(),1),data.copyOf(3))
        assertEquals(Type4Tag.APP_MIME,data.copyOfRange(3,3+n).decodeToString())
        assertEquals(Type4Tag.APP_MARKER,data[3+n])
        val uri=data.copyOfRange(4+n,data.size)
        assertEquals(0x51,uri[0].toInt())
        assertEquals(1,uri[1].toInt())
        assertEquals(uri.size-4,uri[2].toInt() and 255)
        assertEquals('U'.code,uri[3].toInt())
        assertEquals(4,uri[4].toInt())
        return "https://"+uri.copyOfRange(5,uri.size).decodeToString()
    }
    @Test fun nonPixelContactIntoPixelAndReply() {
        val relay=Relay()
        val incoming=Files.createTempDirectory("pixel").toFile()
        val pool=Executors.newSingleThreadExecutor()
        val x=Exchange(alice,route,relay.client).sender(false).confirmReplies(PersonalCards(incoming))
        try {
            val tag=x.browserTag{}
            val link=singleUri(NativeReader.read(tag::respond))
            assertEquals(x.readerUrl,link)
            val invite=NativeInvite.parse(TapLinks.packet(link))
            assertFalse(invite.fromPixel)
            val result=pool.submit<ReceivedCard?> {x.run {}}
            NativeTransfer(invite,relay.client).use { peer->
                assertEquals("Alice",(peer.receive(incoming,true) as Arrival.Contact).card.display)
                peer.reply(bob)
            }
            assertEquals(bob.display,result.get(9,TimeUnit.SECONDS)?.card?.display)
            assertEquals(bob.display,PersonalCards(incoming).all().single().card.display)
        } finally { x.close();pool.shutdownNow();incoming.deleteRecursively() }
    }
    private val route=TapLinks.endpoint("https://blue-wave-4.here.now/")
    private fun singleUri(message:ByteArray):String {
        assertEquals(0xd1.toByte(),message[0])
        assertEquals(1,message[1].toInt())
        assertEquals(message.size-4,message[2].toInt() and 255)
        assertEquals('U'.code,message[3].toInt())
        assertEquals(4,message[4].toInt())
        return "https://"+message.copyOfRange(5,message.size).decodeToString()
    }
    @Test fun standbyEmitsOneAutomaticLinkForEachSenderBrand() {
        for(pixel in listOf(true,false)) {
            var opened:Exchange?=null
            var calls=0
            StandbyGate(alice,route,factory={c,p,t->Exchange.staged(c,p,t).sender(pixel)}){opened=it;calls++}.use { gate->
                gate.prewarm()
                val message=NativeReader.read{gate.respond(it,true)}
                val url=singleUri(message)
                assertEquals(opened?.readerUrl,url)
                assertEquals(gate.pendingLink,url)
                assertEquals(pixel,NativeInvite.parse(TapLinks.packet(url)).fromPixel)
                gate.disconnected()
                assertArrayEquals(message,NativeReader.read{gate.respond(it,true)})
                assertEquals(1,calls)
            }
        }
    }
    @Test fun androidAndBrowserShareOneStandardUriForAllPayloads() {
        for(pixel in listOf(true,false)) for(kind in listOf("card","text","file")) {
            Exchange(if(kind=="card")alice else null,route).sender(pixel).use { x->
                val link=if(kind=="text") x.textReaderUrl(pixel) else x.readerUrl
                val tag=Type4Tag.browser(link)
                val decoded=singleUri(NativeReader.read(tag::respond))
                assertEquals(link,decoded)
                val invitation=NativeInvite.parse(TapLinks.packet(decoded))
                assertEquals(kind=="text",invitation.textOnly)
                assertEquals(pixel,invitation.fromPixel)
                assertEquals(NativeInvite.packet(link),TapLinks.packet(decoded))
            }
        }
    }
    @Test fun scopedLinkRejectsUnrelatedHostsPathsQueriesAndBadFragments() {
        val url=Exchange(alice,route).use {it.readerUrl}
        assertEquals(NativeInvite.packet(url),TapLinks.packet(url))
        for(bad in listOf(url.replace("https","http"),url.replace("here.now","here.now.example.org"),
            url.replace("blue-wave-4.",""),url.replace("blue-wave-4","x.y"),url.replace("blue-wave-4","person@user"),
            url.replace("here.now","here.now:443"),url.replace("/tap?","/tap-more?"),url.replace("/tap?","/tap/?"),
            url.replace("/twinwave/tap",""),url.replace("?tap=","?foo=x&tap="),url.replace("#","&tap=x#"),
            url.replace("tw1.","tw2."),url.replace("#","%23"),url+"#")){
            assertTrue(runCatching {TapLinks.packet(bad)}.isFailure)
        }
    }
    @Test fun changeOfTemporaryHostDoesNotChangeLinkParsing() {
        val url=Exchange(alice,route).use {it.readerUrl}
        assertEquals(TapLinks.packet(url),TapLinks.packet(url.replace("blue-wave-4","new-spot-91")))
        assertThrows(IllegalArgumentException::class.java){TapLinks.endpoint("https://here.now/")}
        assertThrows(IllegalArgumentException::class.java){TapLinks.endpoint("https://test.here.now/dir/")}
    }
    @Test fun legacyLongUrlAndTextMarkers() {
        val x=Exchange(null,page.padEnd(144,'a')).sender(false)
        val url=x.textReaderUrl(false)
        var opened=0
        val tag=Type4Tag.legacyPair(url){opened++}
        val msg=NativeReader.read(tag::respond)
        assertTrue(msg.size>260)
        assertEquals(url,pairedUri(msg))
        assertTrue(NativeInvite.parse(NativeInvite.packet(pairedUri(msg))).textOnly)
        assertEquals(1,opened)
        x.close()
    }
    @Test fun browserHandoffOnlyAcceptsExactNonPixelPackets() {
        val x=Exchange(alice,page).sender(false)
        val packet=NativeInvite.packet(x.readerUrl)
        val link="twinwave://receive/"+packet.replace('#','/')
        assertEquals(packet,NativeInvite.browserPacket(link))
        for (bad in listOf(link+"?q",link+"#a",link.replace("T4A","T4P"),
            link.replace("receive","receive.other"),link.replace("/tw1.","%2Ftw1."),"https://example.test/")) {
            assertTrue(runCatching {NativeInvite.browserPacket(bad)}.isFailure)
        }
        x.close()
    }
    @Test fun nativeDeclineDoesNotSendAnAutomaticProfile() {
        pair(alice,direct=true,send={assertNull(it.run {})}) { client,dir->
            assertTrue(client.receive(dir,false) is Arrival.Contact)
            client.reply(null)
        }
    }
    @Test fun nativeDeliveryAndSavedReplyDriveSeparateEventsInBothDirections() {
        for(pixel in listOf(false,true)) {
            val folder=Files.createTempDirectory("reply-id").toFile()
            val book=PersonalCards(folder)
            val older=book.save(Draft(given="Other",mobile="+12025550112"))
            val relay=Relay()
            val callback=CopyOnWriteArrayList<String>()
            val executor=Executors.newSingleThreadExecutor()
            val sender=Exchange(alice,route,relay.client).sender(pixel)
            var savedId=""
            sender.confirmReplies(book) { saved->
                savedId=saved.id
                if(book.find(saved.id)?.card?.display==bob.display)callback.add("stored")
            }
            try {
                val invite=NativeInvite.parse(TapLinks.packet(sender.readerUrl))
                val result=executor.submit<ReceivedCard?> {
                    sender.runWithAssist({callback.add("sent")},{callback.add("show")})
                }
                NativeTransfer(invite,relay.client).use { peer->
                    val data=peer.receive(folder,!pixel) as Arrival.Contact
                    assertEquals(alice.display,data.card.display)
                    peer.reply(bob)
                }
                assertEquals(bob.display,result.get(9,TimeUnit.SECONDS)?.card?.display)
                assertEquals(listOf("sent","show","stored"),callback.toList())
                assertNotEquals(older.id,savedId)
                assertEquals("Other",book.find(older.id)?.card?.display)
                assertEquals(bob.display,book.find(savedId)?.card?.display)
                book.remove(savedId)
                assertNull(book.find(savedId))
                assertNull(book.find("../"+older.id))
            } finally { sender.close();executor.shutdownNow();folder.deleteRecursively() }
        }
    }
    @Test fun noReturnedCardWhenNativeReceiverKeepsMine() {
        val folder=Files.createTempDirectory("declined").toFile()
        val events=CopyOnWriteArrayList<String>()
        try {
            pair(alice,send={x->
                val result=x.confirmReplies(PersonalCards(folder)){ events.add("stored") }
                    .runWithAssist({events.add("sent")},{events.add("show")})
                assertNull(result)
            }) { peer,area->
                peer.receive(area,false)
                peer.reply(null)
            }
            assertEquals(listOf("sent","show"),events.toList())
            assertTrue(PersonalCards(folder).all().isEmpty())
        } finally { folder.deleteRecursively() }
    }
    @Test fun nativeReviewRequiresAnUnlockedTapAndAnAuthorizedLaunch() {
        val values=listOf(false,true)
        for(native in values)for(nfc in values)for(unlocked in values)for(foreground in values)
            for(optedIn in values)for(permission in values)for(busy in values) {
                val show=ReplyPolicy.shouldOpen(native,nfc,unlocked,foreground,optedIn,permission,busy)
                when {
                    busy || !native || !nfc || !unlocked -> assertFalse(show)
                    foreground -> assertTrue(show)
                    !permission || !optedIn -> assertFalse(show)
                    else -> assertTrue(show)
                }
            }
    }
    @Test fun clipboardIsNotAFileAndDoesNotNeedAPage() {
        val sample="  Բարև 🌊\nСәлем! \t"
        pair(clip=true,direct=true,send={it.sendText(sample)}) { client,dir->
            assertEquals(sample,(client.receive(dir,false) as Arrival.Text).value)
            assertEquals(0,dir.listFiles()!!.size)
            assertThrows(IllegalStateException::class.java){client.receive(dir,false)}
        }
    }
    @Test fun multiFrameNativeBatchVerifiedBeforeDelivery() {
        val root=Files.createTempDirectory("outgoing").toFile()
        try {
            val batch=listOf("image/heic","application/octet-stream").mapIndexed { i,type->
                val f=File(root,"$i").apply {writeBytes(ByteArray(Exchange.FRAME+123+i){it.toByte()})}
                Payload(Item("test-$i",f.length(),type),f)
            }
            pair(send={it.sendMedia(batch){}}) {client,dir->
                val marks=mutableListOf<Long>()
                val result=client.receive(dir,false) { n,total->assertTrue(n<=total);marks.add(n) } as Arrival.Files
                assertEquals(batch.map { it.item },result.batch.map { it.item })
                result.batch.forEachIndexed { i,p->assertArrayEquals(batch[i].file.readBytes(),p.file.readBytes()) }
                assertEquals(marks.sorted(),marks)
                assertEquals(batch.sumOf { it.item.size },marks.last())
            }
            pair(cut=true,send={x->assertTrue(runCatching { x.sendMedia(batch){} }.isFailure)}) { client,dir->
                assertTrue(runCatching {client.receive(dir,false)}.isFailure)
                assertTrue(dir.listFiles()!!.isEmpty())
            }
        } finally {root.deleteRecursively()}
    }
    @Test fun onlyCurrentInvitationsAndCompleteReads() {
        val x=Exchange(null,page).sender(false)
        val packet=NativeInvite.packet(x.readerUrl)
        val accepted=NativeInvite.parse(packet)
        assertFalse(accepted.fromPixel)
        assertTrue(runCatching { NativeInvite.parse(packet,accepted.deadline) }.isFailure)
        for(value in listOf(packet+"a",packet.replace("T4A","old"),"file:///tmp","bad")) {
            assertTrue(runCatching { NativeInvite.parse(value) }.isFailure)
        }
        var reads=0
        val longest=Exchange(null,page.padEnd(144,'a')).sender(false)
        val tag=Type4Tag.browser(longest.textReaderUrl(false)){reads++}
        var n=0
        assertTrue(runCatching {NativeReader.read { if(++n==5) byteArrayOf() else tag.respond(it) }}.isFailure)
        assertEquals(0,reads)
        NativeReader.read(tag::respond)
        assertEquals(1,reads)
    }
}
