package social.tbone.core.signer

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import social.tbone.core.nostr.Event
import social.tbone.core.nostr.Tag
import social.tbone.core.nostr.UnsignedEvent

/** F4 client tag: appended when enabled, never duplicated, never on PoW. */
class ClientTaggingSignerTest {

    private class CapturingSigner : NostrSigner {
        var last: UnsignedEvent? = null
        override val pubkey = PUBKEY
        override val kind = NostrSignerType.LOCAL_KEY
        override suspend fun signEvent(event: UnsignedEvent): Result<Event> {
            last = event
            return Result.success(
                Event(
                    id = "",
                    pubkey = event.pubkey,
                    createdAt = event.createdAt,
                    kind = event.kind,
                    tags = event.tags,
                    content = event.content,
                    sig = "",
                )
            )
        }
        override suspend fun nip44Encrypt(plaintext: String, recipientPubkey: String): Result<String> =
            Result.success(plaintext)
        override suspend fun nip44Decrypt(ciphertext: String, senderPubkey: String): Result<String> =
            Result.success(ciphertext)
    }

    private fun unsigned(tags: List<JsonArray> = emptyList()) = UnsignedEvent(
        pubkey = PUBKEY,
        createdAt = 1_700_000_000L,
        kind = 1,
        tags = tags,
        content = "hello",
    )

    private fun tagOf(vararg parts: String): JsonArray = buildJsonArray { parts.forEach { add(JsonPrimitive(it)) } }

    @Test
    fun appendsClientTagWhenEnabled() = runBlocking {
        val delegate = CapturingSigner()
        val signer = ClientTaggingSigner(delegate) { true }
        signer.signEvent(unsigned(listOf(tagOf("e", "abc"))))
        val names = delegate.last!!.tags.map { Tag.fromJsonArray(it).name }
        assertEquals(listOf("e", "client"), names)
        assertEquals("T-Bone", Tag.fromJsonArray(delegate.last!!.tags.last()).value())
    }

    @Test
    fun doesNotAppendWhenDisabled() = runBlocking {
        val delegate = CapturingSigner()
        val signer = ClientTaggingSigner(delegate) { false }
        signer.signEvent(unsigned())
        assertTrue(delegate.last!!.tags.isEmpty())
    }

    @Test
    fun doesNotDuplicateExistingClientTag() = runBlocking {
        val delegate = CapturingSigner()
        val signer = ClientTaggingSigner(delegate) { true }
        signer.signEvent(unsigned(listOf(tagOf("client", "OtherApp"))))
        assertEquals(1, delegate.last!!.tags.size)
    }

    @Test
    fun neverAppendsToProofOfWorkEvents() = runBlocking {
        val delegate = CapturingSigner()
        val signer = ClientTaggingSigner(delegate) { true }
        signer.signEvent(unsigned(listOf(tagOf("nonce", "42", "20"))))
        assertEquals(listOf("nonce"), delegate.last!!.tags.map { Tag.fromJsonArray(it).name })
    }

    @Test
    fun toggleAppliesImmediatelyViaLambda() = runBlocking {
        val delegate = CapturingSigner()
        var on = false
        val signer = ClientTaggingSigner(delegate) { on }
        signer.signEvent(unsigned())
        assertTrue(delegate.last!!.tags.isEmpty())
        on = true
        signer.signEvent(unsigned())
        assertEquals(listOf("client"), delegate.last!!.tags.map { Tag.fromJsonArray(it).name })
    }

    private companion object {
        const val PUBKEY = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
}
