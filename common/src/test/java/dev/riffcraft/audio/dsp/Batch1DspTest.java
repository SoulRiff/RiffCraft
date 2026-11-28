package dev.riffcraft.audio.dsp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Batch1DspTest {
    static final float SR = 48000f;

    static float[] sine(float hz, float amp, int n) {
        float[] b = new float[n];
        for (int i = 0; i < n; i++) b[i] = (float) (amp * Math.sin(2 * Math.PI * hz * i / SR));
        return b;
    }

    static float peak(float[] b, int from) {
        float p = 0;
        for (int i = from; i < b.length; i++) p = Math.max(p, Math.abs(b[i]));
        return p;
    }

    @Test
    void compressorReducesLoudPeaks() {
        Compressor c = new Compressor(SR);
        c.setParams(new float[]{0.8f, 0.3f, 0.5f});
        float[] loud = sine(220, 0.9f, 48000), quiet = sine(220, 0.1f, 48000);
        c.process(loud, loud.length);
        c.reset();
        c.process(quiet, quiet.length);
        float ratioOut = peak(loud, 24000) / peak(quiet, 24000);
        assertTrue(ratioOut < 9f * 0.5f, "loud/quiet ratio should shrink from 9: " + ratioOut);
    }

    @Test
    void quietSignalBounded() {
        Compressor c = new Compressor(SR);
        c.setParams(new float[]{1f, 0.5f, 1f});
        float[] b = sine(220, 0.001f, 48000);
        c.process(b, b.length);
        assertTrue(peak(b, 0) < 0.5f, "makeup gain must be bounded: " + peak(b, 0));
    }

    @Test
    void dryWhenMixZero() {
        Chorus ch = new Chorus(SR);
        ch.setParams(new float[]{0.5f, 0.7f, 0f});
        float[] b = sine(330, 0.5f, 4800), ref = b.clone();
        ch.process(b, b.length);
        assertArrayEquals(ref, b, 1e-6f);
    }

    @Test
    void chorusChangesSignal() {
        Chorus ch = new Chorus(SR);
        ch.setParams(new float[]{0.5f, 0.7f, 0.5f});
        float[] b = sine(330, 0.5f, 9600), ref = b.clone();
        ch.process(b, b.length);
        float diff = 0;
        for (int i = 4800; i < b.length; i++) diff += Math.abs(b[i] - ref[i]);
        assertTrue(diff > 10f, "chorus should alter the signal: " + diff);
    }

    @Test
    void pitchDetectorFindsA() {
        for (float hz : new float[]{110f, 220f, 440f, 82.41f}) {
            float[] b = sine(hz, 0.5f, 4096);
            float got = PitchDetector.detect(b, b.length, SR);
            assertTrue(Math.abs(Notes.cents(got, hz)) < 3f, hz + " -> " + got);
        }
        assertEquals("A4", Notes.name(440f));
        assertEquals("A2", Notes.name(110f));
        assertEquals("E2", Notes.name(82.41f));
    }

    @Test
    void tunerMutesWhenOn() {
        Tuner t = new Tuner(SR);
        float[] b = sine(440, 0.5f, 4096);
        t.process(b, b.length);
        assertEquals(0f, peak(b, 0));
        assertTrue(Math.abs(Notes.cents(TunerReadout.hz(), 440f)) < 5f, "readout " + TunerReadout.hz());
    }

    @Test
    void voicingsDifferAndDefaultBrit() {
        AmpSim a = new AmpSim(SR), b = new AmpSim(SR);
        assertEquals(AmpVoicing.BRIT, a.voicing());
        b.setVoicing(AmpVoicing.CLEAN_US);
        float[] p = {0.5f, 0.5f, 0.5f, 0.5f, 0.3f, 0.5f};
        a.setParams(p); b.setParams(p);
        float[] x = sine(196, 0.3f, 4800), y = x.clone();
        a.process(x, x.length); b.process(y, y.length);
        float diff = 0;
        for (int i = 0; i < x.length; i++) diff += Math.abs(x[i] - y[i]);
        assertTrue(diff > 1f, "voicings should sound different: " + diff);
    }
}
