package dk.kildahl.cra.android

import java.net.URI

internal enum class LinkAction { Load, Ignore, OpenExternal }

private val pageSchemes = setOf("about", "blob", "data", "javascript")
private val localSchemes = setOf("file", "content", "android.resource")

internal fun webLinkAction(scheme: String?, mainFrame: Boolean, gesture: Boolean, active: Boolean): LinkAction {
    return when (scheme?.lowercase()) {
        null, "http", "https", in pageSchemes -> LinkAction.Load
        in localSchemes -> LinkAction.Ignore
        else -> if (active && mainFrame && gesture) LinkAction.OpenExternal else LinkAction.Ignore
    }
}

internal fun appTargetAllowed(scheme: String?): Boolean =
    !scheme.isNullOrEmpty() && scheme != "intent" && scheme !in pageSchemes && scheme !in localSchemes

internal fun webFallback(url: String?): String? {
    if (url == null) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    return url.takeIf { uri.host != null && (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) }
}
