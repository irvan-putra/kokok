package com.vanipy.kokok;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Feed document model + fail-closed application semantics. */
public final class FeedModel {
    private FeedModel() {}

    public static final class Alarm {
        public final String id;
        public final String label;
        public final long atMillis;
        public final int snooze;

        public Alarm(String id, String label, long atMillis, int snooze) {
            this.id = id;
            this.label = label;
            this.atMillis = atMillis;
            this.snooze = snooze;
        }
    }

    public static final class Feed {
        public int rev;
        public final List<Alarm> alarms = new ArrayList<>();
        public final List<ReminderModel.Reminder> reminders = new ArrayList<>();
    }

    public static Feed parse(String json) throws org.json.JSONException {
        JSONObject doc = new JSONObject(json);
        if (doc.getInt("v") != FeedFormat.FEED_VERSION) {
            throw new org.json.JSONException("unsupported feed version");
        }
        Feed f = new Feed();
        f.rev = doc.getInt("rev");
        JSONArray arr = doc.optJSONArray("alarms");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.getJSONObject(i);
                f.alarms.add(new Alarm(
                        a.getString("id"),
                        a.optString("label", ""),
                        a.getLong("atMillis"),
                        a.optInt("snooze", 9)));
            }
        }
        // optional; older app versions simply never see this field
        JSONArray rem = doc.optJSONArray("reminders");
        if (rem != null) {
            for (int i = 0; i < rem.length(); i++) {
                f.reminders.add(ReminderModel.parseReminder(rem.getJSONObject(i)));
            }
        }
        return f;
    }

    /** What applying a feed would change. */
    public static final class Plan {
        public final List<Alarm> toSchedule = new ArrayList<>();
        public final List<Alarm> toRingNow = new ArrayList<>();
        public final List<String> toCancel = new ArrayList<>();
    }

    /**
     * Fail-closed semantics:
     * - rev must be strictly greater than lastAppliedRev (replay/rollback rejected)
     * - an alarm absent from the feed is canceled (unless locally created)
     * - an alarm already fired/missed/dismissed never rings again
     * - an included locally snoozed alarm keeps its next ring and OS schedule
     * - an included identical scheduled alarm is not needlessly rescheduled
     * - a past-due new or changed alarm rings immediately no matter how late
     */
    public static Plan apply(Feed feed, long lastAppliedRev, Map<String, FeedStore.StoredAlarm> stored, long nowMillis) {
        return apply(feed, lastAppliedRev, stored, java.util.Collections.<String>emptySet(), nowMillis);
    }

    /**
     * As above, with the ids of cleared alarm history. A cleared id stays
     * terminal forever: the record is gone from the list, so the tombstone is
     * what stops a feed that still lists it from ringing it again.
     */
    public static Plan apply(Feed feed, long lastAppliedRev, Map<String, FeedStore.StoredAlarm> stored,
                             java.util.Set<String> tombstoned, long nowMillis) {
        if (feed.rev <= lastAppliedRev) {
            throw new IllegalStateException("stale or replayed feed rev " + feed.rev + " <= " + lastAppliedRev);
        }
        Plan p = new Plan();
        for (Alarm a : feed.alarms) {
            if (tombstoned != null && tombstoned.contains(a.id)) continue; // cleared history never rings again
            FeedStore.StoredAlarm prev = stored.get(a.id);
            if (prev != null && ("fired".equals(prev.getStatus()) || "missed".equals(prev.getStatus()) || "dismissed".equals(prev.getStatus()))) {
                continue; // terminal state, never re-ring
            }
            if (prev != null && "scheduled".equals(prev.getStatus())) {
                if (prev.getSnoozed()) continue; // local snooze wins for this ID
                if (prev.getAtMillis() == a.atMillis && prev.getSnooze() == a.snooze
                        && prev.getLabel().equals(a.label)) continue; // no OS/store change
            }
            if (a.atMillis > nowMillis) {
                p.toSchedule.add(a);
            } else {
                p.toRingNow.add(a); // late alarms ring, however late
            }
        }
        java.util.Set<String> inFeed = new java.util.HashSet<>();
        for (Alarm a : feed.alarms) inFeed.add(a.id);
        for (Map.Entry<String, FeedStore.StoredAlarm> e : stored.entrySet()) {
            if (!e.getValue().getLocal() && !inFeed.contains(e.getKey())
                    && "scheduled".equals(e.getValue().getStatus())) {
                p.toCancel.add(e.getKey());
            }
        }
        return p;
    }
}
