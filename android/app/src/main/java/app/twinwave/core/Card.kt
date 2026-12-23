package app.twinwave.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.MonthDay
import java.util.Locale

data class Entry(val value: String, val label: String = "other")
data class Address(val parts: List<String>, val label: String = "other")

// N is family, given, middle, prefix, suffix. ADR is PO box, extended, street,
// city, region, postal code, country. Retain order even for empty components.
data class Card(
    val display: String,
    val name: List<String> = emptyList(),
    val phones: List<Entry> = emptyList(),
    val emails: List<Entry> = emptyList(),
    val urls: List<Entry> = emptyList(),
    val addresses: List<Address> = emptyList(),
    val company: String = "", val department: String = "", val title: String = "",
    val birthday: String = "", val nickname: String = "", val note: String = "",
    val look: Look = Look()
) {
    fun preview(): String = buildList {
        addAll(phones.map { it.label + " · " + it.value })
        addAll(emails.map { it.label + " · " + it.value })
        addAll(look.links.map { it.label + " · " + it.value })
        addAll(urls.map { it.value })
        addAll(addresses.map { it.parts.filter(String::isNotBlank).joinToString(", ") })
        addAll(listOf(company, department, title, nickname, birthday, note))
    }.filter(String::isNotBlank).joinToString("\n")
}

object People {
    private val names = listOf("familyName", "givenName", "middleName", "honorificPrefix", "honorificSuffix")
    private val fields = listOf("poBox", "extendedAddress", "streetAddress", "city", "region", "postalCode", "country")
    private fun JSONObject.list(key: String): List<JSONObject> {
        val a = optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).mapNotNull(a::optJSONObject)
            .sortedByDescending { it.optJSONObject("metadata")?.optBoolean("primary") == true }
    }
    fun read(person: JSONObject): Card {
        val n = person.list("names").firstOrNull() ?: JSONObject()
        val org = person.list("organizations").firstOrNull() ?: JSONObject()
        val date = person.list("birthdays").firstOrNull()?.optJSONObject("date")
        fun entries(key: String) = person.list(key).map {
            Entry(it.optString("value"), it.optString("type", "other"))
        }.filter { it.value.isNotBlank() }
        val addresses = person.list("addresses").map { adr ->
            Address(fields.map { adr.optString(it) }, adr.optString("type", "other"))
        }
        val emails = entries("emailAddresses")
        val full = n.optString("displayName").ifBlank { emails.firstOrNull()?.value.orEmpty() }
        require(full.isNotBlank()) { "No name or email returned. Choose a saved vCard instead." }
        return Card(full, names.map { n.optString(it) }, entries("phoneNumbers"), emails,
            entries("urls"), addresses, org.optString("name"), org.optString("department"),
            org.optString("title"), date?.let {
                val year = it.optInt("year")
                val y = if (year == 0) "-" else year.toString()
                normalizeDate(String.format(Locale.ROOT, "%s-%02d-%02d", y, it.optInt("month"), it.optInt("day")))
            }.orEmpty(), person.list("nicknames").firstOrNull()?.optString("value").orEmpty(),
            person.list("biographies").firstOrNull()?.optString("value").orEmpty())
    }

    // Submit writable fields only. Never copy Google IDs, etags or metadata from another person.
    fun create(c: Card) = JSONObject().apply {
        fun row(keys: List<String>, values: List<String>) = JSONObject().apply {
            keys.zip(values).forEach { (k, v) -> if (v.isNotBlank()) put(k, v) }
        }
        fun one(key: String, obj: JSONObject) { if (obj.length() > 0) put(key, JSONArray().put(obj)) }
        one("names", if (c.name.any(String::isNotBlank)) row(names, c.name)
            else JSONObject().put("givenName", c.display))
        fun entries(key: String, items: List<Entry>) {
            if (items.isNotEmpty()) put(key, JSONArray().apply {
                items.forEach { put(JSONObject().put("value", it.value).put("type", it.label)) }
            })
        }
        entries("phoneNumbers", c.phones)
        entries("emailAddresses", c.emails)
        entries("urls", c.urls + c.look.links)
        if (c.addresses.isNotEmpty()) put("addresses", JSONArray().apply {
            c.addresses.forEach { put(row(fields, it.parts).put("type", it.label)) }
        })
        one("organizations", row(listOf("name","department","title"), listOf(c.company,c.department,c.title)))
        if (c.note.isNotBlank()) one("biographies", JSONObject().put("value",c.note).put("contentType","TEXT_PLAIN"))
        if (c.nickname.isNotBlank()) one("nicknames", JSONObject().put("value",c.nickname))
        normalizeDate(c.birthday).takeIf { it.isNotEmpty() }?.let { date ->
            val d = JSONObject().put("month", date.takeLast(5).take(2).toInt()).put("day", date.takeLast(2).toInt())
            if (!date.startsWith("--")) d.put("year", date.take(4).toInt())
            one("birthdays", JSONObject().put("date", d))
        }
    }
}

