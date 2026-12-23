package app.twinwave

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.*
import android.provider.ContactsContract.Intents.Insert
import app.twinwave.core.Card

// The automatic and manual routes share one field mapping. No remote URLs are fetched.
internal fun contactRows(card:Card):ArrayList<ContentValues> {
    require(card.preview().length + card.display.length <= 48000)
    require(card.phones.size + card.emails.size + card.addresses.size + card.urls.size <= 100)
    val rows = ArrayList<ContentValues>()
    fun row(mime: String, fill: ContentValues.() -> Unit) {
        rows.add(ContentValues().apply { put(ContactsContract.Data.MIMETYPE,mime); fill() })
    }
    fun ContentValues.category(label: String, types: Map<String,Int>, fallback: Int) {
        val known = types[label.lowercase()]
        when {
            known != null -> put(ContactsContract.Data.DATA2,known)
            label.isBlank() || label == "other" -> put(ContactsContract.Data.DATA2,fallback)
            else -> {
                put(ContactsContract.Data.DATA2,0)
                put(ContactsContract.Data.DATA3,label)
            }
        }
    }
    card.phones.forEach { p -> row(Phone.CONTENT_ITEM_TYPE) {
        put(Phone.NUMBER,p.value)
        category(p.label,mapOf("mobile" to Phone.TYPE_MOBILE, "work" to Phone.TYPE_WORK, "home" to Phone.TYPE_HOME,
            "pager" to Phone.TYPE_PAGER, "fax" to Phone.TYPE_OTHER_FAX),Phone.TYPE_OTHER)
    } }
    card.emails.forEach { e -> row(Email.CONTENT_ITEM_TYPE) {
        put(Email.ADDRESS,e.value)
        category(e.label,mapOf("home" to Email.TYPE_HOME,"work" to Email.TYPE_WORK,"mobile" to Email.TYPE_MOBILE),Email.TYPE_OTHER)
    } }
    card.addresses.forEach { a -> row(StructuredPostal.CONTENT_ITEM_TYPE) {
        listOf(StructuredPostal.POBOX, StructuredPostal.NEIGHBORHOOD, StructuredPostal.STREET,
            StructuredPostal.CITY, StructuredPostal.REGION, StructuredPostal.POSTCODE, StructuredPostal.COUNTRY)
            .zip(a.parts).forEach { (key,v) -> if (v.isNotBlank()) put(key,v) }
        category(a.label,mapOf("work" to StructuredPostal.TYPE_WORK,"home" to StructuredPostal.TYPE_HOME),StructuredPostal.TYPE_OTHER)
    } }
    if(card.look.jpeg.isNotEmpty())row(Photo.CONTENT_ITEM_TYPE) {
        put(Photo.PHOTO,java.util.Base64.getDecoder().decode(card.look.jpeg))
    }
    (card.urls+card.look.links).forEach { u -> row(Website.CONTENT_ITEM_TYPE) {
        put(Website.URL,u.value)
        category(u.label,mapOf("home" to Website.TYPE_HOME,"work" to Website.TYPE_WORK),Website.TYPE_OTHER)
    } }
    if (card.company.isNotBlank() || card.title.isNotBlank() || card.department.isNotBlank())
        row(Organization.CONTENT_ITEM_TYPE) {
            put(Organization.COMPANY,card.company)
            put(Organization.TITLE,card.title)
            put(Organization.DEPARTMENT,card.department)
            put(Organization.TYPE,Organization.TYPE_WORK)
        }
    if (card.birthday.isNotBlank()) row(Event.CONTENT_ITEM_TYPE) {
        put(Event.TYPE,Event.TYPE_BIRTHDAY)
        put(Event.START_DATE,card.birthday)
    }
    if (card.nickname.isNotBlank()) row(Nickname.CONTENT_ITEM_TYPE) { put(Nickname.NAME,card.nickname) }
    return rows
}

fun openContactEditor(context: Context, card: Card): Boolean = runCatching {
    val rows=contactRows(card)
    context.startActivity(Intent(Insert.ACTION).apply {
        type = ContactsContract.RawContacts.CONTENT_TYPE
        putExtra(Insert.NAME,card.display)
        if (card.note.isNotBlank()) putExtra(Insert.NOTES,card.note)
        putParcelableArrayListExtra(Insert.DATA,rows)
    })
}.isSuccess
