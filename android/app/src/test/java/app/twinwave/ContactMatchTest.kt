package app.twinwave

import app.twinwave.core.*
import org.junit.Assert.*
import org.junit.Test

class ContactMatchTest {
    private val card=Card("Անի Սարգսյան",phones=listOf(Entry("+374 91 123456"),Entry("+44 20 8123 4567")),
        emails=listOf(Entry("ani@example.test"),Entry("work@example.test")),
        look=Look(links=listOf(Look.link("GitHub","ani-test"))))

    @Test fun cleanBookAndDifferentNumbersMayInsert() {
        val m=ContactMatch(card)
        assertNull(m.skip())
        m.phone(1,"+1 202 123 4567",null)
        m.phone(2,"+33 20 8123 4567",null)
        m.mail(1,"work@example.org")
        m.display("Անի")
        assertNull(m.skip())
    }
    @Test fun phoneFormatsMatchAcrossInternationalDialPrefixesAndScripts() {
        for(raw in listOf("00374 (91) 123-456","+37491123456","＋３７４９１１２３４５６","٣٧٤٩١١٢٣٤٥٦")) {
            val m=ContactMatch(card)
            m.phone(9,raw,null)
            assertEquals(ContactOutcome.EXISTING,m.skip())
        }
    }
    @Test fun countryAndProviderCanonicalNumbersWorkInBothDirections() {
        val a=ContactMatch(card)
        a.phone(33,"091123456","+37491123456")
        assertEquals(ContactOutcome.EXISTING,a.skip())
        val b=ContactMatch(card.copy(phones=listOf(Entry("091123456")))) {
            if(it=="091123456")"+37491123456" else null
        }
        b.phone(11,"+374 (91) 123456",null)
        assertEquals(ContactOutcome.EXISTING,b.skip())
    }
    @Test fun secondaryEmailIgnoresCaseAndSpaces() {
        val m=ContactMatch(card)
        m.mail(2,"  WORK@EXAMPLE.test  ")
        assertEquals(ContactOutcome.EXISTING,m.skip())
    }
    @Test fun repeatedFieldsForSameAggregateAreNotAConflict() {
        val m=ContactMatch(card)
        m.phone(30,"+442081234567",null)
        m.mail(30,"ani@example.test")
        m.website(30,"http://www.github.com/ani-test/")
        assertEquals(ContactOutcome.EXISTING,m.skip())
    }
    @Test fun twoContactsSharingSomeFieldsNeedReview() {
        val m=ContactMatch(card)
        m.phone(102,"+442081234567",null)
        m.mail(103,"ani@example.test")
        assertEquals(ContactOutcome.REVIEW,m.skip())
    }
    @Test fun nameAloneNeverConfirmsAMatchOrCreatesAnotherEntry() {
        val m=ContactMatch(card)
        m.display("  ԱՆԻ   ՍԱՐԳՍՅԱՆ ")
        assertEquals(ContactOutcome.REVIEW,m.skip())
    }
    @Test fun validPublicSocialLinkCanPreventDuplicate() {
        val m=ContactMatch(card.copy(phones=emptyList(),emails=emptyList()))
        assertNull(m.skip())
        m.website(33,"https://github.com/ani-test/")
        assertEquals(ContactOutcome.EXISTING,m.skip())
    }
    @Test fun unsafeOrMissingIdentifiersNeedReview() {
        val m=ContactMatch(Card("No identifiers",phones=listOf(Entry("N/A")),emails=listOf(Entry("missing"))))
        assertEquals(ContactOutcome.REVIEW,m.skip())
    }
}
