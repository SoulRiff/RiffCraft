package dev.riffcraft.test;

import java.util.function.Function;

/**
 * 端到端测试钩子的开关与参数（纯逻辑）。只有设了 JVM 系统属性 {@code -Driffcraft.test.role=sender|receiver} 才启用；
 * 没设时 {@link #ACTIVE} 为 false，各调用点都用 {@code if (TestConfig.ACTIVE)} 守着，{@link TestHooks} 这个类根本不会被加载。
 * <ul>
 * <li>{@code riffcraft.test.role} sender | receiver | loopback（一个客户端既发又收，配合服务器的 loopback）</li>
 * <li>{@code riffcraft.test.loopback=true}（设在专用服务器 JVM 上）服务器把发送者自己的实时音频也发回给他</li>
 * <li>{@code riffcraft.test.clickHz} 每秒几次"咔哒"（默认 1）</li>
 * <li>{@code riffcraft.test.durationSec} 进世界后跑多少秒，然后打汇总（默认 0 = 一直跑）</li>
 * <li>{@code riffcraft.test.quit} 到时间后是否正常退出客户端（默认 true）</li>
 * <li>{@code riffcraft.test.clickMs} / {@code clickFreq} / {@code clickDbfs} 咔哒长度（5 ms）、频率（2000 Hz）、电平（−6 dBFS）</li>
 * <li>{@code riffcraft.test.onsetThreshold} 接收端起音阈值（线性，默认 0.05 ≈ −26 dBFS）</li>
 * <li>{@code riffcraft.test.idleQuitSec} 接收端：收到过咔哒之后连续这么多秒没再收到，就像到时间一样汇总并退出（默认 0 = 不用）</li>
 * <li>{@code riffcraft.test.remoteOut} 接收端：远程混音输出强制用这个设备——{@code #N} = WASAPI 渲染端点枚举顺序里的第 N 个
 * （WasapiProbe --list-only 的 #N），否则名字子串（不区分大小写）。WASAPI 路径和 OpenAL 回退都生效；不设 = 不动</li>
 * <li>{@code riffcraft.test.netDelayMs} / {@code netJitterMs} 接收端人为加的到达延迟/抖动（均匀分布 0..jitter，默认 0）</li>
 * <li>{@code riffcraft.test.desk=true}（发送端 / loopback）J2 录音台冒烟（{@link DeskSmoke}）：右键附近的录音台，没有音轨就录一轨，
 * 有音轨就确认投影在；完成后汇总并退出。只有明确写 true 才开</li>
 * <li>{@code riffcraft.test.shots=true}（发送端 / loopback）界面截图冒烟（{@link ScreenShots}）：把录音台、刻录机界面的夹具状态
 * 放进客户端，按计划逐张截图到 screenshots/ 后退出。只有明确写 true 才开</li>
 * </ul>
 */
public record TestConfig(Role role, double clickHz, int durationSec, boolean quit, double clickMs, double clickFreq,
                         double clickDbfs, float onsetThreshold, int netDelayMs, int netJitterMs, int idleQuitSec, String remoteOut,
                         boolean desk, boolean shots) {
    public enum Role { NONE, SENDER, RECEIVER, LOOPBACK }

    public static final String PREFIX = "riffcraft.test.";
    public static final TestConfig CURRENT = parse(k -> {
        try { return System.getProperty(PREFIX + k); } catch (SecurityException e) { return null; }
    });
    /** 任何钩子都只在它为 true 时才动。 */
    public static final boolean ACTIVE = CURRENT.enabled();
    /** 服务器端：{@code -Driffcraft.test.loopback=true} 时 LiveAudioRelay 也把实时音频发回给发送者自己（默认不发）。 */
    public static final boolean SERVER_LOOPBACK = parseLoopback(k -> {
        try { return System.getProperty(PREFIX + k); } catch (SecurityException e) { return null; }
    });

    /** 只有明确写 true 才开。 */
    public static boolean parseLoopback(Function<String, String> props) {
        return "true".equalsIgnoreCase(props.apply("loopback"));
    }

    public boolean enabled() { return role != Role.NONE; }

    /** 发送端（loopback 角色既发又收）。 */
    public boolean sender() { return role == Role.SENDER || role == Role.LOOPBACK; }

    /** 接收端（loopback 角色既发又收）。 */
    public boolean receiver() { return role == Role.RECEIVER || role == Role.LOOPBACK; }

    /** 录音台冒烟：要会弹（发送端或 loopback），且明确写了 desk=true。 */
    public boolean deskSmoke() { return desk && sender(); }

    /** 界面截图冒烟：发送端或 loopback（要有一个真客户端），且明确写了 shots=true。 */
    public boolean shotsSmoke() { return shots && sender(); }

    /** 单客户端回环：自己的声音经服务器发回给自己（服务器要开 {@link #SERVER_LOOPBACK}）。 */
    public boolean loopback() { return role == Role.LOOPBACK; }

    /** props：不带前缀的键 → 值（null = 没设）。 */
    public static TestConfig parse(Function<String, String> props) {
        String r = props.apply("role");
        Role role = r == null ? Role.NONE : switch (r.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "sender" -> Role.SENDER;
            case "receiver" -> Role.RECEIVER;
            case "loopback" -> Role.LOOPBACK;
            default -> Role.NONE;
        };
        return new TestConfig(role,
                clamp(dbl(props, "clickHz", 1.0), 0.1, 20.0),
                (int) clamp(dbl(props, "durationSec", 0), 0, 86_400),
                !"false".equalsIgnoreCase(props.apply("quit")),
                clamp(dbl(props, "clickMs", 5.0), 0.1, 100.0),
                clamp(dbl(props, "clickFreq", 2000.0), 20.0, 20_000.0),
                clamp(dbl(props, "clickDbfs", -6.0), -60.0, 0.0),
                (float) clamp(dbl(props, "onsetThreshold", 0.05), 0.001, 1.0),
                (int) clamp(dbl(props, "netDelayMs", 0), 0, 2000),
                (int) clamp(dbl(props, "netJitterMs", 0), 0, 2000),
                (int) clamp(dbl(props, "idleQuitSec", 0), 0, 3600),
                blankToNull(props.apply("remoteOut")),
                "true".equalsIgnoreCase(props.apply("desk")),
                "true".equalsIgnoreCase(props.apply("shots")));
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static double dbl(Function<String, String> props, String key, double def) {
        String v = props.apply(key);
        if (v == null) return def;
        try { return Double.parseDouble(v.trim()); } catch (NumberFormatException e) { return def; }
    }

    private static double clamp(double v, double lo, double hi) {
        return v != v ? lo : Math.max(lo, Math.min(hi, v));
    }
}
