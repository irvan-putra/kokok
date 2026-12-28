package com.vanipy.kokok;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FeedModelTest {
    private static FeedModel.Alarm alarm(String id, long at) {
        return new FeedModel.Alarm(id, "label-" + id, at, 9);
    }

    private static FeedModel.Feed feed(int rev, FeedModel.Alarm... alarms) throws Exception {
        StringBuilder sb = new StringBuilder("{\"v\":1,\"rev\":").append(rev).append(",\"alarms\":[");
        for (int i = 0; i < alarms.length; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"").append(alarms[i].id).append("\",\"atMillis\":").append(alarms[i].atMillis).append('}');
        }
        sb.append("]}");
        return FeedModel.parse(sb.toString());
    }

    @Test
    public void schedulesFutureAlarms() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        FeedModel.Plan p = FeedModel.apply(feed(1, alarm("a", now + 60_000)), 0, stored, now);
        assertEquals(1, p.toSchedule.size());
        assertEquals(0, p.toRingNow.size());
    }

    @Test
    public void ringsImmediatelyWithinTenMinutes() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        FeedModel.Plan p = FeedModel.apply(feed(1, alarm("a", now - 5 * 60_000)), 0, stored, now);
        assertEquals(1, p.toRingNow.size());
    }

    @Test
    public void ringsImmediatelyNoMatterHowLate() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        FeedModel.Plan p = FeedModel.apply(feed(1, alarm("a", now - 61 * 60_000)), 0, stored, now);
        assertEquals(1, p.toRingNow.size()); // late alarms ring, however late
    }

    @Test
    public void rejectsStaleRev() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        try {
            FeedModel.apply(feed(3, alarm("a", now + 60_000)), 3, stored, now);
            fail("replayed rev must be rejected");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("rev"));
        }
    }

    @Test
    public void firedAlarmsNeverReringAndAbsentIsCanceled() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        stored.put("f", new FeedStore.StoredAlarm("f", "old", now + 60_000, 9, "fired", false));
        stored.put("g", new FeedStore.StoredAlarm("g", "gone", now + 60_000, 9, "scheduled", false));
        stored.put("l", new FeedStore.StoredAlarm("l", "local", now + 60_000, 9, "scheduled", true));
        FeedModel.Plan p = FeedModel.apply(feed(2, alarm("f", now + 60_000)), 1, stored, now);
        assertEquals(0, p.toSchedule.size());       // fired alarm in feed does not re-ring
        assertEquals(1, p.toCancel.size());          // "g" absent from feed
        assertEquals("g", p.toCancel.get(0));
        assertTrue(!p.toCancel.contains("l"));       // local alarms are not feed-managed
    }
    @Test
    public void aDismissedAlarmIsNotReringedEither() throws Exception {
        // The terminal-state guard is one condition with three alternatives, and the compiled
        // jump for the last of them is the instruction on the continue's own line: a feed that
        // only ever lists a "fired" alarm takes an earlier jump and never reaches it. This is
        // the third alternative, and it is what makes that line run.
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        stored.put("d", new FeedStore.StoredAlarm("d", "old", now + 60_000, 9, "dismissed", false));
        FeedModel.Plan p = FeedModel.apply(feed(2, alarm("d", now + 60_000)), 1, stored, now);
        assertEquals(0, p.toSchedule.size());
        assertEquals(0, p.toRingNow.size());
        assertEquals(0, p.toCancel.size());
    }

    @Test
    public void feedRefreshPreservesSnoozedAlarmAndSchedulesOnlyBackup() {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        FeedStore.StoredAlarm original = new FeedStore.StoredAlarm("original", "wake", now + 540000, 9, "scheduled", false, true);
        stored.put("original", original);
        FeedModel.Feed f = new FeedModel.Feed(); f.rev = 4;
        f.alarms.add(new FeedModel.Alarm("original", "wake", now - 60000, 9));
        f.alarms.add(new FeedModel.Alarm("backup", "backup", now + 60000, 9));
        FeedModel.Plan p = FeedModel.apply(f, 3, stored, now);
        assertEquals(1, p.toSchedule.size());
        assertEquals("backup", p.toSchedule.get(0).id);
        assertTrue(p.toRingNow.isEmpty());
        assertTrue(p.toCancel.isEmpty());
        assertTrue(stored.get("original") == original);
    }

    @Test
    public void snoozeFlagRoundTripsThroughBothAlarmStores() {
        android.content.Context c = org.robolectric.RuntimeEnvironment.getApplication();
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        stored.put("s", new FeedStore.StoredAlarm("s", "wake", 1540000, 9, "scheduled", false, true));
        FeedStore.INSTANCE.saveAlarms(c, stored);
        assertTrue(FeedStore.INSTANCE.alarms(c).get("s").getSnoozed());
        String mirror = c.createDeviceProtectedStorageContext().getSharedPreferences("alarm-boot-mirror", 0).getString("alarms", "");
        assertTrue(mirror.contains("\"snoozed\":true"));
    }
    @Test
    public void identicalScheduledIdIsNotRewrittenButUnsnoozedEditStillApplies() {
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        stored.put("s", new FeedStore.StoredAlarm("s", "wake", 9000, 9, "scheduled", false));
        FeedModel.Feed f = new FeedModel.Feed(); f.rev = 4;
        f.alarms.add(new FeedModel.Alarm("s", "wake", 9000, 9));
        assertTrue(FeedModel.apply(f, 3, stored, 1000).toSchedule.isEmpty());
        f.alarms.clear(); f.alarms.add(new FeedModel.Alarm("s", "wake", 8000, 9));
        assertEquals(8000, FeedModel.apply(f, 3, stored, 1000).toSchedule.get(0).atMillis);
    }

    @Test
    public void refusesAFeedVersionItDoesNotKnow() {
        // A feed written by a newer app carries fields this one would silently drop, so the
        // version gate is the whole protection against reading it wrong.
        try {
            FeedModel.parse("{\"v\":2,\"rev\":1,\"alarms\":[]}");
            fail("a feed from a newer format must not be read");
        } catch (org.json.JSONException expected) {
            assertEquals("unsupported feed version", expected.getMessage());
        }
    }

    @Test
    public void explicitFeedRemovalStillCancelsSnoozedFeedAlarm() {
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        stored.put("s", new FeedStore.StoredAlarm("s", "wake", 9000, 9, "scheduled", false, true));
        FeedModel.Feed f = new FeedModel.Feed(); f.rev = 4;
        assertEquals("s", FeedModel.apply(f, 3, stored, 1000).toCancel.get(0));
    }

    @Test
    public void aTombstonedIdNeverRingsAndOneThatIsNotStillDoes() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        FeedModel.Plan p = FeedModel.apply(feed(2, alarm("gone", now + 60_000), alarm("here", now + 60_000)),
                0, stored, new java.util.HashSet<>(java.util.List.of("gone")), now);
        assertEquals("only the alarm that was not cleared is scheduled", 1, p.toSchedule.size());
        assertEquals("here", p.toSchedule.get(0).id);
    }

    @Test
    public void aStoredAlarmInAStatusThatIsNotTerminalIsAppliedAgain() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        // A status the diff does not treat as terminal: the feed's version wins again.
        stored.put("a", new FeedStore.StoredAlarm("a", "old label", now + 30_000, 9, "canceled"));
        FeedModel.Plan p = FeedModel.apply(feed(2, alarm("a", now + 60_000)), 0, stored, now);
        assertEquals(1, p.toSchedule.size());
        assertEquals(now + 60_000, p.toSchedule.get(0).atMillis);
    }

    @Test
    public void aScheduledAlarmThatChangedIsAppliedAgainAndOneThatDidNotIsNot() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        FeedModel.Feed f = feed(2, alarm("same", now + 60_000), alarm("moved", now + 120_000));
        // The stored copy is built from what the feed parses, so the unchanged one really is unchanged.
        FeedModel.Alarm unchanged = f.alarms.get(0);
        stored.put("same", new FeedStore.StoredAlarm("same", unchanged.label, unchanged.atMillis,
                unchanged.snooze, "scheduled"));
        stored.put("moved", new FeedStore.StoredAlarm("moved", f.alarms.get(1).label, now + 60_000,
                f.alarms.get(1).snooze, "scheduled"));
        FeedModel.Plan p = FeedModel.apply(f, 0, stored, now);
        assertEquals("only the alarm whose time moved is scheduled", 1, p.toSchedule.size());
        assertEquals("moved", p.toSchedule.get(0).id);
    }

    @Test
    public void aNullTombstoneSetAppliesTheFeedLikeAnEmptyOne() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        // The five-argument apply is public and takes a Set: a caller with no cleared history passes
        // nothing rather than an empty set, and that must schedule exactly as an empty set does.
        FeedModel.Plan p = FeedModel.apply(feed(2, alarm("a", now + 60_000)), 0, stored, null, now);
        assertEquals(1, p.toSchedule.size());
        assertEquals("a", p.toSchedule.get(0).id);
    }

    @Test
    public void aMissedAlarmIsTerminalLikeAFiredOne() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        stored.put("m", new FeedStore.StoredAlarm("m", "old", now + 60_000, 9, "missed", false));
        FeedModel.Plan p = FeedModel.apply(feed(2, alarm("m", now + 60_000)), 0, stored, now);
        assertEquals("a missed alarm never rings again", 0, p.toSchedule.size());
        assertEquals(0, p.toRingNow.size());
    }

    @Test
    public void aScheduledAlarmWhoseSnoozeChangedIsAppliedAgain() throws Exception {
        long now = 1_000_000L;
        Map<String, FeedStore.StoredAlarm> stored = new HashMap<>();
        FeedModel.Feed f = feed(2, alarm("a", now + 60_000));
        FeedModel.Alarm a = f.alarms.get(0);
        // The ring time is the same and the snooze is not, so this is not the alarm the store
        // already has: the feed's version is applied rather than kept.
        stored.put("a", new FeedStore.StoredAlarm("a", a.label, a.atMillis, a.snooze + 5, "scheduled"));
        FeedModel.Plan p = FeedModel.apply(f, 0, stored, now);
        assertEquals(1, p.toSchedule.size());
        assertEquals(a.snooze, p.toSchedule.get(0).snooze);
    }
}
