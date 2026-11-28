package dev.riffcraft.audio.dsp;

/** 音名与音分（A4 = 440 Hz，十二平均律）。 */
public final class Notes {
    private Notes() {}

    private static final String[] NAMES = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};

    public static int midi(float hz) { return (int) Math.round(69 + 12 * Math.log(hz / 440.0) / Math.log(2)); }

    public static String name(float hz) {
        if (hz <= 0) return "-";
        int m = midi(hz);
        return NAMES[((m % 12) + 12) % 12] + (m / 12 - 1);
    }

    /** hz 相对 ref 的音分。 */
    public static float cents(float hz, float ref) {
        if (hz <= 0 || ref <= 0) return Float.NaN;
        return (float) (1200 * Math.log(hz / ref) / Math.log(2));
    }

    /** hz 相对最近音的音分（−50～+50）。 */
    public static float cents(float hz) {
        if (hz <= 0) return 0;
        return cents(hz, (float) (440 * Math.pow(2, (midi(hz) - 69) / 12.0)));
    }
}