private fun normalizeDate(raw: String): String {
    val text = raw.substringBefore('T').removePrefix("--").replace("-","")
    return runCatching {
        when (text.length) {
            8 -> LocalDate.of(text.take(4).toInt(), text.substring(4,6).toInt(), text.takeLast(2).toInt()).toString()
            4 -> MonthDay.of(text.take(2).toInt(), text.takeLast(2).toInt()).toString()
            else -> ""
        }
    }.getOrDefault("")
}

object VCard {
    const val MAX_BYTES = 4 * 1024 * 1024
    private fun esc(v: String) = v.replace("\\","\\\\").replace("\r\n","\n").replace('\r','\n')
        .replace("\n","\\n").replace(";","\\;").replace(",","\\,")
    private fun parts(raw: String, split: Boolean = false): List<String> {
        val b = StringBuilder()
        val out = mutableListOf<String>()
        var escaped = false
        for (ch in raw) {
            when {
                escaped -> { b.append(if (ch == 'n' || ch == 'N') '\n' else ch); escaped = false }
                ch == '\\' -> escaped = true
                split && ch == ';' -> {
                    // Only structured fields enter this branch. Avoid allocating an
                    // unbounded list for a malformed address, organization or name.
                    require(out.size < 64) { "Too many structured contact fields" }
                    out.add(b.toString()); b.clear()
                }
                else -> b.append(ch)
            }
        }
        if (escaped) b.append('\\')
        out.add(b.toString())
        return out
    }

    // Fold at UTF-8 octet boundaries, including the continuation space.
    private fun fold(s: String) = buildString {
        var count = 0
        var index = 0
        while (index < s.length) {
            val cp = s.codePointAt(index)
            val size = when { cp < 128 -> 1; cp < 2048 -> 2; cp < 65536 -> 3; else -> 4 }
            if (count + size > 75) { append("\r\n "); count = 1 }
            appendCodePoint(cp)
            count += size
            index += Character.charCount(cp)
        }
    }

    fun encode(c: Card, version: String = "3.0", local: Boolean = false): String {
        require(version in setOf("3.0","4.0"))
        val lines = mutableListOf("BEGIN:VCARD","VERSION:" + version,"FN:" + esc(c.display))
        fun structured(v: List<String>, n: Int) = (0 until n).joinToString(";") { esc(v.getOrNull(it).orEmpty()) }
        lines.add("N:" + structured(c.name, 5))
        var idx = 0
        fun labeled(key: String, label: String, value: String) {
            val type = when (label.lowercase()) {
                "mobile", "cell", "iphone" -> "CELL"
                "work", "home", "fax", "pager" -> label.uppercase()
                else -> ""
            }
            val custom = type.isEmpty() && label.isNotBlank() && label != "other"
            val group = if (custom) "item" + (++idx) + "." else ""
            val params = (if (type.isEmpty()) "" else ";TYPE=" + type) +
                (if (version == "4.0" && key == "TEL") ";VALUE=text" else "")
            lines.add(group + key + params + ":" + value)
            if (custom) lines.add(group + "X-ABLabel:" + esc(label))
        }
        c.phones.forEach { labeled("TEL", it.label, esc(it.value)) }
        c.emails.forEach { labeled("EMAIL", it.label, esc(it.value)) }
        c.urls.forEach { labeled("URL", it.label, it.value.replace("\r","").replace("\n","")) }
        val look = c.look.checked()
        if (look != Look()) {
            lines.add("X-TWINWAVE-DESIGN:" + look.style)
            if (local && look.label.isNotBlank()) lines.add("X-TWINWAVE-LABEL:" + esc(look.label))
            if (look.jpeg.isNotBlank()) lines.add((if (version=="3.0") "PHOTO;ENCODING=b;TYPE=JPEG:" else "PHOTO:data:image/jpeg;base64,") + look.jpeg)
            look.links.forEach { labeled("URL",it.label,it.value) }
        }
        c.addresses.forEach { labeled("ADR", it.label, structured(it.parts,7)) }
        if (c.company.isNotEmpty() || c.department.isNotEmpty()) lines.add("ORG:" + esc(c.company) + ";" + esc(c.department))
        for ((k, v) in mapOf("TITLE" to c.title, "NICKNAME" to c.nickname, "NOTE" to c.note))
            if (v.isNotEmpty()) lines.add(k + ":" + esc(v))
        val b = normalizeDate(c.birthday)
        if (b.isNotEmpty()) {
            if (version == "3.0" && b.startsWith("--")) lines.add("BDAY;X-APPLE-OMIT-YEAR=1604:1604" + b.drop(1))
            else lines.add("BDAY:" + if (version == "4.0") (if (b.startsWith("--")) "--" else "") + b.replace("-","") else b)
        }
        lines.add("END:VCARD")
        return lines.joinToString("\r\n", postfix = "\r\n", transform = ::fold)
    }

