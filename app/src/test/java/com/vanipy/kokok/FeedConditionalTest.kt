package com.vanipy.kokok

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The feed sync asks the host "still the same?" only when it can act on a 304.
 * The ETag wins when there is one, the date is the fallback, and nothing is
 * sent before a feed has actually been applied - a 304 would otherwise skip a
 * sync the phone still needs.
 */
class FeedConditionalTest {

    @Test
    fun etagWinsWhenBothAreKnown() {
        assertEquals(
            "If-None-Match" to "\"7c1e\"",
            Sync.conditionalHeader("\"7c1e\"", "Tue, 01 Dec 2026 00:00:00 GMT", true)
        )
    }

    @Test
    fun dateIsUsedWithoutAnEtag() {
        assertEquals(
            "If-Modified-Since" to "Tue, 01 Dec 2026 00:00:00 GMT",
            Sync.conditionalHeader("", "Tue, 01 Dec 2026 00:00:00 GMT", true)
        )
    }

    @Test
    fun nothingIsSentBeforeAFeedHasBeenApplied() {
        assertNull(Sync.conditionalHeader("\"7c1e\"", "Tue, 01 Dec 2026 00:00:00 GMT", false))
    }

    @Test
    fun nothingIsSentWithoutAValidator() {
        assertNull(Sync.conditionalHeader("", "", true))
    }
}
