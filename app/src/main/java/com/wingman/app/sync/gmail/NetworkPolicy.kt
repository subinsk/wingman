package com.wingman.app.sync.gmail

import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.util.Locale

/**
 * The one gate every outgoing request passes (v4). Wingman talks to nothing but the Gmail API
 * (`gmail.googleapis.com`), over HTTPS, on the default port. The manifest's network security config enforces the same list at the platform
 * level (no cleartext, and no trusted certificates for any other host); this is the code-level half, so a bug in
 * the client can't send a request somewhere else. Nothing outside `sync/gmail/` opens a connection
 * (`NoNetworkOutsideGmailTest` scans the sources). Plain Kotlin, unit tested.
 */
object NetworkPolicy {

    /**
     * The hosts Gmail sync may reach. Keep in step with `res/xml/network_security_config.xml`. Only the Gmail API:
     * sign-in, tokens and revoking run inside Google Play services (its own process, over IPC), so Wingman itself
     * never talks to Google's OAuth hosts.
     */
    val ALLOWED_HOSTS: Set<String> = setOf("gmail.googleapis.com")

    /** Why a URL was refused (for the exception message and tests). Null means it's allowed. */
    fun refusal(url: String): String? {
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            return "not a valid URL"
        }
        if (!uri.isAbsolute || uri.isOpaque) return "not an absolute URL"
        if (uri.scheme?.lowercase(Locale.ROOT) != "https") return "not HTTPS"
        if (uri.rawUserInfo != null) return "has user info"
        // Exact match only: no subdomains ("evil.gmail.googleapis.com.example"), no trailing dot, no IP literals.
        val host = uri.host?.lowercase(Locale.ROOT) ?: return "no host"
        if (host !in ALLOWED_HOSTS) return "host $host isn't allowed"
        if (uri.port != -1 && uri.port != 443) return "port ${uri.port} isn't allowed"
        return null
    }

    fun isAllowed(url: String): Boolean = refusal(url) == null

    /** The [URL] to open, or [BlockedHostException] if [url] isn't on the list. */
    fun requireAllowed(url: String): URL {
        refusal(url)?.let { throw BlockedHostException("Refused a request: $it") }
        return URI(url).toURL()
    }
}

/** A request to a host that isn't Gmail's. Never retried. */
class BlockedHostException(message: String) : SecurityException(message)
