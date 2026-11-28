package dev.riffcraft.audio.dsp;

/** 音箱音色类型。BRIT：英式电子管（中频峰、易破音）；CLEAN_US：美式干净（中频凹陷、余量大、开背箱、自带弹簧混响）。 */
public enum AmpVoicing implements dev.riffcraft.api.AmpModel {
    BRIT, CLEAN_US,
    /** 英式 A 类（AC30 式）：EL84 早破、高频铃声感、Cut 旋钮削高频。 */
    CHIME,
    /** 美式高增益（Rectifier 式）：低频紧、前级极高增益、中频凹陷、闭背大箱体。 */
    HIGH_GAIN,
    /** 英式厚重（Rockerverb 式）：低中频厚、临场感少、功放偏压缩，自带弹簧混响。 */
    THICK;

    @Override
    public String id() { return "riffcraft:" + name().toLowerCase(java.util.Locale.ROOT); }

    @Override
    public dev.riffcraft.api.AmpProcessor create(float sampleRate) {
        AmpSim a = new AmpSim(sampleRate);
        a.setVoicing(this);
        return a;
    }

    @Override
    public int[] knobOrder() { return dev.riffcraft.block.ComboRules.order(this); }

    @Override
    public String[] knobNames() { return dev.riffcraft.block.ComboRules.names(this); }

    public static AmpVoicing byName(String s) {
        for (AmpVoicing v : values()) if (v.name().equalsIgnoreCase(s)) return v;
        return BRIT;
    }
}
