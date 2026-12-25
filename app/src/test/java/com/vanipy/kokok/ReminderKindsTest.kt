package com.vanipy.kokok

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * The three kinds share one model, so the tests that matter are the ones that keep them apart:
 * an old feed keeps meaning what it meant, a kind nobody knows is refused rather than guessed,
 * and the two new scores come out of the done dates that were already being stored.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderKindsTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun at(y: Int, m: Int, d: Int, hh: Int, mm: Int): Long {
        val c = Calendar.getInstance(utc)
        c.set(y, m - 1, d, hh, mm, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun parse(json: String) = ReminderModel.parseReminder(JSONObject(json))

    @Test
    fun aFeedWithNoKindStillMeansTimed() {
        // the whole shipped feed looks like this: if absent kind ever stopped meaning timed,
        // every existing alarm would change shape on the next sync
        val r = parse("""{"id":"li","label":"LinkedIn puzzles","time":"13:05","days":[1,2,3,4,5]}""")
        assertEquals(ReminderModel.KIND_TIMED, r.kind)
        assertEquals(13, r.hour)
        assertEquals(5, r.minute)
        assertFalse(r.isCheckin)
        assertFalse(r.isQuota)
        // and it still schedules at its own hour
        val now = at(2026, 11, 27, 9, 0)
        assertEquals(at(2026, 11, 27, 13, 5),
            ReminderModel.nextFireMillis(r, ReminderModel.State(), now, utc))
    }

    @Test
    fun aKindNobodyKnowsIsRefusedRatherThanReadAsTimed() {
        try {
            parse("""{"id":"x","label":"typo","time":"09:00","kind":"daily"}""")
            fail("an unknown kind must not be accepted")
        } catch (expected: JSONException) {
            assertEquals("bad reminder kind", expected.message)
        }
    }

    @Test
    fun aCheckinNeedsNoTimeAndArrivesInTheMorning() {
        val r = parse("""{"id":"duo","label":"Duolingo","kind":"checkin"}""")
        assertTrue(r.isCheckin)
        assertEquals(8, r.hour)
        assertEquals(0, r.minute)
    }

    @Test
    fun aCheckinMaySayWhenItArrives() {
        val r = parse("""{"id":"duo","label":"Duolingo","kind":"checkin","time":"06:30"}""")
        assertEquals(6, r.hour)
        assertEquals(30, r.minute)
    }

    @Test
    fun aQuotaNeedsATargetAndAWindow() {
        val r = parse("""{"id":"wing","label":"Wingstop","kind":"quota","target":6,
            "window_start":"2026-12-01","window_end":"2027-03-01"}""")
        assertTrue(r.isQuota)
        assertEquals(6, r.target)
        assertEquals("2027-03-01", r.windowEnd)

        for (bad in listOf(
            """{"id":"w","kind":"quota","window_start":"2026-12-01","window_end":"2027-03-01"}""",
            """{"id":"w","kind":"quota","target":0,"window_start":"2026-12-01","window_end":"2027-03-01"}""",
            """{"id":"w","kind":"quota","target":6,"window_start":"2026-12-01","window_end":"march"}""",
            """{"id":"w","kind":"quota","target":6,"window_end":"2027-03-01"}""",
            """{"id":"w","kind":"quota","target":6,"window_start":"2026-12-01"}""",
            // a window that ends before it starts is refused rather than counted backwards
            """{"id":"w","kind":"quota","target":6,"window_start":"2027-03-01","window_end":"2026-12-01"}""",
        )) {
            try {
                parse(bad)
                fail("accepted a quota with no usable target or window: " + bad)
            } catch (expected: JSONException) {
                // refused, which is the point
            }
        }
    }

    @Test
    fun aQuotaSurvivesTheStore() {
        val r = parse("""{"id":"wing","label":"Wingstop","kind":"quota","target":6,
            "window_start":"2026-12-01","window_end":"2027-03-01"}""")
        val back = ReminderModel.parseReminder(ReminderModel.toJson(r))
        assertTrue(r.sameAs(back))
        assertEquals(6, back.target)
        assertEquals("2027-03-01", back.windowEnd)
        assertEquals("2026-12-01", back.windowStart)
    }

    @Test
    fun theStreakCountsTheRunOfDaysNotTheNumberOfDays() {
        val now = at(2026, 12, 25, 12, 0)
        val done = setOf("2026-12-25", "2026-12-24", "2026-12-23", "2026-12-20")
        assertEquals(3, ReminderModel.streak(done, now, utc))
    }

    @Test
    fun anUnfinishedDayLeavesYesterdaysRunStanding() {
        val now = at(2026, 12, 25, 12, 0)
        // today is not done yet, yesterday and the day before are: the run is still two
        assertEquals(2, ReminderModel.streak(setOf("2026-12-24", "2026-12-23"), now, utc))
    }

    @Test
    fun aMissedDayEndsIt() {
        val now = at(2026, 12, 25, 12, 0)
        // nothing done today or yesterday, so the run is over even with older days done
        assertEquals(0, ReminderModel.streak(setOf("2026-12-23", "2026-12-22"), now, utc))
        assertEquals(0, ReminderModel.streak(emptySet(), now, utc))
    }

    @Test
    fun aCheckinsDeadlineIsTheEndOfTodayAndAQuotasIsTheEndOfItsWindow() {
        val now = at(2026, 12, 25, 9, 0)
        assertEquals(at(2026, 12, 25, 23, 59).let { it + 59_999 },
            ReminderModel.endOfDay(now, utc))
        assertEquals(at(2027, 3, 1, 23, 59) + 59_999,
            ReminderModel.endOfDate("2027-03-01", utc))
    }

    @Test
    fun theQuotaCountsOnlyInsideItsWindow() {
        val done = setOf("2026-09-30", "2026-10-01", "2026-11-15", "2027-03-01", "2027-03-02")
        // ends are included, everything outside the window is not
        assertEquals(3, ReminderModel.quotaCount(done, "2026-10-01", "2027-03-01"))
    }
}
