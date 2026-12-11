package com.vanipy.kokok;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Alarm history cleanup: which stored alarms count as history, and what a clear
 * leaves behind.
 *
 * A terminal record (dismissed, canceled, missed) is the app's proof that an
 * alarm already ran. A clear deletes those records for good, so the only thing
 * kept is the id, in a capped guard list, and FeedModel.apply treats a guarded
 * id as terminal. The guard holds ids and nothing else: no label, no time, no
 * record, and it is never shown in the app.
 */
public final class AlarmHistory {
    private AlarmHistory() {}

    /** The guard keeps the newest cleared ids; older ones fall off the end. */
    public static final int MAX_GUARD = 500;

    public static boolean isTerminal(String status) {
        return "dismissed".equals(status) || "canceled".equals(status) || "missed".equals(status);
    }

    public static final class Plan {
        public final Map<String, FeedStore.StoredAlarm> kept = new LinkedHashMap<>();
        public final List<FeedStore.StoredAlarm> cleared = new ArrayList<>();
    }

    /**
     * Splits stored alarms into what stays and what is history. "fired" stays:
     * it can still be ringing, and only becomes terminal when it ends.
     */
    public static Plan plan(Map<String, FeedStore.StoredAlarm> stored) {
        Plan p = new Plan();
        if (stored == null) return p;
        for (Map.Entry<String, FeedStore.StoredAlarm> e : stored.entrySet()) {
            if (isTerminal(e.getValue().getStatus())) p.cleared.add(e.getValue());
            else p.kept.put(e.getKey(), e.getValue());
        }
        p.cleared.sort((a, b) -> Long.compare(b.getAtMillis(), a.getAtMillis()));
        return p;
    }

    /**
     * Ids only: what was already guarded, then the ids cleared now, with the
     * oldest dropped first when the cap is reached. Nothing but ids is stored.
     */
    public static Set<String> mergeGuard(Set<String> existing,
                                         List<FeedStore.StoredAlarm> cleared,
                                         int cap) {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        if (existing != null) all.addAll(existing);
        if (cleared != null) {
            // plan() returns newest first; append oldest first so the trim keeps the newest.
            for (int i = cleared.size() - 1; i >= 0; i--) all.add(cleared.get(i).getId());
        }
        if (all.size() <= cap) return all;
        List<String> ids = new ArrayList<>(all);
        return new LinkedHashSet<>(ids.subList(ids.size() - cap, ids.size()));
    }
}
