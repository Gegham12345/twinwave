package app.twinwave

import app.twinwave.core.*
import java.io.IOException
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class AutoAssistTest {
    private var time=1797000000000L
    private val card=Card("Test Person",phones=listOf(Entry("+1 202-555-0116","mobile")))
    private val created=mutableListOf<Exchange>()
    private val submitted=mutableListOf<Exchange>()
    private var httpCalls=0
    private val client=OkHttpClient.Builder().addInterceptor {
        httpCalls++
        throw IOException("No live requests")
    }.build()
    private val gate=StandbyGate(card,"https://example.test/",{time},{ c,p,clock ->
        Exchange.staged(c,p,clock,client).also { created+=it }
    }) { submitted+=it }
    private val ok=byteArrayOf(0x90.toByte(),0)
    private val deny=byteArrayOf(0x69,0x85.toByte())
    private val aid="00a4040007d276000085010100"
    private val ef="00a4020c02e104"
    private fun cmd(s:String,allowed:Boolean=true) =
        gate.respond(s.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),allowed)
    private fun select() {
        assertArrayEquals(ok,cmd(aid))
        assertArrayEquals(ok,cmd("00a4020c02e103"))
        assertEquals(17,cmd("00b000000f").size)
        assertArrayEquals(ok,cmd(ef))
    }
    private fun read():String {
        select()
        val rec=cmd("00b0000000")
        assertEquals(4,rec[6].toInt())
        return "https://"+rec.copyOfRange(7,rec.size-2).decodeToString()
    }
    @Test fun firstReadUsesStagedMaterialButGetsFullLifetimeEvenAfterHours() {
        repeat(30) { gate.prewarm() }
        assertEquals(1,created.size)
        assertFalse(gate.busy)
        assertNull(gate.pendingLink)
        assertTrue(submitted.isEmpty())
        time+=12*3600000L
        val url=read()
        assertSame(created.single(),submitted.single())
        assertTrue(url.endsWith("."+(time+180000L)))
        assertEquals(0,httpCalls)
        gate.close()
    }
    @Test fun interruptedFieldReusesBytesWithoutStitchingPartialReads() {
        gate.prewarm()
        select()
        val prefix=cmd("00b0000030")
        gate.disconnected()
        time+=125
        assertArrayEquals(deny,cmd("00b0003000"))
        select()
        cmd("00b0003000")
        assertTrue(submitted.isEmpty())
        assertArrayEquals(prefix,cmd("00b0000030"))
        assertEquals(1,submitted.size)
        assertEquals(1,created.size)
        assertEquals(0,httpCalls)
        gate.close()
    }
    @Test fun lockAndStalePartialReadsDiscardExposedMaterial() {
        gate.prewarm()
        select()
        val first=cmd("00b0000050")
        gate.lock()
        assertArrayEquals(deny,cmd(aid,false))
        select()
        val second=cmd("00b0000050")
        assertFalse(first.contentEquals(second))
        gate.disconnected()
        time+=8001
        select()
        assertFalse(second.contentEquals(cmd("00b0000050")))
        assertTrue(submitted.isEmpty())
        gate.close()
    }
    @Test fun automaticFreshTapReplacesUndeliveredSessionOnlyAfterCompleteRead() {
        val first=read()
        val prior=submitted.single()
        gate.disconnected()
        gate.prewarm()
        time+=15001
        select()
        val start=cmd("00b000000c")
        assertEquals(first,gate.pendingLink)
        assertTrue(gate.owns(prior))
        gate.disconnected()
        select()
        assertArrayEquals(start,cmd("00b000000c"))
        cmd("00b0000c00")
        assertEquals(2,submitted.size)
        assertNotEquals(first,gate.pendingLink)
        assertTrue(gate.owns(submitted.last()))
        assertFalse(gate.owns(prior))
        assertFalse(prior.confirmReceipt())
        gate.finish(prior)
        gate.delivered(prior)
        assertEquals(submitted.last().readerUrl,gate.pendingLink)
        assertThrows(IOException::class.java) { prior.run { fail() } }
        assertEquals(0,httpCalls)
        gate.close()
    }
    @Test fun continuousFieldCannotRotateTheLink() {
        val original=read()
        time+=16000
        assertArrayEquals(deny,cmd(aid))
        assertEquals(original,gate.pendingLink)
        assertEquals(1,submitted.size)
        gate.close()
    }
    @Test fun receiptBetweenSelectAndFullReadProtectsTheReply() {
        read()
        gate.disconnected()
        time+=20000
        select()
        cmd("00b0000007")
        val existing=submitted.single()
        assertTrue(existing.confirmReceipt())
        assertFalse(existing.replaceIfWaiting())
        assertArrayEquals(deny,cmd("00b0000700"))
        assertTrue(gate.owns(existing))
        assertNull(gate.pendingLink)
        gate.delivered(existing)
        gate.disconnected()
        assertArrayEquals(deny,cmd(aid))
        assertEquals(1,submitted.size)
        gate.close()
    }
    @Test fun aLockBetweenReadsNeverReissuesTheOldLinkToAnotherReader() {
        val first=read()
        gate.disconnected()
        time+=800
        gate.lock()
        assertArrayEquals(deny,cmd(aid,true))
        gate.disconnected()
        time+=16000
        val second=read()
        assertNotEquals(first,second)
        assertEquals(2,submitted.size)
        gate.close()
    }
    @Test fun stopDisposesUnusedStagedExchangeAndNeverSubmitsIt() {
        gate.prewarm()
        gate.close()
        gate.prewarm()
        assertArrayEquals(deny,cmd(aid))
        assertThrows(IOException::class.java) { created.single().run { fail() } }
        assertEquals(0,httpCalls)
        assertTrue(submitted.isEmpty())
    }
}
