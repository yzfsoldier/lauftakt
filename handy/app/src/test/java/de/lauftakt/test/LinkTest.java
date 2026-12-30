package de.lauftakt.test;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class LinkTest {
    private static WatchSample at(int seq, int timer) {
        return new WatchSample(seq, timer, 2778, 167, 0, 3, 100, 0, 0, 150, null);
    }

    @Test public void parsesWrappedMessage() {
        List<Object> raw = Collections.singletonList(
                Arrays.<Object>asList(1, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2));
        WatchSample s = WatchSample.parse(raw);
        assertEquals(7, s.seq());
        assertEquals("6:00", s.pace());
        assertEquals(1.0, s.stepLengthM(), 0.01);
        assertEquals(-1, s.heartRate());
        assertNull(s.extras());
    }

    @Test public void readsHeartRateFromNewField() {
        assertEquals(152, WatchSample.parse(List.of(2, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2, 152)).heartRate());
        assertEquals(-1, WatchSample.parse(List.of(2, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2, -1)).heartRate());
        assertNull(WatchSample.parse(List.of(1, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2, 152)));
    }

    @Test public void readsSensorsAndIgnoresUnknownFields() {
        WatchSample s = WatchSample.parse(List.of(3, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2, 152,
                431_000, -25, 34, 30, 52_520_008, -13_404_954, 4, 410, 999_999_999, 31, 77, 78));
        assertEquals(152, s.heartRate());
        assertEquals("431000,-2.5,34,30,52.520008,-13.404954,4,410,,3.1", s.extras().csv());
    }

    @Test public void shorterMessagesAndMissingGpsAreFine() {
        WatchSample s = WatchSample.parse(List.of(3, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2, 152, 431_000));
        assertEquals("431000,,,,,,,,,", s.extras().csv());
        WatchSample.Extras noFix = WatchSample.parse(List.of(3, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2, 152,
                431_000, 400, 0, 0, 180_000_000, 180_000_000, 0, 1, 250, 0)).extras();
        assertNull(noFix.latitude());
        assertNull(noFix.longitude());
        int columns = WatchSample.Extras.CSV_HEADER.split(",").length;
        assertEquals(columns, WatchSample.Extras.CSV_EMPTY.split(",", -1).length);
        assertEquals(columns, noFix.csv().split(",", -1).length);
    }

    @Test public void rejectsForeignMessages() {
        assertNull(WatchSample.parse(null));
        assertNull(WatchSample.parse(List.of("hallo")));
        assertNull(WatchSample.parse(List.of(2, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2)));
        assertNull(WatchSample.parse(Arrays.asList(1, null, 5000, 2778, 167, 1200, 3, 140, 0, 2)));
    }

    @Test public void missingValuesHaveNoPaceOrStepLength() {
        WatchSample s = WatchSample.parse(List.of(1, 1, 0, -1, -1, -1, 0, -1, 0, 0));
        assertEquals("–", s.pace());
        assertTrue(Double.isNaN(s.stepLengthM()));
    }

    @Test public void measuresDelayLossAndGaps() {
        LinkStats st = new LinkStats();
        st.add(at(1, 1000), 50_300);
        st.add(at(2, 2000), 51_100); // bisher schnellste
        st.add(at(4, 4000), 53_600); // eine verloren, 500 ms langsamer
        assertEquals(3, st.received);
        assertEquals(1, st.lost);
        assertEquals(500, st.extraDelayMs);
        assertEquals(2500, st.maxGapMs);
    }

    @Test public void restartIsNotCountedAsLoss() {
        LinkStats st = new LinkStats();
        st.add(at(50, 90_000), 100_000);
        st.add(at(1, 200), 105_000);
        st.add(at(2, 1200), 106_000);
        assertEquals(0, st.lost);
        assertEquals(0, st.extraDelayMs);
    }
}
