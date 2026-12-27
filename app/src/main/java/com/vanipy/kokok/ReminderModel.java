package com.vanipy.kokok;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Recurring reminders: defined by the feed, fired on-device once a local day.
 * A reminder occurrence is id + local date, the same rule repeating alarms use.
 *
 * Three kinds share that machinery because they are the same object with a different score:
 * - timed: fires at its wall-clock time. "done" ends today's occurrence, "again" re-fires it
 *   after the reminder's snooze minutes.
 * - checkin: no appointment, once a day. The score is the streak - consecutive days done -
 *   and a missed day resets it. Its deadline is the end of the day, not an hour.
 * - quota: accumulate a number inside a window, gaps cost nothing (six stamps in three months).
 *   Its deadline is the window's end, and its score is the count so far.
 * The streak and the count are both read out of the same done dates, so no new state is stored.
 */
public final class ReminderModel {
    private ReminderModel() {}

    public static final String KIND_TIMED = "timed";
    public static final String KIND_CHECKIN = "checkin";
    public static final String KIND_QUOTA = "quota";

    public static final class Reminder {
        public final String id;
        public final String label;
        public final int hour;           // 0-23, phone-local
        public final int minute;         // 0-59
        public final Set<Integer> days;  // ISO weekday 1=Mon..7=Sun; empty = every day
        public final int snoozeMinutes;  // the "again" interval
        public final boolean ring;       // false: heads-up notification; true: full ringer
        public final String kind;        // timed, checkin or quota
        public final int target;         // quota only: the number to collect in the window
        public final String windowEnd;   // quota only: "yyyy-MM-dd", the deadline, phone-local
        public final String windowStart; // quota only: "yyyy-MM-dd", where the count starts
        public final int perDay;         // checkin only: how many completions a day allows
        public final int minGapMinutes;  // checkin only: the cooldown between two of them
        public final List<String> slots; // checkin only: what each completion sits beside

        public Reminder(String id, String label, int hour, int minute,
                        Set<Integer> days, int snoozeMinutes, boolean ring) {
            this(id, label, hour, minute, days, snoozeMinutes, ring, KIND_TIMED, 0, "", "", 1, 0,
                    java.util.Collections.<String>emptyList());
        }

        public Reminder(String id, String label, int hour, int minute,
                        Set<Integer> days, int snoozeMinutes, boolean ring,
                        String kind, int target, String windowEnd, String windowStart) {
            this(id, label, hour, minute, days, snoozeMinutes, ring, kind, target, windowEnd,
                    windowStart, 1, 0, java.util.Collections.<String>emptyList());
        }

        public Reminder(String id, String label, int hour, int minute,
                        Set<Integer> days, int snoozeMinutes, boolean ring,
                        String kind, int target, String windowEnd, String windowStart,
                        int perDay, int minGapMinutes, List<String> slots) {
            this.id = id;
            this.label = label;
            this.hour = hour;
            this.minute = minute;
            this.days = days;
            this.snoozeMinutes = snoozeMinutes;
            this.ring = ring;
            this.kind = kind;
            this.target = target;
            this.windowEnd = windowEnd;
            this.windowStart = windowStart;
            this.perDay = perDay;
            this.minGapMinutes = minGapMinutes;
            this.slots = slots;
        }

        /** True when a check-in allows more than one completion in a day. */
        public boolean isSlotted() {
            return isCheckin() && perDay > 1;
        }

        /** A check-in's score: the run of consecutive days, not a count of them. */
        public boolean isCheckin() {
            return KIND_CHECKIN.equals(kind);
        }

        /** A quota's score: how many of the target were collected inside the window. */
        public boolean isQuota() {
            return KIND_QUOTA.equals(kind);
        }

        public String timeString() {
            return String.format(Locale.US, "%02d:%02d", hour, minute);
        }

        public boolean sameAs(Reminder o) {
            return o != null && id.equals(o.id) && label.equals(o.label)
                    && hour == o.hour && minute == o.minute && days.equals(o.days)
                    && snoozeMinutes == o.snoozeMinutes && ring == o.ring
                    && kind.equals(o.kind) && target == o.target && windowEnd.equals(o.windowEnd)
                    && windowStart.equals(o.windowStart) && perDay == o.perDay
                    && minGapMinutes == o.minGapMinutes && slots.equals(o.slots);
        }
    }

    /** Per-reminder mutable on-device state. */
    public static final class State {
        public final Set<String> doneDates = new HashSet<>(); // yyyy-MM-dd, phone-local
        // a check-in may be done more than once a day, so the day keeps a count and the
        // instant of the last completion (the cooldown runs from it)
        public final java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        public final java.util.Map<String, Long> lastMillis = new java.util.HashMap<>();
        public String awaitingDate = "";   // occurrence posted, waiting for the user
        public long snoozeUntilMillis = 0; // pending "again" fire for awaitingDate

