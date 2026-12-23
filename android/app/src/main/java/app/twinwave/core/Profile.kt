package app.twinwave.core

import java.util.Base64

/** Only editor-approved public links go here. Generic URLs stay in Card.urls. */
data class Look(
    val style: String = "Lagoon",
    val label: String = "",
    val jpeg: String = "",
    val links: List<Entry> = emptyList()
) {
    companion object {
        val styles = listOf("Lagoon","Dusk","Ember","Ink")
        val networks = linkedMapOf("Instagram" to "instagram.com/", "LinkedIn" to "www.linkedin.com/in/",
            "Telegram" to "t.me/", "WhatsApp" to "wa.me/", "GitHub" to "github.com/", "X" to "x.com/")
        fun link(label: String, raw: String): Entry {
            val root = requireNotNull(networks[label])
            val short = raw.trim().removePrefix("https://").removePrefix("www.").removePrefix(root.removePrefix("www."))
                .trimEnd('/').removePrefix("@")
            val handle = if (label == "WhatsApp") short.filterNot { it in "+ -()" } else short
            val valid = if (label=="WhatsApp") handle.matches(Regex("[1-9][0-9]{6,14}"))
                else handle.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,99}"))
            require(valid) { if (label=="WhatsApp") "Use a WhatsApp number with country code." else "Check the $label handle or profile link." }
            return Entry("https://$root$handle",label)
        }
        fun validImage(s:String) = s.isEmpty() || (s.length <= 65536 && s.startsWith("/9j/") &&
            runCatching { Base64.getDecoder().decode(s).size in 4..49152 }.getOrDefault(false))
    }
    fun checked(): Look {
        require(style in styles && label.length <= 28 && label.none(Char::isISOControl)) { "Check your profile name and design." }
        require(validImage(jpeg)) { "Choose a smaller photo." }
        require(links.size <= networks.size && links.distinctBy { it.label }.size == links.size)
        return copy(label=label.trim(), links=links.filter { it.value.isNotBlank() }.map { link(it.label,it.value) })
    }
}
