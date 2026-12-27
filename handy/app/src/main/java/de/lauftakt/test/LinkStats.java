package de.lauftakt.test;

/**
 * Statistik zur Verbindungsqualität.
 *
 * Uhr und Handy haben keine gemeinsame Uhrzeit. Gemessen wird deshalb, wie viel später
 * eine Nachricht ankommt als die bisher schnellste ("extraDelay").
 */
final class LinkStats {
    int received;
    int lost;
    long maxGapMs;
    long extraDelayMs;
    long maxExtraDelayMs;
    long lastArrivalMs = -1;

    private int lastSeq;
    private long minOffset;

    void add(WatchSample s, long arrivalMs) {
        long offset = arrivalMs - s.watchTimerMs();
        boolean restarted = received == 0 || s.seq() <= lastSeq;
        if (restarted) {
            minOffset = offset; // erste Nachricht oder Datenfeld neu gestartet
        } else {
            lost += s.seq() - lastSeq - 1;
            minOffset = Math.min(minOffset, offset);
        }
        if (lastArrivalMs >= 0) {
            maxGapMs = Math.max(maxGapMs, arrivalMs - lastArrivalMs);
        }
        extraDelayMs = offset - minOffset;
        maxExtraDelayMs = Math.max(maxExtraDelayMs, extraDelayMs);
        lastSeq = s.seq();
        lastArrivalMs = arrivalMs;
        received++;
    }
}
