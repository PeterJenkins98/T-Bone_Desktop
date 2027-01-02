package social.tbone.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F4: settings search catalog + cache-preset parsing. */
class F4SettingsTest {

    @Test
    fun blankQueryMatchesAllSections() {
        assertEquals(SettingsCatalog.sections.size, SettingsCatalog.matching("").size)
        assertEquals(SettingsCatalog.sections.size, SettingsCatalog.matching("   ").size)
    }

    @Test
    fun keywordSearchFindsSections() {
        assertTrue(SettingsCatalog.matches(SettingsCatalog.PRIVACY, "tor"))
        assertTrue(SettingsCatalog.matches(SettingsCatalog.PRIVACY, "kill switch"))
        assertTrue(SettingsCatalog.matches(SettingsCatalog.PRIVACY, "client tag"))
        assertTrue(SettingsCatalog.matches(SettingsCatalog.MEDIA, "cache"))
        assertTrue(SettingsCatalog.matches(SettingsCatalog.RELAYS, "nip-65"))
        assertTrue(SettingsCatalog.matches(SettingsCatalog.DATA, "backup"))
        assertTrue(SettingsCatalog.matches(SettingsCatalog.CONTENT_FILTERS, "bleep"))
    }

    @Test
    fun everyTokenMustMatch() {
        // "cache" lives in media; "nip-65" lives in relays — no section has both.
        // (Substring semantics: avoid tokens like "tor", which hide inside "storage".)
        assertTrue(SettingsCatalog.matching("cache nip-65").isEmpty())
        assertFalse(SettingsCatalog.matches(SettingsCatalog.MEDIA, "nip-65"))
    }

    @Test
    fun searchIsCaseInsensitiveAndTrims() {
        assertTrue(SettingsCatalog.matches(SettingsCatalog.PRIVACY, "  TOR  "))
        assertTrue(SettingsCatalog.matches(SettingsCatalog.ACCOUNT, "NsecBunker"))
    }

    @Test
    fun unknownQueryMatchesNothing() {
        assertTrue(SettingsCatalog.matching("zzzqqq").isEmpty())
    }

    @Test
    fun cachePresetDefaultsToBalanced() {
        assertEquals(CachePreset.BALANCED, CachePreset.fromPref(null))
        assertEquals(CachePreset.BALANCED, CachePreset.fromPref("nonsense"))
        assertEquals(CachePreset.BALANCED, CachePreset.fromPref("balanced"))
    }

    @Test
    fun cachePresetParsesAllTiersCaseInsensitively() {
        assertEquals(CachePreset.ULTRA_LIGHT, CachePreset.fromPref("ULTRA_LIGHT"))
        assertEquals(CachePreset.COMPACT, CachePreset.fromPref("compact"))
        assertEquals(CachePreset.PERFORMANCE, CachePreset.fromPref("Performance"))
        assertEquals(CachePreset.TURBO, CachePreset.fromPref(" turbo "))
    }

    @Test
    fun cachePresetBudgetsAreUpstreamTiers() {
        assertEquals(35L * 1024 * 1024, CachePreset.ULTRA_LIGHT.mediaDiskBytes)
        assertEquals(80L * 1024 * 1024, CachePreset.COMPACT.mediaDiskBytes)
        assertEquals(250L * 1024 * 1024, CachePreset.BALANCED.mediaDiskBytes)
        assertEquals(600L * 1024 * 1024, CachePreset.PERFORMANCE.mediaDiskBytes)
        assertEquals(1_500L * 1024 * 1024, CachePreset.TURBO.mediaDiskBytes)
    }
}
