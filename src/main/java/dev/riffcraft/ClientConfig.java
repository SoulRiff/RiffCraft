package dev.riffcraft;

import net.neoforged.neoforge.common.ModConfigSpec;

/** 客户端音频设置（保存在 config/riffcraft-client.toml）。 */
public final class ClientConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.ConfigValue<String> INPUT_DEVICE;
    public static final ModConfigSpec.ConfigValue<String> OUTPUT_DEVICE;
    public static final ModConfigSpec.ConfigValue<String> BACKEND;
    public static final ModConfigSpec.ConfigValue<String> FOOTSWITCH_TARGET;
    public static final ModConfigSpec.IntValue INPUT_CHANNEL;
    public static final ModConfigSpec.IntValue BUFFER_FRAMES;
    public static final ModConfigSpec.DoubleValue INPUT_GAIN;
    public static final ModConfigSpec.DoubleValue OUTPUT_VOLUME;
    public static final ModConfigSpec.DoubleValue GATE_THRESHOLD_DB;
    public static final ModConfigSpec.ConfigValue<String> REAL_PICKUP;
    /** "我的吉他拾音器"可选项（off = 不换拾音器音色）。 */
    public static final String[] PICKUP_OPTIONS = {"off", "single", "p90", "humbucker", "active", "filtertron", "piezo"};

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("audio");
        INPUT_DEVICE = b.comment("Input device (mixer) name. Empty = system default.")
                .define("inputDevice", "");
        OUTPUT_DEVICE = b.comment("Output device name. Empty = system default.")
                .define("outputDevice", "");
        BACKEND = b.comment("Audio backend: auto (macOS: CoreAudio, else OpenAL; falls back to OpenAL then Java Sound), coreaudio, openal, javasound")
                .define("backend", "auto", v -> v instanceof String s && (s.equals("auto") || s.equals("coreaudio") || s.equals("openal") || s.equals("javasound")));
        INPUT_CHANNEL = b.comment("Input channel: 0 = left/input 1, 1 = right/input 2")
                .defineInRange("inputChannel", 0, 0, 1);
        BUFFER_FRAMES = b.comment("Audio block size in frames. Smaller = lower latency, more CPU.")
                .defineInRange("bufferFrames", 128, 64, 1024);
        INPUT_GAIN = b.comment("Input gain multiplier")
                .defineInRange("inputGain", 1.0, 0.0, 16.0);
        OUTPUT_VOLUME = b.comment("Output volume multiplier")
                .defineInRange("outputVolume", 1.0, 0.0, 2.0);
        GATE_THRESHOLD_DB = b.comment("Noise gate threshold in dBFS (-100 disables)")
                .defineInRange("gateThresholdDb", -62.0, -100.0, 0.0);
        REAL_PICKUP = b.comment("Pickup type of your real guitar; the sound is converted to the held model's pickups. off = no conversion.")
                .define("realPickup", "off", v -> v instanceof String s && java.util.Arrays.asList(PICKUP_OPTIONS).contains(s));
        b.pop();
        b.push("play");
        FOOTSWITCH_TARGET = b.comment("Footswitch target pedal: dimension|x|y|z|slot (set in the pedalboard screen). Empty = unbound.")
                .define("footswitchTarget", "");
        b.pop();
        SPEC = b.build();
    }

    private ClientConfig() {}
}
