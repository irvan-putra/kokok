package com.vanipy.kokok;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Pure sound-level math for the optional night noise feature. It only ever sees
 *  one short buffer at a time and returns numbers; it never stores or returns audio. */
public final class NightNoiseModel {
    private NightNoiseModel() {}

    public static final double FLOOR_DB = -90.0;
    /** A minute counts as louder when its average is this far above the night's median minute. */
    public static final double LOUD_MARGIN_DB = 10.0;

    /** Level of one PCM16 buffer in dB relative to full scale (0 is the loudest the
     *  phone can record). This is a phone microphone level, not calibrated dB SPL. */
    public static double dbfs(short[] buf, int n) {
        if (n <= 0) return FLOOR_DB;
        double sum = 0;
        for (int i = 0; i < n; i++) { double s = buf[i] / 32768.0; sum += s * s; }
        double rms = Math.sqrt(sum / n);
        if (rms <= 0) return FLOOR_DB;
        return Math.max(FLOOR_DB, 20.0 * Math.log10(rms));
    }

    public static final class Minute {
        public final long minute; // epoch minutes
        public final double avgDb;
        public final double maxDb;
        public Minute(long minute, double avgDb, double maxDb) { this.minute = minute; this.avgDb = avgDb; this.maxDb = maxDb; }
    }

    /** Folds buffer levels into one-minute averages (energy mean) and peaks. */
    public static final class Aggregator {
        private long minute = Long.MIN_VALUE;
        private double power;
        private int count;
        private double max = FLOOR_DB;

        /** Returns the finished previous minute when this level starts a new one, else null. */
        public Minute add(long timeMillis, double db) {
            long m = Math.floorDiv(timeMillis, 60000L);
            Minute done = null;
            if (minute != Long.MIN_VALUE && m != minute) done = flush();
            minute = m;
            power += Math.pow(10.0, db / 10.0);
            count++;
            if (db > max) max = db;
            return done;
        }

        public Minute flush() {
            if (count == 0) return null;
            double avg = Math.max(FLOOR_DB, 10.0 * Math.log10(power / count));
            Minute out = new Minute(minute, avg, max);
            minute = Long.MIN_VALUE; power = 0; count = 0; max = FLOOR_DB;
            return out;
        }
    }

    public static final class Stats {
        public final int minutes;
        public final double medianDb;
        public final int louderPeriods;
        public final int louderMinutes;
        public final double loudestDb;
        Stats(int minutes, double medianDb, int louderPeriods, int louderMinutes, double loudestDb) {
            this.minutes = minutes; this.medianDb = medianDb; this.louderPeriods = louderPeriods;
            this.louderMinutes = louderMinutes; this.loudestDb = loudestDb;
        }
    }

    /** Median minute level as the quiet baseline, then runs of consecutive louder minutes. */
    public static Stats summarize(List<Minute> minutes) {
        int n = minutes.size();
        if (n == 0) return new Stats(0, FLOOR_DB, 0, 0, FLOOR_DB);
        double[] avg = new double[n];
        double loudest = FLOOR_DB;
        for (int i = 0; i < n; i++) { avg[i] = minutes.get(i).avgDb; loudest = Math.max(loudest, minutes.get(i).maxDb); }
        double[] sorted = avg.clone();
        Arrays.sort(sorted);
        double median = n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
        List<Minute> ordered = new ArrayList<>(minutes);
        ordered.sort((a, b) -> Long.compare(a.minute, b.minute));
        int periods = 0, louder = 0;
        long prev = Long.MIN_VALUE;
        boolean inRun = false;
        for (Minute m : ordered) {
            boolean loud = m.avgDb >= median + LOUD_MARGIN_DB;
            if (loud) {
                louder++;
                // A loud minute starts a new period when the minute before it was quiet, or when
                // it does not follow that minute. The two operands are a local flag and a read of
                // a final field, so testing them one after the other is the same thing as the
                // compound condition was, with each comparison on a line of its own.
                if (!inRun) {
                    periods++;
                } else if (m.minute != prev + 1) {
                    periods++;
                }
                inRun = true;
                prev = m.minute;
            } else inRun = false;
        }
        return new Stats(n, median, periods, louder, loudest);
    }

    // ---- optional experimental snoring estimate (YAMNet class 38) ----
    public static final int SNORE_CLASS = 38;
    public static final int WINDOW = 15600;      // 0.975 s at 16 kHz, YAMNet input
    public static final int HOP = 7800;          // classify about every 0.5 s
    public static final double SNORE_SCORE = 0.3; // window counts as snoring-like at or above this
    public static final double SNORE_MINUTE_FRACTION = 0.25; // minute is snoring-like if this share of windows is

    /** Sliding 0.975 s window over the incoming buffers. Holds audio only in memory
     *  and zeroes it on wipe(). */
    public static final class SnoreWindower {
        private final float[] ring = new float[WINDOW];
        private int pos = 0;
        private long total = 0;
        private int sinceLast = 0;

        public void push(short[] buf, int n) {
            for (int i = 0; i < n; i++) {
                ring[pos] = buf[i] / 32768f;
                pos = (pos + 1) % WINDOW;
            }
            total += n;
            sinceLast += n;
        }

        /** Copies the newest window (oldest first) into out and returns true when a new window is due. */
        public boolean next(float[] out) {
            if (total < WINDOW || sinceLast < HOP) return false;
            for (int i = 0; i < WINDOW; i++) out[i] = ring[(pos + i) % WINDOW];
            sinceLast -= HOP;
            return true;
        }

        public void wipe() { Arrays.fill(ring, 0f); pos = 0; total = 0; sinceLast = 0; }
    }

    public static final class SnoreMinute {
        public final long minute;
        public final double fraction; // share of windows at or above SNORE_SCORE
        public final double peak;
        public SnoreMinute(long minute, double fraction, double peak) { this.minute = minute; this.fraction = fraction; this.peak = peak; }
        public boolean snoringLike() { return fraction >= SNORE_MINUTE_FRACTION; }
    }

    public static final class SnoreAggregator {
        private long minute = Long.MIN_VALUE;
        private int count, hits;
        private double peak;

        public SnoreMinute add(long timeMillis, double score) {
            long m = Math.floorDiv(timeMillis, 60000L);
            SnoreMinute done = null;
            if (minute != Long.MIN_VALUE && m != minute) done = flush();
            minute = m;
            count++;
            if (score >= SNORE_SCORE) hits++;
            if (score > peak) peak = score;
            return done;
        }

        public SnoreMinute flush() {
            if (count == 0) return null;
            SnoreMinute out = new SnoreMinute(minute, hits / (double) count, peak);
            minute = Long.MIN_VALUE; count = 0; hits = 0; peak = 0;
            return out;
        }
    }

    public static final class SnoreStats {
        public final int minutes, snoringMinutes, periods;
        SnoreStats(int minutes, int snoringMinutes, int periods) { this.minutes = minutes; this.snoringMinutes = snoringMinutes; this.periods = periods; }
    }

    public static SnoreStats summarizeSnore(List<SnoreMinute> list) {
        List<SnoreMinute> ordered = new ArrayList<>(list);
        ordered.sort((a, b) -> Long.compare(a.minute, b.minute));
        int snoring = 0, periods = 0;
        long prev = Long.MIN_VALUE;
        boolean inRun = false;
        for (SnoreMinute m : ordered) {
            if (m.snoringLike()) {
                snoring++;
                if (!inRun || m.minute != prev + 1) periods++;
                inRun = true; prev = m.minute;
            } else inRun = false;
        }
        return new SnoreStats(list.size(), snoring, periods);
    }
}
