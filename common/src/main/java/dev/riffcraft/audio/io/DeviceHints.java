package dev.riffcraft.audio.io;

import java.util.Locale;

/**
 * 从设备名猜设备的毛病（纯逻辑）。
 *
 * <p>蓝牙耳机的麦克风一被用上，系统就把耳机切到"通话（免提 / Hands-Free、HFP）"模式：窄带、压缩得很厉害、容易断、
 * 延迟约 200 ms。Windows 把这个端点列成 "Headset (WH-1000XM5 Hands-Free AG Audio)"（中文系统
 * "头戴式耳机 (… Hands-Free AG Audio)"），高音质的输出端点是 "Headphones (WH-1000XM5 Stereo)"（中文 "耳机 (… Stereo)"）。
 *
 * <p>{@link #isBluetoothHandsFree} 的规则（不区分大小写）：
 * <ol>
 *   <li>名字里有 "hands-free" / "handsfree" / "hands free" / "免提" / "ag audio" / "ag 音频" → 是。</li>
 *   <li>否则名字里有 "stereo" / "立体声" → 不是（那是高音质的那一项）。</li>
 *   <li>否则 "headset" / "头戴式耳机" 再加上蓝牙线索（"bluetooth"、"蓝牙"，或常见蓝牙耳机型号如 WH-1000、AirPods）→ 是。
 *       只有 "Headset" 没有蓝牙线索（普通 USB 耳麦）→ 不是。</li>
 * </ol>
 * 单独的 "Headphones" / "耳机" 永远不算。
 */
public final class DeviceHints {
    private DeviceHints() {}

    private static final String[] HANDS_FREE = {"hands-free", "handsfree", "hands free", "免提", "ag audio", "ag 音频"};
    private static final String[] STEREO = {"stereo", "立体声"};
    private static final String[] HEADSET = {"headset", "头戴式耳机"};
    private static final String[] BT_HINTS = {"bluetooth", "蓝牙", "wh-1000", "wf-1000", "wh-ch", "wf-c", "airpods", "buds",
            "quietcomfort", "bose qc", "jabra", "beats", "soundcore", "jbl tune", "jbl live", "sennheiser momentum", "freebuds"};

    /** 输出或输入端点是蓝牙耳机的通话（免提）模式。 */
    public static boolean isBluetoothHandsFree(String name) {
        if (name == null || name.isEmpty()) return false;
        String n = name.toLowerCase(Locale.ROOT);
        if (any(n, HANDS_FREE)) return true;
        if (any(n, STEREO)) return false;
        return any(n, HEADSET) && hasBluetoothHint(n);
    }

    /**
     * 输入设备会把蓝牙耳机切到通话模式：除了上面的规则，名字里只要有蓝牙线索就算
     * （macOS 的名字就是耳机本身的名字，例如 "AirPods Pro"，用它的麦克风就会切到通话模式）。
     */
    public static boolean isBluetoothMic(String name) {
        if (isBluetoothHandsFree(name)) return true;
        return name != null && hasBluetoothHint(name.toLowerCase(Locale.ROOT));
    }

    private static boolean hasBluetoothHint(String lower) {
        return any(lower, BT_HINTS);
    }

    private static boolean any(String s, String[] keys) {
        for (String k : keys) if (s.contains(k)) return true;
        return false;
    }
}
