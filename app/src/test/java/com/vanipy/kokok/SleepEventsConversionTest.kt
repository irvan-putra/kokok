package com.vanipy.kokok

import android.content.Intent
import com.google.android.gms.location.SleepClassifyEvent
import com.google.android.gms.location.SleepSegmentEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The two conversions from the provider's event objects to what the store keeps. The objects are
 * built the way the provider builds them, with its own public constructors, so the test reads what
 * the app would read from a real broadcast without writing Google's private extras into a test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepEventsConversionTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        SleepStore.clear(context)
        SleepStore.setEnabled(context, true)
    }

    @Test
    fun aSegmentEventKeepsItsStartEndAndStatus() {
        val events = listOf(
            SleepSegmentEvent(1_000L, 61_000L, 2, 0, 0),
            SleepSegmentEvent(61_000L, 121_000L, 3, 0, 0),
        )

        val triples = SleepUpdateReceiver.segmentTriples(events)

        assertEquals("both events have to be kept, got: $triples", 2, triples.size)
        assertEquals("the first one's start", 1_000L, triples[0].first)
        assertEquals("its end", 61_000L, triples[0].second)
        assertEquals("and its status", 2, triples[0].third)
        assertEquals("the second one's status", 3, triples[1].third)
    }

    @Test
    fun aClassificationEventKeepsItsTimeAndConfidence() {
        val events = listOf(
            SleepClassifyEvent(1, 2, 3, 4, 5, 6, 7, true, 0),
            SleepClassifyEvent(8, 9, 10, 11, 12, 13, 14, false, 0),
        )

        val pairs = SleepUpdateReceiver.classificationPairs(events)

        assertEquals("both events have to be kept, got: $pairs", 2, pairs.size)
        assertEquals("the first one's time", 1_000L, pairs[0].first)
        assertEquals("and its confidence", 2, pairs[0].second)
        assertEquals("the second one's confidence", 9, pairs[1].second)
    }

    @Test
    fun aBroadcastWithNoEventsConvertsToNothing() {
        assertEquals("a broadcast with no events carries no segments", emptyList<Triple<Long, Long, Int>>(),
            SleepUpdateReceiver.segments(Intent()))
        assertEquals("and no classifications", emptyList<Pair<Long, Int>>(),
            SleepUpdateReceiver.classifications(Intent()))
    }

    @Test
    fun anEmptyEventListConvertsToNothing() {
        assertTrue(SleepUpdateReceiver.segmentTriples(emptyList()).isEmpty())
        assertTrue(SleepUpdateReceiver.classificationPairs(emptyList()).isEmpty())
    }
}
