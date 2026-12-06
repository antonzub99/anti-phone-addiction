package dev.curfew.core

/** Website matching for the Chrome guard (spec §5.1). */
object Domains {

    /**
     * Turns what a user types ("https://www.Instagram.com/explore") into a stored domain
     * ("instagram.com"), or null if it isn't a plausible domain.
     */
    fun normalize(input: String): String? {
        val host = hostOf(input)?.removePrefix("www.") ?: return null
        val valid = '.' in host && host.all { it.isLetterOrDigit() || it == '.' || it == '-' }
        return host.takeIf { valid }
    }

    /**
     * The host shown in a browser address bar ("instagram.com/reels", "https://m.x.com"), or null
     * when the text is a search query rather than an address.
     */
    fun hostOf(addressBar: String): String? {
        val text = addressBar.trim().lowercase()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        return text.substringAfter("://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfter('@')
            .substringBefore(':')
            .trimEnd('.')
            .takeIf { it.isNotEmpty() }
    }

    /** True if [host] is [domain] or one of its subdomains. */
    fun matches(host: String, domain: String): Boolean = host == domain || host.endsWith(".$domain")
}
