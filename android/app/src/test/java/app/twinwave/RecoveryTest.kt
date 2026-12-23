package app.twinwave

import app.twinwave.core.*
import app.twinwave.core.ResumePolicy.Event
import org.junit.Assert.*
import org.junit.Test

class RecoveryTest {
    private var clock=1797000000000L
    private val events=mutableListOf<Exchange>()
    private val contact=Card("Test",phones=listOf(Entry("+1 202-555-0198","mobile")))
    private val gate=StandbyGate(contact,"https://example.test/",{clock}) { events.add(it) }
    private val select="00a4040c07d2760000850101"
    private val denied=byteArrayOf(0x69,0x85.toByte())
    private val ok=byteArrayOf(0x90.toByte(),0)
    private fun apdu(s:String) = gate.respond(s.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),true)
    private fun read(cmd:String=select):String {
        assertArrayEquals(ok,apdu(cmd))
        assertArrayEquals(ok,apdu("00a4000c02e103"))
        assertEquals(17,apdu("00b000000f").size)
        assertArrayEquals(ok,apdu("00a4000c02e104"))
        val n=apdu("00b0000002")[1].toInt() and 255
        val b=apdu("00b00002"+n.toString(16).padStart(2,'0'))
        assertEquals(n+2,b.size)
        assertEquals(4,b[4].toInt())
        return "https://"+b.copyOfRange(5,b.size-2).decodeToString()
    }
    @Test fun autoStartRequiresPersistentIntentUnlockAndConsent() {
        val bits=listOf(false,true)
        for (event in Event.entries) for (on in bits) for (auto in bits)
            for (card in bits) for (unlocked in bits) for (same in bits) {
                val yes=ResumePolicy.allowed(event,on,auto,card,unlocked,same)
                if (!on || !card || !unlocked) assertFalse(yes)
                else if (event==Event.BOOT || !same) assertEquals(auto,yes)
                else assertTrue(yes)
            }
    }
    @Test fun readerReconnectionReusesOneLinkForFifteenSecondsOnly() {
        val url=read()
        assertEquals(events.single().url.substringAfter('#'),url.substringAfter('#'))
        assertTrue(url.substringBefore('#').matches(Regex("https://example[.]test/[?]tap=[A-Za-z0-9_-]{8}")))
        gate.disconnected()
        clock+=14999
        assertEquals(url,read(select+"00"))
        gate.disconnected()
        clock++
        // An entirely new field after the window may select a fresh record.
        assertArrayEquals(ok,apdu(select))
        assertEquals(1,events.size)
        assertEquals(url,gate.pendingLink)
        gate.close()
    }
    @Test fun assistExtendsOnlyTheExistingUnclaimedLink() {
        val url=read()
        clock+=22000
        assertArrayEquals(denied,apdu(select))
        assertEquals(url,gate.assist(true,false))
        assertEquals(url,read())
        assertEquals(url,gate.assist(true,true))
        gate.delivered(events.single())
        assertNull(gate.assist(true,true))
        assertNull(gate.pendingLink)
        assertArrayEquals(denied,apdu(select))
        gate.close()
    }
    @Test fun qrRequiresDeliberateActionAndUnlock() {
        assertNull(gate.assist(true,false))
        assertNull(gate.assist(false,true))
        assertTrue(events.isEmpty())
        val url=gate.assist(true,true)
        assertNotNull(url)
        assertEquals(url,read())
        assertEquals(1,events.size)
        gate.lock()
        assertArrayEquals(denied,apdu(select))
        assertNull(gate.assist(false,true))
        clock+=180000
        assertNull(gate.assist(true,true))
        gate.close()
    }
    @Test fun lockAndStopCancelRereadsEvenDuringGracePeriod() {
        read()
        gate.lock()
        assertArrayEquals(denied,apdu(select))
        assertNull(gate.assist(false,false))
        gate.finish(events.single())
        assertNull(gate.assist(true,true))
        clock+=2000
        assertNotNull(gate.assist(true,true))
        assertEquals(2,events.size)
        gate.close()
        assertNull(gate.assist(true,true))
    }
    @Test fun longestSupportedHostFitsShortUriRecords() {
        val site="https://example.test/".padEnd(144,'a')
        val swap=Exchange(contact,site,clock={clock})
        Type4Tag.browser(swap.readerUrl)
        assertTrue(swap.readerUrl.length<255)
        swap.close()
    }
}
