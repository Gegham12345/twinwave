package app.twinwave.core

import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Only cards the user creates in this editor are kept in the local collection. */
data class PersonalCard(val id: String, val card: Card)

data class Draft(
    val given: String = "", val family: String = "",
    val mobile: String = "", val workPhone: String = "",
    val email: String = "", val workEmail: String = "",
    val company: String = "", val role: String = "",
    val site: String = "", val note: String = "", val look: Look = Look()
) {
    companion object {
        fun from(c: Card) = Draft(
            c.name.getOrNull(1).orEmpty().ifBlank { if (c.name.firstOrNull().isNullOrBlank() && c.display!=c.company) c.display else "" }, c.name.firstOrNull().orEmpty(),
            c.phones.firstOrNull { it.label != "work" }?.value.orEmpty(),
            c.phones.firstOrNull { it.label == "work" }?.value.orEmpty(),
            c.emails.firstOrNull { it.label != "work" }?.value.orEmpty(),
            c.emails.firstOrNull { it.label == "work" }?.value.orEmpty(),
            c.company,c.title,c.urls.firstOrNull()?.value.orEmpty(),c.note,c.look
        )
    }

    fun build(): Card {
        val fields = listOf(given,family,mobile,workPhone,email,workEmail,company,role,site)
        require(fields.all { it.length <= 256 && it.none(Char::isISOControl) } && note.length <= 1000 &&
            note.none { it.isISOControl() && it != '\n' && it != '\r' }) { "Remove control characters or shorten a field." }
        val display = listOf(given.trim(),family.trim()).filter(String::isNotEmpty).joinToString(" ")
            .ifEmpty { company.trim() }
        require(display.isNotEmpty()) { "Enter a name or company." }
        fun pair(a: String, b: String, label: String) =
            listOf(Entry(a.trim(),label),Entry(b.trim(),"work")).filter { it.value.isNotEmpty() }
        val phones = pair(mobile,workPhone,"mobile")
        val emails = pair(email,workEmail,"home")
        require(phones.all { it.value.any(Char::isDigit) && it.value.length <= 60 &&
            it.value.matches(Regex("[+0-9()#*., xX-]+")) }) { "Check the phone numbers." }
        require(emails.all { it.value.matches(Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) }) { "Check the email addresses." }
        val urls = if (site.isBlank()) emptyList() else {
            val url = site.trim().let { if (it.contains("://")) it else "https://" + it }
            val uri = runCatching { URI(url) }.getOrNull()
            require(uri != null && uri.scheme?.lowercase() in setOf("https","http") &&
                !uri.host.isNullOrBlank() && uri.userInfo == null && uri.port <= 65535 && !url.contains('\\')) {
                "Enter a website such as example.com."
            }
            listOf(Entry(url))
        }
        return Card(display,listOf(family.trim(),given.trim(),"","",""),phones,emails,urls,
            company=company.trim(), title=role.trim(),look=look.checked(),note=note.trim().replace("\r\n","\n").replace('\r','\n'))
    }
}

class PersonalCards(private val directory: File) {
    private fun path(id: String): File {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
        return File(directory,id + ".vcf")
    }
    fun find(id:String):PersonalCard?=runCatching {
        PersonalCard(id,VCard.decode(path(id).readText()))
    }.getOrNull()
    fun all(): List<PersonalCard> = directory.listFiles().orEmpty().filter { it.extension == "vcf" }
        .sortedByDescending { it.lastModified() }
        .mapNotNull { find(it.nameWithoutExtension) }
    fun save(draft: Draft, id: String? = null): PersonalCard {
        val result = PersonalCard(id ?: UUID.randomUUID().toString(),draft.build())
        val target = path(result.id)
        check(id == null || target.isFile) { "This card was removed." }
        return write(result,target,false)
    }
    /** A reply already passed the transfer validator. Keep its complete public fields
     * instead of converting it through the editable, two-number profile form. */
    fun saveReply(reply:ReceivedCard):PersonalCard {
        val result=PersonalCard(UUID.randomUUID().toString(),Exchange.publicCard(reply.card))
        return write(result,path(result.id),true)
    }
    private fun write(result:PersonalCard,target:File,verify:Boolean):PersonalCard {
        check(directory.isDirectory || directory.mkdirs()) { "Cannot open the card folder." }
        val tmp = File.createTempFile("card-", ".tmp",directory)
        try {
            tmp.outputStream().use { f -> f.write(VCard.encode(result.card,local=true).toByteArray()); f.fd.sync() }
            Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            if(verify) {
                val stored=VCard.decode(target.readText())
                check(stored.display==result.card.display &&
                    stored.phones.map { it.value }==result.card.phones.map { it.value } &&
                    stored.emails.map { it.value }==result.card.emails.map { it.value }) {
                    "Cannot verify stored reply"
                }
                return PersonalCard(result.id,stored)
            }
        } finally { tmp.delete() }
        return result
    }
    fun remove(id: String) { Files.deleteIfExists(path(id).toPath()) }
}
