package social.tbone.core.nostr.relay

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import social.tbone.core.Log
import java.util.concurrent.atomic.AtomicReference

private const val NORMAL_CLOSURE = 1000

/**
 * A single WebSocket connection to one Nostr relay.
 *
 * [messages] is a cold Flow — a new WebSocket is opened each time it is collected
 * and closed when the collector cancels. Use [RelayPool] to manage multiple connections.
 *
 * Outbound messages are sent via [send]. The connection must be collected (open)
 * before sending will succeed.
 */
class RelayConnection(
    val url: String,
    private val client: OkHttpClient,
) {
    // AtomicReference ensures the WebSocket reference is visible across threads:
    // the OkHttp callback thread writes it; coroutines calling send() read it.
    private val webSocket = AtomicReference<WebSocket?>(null)

    val messages: Flow<RelayMessage> = callbackFlow {
        val request = Request.Builder().url(url).build()

        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                Log.d("Connected: $url")
                webSocket.set(ws)
                trySend(RelayMessage.Connected)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                trySend(RelayMessage.parse(text))
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                Log.w("Failure on $url: ${t.message}")
                close(t)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                Log.d("Closed: $url — $reason")
                webSocket.set(null)
                close()
            }
        }

        val ws = client.newWebSocket(request, listener)

        awaitClose {
            ws.close(NORMAL_CLOSURE, "collector cancelled")
            webSocket.set(null)
        }
    }.catch { t ->
        Log.e(t, "Flow error on $url")
    }

    /**
     * Sends a message to the relay. Returns false if the socket is not open.
     */
    fun send(message: ClientMessage): Boolean {
        val json = message.toJson()
        Log.d("→ $url [${message::class.simpleName}]")
        return webSocket.get()?.send(json) ?: false
    }

    /** Sends an already-serialised NIP-01 frame. Returns false if the socket is closed. */
    fun sendRaw(json: String): Boolean = webSocket.get()?.send(json) ?: false

    // NOTE: OkHttp client construction used to live here as a second,
    // Tor-aware builder duplicating Transport.buildClient — with no callers.
    // Clients are now built in exactly one place (core/net/Transport), so the
    // fail-closed kill-switch logic cannot be bypassed by a stray factory.
}
