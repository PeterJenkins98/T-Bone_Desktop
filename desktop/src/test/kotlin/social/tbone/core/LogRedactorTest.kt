package social.tbone.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F5 (G0.2): identifiers must never survive into a shared log line. */
class LogRedactorTest {

    @Test
    fun relayUrlKeepsHostStripsPathAndQuery() {
        val out = LogRedactor.redact("connected wss://relay.example.com/my/private-path?token=abc123")
        assertTrue(out.contains("wss://relay.example.com"))
        assertFalse(out.contains("private-path"))
        assertFalse(out.contains("token"))
        assertFalse(out.contains("abc123"))
    }

    @Test
    fun urlUserinfoIsStripped() {
        val out = LogRedactor.redact("fetch https://user:hunter2@host.example/x/y failed")
        assertTrue(out.contains("https://host.example"))
        assertFalse(out.contains("hunter2"))
        assertFalse(out.contains("user"))
    }

    @Test
    fun ipv6RelayUrlSurvivesAsHostOnly() {
        val out = LogRedactor.redact("local relay ws://[::1]:7777/room-1")
        assertTrue(out.contains("ws://[::1]"))
        assertFalse(out.contains("room-1"))
    }

    @Test
    fun bunkerUriIsFullyRedacted() {
        val out = LogRedactor.redact(
            "connecting bunker://abcdef?relay=wss://r.example/room&secret=s3cr3t-value"
        )
        assertTrue(out.contains("<bunker-uri>"))
        assertFalse(out.contains("s3cr3t"))
        assertFalse(out.contains("abcdef"))
    }

    @Test
    fun hex64AndShortPrefixesAreRedacted() {
        val pubkey = "a".repeat(64)
        val out = LogRedactor.redact("key $pubkey done; event ab12cd34… accepted")
        assertFalse(out.contains(pubkey))
        assertFalse(out.contains("ab12cd34"))
        assertTrue(out.contains("<hex64>"))
        assertTrue(out.contains("<id>"))
    }

    @Test
    fun bech32EntitiesAreRedacted() {
        val npub = "npub1" + "q".repeat(58)
        val out = LogRedactor.redact("send to $npub failed")
        assertFalse(out.contains("npub1"))
        assertTrue(out.contains("<bech32>"))
    }

    @Test
    fun absolutePathsAreRedacted() {
        val out = LogRedactor.redact("writing /home/alice/.local/share/tbone/t-bone-desktop.log failed; C:\\Users\\bob\\x.log too")
        assertFalse(out.contains("alice"))
        assertFalse(out.contains("bob"))
        assertFalse(out.contains(".local"))
        assertTrue(out.contains("<path>"))
    }

    @Test
    fun ordinaryProsePassesThroughUnchanged() {
        val line = "accepted by 3 relays in 12 ms (version 0.4.0); deadbeef cafe noted"
        assertEquals(line, LogRedactor.redact(line))
    }
}