        /** Completions recorded on a date. A date in doneDates without a count means one. */
        public int countOn(String date) {
            Integer n = counts.get(date);
            if (n != null) return n;
            return doneDates.contains(date) ? 1 : 0;
        }
    }

    /** Parses one feed reminder; any invalid field rejects the whole feed. */
    public static Reminder parseReminder(JSONObject o) throws JSONException {
        String id = o.getString("id");
        if (id.isEmpty() || id.indexOf('@') >= 0) throw new JSONException("bad reminder id");
        String kind = o.optString("kind", KIND_TIMED);
        // fail closed: a kind this build does not know is refused, never quietly read as timed,
        // because a typo in the feed would otherwise turn a check-in into an alarm
        if (!KIND_TIMED.equals(kind) && !KIND_CHECKIN.equals(kind) && !KIND_QUOTA.equals(kind)) {
            throw new JSONException("bad reminder kind");
        }
        // a check-in and a quota have no appointment. They still arrive once a day, and the feed
        // may say when; "time" is that delivery hour for every kind and is never shown as a time.
        String time = o.has("time") ? o.getString("time") : "08:00";
        if (!time.matches("([01]\\d|2[0-3]):[0-5]\\d")) {
            throw new JSONException("bad reminder time");
        }
        int hour = Integer.parseInt(time.substring(0, 2));
        int minute = Integer.parseInt(time.substring(3, 5));
        int target = 0;
        String windowEnd = "";
        String windowStart = "";
        int perDay = 1;
        int minGap = 0;
        List<String> slots = new ArrayList<>();
        if (KIND_QUOTA.equals(kind)) {
            target = o.getInt("target");
            if (target < 1) throw new JSONException("bad reminder target");
            windowStart = o.getString("window_start");
            windowEnd = o.getString("window_end");
            if (!windowStart.matches("\\d{4}-\\d{2}-\\d{2}")
                    || !windowEnd.matches("\\d{4}-\\d{2}-\\d{2}")
                    || windowStart.compareTo(windowEnd) > 0) {
                throw new JSONException("bad reminder window");
            }
        }
        Set<Integer> days = new HashSet<>();
        JSONArray d = o.optJSONArray("days");
        if (d != null) {
            for (int i = 0; i < d.length(); i++) {
                int day = d.getInt(i);
                if (day < 1 || day > 7) throw new JSONException("bad reminder day");
                days.add(day);
            }
        }
        if (KIND_CHECKIN.equals(kind)) {
            perDay = o.optInt("per_day", 1);
            if (perDay < 1 || perDay > 24) throw new JSONException("bad reminder per_day");
            minGap = o.optInt("min_gap_minutes", 0);
            if (minGap < 0 || minGap > 24 * 60) throw new JSONException("bad reminder gap");
            JSONArray sl = o.optJSONArray("slots");
            if (sl != null) {
                if (sl.length() > perDay) throw new JSONException("more slots than per_day");
                for (int i = 0; i < sl.length(); i++) slots.add(sl.getString(i));
            }
        }
        int snooze = o.optInt("snooze", 60);
        if (snooze < 1 || snooze > 24 * 60) throw new JSONException("bad reminder snooze");
        return new Reminder(id, o.optString("label", ""), hour, minute, days,
                snooze, o.optBoolean("ring", false), kind, target, windowEnd, windowStart,
                perDay, minGap, slots);
    }

