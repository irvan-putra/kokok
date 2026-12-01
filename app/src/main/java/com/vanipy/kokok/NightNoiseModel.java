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
                if (!inRun || m.minute != prev + 1) periods++;
                inRun = true;
                prev = m.minute;
            } else inRun = false;
        }
        return new Stats(n, median, periods, louder, loudest);
    }
}
