package com.saif.downloader

// Match whole labels. An exception for example.org must never exempt notexample.org.
internal class SiteRules(raw: String) {
    private val domains = raw.lineSequence().map { it.trim().lowercase().trimEnd('.') }
        .filter { it.isNotBlank() }.toSet()

    fun matchingDomain(host: String): String? {
        if (domains.isEmpty()) return null
        var part = host.lowercase().trimEnd('.')
        while (part.isNotEmpty()) {
            if (part in domains) return part
            val dot = part.indexOf('.')
            if (dot < 0) return null
            part = part.substring(dot + 1)
        }
        return null
    }

    fun matches(host: String) = matchingDomain(host) != null
}

// A different AppSettings instance may update the same preference. Compare the
// current stored value on each read, without rebuilding lists per request.
internal class SiteRuleIndex {
    private data class Entry(val raw: String, val rules: SiteRules)
    @Volatile private var current = Entry("", SiteRules(""))

    fun read(raw: String): SiteRules {
        val cached = current
        if (cached.raw == raw) return cached.rules
        return Entry(raw, SiteRules(raw)).also { current = it }.rules
    }
}
