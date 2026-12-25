package app.cleanguard

/** Decides what happens to each website lookup. */
object SitePolicy {
    /**
     * Encrypted-DNS servers. If a browser could reach these it would skip our filter, so they are
     * blocked and the browser falls back to normal lookups. The first is Firefox's off switch.
     */
    private val dnsBypass = setOf(
        "use-application-dns.net", "dns.google", "dns.google.com", "dns64.dns.google",
        "cloudflare-dns.com", "one.one.one.one", "dns.quad9.net", "dns9.quad9.net", "dns10.quad9.net",
        "dns11.quad9.net", "doh.opendns.com", "dns.opendns.com", "dns.nextdns.io", "firefox.dns.nextdns.io",
        "chromium.dns.nextdns.io", "anycast.dns.nextdns.io", "dns.adguard.com", "dns.adguard-dns.com",
        "unfiltered.adguard-dns.com", "dns-unfiltered.adguard.com", "doh.mullvad.net", "dns.mullvad.net",
        "freedns.controld.com", "dns.controld.com", "doh.dns.sb", "dns.sb", "doh.libredns.gr",
        "doh.cleanbrowsing.org", "ordns.he.net", "wikimedia-dns.org", "doh.xfinity.com", "dns.alidns.com",
        "doh.pub", "dns0.eu", "zero.dns0.eu", "open.dns0.eu",
    )

    private val google = Regex("""www\.google\.(com|cat|[a-z]{2}|com?\.[a-z]{2})""")

    fun isDnsBypass(host: String): Boolean {
        var d = host
        while (true) {
            if (d in dnsBypass) return true
            val dot = d.indexOf('.')
            if (dot < 0) return false
            d = d.substring(dot + 1)
        }
    }

    /** The search engine's own always-on SafeSearch address, or null to look up [host] normally. */
    fun safeSearch(host: String): String? = when {
        google.matches(host) -> "forcesafesearch.google.com"
        host == "www.bing.com" || host == "bing.com" -> "strict.bing.com"
        host == "duckduckgo.com" || host == "www.duckduckgo.com" -> "safe.duckduckgo.com"
        host == "pixabay.com" -> "safesearch.pixabay.com"
        else -> null
    }

    fun hostOf(url: String): String? {
        val s = url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':').lowercase()
        return s.takeIf { it.contains('.') && !it.contains(' ') && it.length in 4..253 }
    }
}
