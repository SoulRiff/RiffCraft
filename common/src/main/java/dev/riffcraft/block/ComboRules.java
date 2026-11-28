package dev.riffcraft.block;

/** 二合一音箱的规则（纯逻辑，可单元测试）。 */
public final class ComboRules {
    private ComboRules() {}

    /** 二合一自带喇叭，至少按 1 台箱体出声；外接箱体照常叠加（最多 2）。 */
    public static int cabinetsFor(boolean isCombo, int linked) {
        return isCombo ? Math.max(1, Math.min(2, linked + 1)) : linked;
    }

    /** 各音色面板的旋钮显示顺序（DSP 参数下标）。 */
    public static int[] order(dev.riffcraft.audio.dsp.AmpVoicing v) {
        return switch (v) {
            case CLEAN_US -> CLEAN_US_ORDER;
            case CHIME -> CHIME_ORDER;
            default -> BRIT_ORDER;          // BRIT、HIGH_GAIN：箱头标准面板
        };
    }

    public static String[] names(dev.riffcraft.audio.dsp.AmpVoicing v) {
        return switch (v) {
            case CLEAN_US -> CLEAN_US_NAMES;
            case CHIME -> CHIME_NAMES;
            case THICK -> THICK_NAMES;
            default -> BRIT_NAMES;
        };
    }

    public static final int[] BRIT_ORDER = {0, 1, 2, 3, 4, 5};
    public static final String[] BRIT_NAMES = {"gain", "bass", "middle", "treble", "presence", "master"};
    /** 厚重英式面板：顺序同箱头，第 5 个是混响。 */
    public static final String[] THICK_NAMES = {"gain", "bass", "middle", "treble", "reverb", "master"};
    /** A 类面板：音量、高音、低音、中音、削减（Cut）、总音量。 */
    public static final int[] CHIME_ORDER = {0, 3, 1, 2, 4, 5};
    public static final String[] CHIME_NAMES = {"volume", "treble", "bass", "middle", "cut", "master"};

    /** 美式干净面板的旋钮显示顺序（DSP 参数下标）与名字：音量、高音、中音、低音、混响、总音量。 */
    public static final int[] CLEAN_US_ORDER = {0, 3, 2, 1, 4, 5};
    public static final String[] CLEAN_US_NAMES = {"volume", "treble", "middle", "bass", "reverb", "master"};
}
