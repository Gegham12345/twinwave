package app.twinwave

import app.twinwave.core.*
import org.junit.Assert.*
import org.junit.Test

class PresentationTest {
    @Test fun defaultsAndUnknownKeys() {
        assertEquals(Presentation(),Presentation.restore(null,null,null,false))
        assertEquals(Presentation(reduce=true),Presentation.restore("later","last","legacy",true))
    }
    @Test fun persistedChoices() {
        for(theme in ThemeMode.entries)for(glow in Glow.entries)for(touch in Touch.entries)for(reduce in listOf(true,false))
            assertEquals(Presentation(theme,glow,touch,reduce),Presentation.restore(theme.name,glow.name,touch.name,reduce))
    }
    @Test fun quietDisablesAllFeedback() {
        for(m in Moment.entries)assertEquals(Pulse.NONE,Presentation(touch=Touch.OFF).pulse(m))
    }
    @Test fun readingAndDeliveryHaveDifferentWavePulses() {
        val style=Presentation()
        assertEquals(Pulse.NONE,style.pulse(Moment.IDLE))
        assertEquals(Pulse.TICK,style.pulse(Moment.READY))
        assertEquals(Pulse.CLICK,style.pulse(Moment.READ))
        assertEquals(Pulse.NONE,style.pulse(Moment.SENDING))
        for(m in listOf(Moment.SENT,Moment.RETURNED,Moment.COMPLETE)) {
            assertEquals(Pulse.DOUBLE,style.pulse(m))
            assertEquals(Pulse.HEAVY,style.copy(touch=Touch.FIRM).pulse(m))
            assertEquals(Pulse.TICK,style.copy(touch=Touch.SOFT).pulse(m))
        }
    }
}
