package social.tbone.core.net

import okhttp3.OkHttpClient
import social.tbone.core.Log
import social.tbone.core.Tunables
import social.tbone.core.nostr.relay.RelayConnection
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit

enum class ProxyKind { NONE, HTTP, SOCKS }

data class ProxyProbe(val kind: ProxyKind, val port: Int)

/**
 * The one decision every outbound connection goes through.
 *
 * - [Clearnet]: no proxy. [Clearnet.reason] is non-null only for the explicit
 *   fallback (Tor on, no proxy answered, kill switch off) so the UI can label
 *   it as a fallback instead of as plain clearnet.
 * - [Proxied]: route via the probed local proxy (HTTP CONNECT preferred
 *   upstream-style because it resolves DNS inside Tor; SOCKS otherwise).
 * - [Blocked]: Tor is on, the kill switch is on, and no proxy answered.
 *   Connections are refused — never silently downgraded to clearnet.
 *
 * Pure data + one pure mapping ([Transport.resolveMode]) so the whole matrix
 * is unit-testable without opening a socket.
 */
sealed interface TransportMode {
    data class Clearnet(val fallbackReason: String? = null) : TransportMode
    data class Proxied(val probe: ProxyProbe) : TransportMode
    data class Blocked(val reason: String) : TransportMode
}

/**
 * A [ProxySelector] that refuses everything. Used for [TransportMode.Blocked]
 * so a client built from it cannot reach the clearnet by accident: OkHttp
 * asks the selector for routes and the IOException aborts the call.
 */
internal class FailClosedProxySelector(private val reason: String) : ProxySelector() {
    override fun select(uri: URI?): MutableList<Proxy> = throw IOException(reason)
    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
}

/**
 * Tor/proxy support for the desktop port.
 *
 * Upstream's `OrbotHelper` needed an Android package check plus a port probe
 * against Orbot's local HTTP (8118) / SOCKS (9050, 9150) listeners. On desktop
 * there is no Orbot app, so the port probes the same ports for a user-run Tor
 * (PROXY mode) or manages its own tor process (BUNDLED mode, [TorManager]).
 *
 * Honesty rule, enforced in code since the 0.6.4 foundations pass: if Tor is
 * enabled and the kill switch is on, no-proxy means Blocked. The earlier
 * build violated its own comment here — `buildClient(useTor, probe)` quietly
 * produced a clearnet client when the probe came back null, and the Settings
 * text admitted traffic "stays on the clearnet". That fail-open path is gone;
 * clearnet fallback now requires the kill switch to be explicitly off.
 */
object Transport {

    private const val CONNECT_TIMEOUT_MS = 1_500

    fun isPortReachable(port: Int, host: String = "127.0.0.1"): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            true
        }
    }.getOrDefault(false)

    /** Probes the conventional local Tor endpoints in upstream's preference order. */
    fun detectProxy(): ProxyProbe? {
        if (isPortReachable(Tunables.TOR_HTTP_PROXY_PORT)) {
            return ProxyProbe(ProxyKind.HTTP, Tunables.TOR_HTTP_PROXY_PORT)
        }
        Tunables.TOR_SOCKS_PORTS.firstOrNull { isPortReachable(it) }?.let {
            return ProxyProbe(ProxyKind.SOCKS, it)
        }
        return null
    }

    /**
     * Maps the three settings + probe result to a mode. Pure: callers own the
     * probing (and, in BUNDLED mode, starting tor) so this stays testable.
     */
    fun resolveMode(torEnabled: Boolean, killSwitch: Boolean, probe: ProxyProbe?): TransportMode = when {
        !torEnabled -> TransportMode.Clearnet()
        probe != null -> TransportMode.Proxied(probe)
        killSwitch -> TransportMode.Blocked(
            "Tor is on and the kill switch is enabled, but no local Tor proxy " +
                "answered on 8118/9050/9150. Connections are blocked rather " +
                "than sent over the clearnet."
        )
        else -> TransportMode.Clearnet(
            fallbackReason = "Tor is on but no proxy answered, and the kill switch is off — traffic is on the clearnet."
        )
    }

    fun buildClient(mode: TransportMode): OkHttpClient =
        OkHttpClient.Builder()
            .pingInterval(30, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS) // WebSocket: no read timeout
            .apply {
                when (mode) {
                    is TransportMode.Clearnet -> Unit // default client: no proxy
                    is TransportMode.Proxied -> {
                        val type = if (mode.probe.kind == ProxyKind.SOCKS) Proxy.Type.SOCKS else Proxy.Type.HTTP
                        proxy(Proxy(type, InetSocketAddress("127.0.0.1", mode.probe.port)))
                        Log.i("Transport", "routing via ${mode.probe.kind} proxy on 127.0.0.1:${mode.probe.port}")
                    }
                    is TransportMode.Blocked -> {
                        proxySelector(FailClosedProxySelector(mode.reason))
                        Log.w("Transport", "blocked: ${mode.reason}")
                    }
                }
            }
            .build()

    /**
     * True for ws/wss/http(s) URLs whose host is this machine (loopback).
     * Same-machine services — e.g. Amber Desktop's embedded local bunker
     * relay at `ws://127.0.0.1:7777` — must never be routed through a
     * Tor/SOCKS proxy (the proxy would try to reach *its own* localhost),
     * and the fail-closed selector in [TransportMode.Blocked] must not
     * refuse a purely local connection. Loopback traffic has no network
     * egress, so a direct client is always safe for these URLs.
     */
    fun isLoopbackUrl(url: String): Boolean = runCatching {
        val host = URI(url).host?.lowercase() ?: return false
        host == "localhost" || host == "::1" || host == "[::1]" || LOOPBACK_V4.matches(host)
    }.getOrDefault(false)

    private val LOOPBACK_V4 = Regex("""127\.\d{1,3}\.\d{1,3}\.\d{1,3}""")

    /**
     * Client for [url] under [mode]: direct clearnet for loopback URLs
     * (see [isLoopbackUrl]), otherwise the mode's client.
     */
    fun buildClientFor(url: String, mode: TransportMode): OkHttpClient =
        if (isLoopbackUrl(url)) buildClient(TransportMode.Clearnet()) else buildClient(mode)

    /** Builds the pool's connection factory for the given mode. */
    fun factory(mode: TransportMode): (String) -> RelayConnection {
        val client = buildClient(mode)
        val directClient by lazy { buildClient(TransportMode.Clearnet()) }
        return { url -> RelayConnection(url, if (isLoopbackUrl(url)) directClient else client) }
    }

    /**
     * Fetches bytes over the same transport the relays use, so the Tor setting
     * applies to media as it did upstream (inline images respected the toggle).
     * In [TransportMode.Blocked] this fails immediately with the reason.
     */
    fun fetchBytes(mode: TransportMode, url: String, maxBytes: Long = 12L * 1024 * 1024): Result<ByteArray> =
        runCatching {
            if (mode is TransportMode.Blocked) throw IllegalStateException(mode.reason)
            val client = buildClient(mode).newBuilder()
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
            val req = okhttp3.Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                require(resp.isSuccessful) { "HTTP ${resp.code}" }
                val body = resp.body ?: error("empty body")
                val bytes = body.bytes()
                require(bytes.size <= maxBytes) { "image too large (${bytes.size} bytes)" }
                bytes
            }
        }

    /** Downloads [url] to [dest] (used by the "save image" action). */
    fun download(mode: TransportMode, url: String, dest: File): Result<File> =
        fetchBytes(mode, url).map { bytes ->
            dest.parentFile?.mkdirs()
            dest.writeBytes(bytes)
            dest
        }
}
