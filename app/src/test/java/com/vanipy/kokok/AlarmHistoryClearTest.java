package com.vanipy.kokok;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.UserManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
    public void archiveKeepsNewestAndDropsDuplicates() {
        List<FeedStore.StoredAlarm> existing = new ArrayList<>();
        existing.add(rec("old1", "dismissed", 1_000L));
        existing.add(rec("old2", "dismissed", 2_000L));
        List<FeedStore.StoredAlarm> cleared = new ArrayList<>();
        cleared.add(rec("new1", "missed", 9_000L));
        cleared.add(rec("old1", "dismissed", 1_000L)); // already archived

        List<FeedStore.StoredAlarm> merged = AlarmHistory.mergeArchive(existing, cleared, 3);

        assertEquals(3, merged.size());
        assertEquals("new1", merged.get(0).getId());
        assertEquals("old1", merged.get(1).getId());
        assertEquals("old2", merged.get(2).getId());
        assertEquals(2, AlarmHistory.mergeArchive(existing, cleared, 2).size());
    }

    @Test
    public void tombstonesKeepNewestWhenCapped() {
        Map<String, Long> existing = new HashMap<>();
        existing.put("a", 1_000L);
        List<FeedStore.StoredAlarm> cleared = new ArrayList<>();
        cleared.add(rec("b", "dismissed", 3_000L));
        cleared.add(rec("c", "dismissed", 2_000L));

        Map<String, Long> capped = AlarmHistory.mergeTombstones(existing, cleared, 2);

        assertEquals(2, capped.size());
        assertTrue(capped.containsKey("b"));
        assertTrue(capped.containsKey("c"));
        assertFalse(capped.containsKey("a"));
    }

    @Test
    public void clearedAlarmNeverRingsAgain() throws Exception {
        FeedModel.Feed feed = FeedModel.parse(
                "{\"v\":1,\"rev\":2,\"alarms\":[{\"id\":\"gone\",\"atMillis\":1000}]}");
        Set<String> tombstones = new HashSet<>();
        tombstones.add("gone");

        FeedModel.Plan p = FeedModel.apply(feed, 1, new HashMap<>(), tombstones, 5_000L);

        assertEquals(0, p.toRingNow.size()); // late alarms ring, but a cleared one never does
        assertEquals(0, p.toSchedule.size());
    }

    @Test
    public void clearArchivesHistoryAndKeepsScheduledAlarms() {
        Context c = app();
        Map<String, FeedStore.StoredAlarm> stored = new LinkedHashMap<>();
        stored.put("future", rec("future", "scheduled", 9_000_000L));
        stored.put("past", rec("past", "dismissed", 1_000L));
        FeedStore.INSTANCE.saveAlarms(c, stored);

        int cleared = FeedStore.INSTANCE.clearAlarmHistory(c);

        assertEquals(1, cleared);
        assertEquals(1, FeedStore.INSTANCE.alarms(c).size());
        assertTrue(FeedStore.INSTANCE.alarms(c).containsKey("future"));
        assertEquals(1, FeedStore.INSTANCE.alarmArchive(c).size());
        assertEquals("past", FeedStore.INSTANCE.alarmArchive(c).get(0).getId());
        assertTrue(FeedStore.INSTANCE.alarmTombstones(c).containsKey("past"));
        assertEquals(0, FeedStore.INSTANCE.clearAlarmHistory(c)); // nothing left to clear
    }

    @Test
    public void restorePutsArchivedRecordsBackAndKeepsTombstones() {
        Context c = app();
        Map<String, FeedStore.StoredAlarm> stored = new LinkedHashMap<>();
        stored.put("past", rec("past", "missed", 1_000L));
        FeedStore.INSTANCE.saveAlarms(c, stored);
        FeedStore.INSTANCE.clearAlarmHistory(c);

        int restored = FeedStore.INSTANCE.restoreAlarmArchive(c);

        assertEquals(1, restored);
        assertTrue(FeedStore.INSTANCE.alarms(c).containsKey("past"));
        assertEquals(0, FeedStore.INSTANCE.alarmArchive(c).size());
        assertTrue(FeedStore.INSTANCE.alarmTombstones(c).containsKey("past"));
    }
}
