package com.vanipy.kokok;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AlarmHistoryClearTest {

    private static FeedStore.StoredAlarm rec(String id, String status, long at) {
        return new FeedStore.StoredAlarm(id, "label-" + id, at, 9, status);
    }

    private static Context app() {
        Context c = RuntimeEnvironment.getApplication();
        Shadows.shadowOf((UserManager) c.getSystemService(Context.USER_SERVICE)).setUserUnlocked(true);
        return c;
    }

    @Test
    public void planMovesOnlyTerminalRecords() {
        Map<String, FeedStore.StoredAlarm> stored = new LinkedHashMap<>();
        stored.put("sched", rec("sched", "scheduled", 5_000L));
        stored.put("ring", rec("ring", "fired", 4_000L));
        stored.put("dismissed", rec("dismissed", "dismissed", 3_000L));
        stored.put("missed", rec("missed", "missed", 2_000L));
        stored.put("canceled", rec("canceled", "canceled", 1_000L));

        AlarmHistory.Plan p = AlarmHistory.plan(stored);

        assertEquals(2, p.kept.size());
        assertTrue(p.kept.containsKey("sched"));
        assertTrue(p.kept.containsKey("ring"));
        assertEquals(3, p.cleared.size());
        assertEquals("dismissed", p.cleared.get(0).getId()); // newest first
        assertEquals("canceled", p.cleared.get(2).getId());
    }

    @Test
    public void guardKeepsOnlyIdsAndDropsTheOldestWhenCapped() {
        Set<String> existing = new LinkedHashSet<>();
        existing.add("a");
        List<FeedStore.StoredAlarm> cleared = new ArrayList<>();
        cleared.add(rec("b", "dismissed", 3_000L)); // newest first, as plan() returns them
        cleared.add(rec("c", "dismissed", 2_000L));

        Set<String> capped = AlarmHistory.mergeGuard(existing, cleared, 2);

        assertEquals(2, capped.size());
        assertTrue(capped.contains("b"));
        assertTrue(capped.contains("c"));
        assertFalse(capped.contains("a"));
        for (String id : capped) {
            assertFalse("the guard must hold ids, not records", id.contains("label-"));
        }
    }

    @Test
    public void mergeGuardAcceptsAMissingExistingGuardOrNoNewIds() {
        // A first clear has no earlier guard to merge with, and a clear that moved nothing hands
        // over an empty list. Neither may drop the ids the other side carries.
        List<FeedStore.StoredAlarm> cleared = new ArrayList<>();
        cleared.add(rec("newest", "dismissed", 3000));
        cleared.add(rec("oldest", "dismissed", 1000));

        Set<String> fresh = AlarmHistory.mergeGuard(null, cleared, 10);
        assertEquals(2, fresh.size());
        assertTrue(fresh.contains("newest"));
        assertTrue(fresh.contains("oldest"));

        Set<String> kept = AlarmHistory.mergeGuard(new LinkedHashSet<>(java.util.Arrays.asList("guarded")), null, 10);
        assertEquals(1, kept.size());
        assertTrue(kept.contains("guarded"));
    }

    @Test
    public void clearDeletesTheRecordsAndLeavesOnlyTheIds() {
        Context c = app();
        Map<String, FeedStore.StoredAlarm> stored = new LinkedHashMap<>();
        stored.put("future", rec("future", "scheduled", 9_000_000L));
        stored.put("past", rec("past", "dismissed", 1_000L));
        stored.put("missed", rec("missed", "missed", 500L));
        FeedStore.INSTANCE.saveAlarms(c, stored);

        int cleared = FeedStore.INSTANCE.clearAlarmHistory(c);

        assertEquals(2, cleared);
        // scheduled alarms stay, and history is empty
        assertEquals(1, FeedStore.INSTANCE.alarms(c).size());
        assertTrue(FeedStore.INSTANCE.alarms(c).containsKey("future"));
        int history = 0;
        for (FeedStore.StoredAlarm a : FeedStore.INSTANCE.alarms(c).values()) {
            if (AlarmHistory.isTerminal(a.getStatus())) history++;
        }
        assertEquals(0, history);
        // only the ids survive
        Set<String> guard = FeedStore.INSTANCE.alarmGuard(c);
        assertEquals(2, guard.size());
        assertTrue(guard.contains("past"));
        assertTrue(guard.contains("missed"));
        // and nothing readable about them is left anywhere in storage
        SharedPreferences p = c.getSharedPreferences("feed", Context.MODE_PRIVATE);
        for (String key : p.getAll().keySet()) {
            String value = String.valueOf(p.getAll().get(key));
            assertFalse("cleared label still stored under " + key, value.contains("label-past"));
            assertFalse("cleared label still stored under " + key, value.contains("label-missed"));
        }
        assertFalse("0.5.1 archive key must not be written", p.contains("alarmArchive"));
        assertEquals(0, FeedStore.INSTANCE.clearAlarmHistory(c)); // nothing left to clear
    }

    @Test
    public void republishedClearedAlarmDoesNotRing() throws Exception {
        Context c = app();
        Map<String, FeedStore.StoredAlarm> stored = new LinkedHashMap<>();
        stored.put("gone", rec("gone", "dismissed", 1_000L));
        FeedStore.INSTANCE.saveAlarms(c, stored);
        FeedStore.INSTANCE.clearAlarmHistory(c);

        FeedModel.Feed feed = FeedModel.parse(
                "{\"v\":1,\"rev\":2,\"alarms\":[{\"id\":\"gone\",\"atMillis\":1000}]}");
        FeedModel.Plan p = FeedModel.apply(feed, 1, new HashMap<>(), FeedStore.INSTANCE.alarmGuard(c), 5_000L);

        assertEquals(0, p.toRingNow.size()); // a past alarm would ring here without the guard
        assertEquals(0, p.toSchedule.size());
    }

    @Test
    public void clearTouchesOnlyAlarmsAndTheGuard() {
        Context c = app();
        Map<String, FeedStore.StoredAlarm> stored = new LinkedHashMap<>();
        stored.put("past", rec("past", "dismissed", 1_000L));
        stored.put("future", rec("future", "scheduled", 9_000_000L));
        FeedStore.INSTANCE.saveAlarms(c, stored);
        // Reminders live in the feed document, which a clear never reads or writes.
        SharedPreferences p = c.getSharedPreferences("feed", Context.MODE_PRIVATE);
        p.edit().putString("feedDoc", "{\"v\":1}").putLong("lastAppliedRev", 42L).apply();

        FeedStore.INSTANCE.clearAlarmHistory(c);

        assertEquals("{\"v\":1}", p.getString("feedDoc", null));
        assertEquals(42L, p.getLong("lastAppliedRev", 0L));
        assertTrue(FeedStore.INSTANCE.alarms(c).containsKey("future"));
        assertEquals("scheduled", FeedStore.INSTANCE.alarms(c).get("future").getStatus());
    }
    @Test
    public void planOfNothingKeepsAndClearsNothing() {
        AlarmHistory.Plan p = AlarmHistory.plan(null);
        assertTrue(p.cleared.isEmpty());
        assertTrue(p.kept.isEmpty());
    }
}