    fun decode(text: String): Card {
        require(text.length <= MAX_BYTES && text.toByteArray().size <= MAX_BYTES) { "vCard exceeds 4 MiB" }
        val unfolded = text.removePrefix("\uFEFF").replace("\r\n","\n").replace('\r','\n')
            .replace(Regex("\n[ \t]"),"").trim().split('\n',limit=4097)
        require(unfolded.size <= 4096 && unfolded.first().equals("BEGIN:VCARD",true) &&
            unfolded.last().equals("END:VCARD", true) && unfolded.count { it.equals("BEGIN:VCARD",true) } == 1 &&
            unfolded.count { it.equals("END:VCARD",true) } == 1) { "Choose one complete vCard" }
        data class Line(val key: String, val group: String, val args: List<String>, val raw: String) {
            val value get() = parts(raw)[0]
        }
        val lines = unfolded.mapNotNull { s ->
            var quoted = false
            val pos = s.indexOfFirst { ch ->
                if (ch == '"') quoted = !quoted
                !quoted && ch == ':'
            }
            if (pos < 1 || pos > 1024) return@mapNotNull null
            val header = s.take(pos).uppercase().split(';',limit=65)
            require(header.size <= 64) { "Too many contact parameters" }
            val key = header.first()
            Line(key.substringAfterLast('.'), key.substringBeforeLast('.',""), header.drop(1), s.drop(pos+1))
        }
        fun field(key: String) = lines.firstOrNull { it.key == key }
        require(field("VERSION")?.value in listOf("3.0","4.0")) { "Use a UTF-8 vCard 3.0 or 4.0" }
        require(lines.none { "ENCODING=QUOTED-PRINTABLE" in it.args }) { "Legacy vCard encoding unsupported" }
        val labels = lines.filter { it.key == "X-ABLABEL" && it.group.isNotBlank() }
            .associate { it.group to it.value.removePrefix("_$!<").removeSuffix(">!\$_").take(80) }
        fun label(l: Line): String {
            val options = l.args.flatMap { it.removePrefix("TYPE=").replace("\"","").split(",") }
            val original = labels[l.group]
            val value = original ?: listOf("CELL","IPHONE","FAX","PAGER","HOME","WORK").firstOrNull { it in options } ?: "other"
            return when (value.lowercase()) {
                "cell","iphone","mobile" -> "mobile"
                "home","work","fax","pager" -> value.lowercase()
                else -> value.take(80)
            }
        }
        fun entries(key: String) = lines.filter { it.key == key }.map {
            val v = it.value.trim()
            Entry(when {
                key == "TEL" && v.startsWith("tel:",true) -> v.drop(4)
                key == "EMAIL" && v.startsWith("mailto:",true) -> v.drop(7)
                else -> v
            }, label(it))
        }.filter { it.value.isNotBlank() }.distinct()
        val n = parts(field("N")?.raw.orEmpty(),true).take(5)
        val org = parts(field("ORG")?.raw.orEmpty(),true)
        val phones = entries("TEL")
        val emails = entries("EMAIL")
        val fn = field("FN")?.value.orEmpty().ifBlank {
            listOf(3,1,2,0,4).mapNotNull(n::getOrNull).filter(String::isNotBlank).joinToString(" ")
        }.ifBlank { org.first() }.ifBlank { emails.firstOrNull()?.value ?: phones.firstOrNull()?.value.orEmpty() }
        require(fn.isNotBlank()) { "Card has no name, company, email or phone" }
        val birthday = field("BDAY")?.let {
            val d = normalizeDate(it.value)
            if (it.args.any { a -> a.startsWith("X-APPLE-OMIT-YEAR=") } && d.length == 10) "--" + d.takeLast(5) else d
        }.orEmpty()
        val style=field("X-TWINWAVE-DESIGN")?.value?.takeIf { it in Look.styles }
        val urls=entries("URL")
        val look=if(style==null) Look() else {
            val links=urls.filter { runCatching { Look.link(it.label,it.value)==it }.getOrDefault(false) }.distinctBy { it.label }
            val photo=field("PHOTO")?.raw?.removePrefix("data:image/jpeg;base64,").orEmpty()
            Look(style,field("X-TWINWAVE-LABEL")?.value.orEmpty().take(28).filterNot(Char::isISOControl),
                photo.takeIf(Look::validImage).orEmpty(),links)
        }
        return Card(fn, n, phones, emails, urls - look.links.toSet(), lines.filter { it.key == "ADR" }
            .map { Address(parts(it.raw,true).take(7),label(it)) }, org.first(), org.getOrNull(1).orEmpty(),
            field("TITLE")?.value.orEmpty(), birthday, field("NICKNAME")?.value.orEmpty(), field("NOTE")?.value.orEmpty(),look)
    }
}
