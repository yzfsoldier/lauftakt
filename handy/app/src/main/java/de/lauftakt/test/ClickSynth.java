package de.lauftakt.test;

/**
 * Erzeugt den Takt samplegenau. Ein neues Tempo gilt ab dem nächsten Schlag, dadurch gibt es
 * keine Sprünge. Links und rechts unterscheiden sich leicht in der Tonhöhe.
 */
final class ClickSynth {
    private static final double CLICK_SECONDS = 0.045;

    private final int sampleRate;
    private final int clickLength;
    private double untilNextBeat;
    private int clickPosition;
    private double frequency;
    private boolean left;

    ClickSynth(int sampleRate) {
        this.sampleRate = sampleRate;
        clickLength = (int) (sampleRate * CLICK_SECONDS);
        clickPosition = clickLength;
    }

    /** Füllt den Puffer (mono, 16 Bit). Bei on == false klingt nur der letzte Schlag aus. */
    void render(short[] out, double beatsPerMinute, float volume, boolean on) {
        for (int i = 0; i < out.length; i++) {
            if (!on) {
                untilNextBeat = 0;
            } else if (untilNextBeat <= 0) {
                untilNextBeat += sampleRate * 60.0 / beatsPerMinute;
                clickPosition = 0;
                left = !left;
                frequency = left ? 1200 : 1000;
            }
            if (on) {
                untilNextBeat--;
            }
            double value = 0;
            if (clickPosition < clickLength) {
                double t = (double) clickPosition / sampleRate;
                double attack = Math.min(1, t / 0.001);
                double fade = 1 - (double) clickPosition / clickLength;
                value = Math.sin(2 * Math.PI * frequency * t) * attack * fade * Math.exp(-t * 60);
                clickPosition++;
            }
            out[i] = (short) (value * volume * Short.MAX_VALUE);
        }
    }
}
