package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FreezeDurationStatsTest {
    @Test
    public void ringKeepsTheNewestSamplesOnly() {
        long[] ring = new long[3];
        int count = 0;
        for (long sample = 1L; sample <= 5L; sample++) {
            count = FreezeDurationStats.append(ring, count, sample);
        }

        assertEquals(3, count);
        assertArrayEquals(new long[]{3L, 4L, 5L}, ring);
    }

    @Test
    public void countNeverExceedsRingLength() {
        long[] ring = new long[2];
        int count = FreezeDurationStats.append(ring, 0, 10L);
        count = FreezeDurationStats.append(ring, count, 20L);
        count = FreezeDurationStats.append(ring, count, 30L);

        assertEquals(2, count);
    }

    @Test
    public void negativeSampleIsClampedInsteadOfPoisoningThePercentile() {
        long[] ring = new long[4];
        int count = FreezeDurationStats.append(ring, 0, -100L);

        assertEquals(1, count);
        assertEquals(0L, ring[0]);
    }

    @Test
    public void summaryOfEmptyRingIsAllZeroes() {
        FreezeDurationStats.Summary summary = FreezeDurationStats.summarize(new long[4], 0);

        assertEquals(0, summary.count);
        assertEquals(0L, summary.averageMs);
        assertEquals(0L, summary.p50Ms);
        assertEquals(0L, summary.p95Ms);
        assertEquals(0L, summary.maxMs);
        assertEquals(0L, summary.lastMs);
    }

    @Test
    public void singleSampleAnswersEveryPercentile() {
        long[] ring = new long[4];
        int count = FreezeDurationStats.append(ring, 0, 77L);

        FreezeDurationStats.Summary summary = FreezeDurationStats.summarize(ring, count);

        assertEquals(1, summary.count);
        assertEquals(77L, summary.averageMs);
        assertEquals(77L, summary.p50Ms);
        assertEquals(77L, summary.p95Ms);
        assertEquals(77L, summary.maxMs);
        assertEquals(77L, summary.lastMs);
    }

    @Test
    public void percentileUsesNearestRankOnASortedArray() {
        long[] sorted = {10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L};

        assertEquals(50L, FreezeDurationStats.percentile(sorted, 50));
        assertEquals(100L, FreezeDurationStats.percentile(sorted, 95));
    }

    @Test
    public void summaryReportsAverageMaxAndLastFromTheSameWindow() {
        long[] ring = new long[4];
        int count = 0;
        for (long sample : new long[]{100L, 200L, 300L, 400L}) {
            count = FreezeDurationStats.append(ring, count, sample);
        }

        FreezeDurationStats.Summary summary = FreezeDurationStats.summarize(ring, count);

        assertEquals(4, summary.count);
        assertEquals(250L, summary.averageMs);
        assertEquals(400L, summary.maxMs);
        assertEquals(400L, summary.lastMs);
    }

    @Test
    public void encodeDecodeRoundTrips() {
        long[] ring = new long[4];
        int count = 0;
        for (long sample : new long[]{7L, 11L, 13L}) {
            count = FreezeDurationStats.append(ring, count, sample);
        }

        assertArrayEquals(new long[]{7L, 11L, 13L}, FreezeDurationStats.decode(FreezeDurationStats.encode(ring, count)));
    }

    @Test
    public void decodeDropsMalformedSamplesWithoutShiftingTheRest() {
        assertArrayEquals(new long[]{5L, 9L}, FreezeDurationStats.decode("5,bad,9"));
        assertArrayEquals(new long[]{}, FreezeDurationStats.decode(""));
        assertArrayEquals(new long[]{}, FreezeDurationStats.decode(null));
    }
}
