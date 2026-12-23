package app.twinwave.core

import java.text.Normalizer
import java.util.Locale

enum class ContactOutcome { SAVING, SAVED, EXISTING, REVIEW, UNAVAILABLE, FAILED }

/** Scan the address book as a stream. Only the incoming keys and the first
 * matching aggregate ID are kept in memory. Never modify an existing person. */
internal class ContactMatch(card:Card,private val international:(String)->String?={null}) {
    private fun clean(value:String)=Normalizer.normalize(value.trim(),Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    private fun name(value:String)=clean(value).split(Regex("\\s+")).joinToString(" ")
    private fun email(value:String)=clean(value).takeIf { it.count { ch->ch=='@' }==1 &&
        !it.startsWith('@') && !it.endsWith('@') && it.none(Char::isWhitespace) }
    private fun link(value:String)=clean(value).removePrefix("https://").removePrefix("http://")
        .removePrefix("www.").trimEnd('/').takeIf { '/' in it }
    private fun digits(value:String):String? {
        val raw=buildString { for(ch in value)ch.digitToIntOrNull()?.let { append(it) } }
        return raw.removePrefix("00").takeIf { it.length in 5..20 }
    }
    private fun numbers(value:String,normalized:String?=null):Set<String> {
        val raw=digits(value) ?: return emptySet()
        val canonical=normalized?.let(::digits) ?: international(value)?.let(::digits)
        return setOfNotNull(raw,canonical)
    }
    private val numbers=card.phones.flatMap { numbers(it.value) }.toSet()
    private val emails=card.emails.mapNotNull { email(it.value) }.toSet()
    private val links=card.look.links.mapNotNull { link(it.value) }.toSet()
    private val display=name(card.display)
    private var first:Long?=null
    private var conflict=false
    private var sameName=false
    private fun hit(id:Long) {
        if(first!=null && first!=id)conflict=true
        first=id
    }
    fun phone(id:Long,raw:String,normalized:String?) {
        if(numbers.isNotEmpty() && numbers(raw,normalized).any(numbers::contains))hit(id)
    }
    fun mail(id:Long,raw:String) {
        if(emails.isNotEmpty() && email(raw) in emails)hit(id)
    }
    fun website(id:Long,raw:String) {
        if(links.isNotEmpty() && link(raw) in links)hit(id)
    }
    fun display(raw:String) { if(name(raw)==display)sameName=true }
    /** Null is the only state in which creating a new contact is permitted. */
    fun skip():ContactOutcome?=when {
        conflict -> ContactOutcome.REVIEW
        first!=null -> ContactOutcome.EXISTING
        sameName || (numbers.isEmpty() && emails.isEmpty() && links.isEmpty()) -> ContactOutcome.REVIEW
        else -> null
    }
}
