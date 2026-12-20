package com.mytv.tv.adblock

/** Host-name helpers used by the filter engine. */
object Domains {

    // Second-level labels that act like public suffixes under 2-letter country TLDs (co.uk, com.au, co.in ...).
    private val SECOND_LEVEL = setOf(
        "co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gob", "nic",
        "mil", "ltd", "plc", "sch", "nhs", "res", "gen", "firm", "ind",
    )

    fun hostOf(url: String?): String {
        if (url == null) return ""
        val s = url.indexOf("://")
        if (s < 0) return ""
        val start = s + 3
        var end = start
        while (end < url.length) {
            val c = url[end]
            if (c == '/' || c == '?' || c == '#') break
            end++
        }
        var h = url.substring(start, end)
        val at = h.lastIndexOf('@')
        if (at >= 0) h = h.substring(at + 1)
        if (h.startsWith("[")) return h.substringBefore(']') + "]"
        val colon = h.indexOf(':')
        if (colon >= 0) h = h.substring(0, colon)
        return h.lowercase()
    }

    /** Approximate eTLD+1 without shipping the full public suffix list. */
    fun registrable(host: String): String {
        val h = host.trimEnd('.')
        val last = h.lastIndexOf('.')
        if (last <= 0) return h
        val second = h.lastIndexOf('.', last - 1)
        if (second < 0) return h
        val tld = h.substring(last + 1)
        val sld = h.substring(second + 1, last)
        if (tld.length == 2 && sld in SECOND_LEVEL) {
            val third = h.lastIndexOf('.', second - 1)
            return if (third < 0) h else h.substring(third + 1)
        }
        return h.substring(second + 1)
    }

    fun isThirdParty(requestHost: String, pageHost: String): Boolean {
        if (pageHost.isEmpty() || requestHost.isEmpty()) return false
        return registrable(requestHost) != registrable(pageHost)
    }

    /** The host and each of its parent domains: a.b.example.com, b.example.com, example.com, com */
    fun suffixes(host: String): List<String> {
        val out = ArrayList<String>(5)
        var h = host
        while (h.isNotEmpty()) {
            out.add(h)
            val dot = h.indexOf('.')
            if (dot < 0) break
            h = h.substring(dot + 1)
        }
        return out
    }

    /** uBO "entity" keys such as google.* for www.google.co.uk */
    fun entityKeys(host: String): List<String> {
        val out = ArrayList<String>(6)
        val labels = host.split('.')
        if (labels.size < 2) return out
        for (cut in 1..2) {
            val keep = labels.size - cut
            if (keep < 1) break
            for (i in 0 until keep) {
                out.add(labels.subList(i, keep).joinToString(".") + ".*")
            }
        }
        return out
    }

    /** Does [host] fall under [domain] (which may be an entity like "amazon.*")? */
    fun matches(host: String, domain: String): Boolean {
        if (host.isEmpty()) return false
        if (domain.endsWith(".*")) return entityKeys(host).contains(domain)
        if (host == domain) return true
        return host.length > domain.length &&
            host.endsWith(domain) &&
            host[host.length - domain.length - 1] == '.'
    }
}

/** A `domain=` option or the domain prefix of a cosmetic rule. */
class DomainConstraint(private val include: Array<String>?, private val exclude: Array<String>?) {

    fun matches(host: String): Boolean {
        if (include != null) {
            if (host.isEmpty()) return false
            if (include.none { Domains.matches(host, it) }) return false
        }
        if (exclude != null && host.isNotEmpty() && exclude.any { Domains.matches(host, it) }) return false
        return true
    }

    companion object {
        /** Parses "a.com|~b.a.com". Returns null if the list uses syntax we don't support (regex domains). */
        fun parse(value: String): DomainConstraint? {
            val inc = ArrayList<String>()
            val exc = ArrayList<String>()
            for (raw in value.split('|')) {
                val d = raw.trim().lowercase()
                if (d.isEmpty()) continue
                if (d.startsWith("/") || d.startsWith("~/")) return null
                if (d.startsWith("~")) exc.add(d.substring(1)) else inc.add(d)
            }
            if (inc.isEmpty() && exc.isEmpty()) return null
            return DomainConstraint(
                if (inc.isEmpty()) null else inc.toTypedArray(),
                if (exc.isEmpty()) null else exc.toTypedArray(),
            )
        }
    }
}
