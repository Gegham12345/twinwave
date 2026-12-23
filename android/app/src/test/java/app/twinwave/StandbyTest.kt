package app.twinwave

import app.twinwave.core.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class StandbyTest {
    private val approved = Card("Alex Rivera",phones=listOf(Entry("+1 202 555 0123","mobile")),
        note="Never background",birthday="2000-01-01",urls=listOf(Entry("https://example.test/private")))
    private val page = "https://example.test/"
    private val select="00a4040007d276000085010100"
    private val data="00a4000c02e104"
    private val all="00b0000000"
    private val deny=byteArrayOf(0x69,0x85.toByte())
    private var clock=1797000000000L
    private val read=mutableListOf<Exchange>()
    private val gate=StandbyGate(approved,page,{clock}) { read.add(it) }
    private fun apdu(s:String,unlocked:Boolean=true) =
        gate.respond(s.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),unlocked)
    private fun start() {
        assertArrayEquals(byteArrayOf(0x90.toByte(),0),apdu(select))
        apdu(data)
    }
    private fun readFull():String {
        start()
        val b=apdu(all)
        assertEquals(4,b[6].toInt())
        return "https://"+b.copyOfRange(7,b.size-2).decodeToString()
    }
    @Test fun lockedOrManualSessionBlocksAllCommands() {
        listOf(select,data,all).forEach { assertArrayEquals(deny,apdu(it,false)) }
        assertTrue(read.isEmpty())
        assertFalse(gate.busy)
        readFull()
        assertEquals(1,read.size)
        gate.close()
    }
    @Test fun screenOffOrInterruptedBeforeReadReleasesNothing() {
        start()
        apdu("00b000000a")
        assertArrayEquals(deny,apdu(all,false))
        assertArrayEquals(deny,apdu(all))
        start()
        apdu("00b000000f")
        gate.disconnected()
        assertArrayEquals(deny,apdu(all))
        assertTrue(read.isEmpty())
        start()
        clock+=9000
        assertArrayEquals(deny,apdu(all))
        assertTrue(read.isEmpty())
    }
    @Test fun onlyACompleteNdefTriggersAndReReadsDoNotResend() {
        start()
        apdu("00b0000002")
        apdu("00b0000210")
        assertTrue(read.isEmpty())
        apdu("00b0001200")
        assertEquals(1,read.size)
        assertEquals(read.single().readerUrl,readFull())
        assertEquals(1,read.size)
        gate.disconnected()
        assertTrue(gate.owns(read.single()))
        assertEquals(read.single().readerUrl,readFull())
        assertEquals(1,read.size)
        gate.delivered(read.single())
        assertArrayEquals(deny,apdu(select))
        gate.close()
    }
    @Test fun eachCompletedExchangeRearmsWithFreshLinkAndExpiry() {
        clock+=5*3600000L
        val first=readFull()
        assertTrue(first.endsWith("."+(clock+180000L)))
        val old=read.single()
        gate.disconnected()
        gate.finish(old)
        assertFalse(gate.busy)
        assertArrayEquals(deny,apdu(select))
        clock+=2200
        val second=readFull()
        assertNotEquals(first.substringBeforeLast('.'),second.substringBeforeLast('.'))
        assertEquals(2,read.size)
        gate.finish(old)
        assertTrue(gate.owns(read.last()))
        gate.close()
    }
    @Test fun stoppingCancelsThePendingTransferAndRejectsStaleCallbacks() {
        readFull()
        val old=read.single()
        gate.close()
        assertFalse(gate.owns(old))
        assertThrows(java.io.IOException::class.java) { old.run { fail() } }
        clock+=4000
        gate.finish(old)
        assertArrayEquals(deny,apdu(select))
    }
    @Test fun noOtherNfcApplicationCanStartAnExchange() {
        for (s in listOf("00a4040007f054574156450100","00a4040007a000000003101000",all,"00","",data))
            assertArrayEquals(deny,apdu(s))
        assertTrue(read.isEmpty())
    }
    @Test fun projectionRemainsSeparateFromTheInboxAndIncludesOnlyApprovedFields() {
        val snapshot = VCard.decode(VCard.encode(Exchange.publicCard(approved)))
        assertTrue(snapshot.note.isEmpty() && snapshot.birthday.isEmpty() && snapshot.urls.isEmpty())
        val root=Files.createTempDirectory("inbox").toFile()
        try {
            val box=PersonalCards(root)
            val reply=Exchange.decodeReply("""{"action":"share","name":"Անի Արամյան","phone":"+374 00 000 000","email":"ani@example.test"}""".toByteArray())!!
            val a=box.save(Draft.from(reply.card))
            val b=box.save(Draft(given="Sam",mobile="+1 202 555 0152"))
            val reopened=PersonalCards(root)
            assertEquals(setOf(a,b),reopened.all().toSet())
            assertEquals(reply.card,a.card)
            assertEquals("Alex Rivera",snapshot.display)
            reopened.remove(a.id)
            assertEquals(b,reopened.all().single())
        } finally { root.deleteRecursively() }
    }
}
