package dev.riffcraft;

import dev.riffcraft.config.RiffConfig;
import dev.riffcraft.config.RiffConfig.Value;
import dev.riffcraft.platform.Platform;

import java.nio.file.Path;
import java.util.Arrays;

/** 客户端设置（保存在 config/riffcraft-client.json；首次启动会从旧的 .toml 迁移）。第一次访问时才读文件。 */
public final class ClientConfig {
    private static final RiffConfig CONFIG = new RiffConfig("riffcraft-client", () -> Platform.get().configDir());

    /** "我的吉他拾音器"可选项（off = 不换拾音器音色）。 */
    public static final String[] PICKUP_OPTIONS = {"off", "single", "p90", "humbucker", "active", "filtertron", "piezo"};

    /** 玩家同意读取声卡 / 麦克风（见 {@link dev.riffcraft.client.MicConsent}）。没同意过就不打开任何采集设备，升级上来的老玩家也要先问一次。 */
    public static final Value<Boolean> MIC_CONSENT = CONFIG.bool("audio", "inputConsent", false);
    /** 输入设备（混音器）名；空 = 系统默认。 */
    public static final Value<String> INPUT_DEVICE = CONFIG.string("audio", "inputDevice", "", v -> true);
    /** 输出设备名；空 = 系统默认。 */
    public static final Value<String> OUTPUT_DEVICE = CONFIG.string("audio", "outputDevice", "", v -> true);
    /** auto（macOS: CoreAudio，Windows: WASAPI，其余 OpenAL；失败退到 OpenAL 再到 Java Sound）、coreaudio、wasapi、openal、javasound。 */
    public static final Value<String> BACKEND = CONFIG.string("audio", "backend", "auto",
            v -> v.equals("auto") || v.equals("coreaudio") || v.equals("wasapi") || v.equals("openal") || v.equals("javasound"));
    /** Windows WASAPI 先试独占模式（延迟最低；独占时其他程序不能同时用这块声卡）。关掉就从共享低延迟模式开始。 */
    public static final Value<Boolean> WASAPI_EXCLUSIVE = CONFIG.bool("audio", "wasapiExclusive", true);
    /** 输入声道：0 = 左/输入 1，1 = 右/输入 2。 */
    public static final Value<Integer> INPUT_CHANNEL = CONFIG.intRange("audio", "inputChannel", 0, 0, 1);
    /** 音频块大小（帧）：越小延迟越低、CPU 越高。 */
    public static final Value<Integer> BUFFER_FRAMES = CONFIG.intRange("audio", "bufferFrames", 128, 64, 1024);
    public static final Value<Double> INPUT_GAIN = CONFIG.doubleRange("audio", "inputGain", 1.0, 0.0, 16.0);
    public static final Value<Double> OUTPUT_VOLUME = CONFIG.doubleRange("audio", "outputVolume", 1.0, 0.0, 2.0);
    /** 噪声门阈值（dBFS，-100 = 关闭）。 */
    public static final Value<Double> GATE_THRESHOLD_DB = CONFIG.doubleRange("audio", "gateThresholdDb", -62.0, -100.0, 0.0);
    /** 你真实吉他的拾音器类型；声音会被转成手持模型的拾音器音色。 */
    public static final Value<String> REAL_PICKUP = CONFIG.string("audio", "realPickup", "off",
            v -> Arrays.asList(PICKUP_OPTIONS).contains(v));
    /** 踩钉目标效果器：维度|x|y|z|槽位（在效果器板界面里设置）；空 = 未绑定。 */
    public static final Value<String> FOOTSWITCH_TARGET = CONFIG.string("play", "footswitchTarget", "", v -> true);

    /** 听别人演奏的总开关。 */
    public static final Value<Boolean> HEAR_OTHERS = CONFIG.bool("play", "hearOthers", true);
    /** 其他玩家演奏的音量（0～2，1 = 原样）。 */
    public static final Value<Double> OTHER_PLAYERS_VOLUME = CONFIG.doubleRange("play", "otherPlayersVolume", 1.0, 0.0, 2.0);
    /**
     * 让附近玩家听到我（默认关：不编码、不上传自己的演奏）。
     * 0.2.0 及以前的键是 shareLive，默认开，而且存盘时默认值也会写进文件，分不清是不是玩家自己选的，所以换了键名：旧值不沿用。
     */
    public static final Value<Boolean> SHARE_LIVE = CONFIG.bool("play", "shareLiveOptIn", false);
    /** 已经提示过"附近的玩家听不到你，可以在 K 菜单打开"（只提示一次）。 */
    public static final Value<Boolean> SHARE_OFF_NOTICE_SHOWN = CONFIG.bool("play", "shareOffNoticeShown", false);
    /** 已经提示过"附近玩家能听到你"的服务器（地址或 local:世界名）。 */
    public static final Value<java.util.List<String>> LIVE_NOTICE_SERVERS = CONFIG.stringList("play", "liveNoticeServers", dev.riffcraft.jam.client.LiveShareNotice::validEntry);
    /** 被你静音的玩家："uuid" 或 "uuid|最后已知名字"。 */
    public static final Value<java.util.List<String>> MUTED_PLAYERS = CONFIG.stringList("play", "mutedPlayers", dev.riffcraft.jam.client.HeardPlayers::validEntry);

    /** 首次设置向导是否已完成（向导结束或跳过时写入）。 */
    public static final Value<Boolean> SETUP_WIZARD_DONE = CONFIG.bool("guide", "setupWizardDone", false);

    private ClientConfig() {}

    /** 向导已完成，或这是升级前就有的老配置（老玩家不被向导拦）。老配置会顺手把标志写成 true，之后存盘也不会反悔。 */
    public static boolean wizardDone() {
        if (SETUP_WIZARD_DONE.get()) return true;
        if (CONFIG.loadedFromLegacyFile("guide", "setupWizardDone")) {
            SETUP_WIZARD_DONE.set(true);
            return true;
        }
        return false;
    }

    public static void save() { CONFIG.save(); }

    /** 换个配置目录并重新读取（测试用）。 */
    public static void reloadFrom(Path dir) { CONFIG.reload(() -> dir); }
}
