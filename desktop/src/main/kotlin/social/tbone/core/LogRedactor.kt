package social.tbone.core

/**
 * Redacts identifiers that should never leave the device in a shared log
 * (F5 / G0.2; upstream `docs/privacy-diagnostics.md`).
 *
 * Applied in `Log.write` to every message and stack trace, and again at
 * diagnostics-export time (defence in depth). Rules, in order:
 *
 *  - `bunker://` URIs (they carry a secret) → `<bunker-uri>`
 *  - any URL → `scheme://host` (path, query and userinfo stripped — a
 *    privately hosted relay path can be effectively a credential)
 *  - bech32 entities (`npub1…`, `nsec1…`, `note1…`, …) → `<bech32>`
 *  - 64-hex pubkeys/event ids → `<hex64>`; other long hex → `<hex>`
 *  - short id prefixes in the `take(8)…` log style (`ab12cd34…`) → `<id>`
 *  - absolute unix paths under home-ish roots, and Windows paths → `<path>`
 *
 * Ordinary prose, timings and counts pass through unchanged: the point is
 * that the *shareable* log stays useful while carrying no stable identifiers.
 */
object LogRedactor {

    private val bunkerUri = Regex("""bunker://\S+""")
    private val url = Regex("""\b([a-zA-Z][a-zA-Z0-9+.\-]*)://([^\s/"'<>]+)([^\s"'<>]*)""")
    private val bech32 = Regex("""(?i)\b(?:npub|nsec|note|nevent|nprofile|naddr|lnbc)[0-9a-z]{8,}\b""")
    private val hex64 = Regex("""\b[0-9a-fA-F]{64}\b""")
    private val hexPrefix = Regex("""\b[0-9a-fA-F]{8,16}(?:…|\.\.\.)""")
    private val longHex = Regex("""\b[0-9a-fA-F]{17,63}\b""")
    private val unixPath = Regex("""\B/(?:home|Users|root|tmp|var|etc)/[^\s:"']*""")
    private val windowsPath = Regex("""\b[A-Za-z]:\\[^\s"']*""")

    fun redact(text: String): String {
        var s = text
        s = bunkerUri.replace(s, "<bunker-uri>")
        s = url.replace(s) { m ->
            val scheme = m.groupValues[1]
            val authority = m.groupValues[2].substringAfterLast('@')
            val host = if (authority.startsWith("[")) {
                authority.substringBefore("]").plus("]")
            } else {
                authority.substringBefore(':')
            }
            if (host.isBlank()) "<url>" else "$scheme://$host"
        }
        s = bech32.replace(s, "<bech32>")
        s = hex64.replace(s, "<hex64>")
        s = hexPrefix.replace(s, "<id>")
        s = longHex.replace(s, "<hex>")
        s = unixPath.replace(s, "<path>")
        s = windowsPath.replace(s, "<path>")
        return s
    }
}
