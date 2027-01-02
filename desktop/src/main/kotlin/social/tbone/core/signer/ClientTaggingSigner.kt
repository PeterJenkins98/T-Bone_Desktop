package social.tbone.core.signer

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import social.tbone.core.nostr.Event
import social.tbone.core.nostr.Tag
import social.tbone.core.nostr.UnsignedEvent

/**
 * Adds the ["client","T-Bone"] tag to signed events (F4 client tag).
 *
 * Mirrors upstream's `ClientTaggingSigner`: when enabled, appends the
 * client tag unless the event already carries a `client` tag or a `nonce`
 * tag — a PoW event's id (and therefore its difficulty proof) covers its
 * tags, so appending there would break the proof. The enabled check is a
 * lambda so toggling the setting applies to the very next signature
 * without rebuilding the signer.
 */
class ClientTaggingSigner(
    private val delegate: NostrSigner,
    private val enabled: () -> Boolean,
) : NostrSigner {

    override val pubkey: String get() = delegate.pubkey
    override val kind: NostrSignerType get() = delegate.kind

    override suspend fun signEvent(event: UnsignedEvent): Result<Event> {
        if (!enabled()) return delegate.signEvent(event)
        val names = event.tags.map { Tag.fromJsonArray(it).name }
        if ("client" in names || "nonce" in names) return delegate.signEvent(event)
        val tagged = event.copy(tags = event.tags + listOf(CLIENT_TAG))
        return delegate.signEvent(tagged)
    }

    override suspend fun nip44Encrypt(plaintext: String, recipientPubkey: String): Result<String> =
        delegate.nip44Encrypt(plaintext, recipientPubkey)

    override suspend fun nip44Decrypt(ciphertext: String, senderPubkey: String): Result<String> =
        delegate.nip44Decrypt(ciphertext, senderPubkey)

    companion object {
        val CLIENT_TAG: JsonArray = buildJsonArray {
            add(JsonPrimitive("client"))
            add(JsonPrimitive("T-Bone"))
        }
    }
}
