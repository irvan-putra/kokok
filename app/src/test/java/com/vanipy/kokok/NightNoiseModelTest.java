package com.vanipy.kokok;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class NightNoiseModelTest {
    @Test public void silenceIsFloorAndFullScaleIsZero() {
        assertEquals(NightNoiseModel.FLOOR_DB, NightNoiseModel.dbfs(new short[100], 100), 0.0001);
        short[] loud = new short[100];
        for (int i = 0; i < loud.length; i++) loud[i] = (i % 2 == 0) ? Short.MAX_VALUE : Short.MIN_VALUE;
        assertEquals(0.0, NightNoiseModel.dbfs(loud, 100), 0.01);
        assertEquals(NightNoiseModel.FLOOR_DB, NightNoiseModel.dbfs(loud, 0), 0.0001);
    }

    @Test public void halfAmplitudeIsAboutMinusSix() {
        short[] half = new short[64];
        for (int i = 0; i < half.length; i++) half[i] = (i % 2 == 0) ? (short) 16384 : (short) -16384;
        assertEquals(-6.02, NightNoiseModel.dbfs(half, 64), 0.05);
    }

    @Test public void aggregatorEmitsOneMinuteAtATime() {
        NightNoiseModel.Aggregator a = new NightNoiseModel.Aggregator();
        long t = 60000L * 1000;
        assertNull(a.add(t, -40));
        assertNull(a.add(t + 30000, -20));
        NightNoiseModel.Minute m = a.add(t + 60000, -50);
        assertNotNull(m);
        assertEquals(1000, m.minute);
        assertEquals(-20.0, m.maxDb, 0.0001);
        // energy mean of -40 and -20 dB is about -23 dB, closer to the louder one
        assertEquals(-23.0, m.avgDb, 0.1);
        NightNoiseModel.Minute last = a.flush();
        assertEquals(1001, last.minute);
        assertNull(a.flush());
    }

    @Test public void louderPeriodsCountRunsAgainstMedianBaseline() {
        List<NightNoiseModel.Minute> l = new ArrayList<>();
        for (int i = 0; i < 20; i++) l.add(new NightNoiseModel.Minute(i, -60, -55));
        l.set(5, new NightNoiseModel.Minute(5, -40, -30));
        l.set(6, new NightNoiseModel.Minute(6, -45, -35));
        l.set(12, new NightNoiseModel.Minute(12, -42, -20));
        NightNoiseModel.Stats s = NightNoiseModel.summarize(l);
        assertEquals(20, s.minutes);
        assertEquals(-60.0, s.medianDb, 0.0001);
        assertEquals(2, s.louderPeriods);
        assertEquals(3, s.louderMinutes);
        assertEquals(-20.0, s.loudestDb, 0.0001);
    }

    @Test public void aMissingMinuteEndsTheRunAndTheNextLoudMinuteStartsAnother() {
        // The aggregator leaves a minute out when there was no audio to measure. Two loud minutes
        // either side of the hole are not consecutive, so the run breaks even though both of them
        // are loud and no quiet minute was recorded between them.
        List<NightNoiseModel.Minute> l = new ArrayList<>();
        for (int i = 0; i < 6; i++) l.add(new NightNoiseModel.Minute(i, -60, -55));
        l.add(new NightNoiseModel.Minute(6, -40, -30));
        l.add(new NightNoiseModel.Minute(9, -41, -28));
        for (int i = 10; i < 20; i++) l.add(new NightNoiseModel.Minute(i, -60, -55));
        NightNoiseModel.Stats s = NightNoiseModel.summarize(l);
        assertEquals(2, s.louderPeriods);
        assertEquals(2, s.louderMinutes);
    }

    @Test public void aNightThatIsLoudThroughoutHasNoLoudPeriods() {
        // Loudness is measured against the night's own median, so a night that is uniformly loud
        // has nothing standing out from it and no period is counted.
        List<NightNoiseModel.Minute> l = new ArrayList<>();
        for (int i = 0; i < 20; i++) l.add(new NightNoiseModel.Minute(i, -30, -25));
        NightNoiseModel.Stats s = NightNoiseModel.summarize(l);
        assertEquals(0, s.louderPeriods);
        assertEquals(0, s.louderMinutes);
    }

    @Test public void oneQuietMinuteEndsThePeriodAndTheNextLoudOneStartsAnother() {
        List<NightNoiseModel.Minute> l = new ArrayList<>();
        for (int i = 0; i < 20; i++) l.add(new NightNoiseModel.Minute(i, -60, -55));
        l.set(5, new NightNoiseModel.Minute(5, -40, -30));
        l.set(7, new NightNoiseModel.Minute(7, -41, -28));
        NightNoiseModel.Stats s = NightNoiseModel.summarize(l);
        assertEquals(2, s.louderPeriods);
        assertEquals(2, s.louderMinutes);
    }

    @Test public void aGapInsideALoudRunStartsAnotherPeriod() {
        // Loud at minutes 5, 6 and 9: the first two are one run, and 9 is far enough from 6 that
        // it counts as its own period even though the minutes before it were loud too.
        List<NightNoiseModel.Minute> l = new ArrayList<>();
        for (int i = 0; i < 20; i++) l.add(new NightNoiseModel.Minute(i, -60, -55));
        l.set(5, new NightNoiseModel.Minute(5, -40, -30));
        l.set(6, new NightNoiseModel.Minute(6, -45, -35));
        l.set(9, new NightNoiseModel.Minute(9, -42, -25));
        NightNoiseModel.Stats s = NightNoiseModel.summarize(l);
        assertEquals(2, s.louderPeriods);
        assertEquals(3, s.louderMinutes);
    }

    @Test public void emptyNightHasNoPeriods() {
        NightNoiseModel.Stats s = NightNoiseModel.summarize(new ArrayList<NightNoiseModel.Minute>());
        assertEquals(0, s.minutes);
        assertEquals(0, s.louderPeriods);
    }

    @Test public void windowerNeedsAFullWindowThenEveryHop() {
        NightNoiseModel.SnoreWindower w = new NightNoiseModel.SnoreWindower();
        float[] out = new float[NightNoiseModel.WINDOW];
        short[] chunk = new short[8000];
        java.util.Arrays.fill(chunk, (short) 16384);
        w.push(chunk, 8000);
        assertFalse(w.next(out));                 // 8000 < 15600
        w.push(chunk, 8000);
        assertTrue(w.next(out));                  // 16000 samples, first window
        assertEquals(0.5f, out[0], 0.0001f);
        assertEquals(0.5f, out[NightNoiseModel.WINDOW - 1], 0.0001f);
        assertTrue(w.next(out));                  // 16000 - 7800 = 8200 still covers one more hop
        assertFalse(w.next(out));                 // 400 left, hop not reached
        w.push(chunk, 8000);
        assertTrue(w.next(out));                  // 8400
        w.wipe();
        assertFalse(w.next(out));
    }

    @Test public void windowKeepsOldestFirstOrder() {
        NightNoiseModel.SnoreWindower w = new NightNoiseModel.SnoreWindower();
        short[] a = new short[NightNoiseModel.WINDOW];
        for (int i = 0; i < a.length; i++) a[i] = (short) (i % 100);
        w.push(a, a.length);
        float[] out = new float[NightNoiseModel.WINDOW];
        assertTrue(w.next(out));
        for (int i = 0; i < 300; i++) assertEquals((i % 100) / 32768f, out[i], 1e-9f);
    }

    @Test public void snoreMinutesUseShareOfWindowsAndCountStretches() {
        NightNoiseModel.SnoreAggregator a = new NightNoiseModel.SnoreAggregator();
        long t = 60000L * 500;
        for (int i = 0; i < 10; i++) a.add(t + i * 1000, i < 4 ? 0.9 : 0.01); // 40% hit
        NightNoiseModel.SnoreMinute m = a.add(t + 60000, 0.0);
        assertEquals(500, m.minute);
        assertEquals(0.4, m.fraction, 1e-9);
        assertEquals(0.9, m.peak, 1e-9);
        assertTrue(m.snoringLike());
        java.util.List<NightNoiseModel.SnoreMinute> l = new ArrayList<>();
        l.add(new NightNoiseModel.SnoreMinute(1, 0.5, 0.8));
        l.add(new NightNoiseModel.SnoreMinute(2, 0.3, 0.6));
        l.add(new NightNoiseModel.SnoreMinute(3, 0.05, 0.9));
        l.add(new NightNoiseModel.SnoreMinute(7, 0.9, 0.9));
        NightNoiseModel.SnoreStats s = NightNoiseModel.summarizeSnore(l);
        assertEquals(4, s.minutes);
        assertEquals(3, s.snoringMinutes);
        assertEquals(2, s.periods);
    }
}
