package com.vanipy.kokok;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Alarm history cleanup: which stored alarms count as history, and how a clear
 * moves them into a capped archive without losing the replay guard.
 *
 * A terminal record (dismissed, canceled, missed) is the app's proof that an
 * alarm already ran. Deleting it outright would let a later feed that still
 * lists the same id ring it again, so a clear also records a tombstone for
 * every cleared id, and FeedModel.apply treats those ids as terminal.
 *
 * Nothing here deletes a record: cleared records are archived, and the archive
 * can be put back in the alarm list.
 */
public final class AlarmHistory {
    private AlarmHistory() {}

    /** The archive keeps the newest cleared records; older ones fall off the end. */
    public static final int MAX_ARCHIVE = 200;
    /** Tombstones are tiny (id -> time) and only exist to stop a cleared alarm ringing again. */
    public static final int MAX_TOMBSTONES = 500;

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

    /** Cleared records first, then what was already archived, newest first, no duplicate ids. */
    public static List<FeedStore.StoredAlarm> mergeArchive(List<FeedStore.StoredAlarm> existing,
                                                          List<FeedStore.StoredAlarm> cleared,
                                                          int cap) {
        List<FeedStore.StoredAlarm> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (cleared != null) {
            for (FeedStore.StoredAlarm a : cleared) if (seen.add(a.getId())) out.add(a);
        }
        if (existing != null) {
            for (FeedStore.StoredAlarm a : existing) if (seen.add(a.getId())) out.add(a);
        }
        return out.size() > cap ? new ArrayList<>(out.subList(0, cap)) : out;
    }

    /** One tombstone per cleared id, keeping the newest entries when the cap is reached. */
    public static Map<String, Long> mergeTombstones(Map<String, Long> existing,
                                                    List<FeedStore.StoredAlarm> cleared,
                                                    int cap) {
        Map<String, Long> all = new LinkedHashMap<>();
        if (existing != null) all.putAll(existing);
        if (cleared != null) {
            for (FeedStore.StoredAlarm a : cleared) all.put(a.getId(), a.getAtMillis());
        }
        if (all.size() <= cap) return all;
        List<Map.Entry<String, Long>> entries = new ArrayList<>(all.entrySet());
        entries.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        Map<String, Long> trimmed = new LinkedHashMap<>();
        for (int i = 0; i < cap && i < entries.size(); i++) {
            trimmed.put(entries.get(i).getKey(), entries.get(i).getValue());
        }
        return trimmed;
    }

    /** Records to put back into the alarm list when the archive is restored. */
    public static Map<String, FeedStore.StoredAlarm> restored(List<FeedStore.StoredAlarm> archive) {
        Map<String, FeedStore.StoredAlarm> out = new LinkedHashMap<>();
        if (archive != null) {
            for (FeedStore.StoredAlarm a : archive) out.put(a.getId(), a);
        }
        return out;
    }
}
