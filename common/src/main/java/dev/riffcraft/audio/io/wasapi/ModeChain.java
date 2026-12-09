package dev.riffcraft.audio.io.wasapi;

import java.util.EnumMap;
import java.util.Map;

/**
 * 回退链 EXCLUSIVE → SHARED_LOW → SHARED → OPENAL。调用方对每个 next() 返回的模式尝试初始化，
 * 失败就 {@link #fail}，成功就 {@link #succeeded}。被禁用的模式在构造时记录原因并被跳过。
 * OPENAL 永远是终点。
 */
public final class ModeChain {
    private static final WasapiMode[] ORDER = WasapiMode.values();

    private final Map<WasapiMode, String> reasons = new EnumMap<>(WasapiMode.class);
    private int cursor = 0;
    private WasapiMode active;

    /**
     * @param exclusiveEnabled 用户是否允许独占模式
     * @param wasapiDisabled   崩溃哨兵要求本次禁用全部 WASAPI
     */
    public ModeChain(boolean exclusiveEnabled, boolean wasapiDisabled) {
        if (wasapiDisabled) {
            for (WasapiMode m : new WasapiMode[]{WasapiMode.EXCLUSIVE, WasapiMode.SHARED_LOW, WasapiMode.SHARED})
                reasons.put(m, "disabled: previous run crashed during WASAPI (crash sentinel)");
        } else if (!exclusiveEnabled) {
            reasons.put(WasapiMode.EXCLUSIVE, "disabled by user setting");
        }
    }

    /** 下一个要尝试的模式（已跳过被禁用的）；到达 OPENAL 后一直返回 OPENAL。 */
    public WasapiMode next() {
        while (cursor < ORDER.length - 1) {
            WasapiMode m = ORDER[cursor++];
            if (!reasons.containsKey(m)) return m;
        }
        return WasapiMode.OPENAL;
    }

    public void fail(WasapiMode mode, String reason) {
        reasons.put(mode, reason == null ? "failed" : reason);
    }

    public void succeeded(WasapiMode mode) { active = mode; }

    /** 成功的模式；尚未成功时为 null。 */
    public WasapiMode active() { return active; }

    /** 某模式被跳过 / 失败的原因；没有则 null。 */
    public String reason(WasapiMode mode) { return reasons.get(mode); }

    /** 日志 / UI 文本，例如 "using shared-low (exclusive: busy)"。 */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(active == null ? "no backend active yet" : "using " + active.label());
        boolean first = true;
        for (WasapiMode m : ORDER) {
            String r = reasons.get(m);
            if (r == null) continue;
            sb.append(first ? " (" : "; ").append(m.label()).append(": ").append(r);
            first = false;
        }
        if (!first) sb.append(')');
        return sb.toString();
    }
}
