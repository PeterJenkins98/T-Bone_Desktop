package social.tbone.core.settings

/**
 * Settings search catalog (F4): section ids, titles and search keywords for
 * every block on the desktop Settings screen, mirroring upstream's
 * `settings/search` catalog model. Pure data + matching so the search
 * behaviour is unit-testable headlessly; the UI filters sections with
 * [matches]. PIN-gated controls stay gated regardless of search results —
 * searching never unlocks anything.
 */
object SettingsCatalog {

    const val APPEARANCE = "appearance"
    const val MEDIA = "media"
    const val PRIVACY = "privacy"
    const val CONTENT_FILTERS = "content_filters"
    const val RELAYS = "relays"
    const val NOTIFICATIONS = "notifications"
    const val ACCOUNT = "account"
    const val DATA = "data"
    const val ABOUT = "about"

    data class Section(val id: String, val title: String, val keywords: String)

    val sections: List<Section> = listOf(
        Section(APPEARANCE, "appearance", "theme light dark cream accent color"),
        Section(MEDIA, "media", "inline images avatars cache preset storage animated gif photos"),
        Section(PRIVACY, "privacy", "tor proxy kill switch pin lock duress app lock confirm external links browser client tag nip-89 auto-lock idle screen time parental allowance wipe"),
        Section(CONTENT_FILTERS, "content filters", "blocked bleep hide words nsfw filter muted"),
        Section(RELAYS, "relays (nip-65)", "relay list add remove publish nip-65 write relays"),
        Section(NOTIFICATIONS, "notifications", "notification types reply reaction repost quote mention vote os desktop notify"),
        Section(ACCOUNT, "account", "signer local key nsecbunker amber active account remove pubkey"),
        Section(DATA, "data", "backup export import passphrase wipe clear cache data folder logs storage diagnostics share crash performance"),
        Section(ABOUT, "about", "version build license credits open source"),
    )

    /** Sections matching [query]: every whitespace-separated token must appear
     *  in the section's id/title/keywords (case-insensitive). Blank query
     *  matches everything. */
    fun matching(query: String): List<Section> {
        val tokens = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return sections
        return sections.filter { section ->
            val haystack = "${section.id} ${section.title} ${section.keywords}".lowercase()
            tokens.all { it in haystack }
        }
    }

    fun matches(sectionId: String, query: String): Boolean =
        matching(query).any { it.id == sectionId }
}
