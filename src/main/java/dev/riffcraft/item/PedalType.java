package dev.riffcraft.item;

import dev.riffcraft.audio.dsp.*;

import java.util.function.Function;

/** 每种效果器的类型：旋钮名、默认值和对应的 DSP 实现。 */
public enum PedalType implements dev.riffcraft.api.PedalDefinition {
    OVERDRIVE("pedal_verdant_od", new String[]{"drive", "tone", "level"}, new float[]{0.5f, 0.5f, 0.5f}, Overdrive::new),
    DISTORTION("pedal_ember_ds", new String[]{"dist", "tone", "level"}, new float[]{0.6f, 0.5f, 0.45f}, Distortion::new),
    DELAY("pedal_echolane_dl", new String[]{"time", "feedback", "mix"}, new float[]{0.35f, 0.35f, 0.35f}, Delay::new),
    REVERB("pedal_halo_rv", new String[]{"decay", "tone", "mix"}, new float[]{0.5f, 0.5f, 0.3f}, Reverb::new),
    COMPRESSOR("pedal_squeeze_cp", new String[]{"sustain", "attack", "level"}, new float[]{0.5f, 0.3f, 0.5f}, Compressor::new),
    CHORUS("pedal_shimmer_ch", new String[]{"rate", "depth", "mix"}, new float[]{0.35f, 0.5f, 0.5f}, Chorus::new),
    PHASER("pedal_orbit_ph", new String[]{"rate", "depth", "feedback"}, new float[]{0.4f, 0.7f, 0.3f}, Phaser::new),
    AUTO_WAH("pedal_funkline_aw", new String[]{"sens", "resonance", "mix"}, new float[]{0.5f, 0.5f, 0.8f}, AutoWah::new),
    RAT("pedal_gnawer_ds", new String[]{"dist", "filter", "volume"}, new float[]{0.55f, 0.4f, 0.5f}, RatDist::new),
    MUFF("pedal_grizzly_fz", new String[]{"sustain", "tone", "volume"}, new float[]{0.6f, 0.5f, 0.5f}, MuffFuzz::new),
    GATE("pedal_quietus_ng", new String[]{"threshold", "decay", "range"}, new float[]{0.4f, 0.25f, 1f}, PedalGate::new),
    /** 调音表：无旋钮，打开时静音并显示音高。 */
    TUNER("pedal_truenote_tu", new String[0], new float[0], Tuner::new);

    private final String itemId;
    private final String[] knobs;
    private final float[] defaults;
    private final Function<Float, Effect> factory;

    PedalType(String itemId, String[] knobs, float[] defaults, Function<Float, Effect> factory) {
        this.itemId = itemId;
        this.knobs = knobs;
        this.defaults = defaults;
        this.factory = factory;
    }

    public String itemId() { return itemId; }
    public int knobCount() { return knobs.length; }
    public String knobKey(int i) { return "knob.riffcraft." + knobs[i]; }
    public float defaultValue(int i) { return defaults[i]; }
    public Effect createEffect(float sampleRate) { return factory.apply(sampleRate); }

    @Override
    public boolean timeBased() { return this == DELAY || this == REVERB; }
}
