package social.tbone.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** LinkCleaner (F8) — ported behaviour from upstream util/LinkCleaner. */
class LinkCleanerTest {

    @Test
    fun stripsUtmFamilyAndKeepsRealParams() {
        assertEquals(
            "https://example.com/a?x=1&y=2",
            LinkCleaner.stripTrackingParams("https://example.com/a?utm_source=tw&x=1&utm_medium=social&y=2"),
        )
    }

    @Test
    fun stripsKnownTrackerIdsCaseInsensitively() {
        assertEquals(
            "https://example.com/?keep=yes",
            LinkCleaner.stripTrackingParams("https://example.com/?fbclid=abc&GCLID=def&keep=yes&mc_cid=42"),
        )
    }

    @Test
    fun preservesFragmentAndPath() {
        assertEquals(
            "https://example.com/post/1#comments",
            LinkCleaner.stripTrackingParams("https://example.com/post/1?utm_campaign=launch#comments"),
        )
    }

    @Test
    fun noQueryAndCleanUrlsAreUnchanged() {
        assertEquals("https://example.com/plain", LinkCleaner.stripTrackingParams("https://example.com/plain"))
        assertEquals("https://example.com/?a=1", LinkCleaner.stripTrackingParams("https://example.com/?a=1"))
    }

    @Test
    fun allTrackersRemovedDropsQuestionMark() {
        assertEquals(
            "https://example.com/",
            LinkCleaner.stripTrackingParams("https://example.com/?gclid=only"),
        )
    }

    @Test
    fun cleanUrlsInTextLeavesProsePunctuationOutside() {
        val text = "see https://example.com/a?utm_source=x&id=9, then tell everyone"
        assertEquals(
            "see https://example.com/a?id=9, then tell everyone",
            LinkCleaner.cleanUrlsInText(text),
        )
    }
}
