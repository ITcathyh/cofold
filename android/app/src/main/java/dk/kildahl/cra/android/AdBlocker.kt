package dk.kildahl.cra.android

import java.net.URI

/** Small, local default ruleset. It is deliberately deterministic and never uploads browsing data. */
object AdBlocker {
    private val blockedHosts = setOf(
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
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return blockedHosts.any { host == it || host.endsWith(".$it") }
    }
}
