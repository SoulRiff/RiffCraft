package dev.riffcraft.jam.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * "附近玩家能听到你的演奏"的一次性提示：每个服务器（按地址记，存在客户端配置里）只在第一次开始送音频时提示一次。纯逻辑。
 */
public final class LiveShareNotice {
    private LiveShareNotice() {}

    /** 最多记这么多个服务器；更多时丢掉最早的。 */
    public static final int MAX_REMEMBERED = 64;
    private static final int MAX_KEY = 255;

    public static boolean validEntry(String s) { return s != null && !s.isEmpty() && s.length() <= MAX_KEY; }

    /** 第一次联机弹琴、"让附近玩家听到我"关着（默认）、而打开就能送出声音时：告诉玩家一次怎么打开。 */
    public static boolean offNoticeDue(boolean playing, boolean shareLive, boolean uploadPossible, boolean shown) {
        return playing && !shareLive && uploadPossible && !shown;
    }

    /** 服务器的键：多人服务器用地址（小写、去空格）；本机开的局域网世界用 "local:世界名"。 */
    public static String serverKey(boolean integrated, String levelName, String address) {
        String k = integrated ? "local:" + (levelName == null ? "" : levelName)
                : address == null ? "" : address.trim().toLowerCase(Locale.ROOT);
        if (k.length() > MAX_KEY) k = k.substring(0, MAX_KEY);
        return validEntry(k) && !k.equals("local:") ? k : "unknown";
    }

    /** 这个服务器还没提示过：记下来（经 set 存盘）并返回 true；提示过返回 false。 */
    public static boolean take(String key, Supplier<List<String>> get, Consumer<List<String>> set) {
        List<String> cur = get.get();
        if (cur.contains(key)) return false;
        List<String> next = new ArrayList<>(cur);
        next.add(key);
        while (next.size() > MAX_REMEMBERED) next.remove(0);
        set.accept(next);
        return true;
    }
}
