package social.tbone.core.signer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** bunker:// parsing (NIP-46): multi-relay URIs as issued by Amber Desktop. */
class NsecBunkerSignerTest {

    private val sessionPubkey = "11".repeat(32)
    private val bunkerPubkey = "ae".repeat(32)

    @Test
    fun `keeps every relay from an Amber Desktop style URI`() {
        val url = "bunker://$bunkerPubkey" +
            "?relay=ws://127.0.0.1:7777/" +
            "&relay=wss://auth.example.com/" +
            "&relay=wss://bucket.example.social/" +
            "&relay=wss://relay.nip46.example/" +
            "&secret=test-secret-1234"
        val cfg = NsecBunkerSigner.parseBunkerUrl(url, sessionPubkey).getOrThrow()
        assertEquals(bunkerPubkey, cfg.bunkerPubkey)
        assertEquals(
            listOf(
                "ws://127.0.0.1:7777/",
                "wss://auth.example.com/",
                "wss://bucket.example.social/",
                "wss://relay.nip46.example/",
            ),
            cfg.relayUrls,
        )
        // Primary relay prefers the first wss:// (the loopback ws:// is for
        // same-machine signers and unusable through a Tor proxy).
        assertEquals("wss://auth.example.com/", cfg.relayUrl)
        assertEquals("test-secret-1234", cfg.secret)
        assertEquals(sessionPubkey, cfg.sessionPubkey)
    }

    @Test
    fun `percent-encoded relay values are decoded`() {
        val url = "bunker://$bunkerPubkey?relay=wss%3A%2F%2Frelay.example.com%2F&secret=s"
        val cfg = NsecBunkerSigner.parseBunkerUrl(url, sessionPubkey).getOrThrow()
        assertEquals(listOf("wss://relay.example.com/"), cfg.relayUrls)
    }

    @Test
    fun `rejects uri without any relay`() {
        val result = NsecBunkerSigner.parseBunkerUrl("bunker://$bunkerPubkey?secret=s", sessionPubkey)
        assertTrue(result.isFailure)
    }

    @Test
    fun `rejects non-hex remote pubkey`() {
        val result = NsecBunkerSigner.parseBunkerUrl(
            "bunker://not-a-pubkey?relay=wss://relay.example.com/&secret=s",
            sessionPubkey,
        )
        assertTrue(result.isFailure)
    }
}
