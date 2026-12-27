package com.vanipy.kokok;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The refusals in the reminder parser, one field at a time, and the field-by-field comparison the
 * sync uses to decide whether a reminder changed. A feed with any one of these wrong is refused
 * whole: reading a bad check-in as a plain alarm would ring at the wrong time instead of asking.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReminderModelValidationTest {

    private static ReminderModel.Reminder parse(String json) throws Exception {
        return ReminderModel.parseReminder(new JSONObject(json));
    }

    private static void refused(String what, String json) {
        try {
            ReminderModel.parseReminder(new JSONObject(json));
            fail(what + " has to be refused, it was accepted: " + json);
        } catch (org.json.JSONException expected) {
            // the feed is refused whole, which is the point
        }
    }

    @Test
    public void aReminderIdHasToBeThereAndCarryNoAtSign() {
        refused("an empty id", "{\"id\":\"\",\"time\":\"08:00\"}");
        refused("an id that looks like an address", "{\"id\":\"me@example.com\",\"time\":\"08:00\"}");
    }

    @Test
    public void aKindThisBuildDoesNotKnowIsRefused() {
        refused("an unknown kind", "{\"id\":\"r1\",\"kind\":\"alarm\",\"time\":\"08:00\"}");
    }

    @Test
    public void aQuotaNeedsATargetAndAWindowThatEndsAfterItStarts() {
        refused("a target of zero", "{\"id\":\"q1\",\"kind\":\"quota\",\"target\":0,"
                + "\"window_start\":\"2026-01-01\",\"window_end\":\"2026-01-31\"}");
        refused("a window that is not a date", "{\"id\":\"q1\",\"kind\":\"quota\",\"target\":1,"
                + "\"window_start\":\"january\",\"window_end\":\"2026-01-31\"}");
        refused("a window that ends before it starts", "{\"id\":\"q1\",\"kind\":\"quota\",\"target\":1,"
                + "\"window_start\":\"2026-02-01\",\"window_end\":\"2026-01-31\"}");
    }

    @Test
    public void daysAreOneToSevenOnly() {
        refused("day zero", "{\"id\":\"r1\",\"time\":\"08:00\",\"days\":[0]}");
        refused("day eight", "{\"id\":\"r1\",\"time\":\"08:00\",\"days\":[8]}");
    }

    @Test
    public void aCheckinHasToStayInsideADay() {
        refused("a per_day of zero", "{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":0,\"time\":\"08:00\"}");
        refused("a per_day past a day's hours",
                "{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":25,\"time\":\"08:00\"}");
        refused("a negative gap", "{\"id\":\"c1\",\"kind\":\"checkin\",\"min_gap_minutes\":-1,\"time\":\"08:00\"}");
        refused("a gap longer than a day",
                "{\"id\":\"c1\",\"kind\":\"checkin\",\"min_gap_minutes\":1441,\"time\":\"08:00\"}");
        refused("more slots than completions", "{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":1,"
                + "\"slots\":[\"desk\",\"kitchen\"],\"time\":\"08:00\"}");
    }

    @Test
    public void theAgainDelayHasToBeBetweenAMinuteAndADay() {
        refused("a snooze of zero", "{\"id\":\"r1\",\"time\":\"08:00\",\"snooze\":0}");
        refused("a snooze longer than a day", "{\"id\":\"r1\",\"time\":\"08:00\",\"snooze\":1441}");
    }

    @Test
    public void aValidCheckinKeepsItsSlotsAndSaysItAllowsSeveral() throws Exception {
        ReminderModel.Reminder r = parse("{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":2,"
                + "\"min_gap_minutes\":30,\"slots\":[\"desk\",\"kitchen\"],\"time\":\"08:00\"}");
        assertTrue("two completions a day is a slotted check-in", r.isSlotted());
        assertEquals(2, r.perDay);
        assertEquals(Arrays.asList("desk", "kitchen"), r.slots);
    }

    @Test
    public void aPlainTimedReminderIsNotSlotted() throws Exception {
        ReminderModel.Reminder r = parse("{\"id\":\"r1\",\"time\":\"08:00\"}");
        assertFalse("one completion is not a slot", r.isSlotted());
    }

    @Test
    public void everyFieldCountsWhenDecidingAReminderChanged() throws Exception {
        ReminderModel.Reminder base = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"08:00\","
                + "\"days\":[1,2],\"snooze\":10,\"ring\":true}");
        assertTrue("the same reminder is the same reminder", base.sameAs(base));
        assertFalse("nothing is the same as nothing", base.sameAs(null));

        ReminderModel.Reminder other = parse("{\"id\":\"r2\",\"label\":\"water\",\"time\":\"08:00\","
                + "\"days\":[1,2],\"snooze\":10,\"ring\":true}");
        assertFalse("a different id", base.sameAs(other));
        other = parse("{\"id\":\"r1\",\"label\":\"tea\",\"time\":\"08:00\",\"days\":[1,2],"
                + "\"snooze\":10,\"ring\":true}");
        assertFalse("a different label", base.sameAs(other));
        other = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"09:00\",\"days\":[1,2],"
                + "\"snooze\":10,\"ring\":true}");
        assertFalse("a different hour", base.sameAs(other));
        other = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"08:01\",\"days\":[1,2],"
                + "\"snooze\":10,\"ring\":true}");
        assertFalse("a different minute", base.sameAs(other));
        other = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"08:00\",\"days\":[1],"
                + "\"snooze\":10,\"ring\":true}");
        assertFalse("different days", base.sameAs(other));
        other = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"08:00\",\"days\":[1,2],"
                + "\"snooze\":20,\"ring\":true}");
        assertFalse("a different again delay", base.sameAs(other));
        other = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"08:00\",\"days\":[1,2],"
                + "\"snooze\":10,\"ring\":false}");
        assertFalse("a different ring setting", base.sameAs(other));
        other = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"08:00\",\"days\":[1,2],"
                + "\"snooze\":10,\"ring\":true,\"kind\":\"checkin\"}");
        assertFalse("a different kind", base.sameAs(other));

        ReminderModel.Reminder quota = parse("{\"id\":\"q1\",\"kind\":\"quota\",\"target\":3,"
                + "\"window_start\":\"2026-01-01\",\"window_end\":\"2026-01-31\",\"time\":\"08:00\"}");
        ReminderModel.Reminder otherQuota = parse("{\"id\":\"q1\",\"kind\":\"quota\",\"target\":4,"
                + "\"window_start\":\"2026-01-01\",\"window_end\":\"2026-01-31\",\"time\":\"08:00\"}");
        assertFalse("a different target", quota.sameAs(otherQuota));
        otherQuota = parse("{\"id\":\"q1\",\"kind\":\"quota\",\"target\":3,"
                + "\"window_start\":\"2026-01-01\",\"window_end\":\"2026-02-28\",\"time\":\"08:00\"}");
        assertFalse("a different window end", quota.sameAs(otherQuota));
        otherQuota = parse("{\"id\":\"q1\",\"kind\":\"quota\",\"target\":3,"
                + "\"window_start\":\"2026-01-02\",\"window_end\":\"2026-01-31\",\"time\":\"08:00\"}");
        assertFalse("a different window start", quota.sameAs(otherQuota));

        ReminderModel.Reminder slotted = parse("{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":2,"
                + "\"min_gap_minutes\":30,\"slots\":[\"desk\",\"kitchen\"],\"time\":\"08:00\"}");
        ReminderModel.Reminder otherSlotted = parse("{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":3,"
                + "\"min_gap_minutes\":30,\"slots\":[\"desk\",\"kitchen\"],\"time\":\"08:00\"}");
        assertFalse("a different per_day", slotted.sameAs(otherSlotted));
        otherSlotted = parse("{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":2,"
                + "\"min_gap_minutes\":45,\"slots\":[\"desk\",\"kitchen\"],\"time\":\"08:00\"}");
        assertFalse("a different gap", slotted.sameAs(otherSlotted));
        otherSlotted = parse("{\"id\":\"c1\",\"kind\":\"checkin\",\"per_day\":2,"
                + "\"min_gap_minutes\":30,\"slots\":[\"desk\"],\"time\":\"08:00\"}");
        assertFalse("different slots", slotted.sameAs(otherSlotted));
    }

    @Test
    public void aCompletionWithoutACountStillCountsAsOne() {
        ReminderModel.State state = new ReminderModel.State();
        state.doneDates.add("2026-01-05");
        assertEquals("a date in doneDates with no count is one completion", 1, state.countOn("2026-01-05"));
        assertEquals("and a day it was not done is none", 0, state.countOn("2026-01-06"));
        state.counts.put("2026-01-07", 3);
        assertEquals("a stored count wins", 3, state.countOn("2026-01-07"));
    }

    @Test
    public void aTimedReminderRoundTripsWithoutCheckinExtras() throws Exception {
        ReminderModel.Reminder r = parse("{\"id\":\"r1\",\"label\":\"water\",\"time\":\"08:00\","
                + "\"days\":[1,2],\"snooze\":10,\"ring\":true}");
        JSONObject o = ReminderModel.toJson(r);
        assertEquals("a plain reminder writes no per_day", false, o.has("per_day"));
        assertEquals("and no target", false, o.has("target"));
        assertEquals("08:00", o.getString("time"));
        assertTrue("the days survive the round trip", o.getJSONArray("days").length() == 2);
        assertTrue("and it reads back the same", r.sameAs(ReminderModel.parseReminder(o)));
    }

    @Test
    public void aQuotaWritesItsTargetAndWindow() throws Exception {
        ReminderModel.Reminder r = parse("{\"id\":\"q1\",\"kind\":\"quota\",\"target\":3,"
                + "\"window_start\":\"2026-01-01\",\"window_end\":\"2026-01-31\",\"time\":\"08:00\"}");
        JSONObject o = ReminderModel.toJson(r);
        assertEquals(3, o.getInt("target"));
        assertEquals("2026-01-01", o.getString("window_start"));
        assertEquals("2026-01-31", o.getString("window_end"));
        assertEquals("a quota writes no check-in extras", false, o.has("per_day"));
    }

    @Test
    public void aSlotNamedForTheDayComesFromTheCompletionsSoFar() {
        ReminderModel.Reminder r = new ReminderModel.Reminder("c1", "water", 9, 0,
                new HashSet<Integer>(), 5, true, ReminderModel.KIND_CHECKIN, 0, "", "", 2, 30,
                Arrays.asList("desk", "kitchen"));
        ReminderModel.State state = new ReminderModel.State();
        java.util.TimeZone tz = java.util.TimeZone.getTimeZone("Asia/Jakarta");
        long now = 1767600000000L; // 2026-01-05 in Jakarta
        String day = ReminderModel.dateString(now, tz);

        assertEquals("the first completion of the day is the first slot", "desk",
                ReminderModel.slotName(r, state, now, tz));
        state.counts.put(day, 1);
        assertEquals("the second is the next slot", "kitchen", ReminderModel.slotName(r, state, now, tz));
        state.counts.put(day, 2);
        assertEquals("and past the last slot there is none", "", ReminderModel.slotName(r, state, now, tz));

        ReminderModel.Reminder plain = new ReminderModel.Reminder("r1", "water", 9, 0,
                Collections.<Integer>emptySet(), 5, true, ReminderModel.KIND_TIMED, 0, "", "", 1, 0,
                Collections.<String>emptyList());
        assertEquals("a reminder without slots has no slot name", "",
                ReminderModel.slotName(plain, new ReminderModel.State(), now, tz));
    }
}
