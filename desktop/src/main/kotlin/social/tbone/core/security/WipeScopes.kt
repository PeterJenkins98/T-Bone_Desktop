package social.tbone.core.security

/**
 * The wipe-scope registry (G0.3): every store the duress/manual wipe must
 * clear, by id. `AppCore.wipeAll` iterates this list, so adding a store
 * means adding its scope here in the same change — the registry is the
 * checklist that keeps duress semantics honest as new stores land
 * (bookmarks, calendar, decoy vault, AI models/cache will each join).
 *
 * Ordering is not significant; ids are stable strings for logs/tests.
 */
object WipeScopes {

    data class Scope(val id: String, val label: String)

    val scopes: List<Scope> = listOf(
        Scope("accounts", "accounts, keys and active session"),
        Scope("events", "cached events"),
        Scope("notes", "encrypted notes vault"),
        Scope("profiles", "profile cache"),
        Scope("settings", "settings, PINs and limiter state"),
        Scope("media", "media cache"),
        Scope("network", "relay connections and managed tor"),
        Scope("logs", "log files"),
    )

    val ids: List<String> get() = scopes.map { it.id }
}
