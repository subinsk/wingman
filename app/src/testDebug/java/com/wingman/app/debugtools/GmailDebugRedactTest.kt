package com.wingman.app.debugtools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GmailDebugRedactTest {

    @Test
    fun accountAddressesAreMaskedInDebugLogs() {
        val line = "gmail state → state=SignedIn(email=someone.private@gmail.com, enabled=true) " +
            "snapshot=GmailSnapshot(email=someone.private@gmail.com, lastSyncAt=0)"
        val redacted = GmailDebugReceiver.redact(line)
        assertFalse("someone.private" in redacted)
        assertEquals(
            "gmail state → state=SignedIn(email=s…@gmail.com, enabled=true) snapshot=GmailSnapshot(email=s…@gmail.com, lastSyncAt=0)",
            redacted,
        )
        assertEquals("NeedsReconsent(email=w…@example.com)", GmailDebugReceiver.redact("NeedsReconsent(email=wingman.debug@example.com)"))
        assertEquals("no address here", GmailDebugReceiver.redact("no address here"))
    }
}
