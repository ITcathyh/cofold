package dk.kildahl.cra.android

import java.net.URI

/** Small, local default ruleset. It is deliberately deterministic and never uploads browsing data. */
object AdBlocker {
    private val blockedHosts = arrayOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adnxs.com",
        "adsrvr.org",
        "taboola.com",
        "outbrain.com",
        "scorecardresearch.com",
        "amazon-adsystem.com",
        "criteo.com",
    )

    fun blocks(url: String): Boolean {
        // Resource paths and queries can dwarf the host. Only parse candidates or complex authorities.
        val start = when {
            url.startsWith("https://") -> 8
            url.startsWith("http://") -> 7
            else -> return checkUri(url)
        }
        var end = start
        while (end < url.length) {
            when (url[end]) {
                '/', '?', '#' -> break
                ':', '@' -> return checkUri(url)
            }
            end++
        }
        return matches(url, start, end) && checkUri(url)
    }

    private fun checkUri(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return false
        return matches(host, 0, host.length)
    }

    private fun matches(url: String, start: Int, end: Int) = blockedHosts.any { rule ->
        val offset = end - rule.length
        (offset == start || offset > start && url[offset - 1] == '.') &&
            url.regionMatches(offset, rule, 0, rule.length, ignoreCase = true)
    }
}
