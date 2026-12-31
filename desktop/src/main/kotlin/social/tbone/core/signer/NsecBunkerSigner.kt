package social.tbone.core.signer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import social.tbone.core.Log
import social.tbone.core.Tunables
import social.tbone.core.account.NsecBunkerConfig
import social.tbone.core.signer.NostrSignerType
import social.tbone.core.account.SigningIndicator
import social.tbone.core.nostr.Event
import social.tbone.core.nostr.EventKind
import social.tbone.core.nostr.Filter
import social.tbone.core.nostr.UnsignedEvent
import social.tbone.core.nostr.relay.ClientMessage
import social.tbone.core.nostr.relay.RelayMessage
import social.tbone.core.nostr.relay.RelayPool
import social.tbone.core.nostr.relay.RelayStatus
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val REQUEST_TIMEOUT_MS = 30_000L

/** First `connect` from a new client key is queued for approval inside the
 *  signer app (Amber Desktop/Android do this even for pre-created apps), so
 *  the human needs time to switch apps and approve. Later connects from the
 *  stored session key are acked immediately and use the normal timeout. */
private const val CONNECT_TIMEOUT_MS = 120_000L
private const val RELAY_CONNECT_TIMEOUT_MS = 15_000L

/**
 * NIP-46: delegates signing and encryption to a remote nsecBunker over a Nostr
 * relay using encrypted kind-24133 events. Ported from upstream with no wire
 * changes; only the signer plumbing differs (no Hilt, no Android context).
 *
 * The session keypair is ephemeral and stored like any other local key. It is
 * used solely for NIP-44 encryption on the NIP-46 channel and for signing the
 * wrapper events — never to sign user events.
 */
