package app.twinwave

import app.twinwave.core.*
import org.junit.Test
import org.junit.Assert.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import okio.Buffer
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class AssistWindowTest {
    private val bits=listOf(false,true)
    private fun window()=AssistWindow(true,true,false)
    private fun show(w:AssistWindow)=w.show(1000,true,true,true,true,false)
    @Test fun onlyOptedInNfcMayRequestAHint() {
        for (on in bits) for (tap in bits) for (manual in bits) {
            val w=AssistWindow(on,tap,manual)
            assertEquals(on && tap && !manual,w.requested)
            assertEquals(w.requested,show(w))
        }
    }
    @Test fun onlyEligibleCurrentUnlockedAndEnabledSessionCanAppear() {
        for (eligible in bits) for (active in bits) for (open in bits) for (on in bits) for (manual in bits) {
            val w=window()
            val allow=eligible && active && open && on && !manual
            assertEquals(allow,w.show(1000,eligible,active,open,on,manual))
            assertEquals(if (allow) 5000L else 0L,w.remaining(1000))
            assertFalse(show(w))
        }
    }
    @Test fun timerCannotBeExtendedByDuplicateSignals() {
        val w=window()
        assertTrue(show(w))
        assertEquals(0L,w.remaining(990))
        assertEquals(1L,w.remaining(5999))
        assertFalse(w.show(5999,true,true,true,true,false))
        assertEquals(0L,w.remaining(6000))
        assertEquals(0L,w.remaining(Long.MAX_VALUE))
    }
    @Test fun cancellationBeforeOrAfterAppearanceIsFinal() {
        for (visible in bits) {
            val w=window()
            if (visible) assertTrue(show(w))
            w.close()
            assertEquals(0L,w.remaining(1111))
            assertFalse(show(w))
        }
    }

    /** Loopback HTTP interceptor. No actual calls to a relay. */
    private fun exercise(mode:String,expected:Int) {
        lateinit var swap:Exchange
        val notices=AtomicInteger()
        val assistRequest=CountDownLatch(1)
        val completed=CountDownLatch(1)
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            val (_,route,secret)=swap.url.substringAfter('#').split('.')
            val key=SecretKeySpec(Base64.getUrlDecoder().decode(secret),"AES")
            val endpoint=req.url.encodedPath.substringAfterLast('-')
            fun cipher(kind:String,plain:ByteArray):ByteArray {
                val c=Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE,key)
                c.updateAAD("Twinwave/1/$route/$kind".toByteArray())
                return c.iv+c.doFinal(plain)
            }
            val data=when (endpoint) {
                "hello" -> cipher("hello",byteArrayOf(1))
                "card" -> {
                    val box=Buffer().also { req.body!!.writeTo(it) }.readByteArray()
                    val c=Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,box.copyOf(12)))
                    c.updateAAD("Twinwave/1/$route/card".toByteArray())
                    val json=JSONObject(c.doFinal(box,12,box.size-12).decodeToString())
                    assertEquals(mode!="disabled",json.optBoolean("assist"))
                    "received successfully".toByteArray()
                }
                "assist" -> {
                    assistRequest.countDown()
                    when (mode) {
                        "unknown" -> cipher("assist",byteArrayOf(0))
                        "malformed" -> byteArrayOf(1)
                        "oversized" -> ByteArray(30)
                        "unsupported" -> cipher("assist",byteArrayOf(2))
                        "other" -> cipher("reply",byteArrayOf(1))
                        "network" -> throw java.io.IOException("Unavailable")
                        else -> cipher("assist",byteArrayOf(1))
                    }
                }
                "reply" -> {
                    if (mode!="disabled") assertTrue(assistRequest.await(3,TimeUnit.SECONDS))
                    if (expected==1) assertTrue(completed.await(3,TimeUnit.SECONDS))
                    cipher("reply","""{"action":"skip"}""".toByteArray())
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(data.toResponseBody()).build()
        }.build()
        swap=Exchange(Card("Test",phones=listOf(Entry("+1 202 555 0147","mobile"))),"https://example.test/",client)
        try {
            if (mode=="disabled") assertNull(swap.run {})
            else assertNull(swap.runWithAssist({}) { notices.incrementAndGet();completed.countDown() })
            assertEquals(expected,notices.get())
            assertEquals(if (mode=="disabled") 1L else 0L,assistRequest.count)
        } finally {
            swap.close()
            client.dispatcher.executorService.shutdown()
        }
    }
    @Test fun authenticatedYesCanPromptOnce()=exercise("allowed",1)
    @Test fun disabledModeMakesNoExtraRequest()=exercise("disabled",0)
    @Test fun noAndUnknownBitsStaySilent() { for (s in listOf("unknown","unsupported")) exercise(s,0) }
    @Test fun optionalChannelFailureDoesNotBreakTheReply() {
        for (s in listOf("malformed","oversized","other","network")) exercise(s,0)
    }
}