    public static JSONObject toJson(Reminder r) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", r.id);
        o.put("label", r.label);
        o.put("time", r.timeString());
        JSONArray d = new JSONArray();
        for (int day : r.days) d.put(day);
        o.put("days", d);
        o.put("snooze", r.snoozeMinutes);
        o.put("ring", r.ring);
        o.put("kind", r.kind);
        if (r.isCheckin() && (r.perDay > 1 || r.minGapMinutes > 0 || !r.slots.isEmpty())) {
            o.put("per_day", r.perDay);
            o.put("min_gap_minutes", r.minGapMinutes);
            JSONArray sl = new JSONArray();
            for (String name : r.slots) sl.put(name);
            o.put("slots", sl);
        }
        if (r.isQuota()) {
            o.put("target", r.target);
            o.put("window_start", r.windowStart);
            o.put("window_end", r.windowEnd);
        }
        return o;
    }

    /**
     * The check-in's score: how many days in a row are done, counting back from today. A day not
     * done yet leaves yesterday's run standing, because the day is not over; a missed day ends it.
     */
    public static int streak(Set<String> doneDates, long nowMillis, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(nowMillis);
        if (!doneDates.contains(dateString(c))) {
            c.add(Calendar.DAY_OF_YEAR, -1);
            if (!doneDates.contains(dateString(c))) return 0;
        }
        int run = 0;
        while (doneDates.contains(dateString(c))) {
            run++;
            c.add(Calendar.DAY_OF_YEAR, -1);
        }
        return run;
    }

    /**
     * When the next completion of a check-in becomes available, or 0 when it is available now.
     * A day that has used its completions is done until tomorrow, which reads as the end of
     * the day: the cooldown can never make a slot available after the day it belongs to.
     */
    public static long nextAvailableMillis(Reminder def, State state, long nowMillis, TimeZone tz) {
        String today = dateString(nowMillis, tz);
        if (state.countOn(today) >= def.perDay) return endOfDay(nowMillis, tz);
        Long last = state.lastMillis.get(today);
        if (last == null) return 0;
        long next = last + def.minGapMinutes * 60_000L;
        return next > nowMillis ? next : 0;
    }

    /** The slot a check-in is on now, or "" when it has none named. */
    public static String slotName(Reminder def, State state, long nowMillis, TimeZone tz) {
        if (def.slots.isEmpty()) return "";
        int done = state.countOn(dateString(nowMillis, tz));
        return done < def.slots.size() ? def.slots.get(done) : "";
    }

    /** The instant a day ends in the phone's zone: the check-in's deadline. */
    public static long endOfDay(long nowMillis, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(nowMillis);
        c.set(Calendar.HOUR_OF_DAY, 23);
        c.set(Calendar.MINUTE, 59);
        c.set(Calendar.SECOND, 59);
        c.set(Calendar.MILLISECOND, 999);
        return c.getTimeInMillis();
    }

    /** The instant a "yyyy-MM-dd" window closes in the phone's zone: the quota's deadline. */
    public static long endOfDate(String date, TimeZone tz) {
        String[] p = date.split("-");
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.clear();
        c.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]), 23, 59, 59);
        c.set(Calendar.MILLISECOND, 999);
        return c.getTimeInMillis();
    }

    /** The quota's score: how many days were collected inside the window, both ends included. */
    public static int quotaCount(Set<String> doneDates, String windowStart, String windowEnd) {
        int n = 0;
        for (String d : doneDates) {
            if (d.compareTo(windowStart) >= 0 && d.compareTo(windowEnd) <= 0) n++;
        }
        return n;
    }

    public static String dateString(long millis, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(millis);
        return dateString(c);
    }

    private static String dateString(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /**
     * The next instant this reminder should fire, or -1 for none.
     * - recurrence by phone-local wall clock and optional weekday filter
     * - a done date never fires again
     * - an occurrence awaiting the user does not re-fire, except at its
     *   pending "again" time
     * - today's occurrence found late fires immediately, however late;
     *   occurrences from past days are skipped
     */
    public static long nextFireMillis(Reminder def, State state, long nowMillis, TimeZone tz) {
        Calendar cal = Calendar.getInstance(tz, Locale.US);
        for (int offset = 0; offset <= 8; offset++) {
            cal.setTimeInMillis(nowMillis);
            cal.add(Calendar.DAY_OF_YEAR, offset);
            String date = dateString(cal);
            int dow = cal.get(Calendar.DAY_OF_WEEK);
            int iso = dow == Calendar.SUNDAY ? 7 : dow - 1;
            if (!def.days.isEmpty() && !def.days.contains(iso)) continue;
            if (state.doneDates.contains(date)) continue;
            int year = cal.get(Calendar.YEAR);
            int month = cal.get(Calendar.MONTH);
            int dom = cal.get(Calendar.DAY_OF_MONTH);
            cal.set(year, month, dom, def.hour, def.minute, 0);
            cal.set(Calendar.MILLISECOND, 0);
            long candidate = cal.getTimeInMillis();
            if (offset == 0) {
                if (date.equals(state.awaitingDate)) {
                    if (state.snoozeUntilMillis > nowMillis) return state.snoozeUntilMillis;
                    continue; // notification/ring already posted; waiting for the user
                }
                if (candidate > nowMillis) return candidate;
                return nowMillis + 1_000; // late today: fire immediately
            }
            // An offset of a day or more puts the candidate on a later calendar day, so it is
            // always after now whatever the reminder's hour: the guard that used to sit here
            // could never be false.
            return candidate;
        }
        return -1;
    }
}
