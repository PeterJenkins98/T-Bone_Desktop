package social.tbone.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NIP-44 v2 interop: the known-answer payload below was produced by an
 * independent, from-the-spec implementation (fixed nonce 0xAA*32, sender
 * key 0x11*32, recipient key 0x22*32). It guards the two places a port can
 * silently deviate from spec while still round-tripping with itself:
 * conversation key = HKDF-Extract only, message keys = HKDF-Expand only
 * (nonce as info). Both deviations broke decryptability by other clients
 * (caught live: Amber Desktop/Quartz "Decryption failed" on our NIP-46
 * connect requests).
 */
class Nip44Test {

    private val senderPriv = ByteArray(32) { 0x11 }
    private val recipientPriv = ByteArray(32) { 0x22 }
    private val recipientPub = Crypto.deriveXOnlyPubkey(recipientPriv)
    private val senderPub = Crypto.deriveXOnlyPubkey(senderPriv)

    private val plaintext =
        """{"id":"a1b2c3d4","method":"connect","params":["df1a913b119e1072865c0c1f7da3288fa049b5929e9075baac034d426a0ebd1","test-secret-1234"]}"""

    // Independent implementation ciphertext (nonce = 0xAA * 32).
    private val specPayload =
        "Aqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq6vWbflhHfpSNYocjLPq/Mfs59B856+xzZLZ0mfnKRVo/KK9ptS043E34YbNjVWn7KtaCTHfnJiXBXl7B+kX1saCe/Ykyd5O5ppOdMW6ToRsMVhsPfQ751WYA4c/xepL8Nkjryd7cvIzhS3sJnOd/RPuYp6cPNtwMSSrLrAfGfLnp3G+Ai1cpcdSlMmV8OXQgO6ATmJOGwS6fvAZFYOfvO1Cb2YIAKovik5N3ZEl6fUPd4LNWMOhbi8pPrXcHj/5NDDE="

    @Test
    fun decryptsIndependentSpecPayload() {
        assertEquals(plaintext, Nip44.decrypt(specPayload, recipientPriv, senderPub))
    }

    @Test
    fun roundTripsThroughOwnEncrypt() {
        val payload = Nip44.encrypt(plaintext, senderPriv, recipientPub)
        assertEquals(plaintext, Nip44.decrypt(payload, recipientPriv, senderPub))
    }

    @Test
    fun tamperedPayloadIsRejected() {
        val chars = Nip44.encrypt(plaintext, senderPriv, recipientPub).toCharArray()
        chars[10] = if (chars[10] == 'A') 'B' else 'A'
        val tampered = String(chars)
        val failed = runCatching { Nip44.decrypt(tampered, recipientPriv, senderPub) }.isFailure
        assertTrue("tampered ciphertext must fail MAC verification", failed)
    }
}
