package dev.riffcraft.audio.io.wasapi;

import java.util.Locale;

/** K 菜单里 WASAPI 状态行的纯逻辑（原因分类、行内容）；不依赖 Minecraft，语言键由界面去翻译。 */
public final class WasapiNotice {
    private WasapiNotice() {}

    /** 回退到较低模式 / OpenAL 的原因类别，每个类别一条语言键。EXCLUSIVE_UNSTABLE：看门狗发现独占一直爆音，已改共享低延迟。 */
    public enum Reason {
        RENDER_IS_GAME_DEVICE("render_game"), DEVICE_IN_USE("in_use"), EXCLUSIVE_NOT_ALLOWED("not_allowed"),
        RATE_MISMATCH("rate"), FORMAT("format"), CRASH("crash"), ERROR("error"), EXCLUSIVE_UNSTABLE("unstable");

        private final String id;
        Reason(String id) { this.id = id; }
        public String langKey() { return "gui.riffcraft.wasapi.reason." + id; }
    }

    /**
     * 把后端给的英文原因归类。玩家自己关掉独占、探测起点之类不是"出了问题"：返回 null。
     * 其余认不出的一律算 ERROR。
     */
    public static Reason categorize(String text) {
        if (text == null || text.isEmpty()) return null;
        String t = text.toLowerCase(Locale.ROOT);
        if (t.startsWith("disabled by user") || t.startsWith("skipped (probe")) return null;
        // 看门狗的锁定是明确的独占问题，最先认
        if (t.contains("exclusive unstable")) return Reason.EXCLUSIVE_UNSTABLE;
        // 整条回退原因里可能同时有好几种：真正挡住独占的硬原因（被占用 / 不允许）优先于"游戏设备"
        if (t.contains("device_in_use")) return Reason.DEVICE_IN_USE;
        if (t.contains("exclusive_mode_not_allowed")) return Reason.EXCLUSIVE_NOT_ALLOWED;
        if (t.contains("crash")) return Reason.CRASH;
        if (t.contains("minecraft") || t.contains("system default device")) return Reason.RENDER_IS_GAME_DEVICE;
        // 只有采样率真的不同才算 rate（后端在原因里写 "rates differ"）；其余是设备不接受我们能给的独占格式
        if (t.contains("rates differ")) return Reason.RATE_MISMATCH;
        if (t.contains("no supported exclusive format") || t.contains("unsupported_format")) return Reason.FORMAT;
        return Reason.ERROR;
    }

    /**
     * 已经在跑 WASAPI 时没能独占的原因（渲染侧优先，其次采集侧）；独占成功或是玩家自己关的就是 null。
     * 例外：任一侧是看门狗锁定的"独占不稳定"就报它（玩家要知道为什么、以及可以重试）。
     */
    public static Reason degradeReason(ModeChain cap, ModeChain ren) {
        for (ModeChain c : new ModeChain[]{ren, cap})
            if (c != null && c.active() != WasapiMode.EXCLUSIVE && categorize(c.reason(WasapiMode.EXCLUSIVE)) == Reason.EXCLUSIVE_UNSTABLE)
                return Reason.EXCLUSIVE_UNSTABLE;
        for (ModeChain c : new ModeChain[]{ren, cap}) {
            if (c == null || c.active() == WasapiMode.EXCLUSIVE) continue;
            Reason r = categorize(c.reason(WasapiMode.EXCLUSIVE));
            if (r != null) return r;
        }
        return null;
    }

    /** 实际在跑的 WASAPI：每侧模式、渲染周期（毫秒）、没能独占的原因（可为 null）。 */
    public record Active(WasapiMode capture, WasapiMode render, double periodMs, Reason degraded) {}

    public enum Kind { IDLE, ACTIVE, FALLBACK }

    /** 界面一次要的全部：IDLE 什么都还没发生；ACTIVE 在用 WASAPI；FALLBACK 退回了 OpenAL（reason 是为什么）。 */
    public record State(Kind kind, Active active, double roundTripMs, Reason reason) {
        public static final State IDLE = new State(Kind.IDLE, null, 0, null);
    }

    /** 状态行的构成：谁翻译谁拼；split=true 时 modeA 是输入、modeB 是输出。 */
    public record Line(Kind kind, boolean split, WasapiMode modeA, WasapiMode modeB, String period, String roundTrip, Reason reason) {}

    public static Line line(State s) {
        if (s.kind() == Kind.ACTIVE) {
            Active a = s.active();
            boolean split = a.capture() != a.render();
            return new Line(Kind.ACTIVE, split, split ? a.capture() : a.render(), a.render(),
                    String.format(Locale.ROOT, "%.1f", a.periodMs()), String.format(Locale.ROOT, "%.0f", s.roundTripMs()), a.degraded());
        }
        return new Line(s.kind(), false, null, null, "", "", s.reason());
    }

    /** 模式对应的语言键。 */
    public static String modeKey(WasapiMode m) {
        return "gui.riffcraft.wasapi.mode." + m.name().toLowerCase(Locale.ROOT);
    }
}
