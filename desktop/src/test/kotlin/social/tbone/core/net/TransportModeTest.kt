package social.tbone.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.URI

/**
 * The Tor/kill-switch decision matrix (roadmap F1). The regression being pinned:
 * Tor-on + no proxy used to build a clearnet client silently (fail-open).
 * Now it is Blocked when the kill switch is on, and an explicitly-labelled
 * Clearnet fallback only when the kill switch is off.
 */
class TransportModeTest {

    private val probe = ProxyProbe(ProxyKind.SOCKS, 9050)

    @Test
    fun torOffIsPlainClearnet() {
        val mode = Transport.resolveMode(torEnabled = false, killSwitch = true, probe = null)
        assertEquals(TransportMode.Clearnet(), mode)
    }

    @Test
    fun torOnWithProxyIsProxied() {
        val mode = Transport.resolveMode(torEnabled = true, killSwitch = true, probe = probe)
        assertEquals(TransportMode.Proxied(probe), mode)
    }

    @Test
    fun torOnNoProxyKillSwitchOnIsBlocked() {
        val mode = Transport.resolveMode(torEnabled = true, killSwitch = true, probe = null)
        assertTrue("expected Blocked, got $mode", mode is TransportMode.Blocked)
        assertTrue((mode as TransportMode.Blocked).reason.contains("kill switch"))
    }

    @Test
    fun torOnNoProxyKillSwitchOffIsLabelledFallback() {
        val mode = Transport.resolveMode(torEnabled = true, killSwitch = false, probe = null)
        assertTrue("expected Clearnet fallback, got $mode", mode is TransportMode.Clearnet)
        assertTrue((mode as TransportMode.Clearnet).fallbackReason?.contains("kill switch is off") == true)
    }

    @Test
    fun blockedClientRefusesToSelectAnyRoute() {
        val client = Transport.buildClient(TransportMode.Blocked("blocked for test"))
        val selector = client.proxySelector
        assertTrue("expected FailClosedProxySelector, got $selector", selector is FailClosedProxySelector)
        try {
            selector.select(URI.create("https://relay.example"))
            fail("select() must throw instead of returning a clearnet route")
        } catch (e: IOException) {
            assertEquals("blocked for test", e.message)
        }
        assertNull("blocked client must not carry a concrete proxy either", client.proxy)
    }

    @Test
    fun blockedFetchFailsWithTheReasonWithoutConnecting() {
        val result = Transport.fetchBytes(TransportMode.Blocked("no proxy, kill switch on"), "http://127.0.0.1:9/x")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("kill switch on") == true)
    }

    @Test
    fun proxiedClientCarriesTheProbeProxy() {
        val client = Transport.buildClient(TransportMode.Proxied(probe))
        assertEquals(java.net.Proxy.Type.SOCKS, client.proxy?.type())
        assertEquals(9050, (client.proxy?.address() as java.net.InetSocketAddress).port)
    }

    @Test
    fun clearnetClientHasNoProxy() {
        val client = Transport.buildClient(TransportMode.Clearnet())
        assertNull(client.proxy)
    }

    @Test
    fun loopbackUrlsAreRecognised() {
        // Amber Desktop's embedded local bunker relay.
        assertTrue(Transport.isLoopbackUrl("ws://127.0.0.1:7777/"))
        assertTrue(Transport.isLoopbackUrl("ws://127.0.0.2:7777/"))
        assertTrue(Transport.isLoopbackUrl("wss://localhost:7777/"))
        assertTrue(Transport.isLoopbackUrl("ws://[::1]:7777/"))
        assertTrue(!Transport.isLoopbackUrl("wss://relay.example.com/"))
        assertTrue(!Transport.isLoopbackUrl("ws://127.0.0.1.evil.example/"))
        assertTrue(!Transport.isLoopbackUrl("not a url"))
    }

    @Test
    fun loopbackRelayBypassesProxyAndBlock() {
        // Even in Blocked mode (Tor on, kill switch on, no proxy) a loopback
        // relay gets a direct client — it never leaves this machine.
        val blocked = Transport.buildClientFor(
            "ws://127.0.0.1:7777/",
            TransportMode.Blocked("no proxy, kill switch on"),
        )
        assertNull(blocked.proxy)
        assertTrue(blocked.proxySelector !is FailClosedProxySelector)

        val remote = Transport.buildClientFor(
            "wss://relay.example.com/",
            TransportMode.Blocked("no proxy, kill switch on"),
        )
        assertTrue(remote.proxySelector is FailClosedProxySelector)
    }
}
