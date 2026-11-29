package dev.riffcraft.audio.io;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 从设备名猜设备的毛病（纯逻辑）。
 *
 * <p>蓝牙耳机的麦克风一被用上，系统就把耳机切到"通话（免提 / Hands-Free、HFP）"模式：窄带、压缩得很厉害、容易断、
 * 延迟约 200 ms。Windows 把这个端点列成 "Headset (WH-1000XM5 Hands-Free AG Audio)"（简体中文系统
 * "头戴式耳机 (…)"，繁体 "頭戴式耳機 (…)"），高音质的输出端点是 "Headphones (WH-1000XM5 Stereo)"（中文 "耳机 (… Stereo)"）。
 *
 * <p>Windows 端点名的规则 {@link #isBluetoothHandsFree}（不区分大小写，不看品牌型号）：
 * <ol>
 *   <li>有通话模式的字样 "hands-free" / "handsfree" / "hands free" / "hfp" / "免提" / "ag audio" / "ag 音频" → 是。</li>
 *   <li>否则有 "stereo" / "立体声" / "立體聲" → 不是（那是高音质的那一项）。</li>
 *   <li>否则 "headset" / "头戴式耳机" / "頭戴式耳機" 再加上明确的蓝牙字样（"bluetooth" / "蓝牙" / "藍牙"）→ 是。
 *       Win11 合并后的名字 "Headset (WH-1000XM5)" 光有型号不算：有线 USB 耳麦也叫 "Headset (…)" / "Headset Earphone (…)"。</li>
 * </ol>
 * 单独的 "Headphones" / "耳机" 永远不算。
 *
 * <p>macOS 用设备的传输类型（CoreAudio 'blue'/'blea'）判断，见 {@code CoreAudioDevices.isBluetooth}；
 * 只有查不到设备时才退回 {@link #looksBluetooth} 的名字猜测（"bluetooth"/"蓝牙" 或常见蓝牙耳机型号）。
 */
public final class DeviceHints {
    private DeviceHints() {}

    private static final String[] HANDS_FREE = {"hands-free", "handsfree", "hands free", "hfp", "免提", "ag audio", "ag 音频"};
    private static final String[] STEREO = {"stereo", "立体声", "立體聲"};
    private static final String[] HEADSET = {"headset", "头戴式耳机", "頭戴式耳機"};
    private static final String[] BT_WORDS = {"bluetooth", "蓝牙", "藍牙"};
    /** 只给 macOS 兜底用的型号线索。不含 jabra（有线 USB 耳麦也叫 Jabra）。 */
    private static final String[] BT_MODELS = {"wh-1000", "wf-1000", "airpods", "beats", "soundcore", "freebuds", "quietcomfort"};
    /** "Galaxy Buds2"、"Buds Pro" 算；"USB-C Earbuds" 不算（buds 前面紧挨着字母）。 */
    private static final Pattern BUDS = Pattern.compile("(?<![a-z])buds");

    /** Windows：这个输入或输出端点是蓝牙耳机的通话（免提）模式。 */
    public static boolean isBluetoothHandsFree(String name) {
        if (name == null || name.isEmpty()) return false;
        String n = name.toLowerCase(Locale.ROOT);
        if (any(n, HANDS_FREE)) return true;
        if (any(n, STEREO)) return false;
        return any(n, HEADSET) && any(n, BT_WORDS);
    }

    /** macOS 兜底（查不到传输类型时）：名字像蓝牙耳机。 */
    public static boolean looksBluetooth(String name) {
        if (name == null || name.isEmpty()) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return isBluetoothHandsFree(name) || any(n, BT_WORDS) || any(n, BT_MODELS) || BUDS.matcher(n).find();
    }

    private static boolean any(String s, String[] keys) {
        for (String k : keys) if (s.contains(k)) return true;
        return false;
    }
}
