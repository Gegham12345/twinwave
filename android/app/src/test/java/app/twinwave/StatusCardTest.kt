package app.twinwave

import app.twinwave.core.*
import app.twinwave.core.StatusCard.Post.*
import org.junit.Assert.*
import org.junit.Test

class StatusCardTest {
    private val run=StatusCard("current")

    @Test fun swipeNeverStopsExchangeOrRepostsWhileLockingOrReceiving() {
        assertEquals(START_FOREGROUND,run.decide("Starting",true))
        assertEquals(UPDATE,run.decide("Ready",true))
        run.swipe("current")
        for (state in listOf("Locked","Ready","NFC off","Ready","Reading","Waiting for a reply","Ready")) {
            assertEquals(NONE,run.decide(state,true))
        }
        assertTrue(run.dismissed)
    }

    @Test fun disablingStatusChannelLeavesContactRepliesIndependent() {
        val notices=AlertChoices(true,false,true)
        assertFalse(notices.status)
        assertTrue(notices.replies)
        assertEquals(START_FOREGROUND,run.decide("Starting",notices.status))
        assertEquals(NONE,run.decide("Ready",notices.status))
        assertEquals(NONE,run.decide("Sent",notices.status))
    }

    @Test fun AndroidAlwaysGetsTheRequiredFirstNotificationEvenIfPermissionDenied() {
        val off=AlertChoices(false,true,true)
        assertFalse(off.status)
        assertFalse(off.replies)
        assertEquals(START_FOREGROUND,run.decide("Checking NFC",off.status))
        assertEquals(NONE,run.decide("Ready",off.status))
        assertTrue(ResumePolicy.allowed(ResumePolicy.Event.BOOT,true,true,true,true,false))
        assertFalse(ResumePolicy.allowed(ResumePolicy.Event.BOOT,false,true,true,true,false))
    }

    @Test fun userCanRestoreStatusWithoutCyclingTheService() {
        assertEquals(START_FOREGROUND,run.decide("Ready",true))
        run.swipe("current")
        assertEquals(NONE,run.decide("Ready",false))
        assertEquals(UPDATE,run.decide("Ready",true))
        assertFalse(run.dismissed)
        assertEquals(NONE,run.decide("Ready",true))
        assertEquals(UPDATE,run.decide("Locked",true))
    }

    @Test fun staleSwipeCannotControlNewService() {
        run.decide("Ready",true)
        run.swipe(null)
        run.swipe("old")
        assertFalse(run.dismissed)
        assertEquals(UPDATE,run.decide("Tap detected",true))
        run.swipe("current")
        val restart=StatusCard("restarted")
        assertEquals(START_FOREGROUND,restart.decide("Starting",true))
        assertEquals(UPDATE,restart.decide("Ready",true))
    }

    @Test fun hiddenAndSwipedStatesBothPermitApprovedUnlockedNfcAndProtectLockedCard() {
        val card=Card("Sample",phones=listOf(Entry("+1 202 555 0147","mobile")))
        for (alerts in listOf(AlertChoices(true,true,true), AlertChoices(true,false,true),AlertChoices(false,true,true))) {
            val display=StatusCard("run")
            display.decide("Ready",alerts.status)
            display.swipe("run")
            var sent=0
            StandbyGate(card,"https://example.test/") { sent++ }.use { gate ->
                fun read(unlocked:Boolean) {
                    listOf("00a4040007d276000085010100","00a4000c02e104","00b0000000").forEach { hex ->
                        gate.respond(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),unlocked)
                    }
                }
                read(false)
                assertEquals(0,sent)
                read(true)
                assertEquals(1,sent)
                assertEquals(NONE,display.decide("Sent",alerts.status))
                gate.close()
                read(true)
                assertEquals(1,sent)
            }
        }
    }
}