class NsecBunkerSigner(
    override val pubkey: String,
    private val config: NsecBunkerConfig,
    private val pool: RelayPool,
    private val sessionSigner: LocalKeySigner,
    private val scope: CoroutineScope,
    private val signingIndicator: SigningIndicator,
) : NostrSigner {

    override val kind: NostrSignerType = NostrSignerType.NSEC_BUNKER

    private val pending = ConcurrentHashMap<String, CompletableDeferred<Nip46Response>>()
    private var listenerJob: Job? = null

    /** Every relay from the bunker:// URI (NIP-46 allows several; the bunker
     *  may only listen on some). Configs stored before multi-relay support
     *  carry just [NsecBunkerConfig.relayUrl]. */
    private val relayUrls: List<String> get() = config.relayUrls.ifEmpty { listOf(config.relayUrl) }

    /**
     * NIP-46 connect handshake. Call once after construction to authenticate
     * with the bunker and retrieve the user's real public key.
     */
    suspend fun handshake(): Result<String> = runCatching {
        val connect = request("connect", listOf(config.sessionPubkey, config.secret), CONNECT_TIMEOUT_MS).getOrThrow()
        check(connect == "ack" || connect == "\"ack\"") { "Bunker rejected connect: $connect" }
        request("get_public_key", emptyList()).getOrThrow().trim('"')
    }

    override suspend fun signEvent(event: UnsignedEvent): Result<Event> =
        request("sign_event", listOf(Json.encodeToString(UnsignedEvent.serializer(), event)))
            .mapCatching { Event.fromJson(it) }

    override suspend fun nip44Encrypt(plaintext: String, recipientPubkey: String): Result<String> =
        request("nip44_encrypt", listOf(plaintext, recipientPubkey))

    override suspend fun nip44Decrypt(ciphertext: String, senderPubkey: String): Result<String> =
        request("nip44_decrypt", listOf(ciphertext, senderPubkey))

    fun close() {
        listenerJob?.cancel()
        listenerJob = null
        pending.clear()
    }

    // ── Wire protocol ─────────────────────────────────────────────────────────

    private suspend fun request(
        method: String,
        params: List<String>,
        timeoutMs: Long = REQUEST_TIMEOUT_MS,
    ): Result<String> {
        signingIndicator.start()
        return try {
            Result.success(performRequest(method, params, timeoutMs))
        } catch (e: Throwable) {
            Log.w("NsecBunker", "$method failed: ${e.message}")
            Result.failure(e)
        } finally {
            signingIndicator.stop()
        }
    }

    private suspend fun performRequest(method: String, params: List<String>, timeoutMs: Long): String {
        relayUrls.forEach { pool.addRelay(it) }
        // Publishing before the socket is up drops the frame silently (pool.send
        // no-ops), which reads as a bunker timeout 30s later. Upstream waits for
        // CONNECTED first; restore that here.
        check(awaitAnyRelayConnected()) {
            "bunker relay(s) did not connect ($relayUrls) — check network/Tor settings"
        }
        ensureListening()

        val requestId = UUID.randomUUID().toString().take(8)
        val await = CompletableDeferred<Nip46Response>()
        pending[requestId] = await
        try {
            val requestJson = Json.encodeToString(
                Nip46Request.serializer(),
                Nip46Request(id = requestId, method = method, params = params),
            )
            val encrypted = sessionSigner.nip44Encrypt(requestJson, config.bunkerPubkey).getOrThrow()
            val requestEvent = sessionSigner.signEvent(
                UnsignedEvent(
                    pubkey = config.sessionPubkey,
                    kind = EventKind.NOSTR_CONNECT,
                    tags = listOf(buildJsonArray {
                        add(JsonPrimitive("p"))
                        add(JsonPrimitive(config.bunkerPubkey))
                    }),
                    content = encrypted,
                )
            ).getOrThrow()

            val sent = relayUrls.count { pool.send(it, ClientMessage.Publish(requestEvent)) }
            check(sent > 0) { "bunker relay disconnected before the request could be sent" }
            Log.d("NsecBunker", "$method sent to $sent/${relayUrls.size} relay(s)")

            val response = try {
                withTimeout(timeoutMs) { await.await() }
            } catch (_: TimeoutCancellationException) {
                error(
                    "nsecBunker did not respond within ${timeoutMs / 1000}s" +
                        if (method == "connect") {
                            " (a first connect needs approval in your signer app — approve it there, then retry)"
                        } else {
                            ""
                        },
                )
            }
            if (response.error.isNotEmpty()) error("nsecBunker error: ${response.error}")
            return response.result
        } finally {
            pending.remove(requestId)
        }
    }

    /** Waits briefly for any of the bunker's relays to reach CONNECTED. */
    private suspend fun awaitAnyRelayConnected(timeoutMs: Long = RELAY_CONNECT_TIMEOUT_MS): Boolean {
        val urls = relayUrls.map { RelayPool.normalize(it) }.toSet()
        if (urls.any { pool.relayStatuses.value[it] == RelayStatus.CONNECTED }) return true
        return withTimeoutOrNull(timeoutMs) {
            pool.relayStatuses.first { statuses -> urls.any { statuses[it] == RelayStatus.CONNECTED } }
            true
        } ?: false
    }

    /**
     * Subscribes once to bunker responses. Upstream re-subscribed per request and
     * matched on a flow filter; here responses are routed by request id through a
     * pending map, which avoids racing the EOSE window of a subscription that is
     * torn down and re-created for every call.
     */
    private fun ensureListening() {
        if (listenerJob?.isActive == true) return
        synchronized(this) {
            if (listenerJob?.isActive == true) return
            val subId = pool.subscribeTo(
                filters = listOf(
                    Filter(
                        kinds = listOf(EventKind.NOSTR_CONNECT),
                        authors = listOf(config.bunkerPubkey),
                        pTags = listOf(config.sessionPubkey),
                    )
                ),
                label = "nip46",
                relays = relayUrls.toSet(),
            )
            listenerJob = scope.launch {
                pool.messages.collect { msg ->
                    val event = (msg.message as? RelayMessage.EventMessage)?.event ?: return@collect
                    if (event.kind != EventKind.NOSTR_CONNECT) return@collect
                    val response = parseResponse(event)
                    if (response == null) {
                        // A response from the bunker that fails decrypt/parse
                        // means key mismatch — log it, or it looks like silence.
                        if (event.pubkey == config.bunkerPubkey) {
                            Log.w(
                                "NsecBunker",
                                "bunker response ${event.id.take(8)}… arrived but could not be decrypted/parsed",
                            )
                        }
                        return@collect
                    }
                    Log.d("NsecBunker", "bunker response ${response.id} received")
                    pending[response.id]?.complete(response)
                }
            }
            Log.d("NsecBunker", "listening for bunker responses on $subId")
        }
    }

    private fun parseResponse(event: Event): Nip46Response? = runCatching {
        val decrypted = sessionSigner.nip44DecryptSync(event.content, config.bunkerPubkey)
            ?: return null
        Json.decodeFromString(Nip46Response.serializer(), decrypted)
    }.getOrNull()

    @Serializable
    data class Nip46Request(val id: String, val method: String, val params: List<String>)

    @Serializable
    data class Nip46Response(val id: String, val result: String, val error: String = "")

    companion object {
        /**
         * Parses a `bunker://<remote-pubkey>?relay=<url>&secret=<s>` connection
         * string (NIP-46) into a config plus a freshly generated session key.
         */
        fun parseBunkerUrl(
            url: String,
            sessionPubkey: String,
        ): Result<NsecBunkerConfig> = runCatching {
            val trimmed = url.trim()
            require(trimmed.startsWith("bunker://", ignoreCase = true)) {
                "bunker URL must start with bunker://"
            }
            val rest = trimmed.removePrefix("bunker://").removePrefix("BUNKER://")
            val remote = rest.substringBefore('?').trim('/').trim()
            require(REMOTE_HEX.matches(remote)) { "bunker:// must contain a 64-char hex remote pubkey" }

            val query = rest.substringAfter('?', "")
            val pairs = query.split('&').filter { it.isNotBlank() }.mapNotNull {
                val k = it.substringBefore('=')
                val v = it.substringAfter('=', "")
                if (k.isBlank()) null else k.lowercase() to v
            }
            val params = pairs.toMap()

            // NIP-46 allows several relay= params and the bunker may only be
            // subscribed on some of them (Amber Desktop lists its relays incl.
            // a local ws://127.0.0.1 endpoint) — keep them all, URL-decoded.
            // The old parser collapsed them through a map, silently keeping
            // only the last one.
            fun decode(v: String): String =
                runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)

            val relays = pairs.filter { it.first == "relay" }
                .map { decode(it.second) }
                .filter { it.startsWith("ws://") || it.startsWith("wss://") }
                .distinct()
            require(relays.isNotEmpty()) { "bunker URL is missing relay=" }
            val relay = relays.firstOrNull { it.startsWith("wss://") } ?: relays.first()
            NsecBunkerConfig(
                bunkerPubkey = remote.lowercase(),
                relayUrl = relay,
                relayUrls = relays,
                secret = decode(params["secret"].orEmpty()),
                sessionPubkey = sessionPubkey,
            )
        }

        private val REMOTE_HEX = Regex("^[0-9a-fA-F]{64}$")
    }
}
