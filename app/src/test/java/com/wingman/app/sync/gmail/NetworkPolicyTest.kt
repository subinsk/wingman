package com.wingman.app.sync.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class NetworkPolicyTest {

    @Test
    fun allowsOnlyTheGmailApiOverHttps() {
        assertEquals(setOf("gmail.googleapis.com"), NetworkPolicy.ALLOWED_HOSTS)
        assertTrue(NetworkPolicy.isAllowed("https://gmail.googleapis.com/gmail/v1/users/me/messages?q=after%3A1"))
        assertTrue(NetworkPolicy.isAllowed("https://GMAIL.googleapis.com:443/x"))
    }

    @Test
    fun refusesEverythingElse() {
        val refused = listOf(
            // Google's OAuth hosts too: sign-in runs inside Play services, never in Wingman's process.
            "https://oauth2.googleapis.com/token",
            "https://www.googleapis.com/oauth2/v3/tokeninfo",
            "https://accounts.google.com/o/oauth2/revoke",
            "http://gmail.googleapis.com/gmail/v1/users/me/profile", // cleartext
            "https://example.com/",
            "https://googleapis.com/",
            "https://evil.gmail.googleapis.com/", // no subdomains
            "https://gmail.googleapis.com.evil.example/",
            "https://gmail.googleapis.com./", // trailing dot
            "https://gmail.googleapis.com:8443/",
            "https://user:pw@gmail.googleapis.com/",
            "https://142.250.183.10/",
            "ftp://gmail.googleapis.com/",
            "/gmail/v1/users/me",
            "mailto:x@gmail.com",
            "not a url",
        )
        for (url in refused) assertFalse(url, NetworkPolicy.isAllowed(url))
    }

    @Test
    fun requireAllowedThrowsBeforeAnyConnection() {
        try {
            NetworkPolicy.requireAllowed("https://example.com/collect")
            fail("expected BlockedHostException")
        } catch (e: BlockedHostException) {
            assertTrue(e.message!!.contains("example.com"))
        }
        assertEquals("gmail.googleapis.com", NetworkPolicy.requireAllowed("https://gmail.googleapis.com/x").host)
    }

    @Test
    fun theTransportRefusesOtherHostsWithoutTouchingTheNetwork() {
        try {
            UrlConnectionTransport().get("https://example.com/", emptyMap())
            fail("expected BlockedHostException")
        } catch (e: BlockedHostException) {
            // Refused by the policy, before openConnection.
        }
    }

    @Test
    fun networkSecurityConfigListsTheSameHosts() {
        val xml = listOf("src/main/res/xml/network_security_config.xml", "app/src/main/res/xml/network_security_config.xml")
            .map(::File).first { it.isFile }.readText()
        val domains = Regex("""<domain[^>]*>([^<]+)</domain>""").findAll(xml).map { it.groupValues[1].trim() }.toSet()
        assertEquals(NetworkPolicy.ALLOWED_HOSTS, domains)
        assertTrue("cleartext must be off everywhere", "cleartextTrafficPermitted=\"true\"" !in xml)
        assertTrue("other hosts get no trust anchors", Regex("""<base-config[^>]*>\s*<trust-anchors\s*/>""").containsMatchIn(xml))
    }
}

/**
 * "No network outside Gmail sync": fails if any source file outside `sync/gmail/` mentions a networking API. The
 * Gmail client is the only code allowed to open a connection.
 */
class NoNetworkOutsideGmailTest {

    private val forbidden = listOf(
        "HttpURLConnection", "HttpsURLConnection", "URLConnection", "URL(", "openConnection(", "OkHttp", "okhttp3",
        "Socket(", "java.net.http", "Retrofit", "io.ktor", "WebView", "Volley", "DatagramSocket",
    )

    @Test
    fun noNetworkCodeOutsideSyncGmail() {
        val root = listOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        val allowed = File(root, "com/wingman/app/sync/gmail").canonicalFile
        val sources = root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        assertTrue("found the sources", sources.size > 50)
        val offenders = sources
            .filterNot { it.canonicalFile.startsWith(allowed) }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { i, line ->
                    forbidden.firstOrNull { it in line }?.let { "${file.relativeTo(root)}:${i + 1}: $it" }
                }
            }
        assertTrue("Network code outside sync/gmail/:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun theScanSeesTheGmailClient() {
        // Guards the scan itself: the one allowed use must be found where it lives.
        val root = listOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        val client = File(root, "com/wingman/app/sync/gmail/GmailClient.kt")
        assertTrue("HttpURLConnection" in client.readText())
    }
}
