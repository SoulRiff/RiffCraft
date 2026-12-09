package dev.riffcraft.audio.io;

import java.util.List;
import java.util.Locale;

/**
 * 设备名匹配。Windows 上 OpenAL Soft 的名字形如 "OpenAL Soft on 麦克风 (JAM BUDDY II)"，
 * 和 Java Sound / macOS 里的名字不一样；设定里的名字找不到完全一致的，就按去前缀、忽略大小写、唯一包含来找。纯逻辑。
 */
public final class DeviceNames {
    public static final String OPENAL_PREFIX = "OpenAL Soft on ";

    private DeviceNames() {}

    /** 在 available 里找 wanted。空串 = 系统默认，原样返回；找不到或有歧义返回 null。 */
    public static String resolve(String wanted, List<String> available) {
        if (wanted == null || wanted.isEmpty()) return "";
        if (available.contains(wanted)) return wanted;
        String w = norm(wanted);
        String hit = null;
        for (String a : available) {
            if (norm(a).equals(w)) {
                if (hit != null) return null;   // 去掉序号后有两个一样的（"Mic (X)" 和 "Mic (2- X)"）：不猜
                hit = a;
            }
        }
        if (hit != null) return hit;
        for (String a : available) {
            if (norm(a).contains(w)) {
                if (hit != null) return null;   // 多个都包含：不猜
                hit = a;
            }
        }
        return hit;
    }

    /** 界面上显示用：去掉 "OpenAL Soft on " 前缀。 */
    public static String display(String raw) {
        return raw.startsWith(OPENAL_PREFIX) ? raw.substring(OPENAL_PREFIX.length()) : raw;
    }

    // Windows 拔插 USB 声卡后会在设备名前加序号："麦克风 (2- JAM BUDDY II)"；比较时去掉它
    private static final java.util.regex.Pattern REPLUG_NUMBER = java.util.regex.Pattern.compile("\\(\\d+- ");

    private static String norm(String s) {
        return REPLUG_NUMBER.matcher(display(s).trim()).replaceAll("(").toLowerCase(Locale.ROOT);
    }
}
