package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.DeviceNames;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.RealtimeProcessor;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;

/**
 * 无界面 WASAPI 自检（不需要游戏、不需要吉他）：用普通 {@code java} 在 Windows 上跑，验证原生 WASAPI 层。
 * 不碰任何 Minecraft 类，只用 JNA（和 slf4j-api，WasapiBackend 的日志；没有绑定时是 NOP）。
 *
 * <pre>
 * java -cp "riffcraft.jar;jna-5.14.0.jar;slf4j-api-2.0.9.jar" dev.riffcraft.audio.io.wasapi.WasapiProbe --list-only
 * java -cp ... dev.riffcraft.audio.io.wasapi.WasapiProbe --seconds 15
 * </pre>
 *
 * 选项：{@code --list-only}、{@code --in "<名字>"}、{@code --out "<名字>"}、{@code --mc-device "<名字>"}（"" = 系统默认）、
 * {@code --mode EXCLUSIVE|SHARED_LOW|SHARED}、{@code --seconds N}（默认 10）、{@code --block N}（默认 128）、
 * {@code --sentinel-dir <目录>}（默认 %TEMP%\riffcraft-probe）。
 *
 * <p>安全：处理器把每一块都清零、增益为 0；写设备前计数器层再检查一遍并清零，所以绝不出声。
 * 每个模式结束都 close（独占的声卡随之释放），并核对每个 COM 对象 / 事件 / MMCSS / CoInitialize 都成对释放。
 * 退出码：0 = 所有模式都跑完且干净；1 = 有任何失败（仍然打印全部信息）。
 */
public final class WasapiProbe {
    private static final WasapiMode[] MODES = {WasapiMode.EXCLUSIVE, WasapiMode.SHARED_LOW, WasapiMode.SHARED};

    private WasapiProbe() {}

    public static void main(String[] args) {
        int code;
        try {
            code = run(args, System.out, null);
        } catch (Throwable t) {
            System.out.println("PROBE FATAL: " + t);
            t.printStackTrace(System.out);
            code = 1;
        }
        System.out.flush();
        System.exit(code);
    }

    /** 参数。 */
    record Args(boolean listOnly, String in, String out, String mcDevice, WasapiMode mode, double seconds, int block,
                Path sentinelDir) {
        static Args parse(String[] a) {
            boolean list = false;
            String in = null, out = null, mc = "";
            WasapiMode mode = null;
            double sec = 10;
            int block = 128;
            Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "riffcraft-probe");
            for (int i = 0; i < a.length; i++) {
                String k = a[i];
                switch (k) {
                    case "--list-only" -> list = true;
                    case "--in" -> in = val(a, ++i, k);
                    case "--out" -> out = val(a, ++i, k);
                    case "--mc-device" -> mc = val(a, ++i, k);
                    case "--mode" -> {
                        String v = val(a, ++i, k).toUpperCase(Locale.ROOT).replace('-', '_');
                        mode = WasapiMode.valueOf(v);
                        if (mode == WasapiMode.OPENAL) throw new IllegalArgumentException("--mode must be EXCLUSIVE, SHARED_LOW or SHARED");
                    }
                    case "--seconds" -> sec = Double.parseDouble(val(a, ++i, k));
                    case "--block" -> block = Integer.parseInt(val(a, ++i, k));
                    case "--sentinel-dir" -> dir = Paths.get(val(a, ++i, k));
                    default -> throw new IllegalArgumentException("unknown argument: " + k);
                }
            }
            if (!(sec > 0)) throw new IllegalArgumentException("--seconds must be > 0");
            return new Args(list, in, out, mc, mode, sec, Math.max(16, block), dir);
        }

        private static String val(String[] a, int i, String k) {
            if (i >= a.length) throw new IllegalArgumentException(k + " needs a value");
            return a[i];
        }
    }

    /**
     * 测试缝：{@code apiFactory == null} = 真实原生 API（先检查是不是 64 位 Windows）；测试传假实现。
     * 每个模式调用一次工厂（每个后端一个 API 实例）。返回退出码。
     */
    static int run(String[] argv, PrintStream o, Supplier<WasapiApi> apiFactory) {
        boolean ok = true;
        o.println("=== RiffCraft WASAPI probe ===");
        Args args;
        try {
            args = Args.parse(argv);
        } catch (RuntimeException e) {
            o.println("ERROR bad arguments: " + e.getMessage());
            o.println("usage: WasapiProbe [--list-only] [--in NAME] [--out NAME] [--mc-device NAME] "
                    + "[--mode EXCLUSIVE|SHARED_LOW|SHARED] [--seconds N] [--block N] [--sentinel-dir DIR]");
            return 1;
        }

        // ---- 1. 环境
        o.println("[env] os=" + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " arch=" + System.getProperty("os.arch"));
        o.println("[env] java=" + System.getProperty("java.version") + " vendor=" + System.getProperty("java.vendor")
                + " vm=" + System.getProperty("java.vm.name"));
        o.println("[env] jna=" + jnaVersion());
        o.println("[env] slf4j=" + slf4jStatus());
        o.println("[env] probe jar=" + where(WasapiProbe.class));
        o.println("[env] args=" + String.join(" ", argv));

        if (apiFactory == null) {
            String os = System.getProperty("os.name", "");
            if (!os.toLowerCase(Locale.ROOT).startsWith("windows")) {
                o.println("RESULT not Windows (os.name=" + os + "): WASAPI needs 64-bit Windows; nothing to probe.");
                return 1;
            }
            if (!classPresent("com.sun.jna.Native")) {
                o.println("RESULT JNA is not on the classpath: add jna-5.14.0.jar to -cp.");
                return 1;
            }
            if (!WasapiNative.isSupportedPlatform()) {
                o.println("RESULT WASAPI needs a 64-bit JVM on 64-bit Windows (sun.arch.data.model="
                        + System.getProperty("sun.arch.data.model") + ").");
                return 1;
            }
            if (!classPresent("org.slf4j.LoggerFactory")) {
                o.println("RESULT slf4j-api is not on the classpath: add slf4j-api-2.0.9.jar to -cp "
                        + "(WasapiBackend logs through slf4j; with no binding it is a no-op).");
                return 1;
            }
            apiFactory = NativeWasapiApi::new;
        }

        // ---- 6. 崩溃哨兵（独立目录，绝不碰游戏 config）
        Path lock = args.sentinelDir().resolve("riffcraft-wasapi-probe.lock");
        Path marker = args.sentinelDir().resolve("riffcraft-wasapi-probe.mode");
        CrashSentinel sentinel = new CrashSentinel(lock, System::nanoTime);
        boolean leftover = sentinel.consumeLeftOver();
        String lastMode = "";
        try { if (Files.exists(marker)) lastMode = Files.readString(marker, StandardCharsets.UTF_8).trim(); } catch (Exception ignored) { }
        o.println("[sentinel] dir=" + args.sentinelDir() + " leftoverLock=" + leftover
                + (leftover ? " (previous probe run died inside WASAPI" + (lastMode.isEmpty() ? "" : " during " + lastMode) + ")" : ""));

        // ---- 2. 设备
        List<String> capNames = List.of(), renNames = List.of();
        try {
            WasapiApi api = apiFactory.get();
            capNames = printDevices(o, api, true);
            renNames = printDevices(o, api, false);
        } catch (Throwable t) {
            ok = false;
            o.println("ERROR device enumeration failed: " + t);
            t.printStackTrace(o);
        }

        if (args.listOnly()) {
            o.println("RESULT list-only " + (ok ? "OK" : "FAILED") + " (no stream opened)");
            return ok ? 0 : 1;
        }

        // ---- 3. 每侧设备
        String in = pick(o, "in", args.in(), capNames);
        String out = pick(o, "out", args.out(), renNames);
        o.println("[select] in='" + in + "' out='" + out + "' mcDevice='" + args.mcDevice() + "'"
                + " (\"\" = system default)");

        // ---- 4/5. 每个模式
        List<WasapiMode> modes = args.mode() != null ? List.of(args.mode()) : List.of(MODES);
        int passed = 0;
        for (WasapiMode m : modes) {
            boolean r;
            try {
                r = runMode(o, args, apiFactory, sentinel, marker, m, in, out);
            } catch (Throwable t) {
                r = false;
                o.println("ERROR mode " + m + " threw: " + t);
                t.printStackTrace(o);
            }
            if (r) passed++;
            ok &= r;
        }
        sentinel.disarm();
        try { Files.deleteIfExists(marker); } catch (Exception ignored) { }
        o.println("RESULT " + (ok ? "OK" : "FAILED") + " modesPassed=" + passed + "/" + modes.size());
        return ok ? 0 : 1;
    }

    // ================================================================ 设备

    /** K 菜单同一路径（{@link WasapiBackend#listDevices}），再加 id / 状态 / 默认端点（eConsole、eMultimedia）。 */
    private static List<String> printDevices(PrintStream o, WasapiApi api, boolean input) throws Exception {
        String side = input ? "capture" : "render";
        List<String> kmenu = WasapiBackend.listDevices(api, input);
        o.println("[devices] " + side + " K-menu list (" + kmenu.size() + "): " + kmenu);
        AtomicReference<List<String>> lines = new AtomicReference<>(new ArrayList<>());
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread t = new Thread(() -> {
            boolean init = false;
            try {
                int hr = api.coInitializeMta();
                init = hr >= 0;
                if (!init) throw new IllegalStateException("CoInitializeEx: " + name(hr));
                ComResult<WasapiApi.Enumerator> er = api.createEnumerator();
                if (!er.ok()) throw new IllegalStateException("device enumerator: " + name(er.hr()));
                WasapiApi.Enumerator en = er.value();
                try {
                    int flow = input ? E_CAPTURE : E_RENDER;
                    ComResult<List<MMDeviceEnumerator.DeviceInfo>> lr = en.enumerate(flow);
                    if (!lr.ok()) throw new IllegalStateException("EnumAudioEndpoints: " + name(lr.hr()));
                    List<MMDeviceEnumerator.DeviceInfo> list = lr.value();
                    for (MMDeviceEnumerator.DeviceInfo d : list) {
                        String st = "?";
                        ComResult<WasapiApi.Device> dr = en.device(d.id());
                        if (dr.ok()) {
                            try { st = stateName(dr.value().state()); } finally { dr.value().release(); }
                        } else st = "GetDevice " + name(dr.hr());
                        lines.get().add("[devices] " + side + " name='" + d.name() + "' state=" + st + " id=" + d.id());
                    }
                    for (int role : new int[]{E_CONSOLE, E_MULTIMEDIA}) {
                        String rn = role == E_CONSOLE ? "eConsole" : "eMultimedia";
                        ComResult<WasapiApi.Device> dr = en.defaultDevice(flow, role);
                        if (!dr.ok()) { lines.get().add("[devices] " + side + " default " + rn + ": " + name(dr.hr())); continue; }
                        try {
                            String id = dr.value().id();
                            String nm = "";
                            for (MMDeviceEnumerator.DeviceInfo d : list) if (d.id().equals(id)) nm = d.name();
                            lines.get().add("[devices] " + side + " default " + rn + ": name='" + nm + "' id=" + id);
                        } finally {
                            dr.value().release();
                        }
                    }
                } finally {
                    en.release();
                }
            } catch (Throwable e) {
                err.set(e);
            } finally {
                if (init) {
                    try { api.coUninitialize(); } catch (Throwable ignored) { }
                }
            }
        }, "RiffCraft-WASAPI-Probe-Enum");
        t.setDaemon(true);
        t.start();
        t.join(5000);
        for (String l : lines.get()) o.println(l);
        if (t.isAlive()) throw new IllegalStateException(side + " enumeration timed out (5 s)");
        if (err.get() != null) throw new IllegalStateException(side + " enumeration: " + err.get(), err.get());
        return kmenu;
    }

    private static String stateName(int s) {
        return switch (s) {
            case 0x1 -> "ACTIVE";
            case 0x2 -> "DISABLED";
            case 0x4 -> "NOTPRESENT";
            case 0x8 -> "UNPLUGGED";
            case -1 -> "unknown";
            default -> String.format("0x%X", s);
        };
    }

    private static String pick(PrintStream o, String what, String want, List<String> names) {
        if (want == null || want.isEmpty()) return "";
        String hit = DeviceNames.resolve(want, names);
        if (hit == null || hit.isEmpty()) {
            o.println("[select] WARNING --" + what + " '" + want + "' matched nothing; the backend will use the system default");
            return want;   // 照样交给后端：它会改用默认设备并给出 fallback 警告
        }
        o.println("[select] --" + what + " '" + want + "' -> '" + hit + "'");
        return hit;
    }

    // ================================================================ 一个模式

    private static boolean runMode(PrintStream o, Args args, Supplier<WasapiApi> factory, CrashSentinel sentinel, Path marker,
                                   WasapiMode mode, String in, String out) throws Exception {
        o.println();
        o.println("--- mode " + mode + " (" + args.seconds() + " s, silent output) ---");
        CountingApi api = new CountingApi(factory.get());
        WasapiBackend b = new WasapiBackend(api);
        b.probeFirstMode(mode);
        SilentProcessor proc = new SilentProcessor();
        String result, error = "";
        boolean opened = false;
        try { Files.createDirectories(marker.getParent()); Files.writeString(marker, mode.name()); } catch (Exception ignored) { }
        boolean armed = sentinel.beforeInit();
        long t0 = System.nanoTime();
        Snapshot snap = null;
        WasapiBackend.Health endHealth = null;
        try {
            b.open(new WasapiBackend.Options(in, out, args.block(), 0, true, args.mcDevice(), false));
            opened = true;
            b.start(proc);
            long end = t0 + (long) (args.seconds() * 1e9);
            while (System.nanoTime() < end) {
                Thread.sleep(100);
                sentinel.markHealthy(System.nanoTime());
                if (b.health() != WasapiBackend.Health.OK) break;
            }
            endHealth = b.health();
            snap = Snapshot.of(b);
            result = endHealth == WasapiBackend.Health.OK ? "OK" : "RUN_" + endHealth;
        } catch (WasapiBackend.WasapiException e) {
            result = e.hang() ? "OPEN_HANG" : "OPEN_FAILED";
            error = e.getMessage();
        } catch (Throwable t) {
            result = "ERROR";
            error = String.valueOf(t);
            o.println("ERROR during mode " + mode + ": " + t);
            t.printStackTrace(o);
        } finally {
            try { b.close(); } catch (Throwable t) {
                o.println("ERROR close threw: " + t);
                t.printStackTrace(o);
            }
            sentinel.disarm();
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        String balance = api.balance();
        boolean released = balance.isEmpty() && !b.joinTimedOut();
        boolean silent = api.nonSilentWrites.get() == 0;
        boolean pass = result.equals("OK") && released && silent;

        String ren = snap == null ? "" : snap.line();
        String hot = api.hotLine();
        String line = String.format(Locale.ROOT,
                "PROBE mode=%s result=%s pass=%s ms=%d sentinelArmed=%s %s%s releases=%s joinTimedOut=%s "
                        + "captureWakes=%d renderWakes=%d timeouts=%d waitFailed=%d discontinuities=%d stalls=%d "
                        + "nonSilentWrites=%d processCalls=%d maxAbsIn=%.4f lastHr=%s",
                mode, result, pass, ms, armed, ren, hot, released ? "balanced" : "LEAK[" + balance + "]", b.joinTimedOut(),
                api.capWakes, api.renWakes, api.timeouts, api.waitFailed, api.discontinuities,
                endHealth == WasapiBackend.Health.STALLED ? 1 : 0,
                api.nonSilentWrites.get(), proc.calls, proc.maxAbsIn, b.lastError());
        o.println(line);
        o.println("{");
        o.println("  \"mode\": \"" + mode + "\", \"result\": \"" + result + "\", \"pass\": " + pass + ",");
        if (!error.isEmpty()) o.println("  \"error\": \"" + esc(error) + "\",");
        o.println("  \"lastHr\": \"" + b.lastError() + "\", \"health\": \"" + (endHealth == null ? "n/a" : endHealth) + "\",");
        o.println("  \"modes\": " + (snap == null ? "null" : snap.json()) + ",");
        o.println("  \"chain\": \"" + esc(snap == null ? error : snap.chain) + "\",");
        o.println("  \"hotBinding\": { " + api.hotJson() + " },");
        o.println("  \"counters\": { \"captureWakes\": " + api.capWakes + ", \"renderWakes\": " + api.renWakes
                + ", \"timeouts\": " + api.timeouts + ", \"waitFailed\": " + api.waitFailed
                + ", \"glitches\": " + (snap == null ? -1 : snap.glitches) + ", \"underruns\": " + (snap == null ? -1 : snap.underruns)
                + ", \"drops\": " + (snap == null ? -1 : snap.drops) + ", \"dataDiscontinuity\": " + api.discontinuities
                + ", \"silentPackets\": " + api.silentPackets + ", \"capturePackets\": " + api.capPackets
                + ", \"renderWakesWithoutCapture\": " + (snap == null ? -1 : snap.maxNoCap)
                + ", \"stalled\": " + (endHealth == WasapiBackend.Health.STALLED) + " },");
        o.println("  \"output\": { \"silent\": " + silent + ", \"nonSilentWrites\": " + api.nonSilentWrites.get()
                + ", \"renderWrites\": " + api.renderWrites + ", \"prefillSilent\": " + api.prefills + " },");
        o.println("  \"release\": { \"balanced\": " + released + ", \"acquired\": \"" + api.totals(true)
                + "\", \"released\": \"" + api.totals(false) + "\", \"joinTimedOut\": " + b.joinTimedOut() + " }");
        o.println("}");
        return pass;
    }

    /** 打开后、关闭前的一次快照（关闭后循环体就没了）。 */
    private static final class Snapshot {
        String capMode, renMode, capFmt, renFmt, chain, inName, outName, warning;
        int rate, capPeriod, renPeriod, capBuf, renBuf, glitches, underruns, drops, maxNoCap;
        double rtMs;

        static Snapshot of(WasapiBackend b) {
            Snapshot s = new Snapshot();
            s.capMode = b.captureMode() == null ? "none" : b.captureMode().label();
            s.renMode = b.renderMode() == null ? "none" : b.renderMode().label();
            WasapiFormat.Format cf = b.captureFormat(), rf = b.renderFormat();
            s.capFmt = cf == null ? "?" : cf.kind() + "/" + cf.channels() + "ch/" + cf.rate();
            s.renFmt = rf == null ? "?" : rf.kind() + "/" + rf.channels() + "ch/" + rf.rate();
            s.rate = (int) b.sampleRate();
            s.capPeriod = b.capturePeriodFrames();
            s.renPeriod = b.periodFrames();
            s.capBuf = b.captureBufferFrames();
            s.renBuf = b.renderBufferFrames();
            LatencyEstimate l = b.latency();
            s.rtMs = l.totalMs();
            s.chain = b.modeSummary();
            s.inName = b.inputName();
            s.outName = b.outputName();
            s.warning = b.warning();
            WasapiDuplex d = b.probeDuplex();
            if (d != null) {
                s.glitches = d.glitches();
                s.underruns = d.underruns();
                s.drops = d.drops();
                s.maxNoCap = d.renderWakesWithoutCapture();
            }
            return s;
        }

        private double ms(int frames) { return rate <= 0 ? 0 : frames * 1000.0 / rate; }

        String line() {
            return String.format(Locale.ROOT,
                    "capture=%s render=%s capFmt=%s renFmt=%s rate=%d capPeriod=%d capPeriodMs=%.2f renPeriod=%d renPeriodMs=%.2f "
                            + "capBuffer=%d renBuffer=%d roundTripMs=%.1f glitches=%d underruns=%d drops=%d in='%s' out='%s' chain='%s' ",
                    capMode, renMode, capFmt, renFmt, rate, capPeriod, ms(capPeriod), renPeriod, ms(renPeriod),
                    capBuf, renBuf, rtMs, glitches, underruns, drops, inName, outName, chain);
        }

        String json() {
            return String.format(Locale.ROOT,
                    "{ \"capture\": { \"mode\": \"%s\", \"format\": \"%s\", \"periodFrames\": %d, \"periodMs\": %.2f, \"bufferFrames\": %d, \"device\": \"%s\" }, "
                            + "\"render\": { \"mode\": \"%s\", \"format\": \"%s\", \"periodFrames\": %d, \"periodMs\": %.2f, \"bufferFrames\": %d, \"device\": \"%s\" }, "
                            + "\"rate\": %d, \"roundTripMs\": %.1f, \"warning\": \"%s\" }",
                    capMode, capFmt, capPeriod, ms(capPeriod), capBuf, esc(inName),
                    renMode, renFmt, renPeriod, ms(renPeriod), renBuf, esc(outName), rate, rtMs, esc(warning));
        }
    }

    /** 处理器：输出永远是 0，增益 0。只记录输入峰值（证明采集在走）。 */
    static final class SilentProcessor implements RealtimeProcessor {
        volatile int calls;
        volatile float maxAbsIn;

        @Override public void process(float[] buf, int frames, float[] gains) {
            float m = maxAbsIn;
            for (int i = 0; i < frames; i++) {
                float a = Math.abs(buf[i]);
                if (a > m) m = a;
                buf[i] = 0f;
            }
            maxAbsIn = m;
            gains[0] = 0f;
            gains[1] = 0f;
            calls++;
        }
    }

    // ================================================================ 计数层

    /**
     * 包一层 {@link WasapiApi}：数获取 / 释放（每个包装对象只算一次释放，和真实 Release 的幂等约定一致）、
     * 事件、MMCSS、CoInitialize，等待结果、DATA_DISCONTINUITY，还有输出：写设备前检查全零并强制清零。
     * 热路径上只有 volatile int 自增（只有音频线程写），不分配。
     */
    static final class CountingApi implements WasapiApi {
        enum K { COM, ENUMERATOR, DEVICE, CLIENT, CAPTURE, RENDER, EVENT, MMCSS }

        private final WasapiApi d;
        private final AtomicInteger[] acq = new AtomicInteger[K.values().length], rel = new AtomicInteger[K.values().length];
        volatile int capWakes, renWakes, timeouts, waitFailed, discontinuities, silentPackets, capPackets, renderWrites, prefills;
        final AtomicInteger nonSilentWrites = new AtomicInteger();
        volatile Boolean clientDirect, captureDirect, renderDirect;

        CountingApi(WasapiApi d) {
            this.d = d;
            for (int i = 0; i < acq.length; i++) { acq[i] = new AtomicInteger(); rel[i] = new AtomicInteger(); }
        }

        private void a(K k) { acq[k.ordinal()].incrementAndGet(); }
        private void r(K k) { rel[k.ordinal()].incrementAndGet(); }

        /** 空串 = 全部成对。 */
        String balance() {
            StringBuilder sb = new StringBuilder();
            for (K k : K.values()) {
                int live = acq[k.ordinal()].get() - rel[k.ordinal()].get();
                if (live != 0) sb.append(sb.length() == 0 ? "" : " ").append(k).append('=').append(live);
            }
            return sb.toString();
        }

        String totals(boolean acquired) {
            StringBuilder sb = new StringBuilder();
            for (K k : K.values()) sb.append(sb.length() == 0 ? "" : " ").append(k).append('=')
                    .append((acquired ? acq : rel)[k.ordinal()].get());
            return sb.toString();
        }

        String hotLine() {
            String f = hotBindingFailure();
            return "clientDirect=" + clientDirect + " captureDirect=" + captureDirect + " renderDirect=" + renderDirect
                    + " bindingFailure=" + (f == null ? "none" : "'" + f + "'") + " ";
        }

        String hotJson() {
            String f = hotBindingFailure();
            return "\"clientDirect\": " + clientDirect + ", \"captureDirect\": " + captureDirect + ", \"renderDirect\": "
                    + renderDirect + ", \"failure\": " + (f == null ? "null" : "\"" + esc(f) + "\"");
        }

        @Override public int coInitializeMta() {
            int hr = d.coInitializeMta();
            if (hr >= 0) a(K.COM);
            return hr;
        }

        @Override public void coUninitialize() { r(K.COM); d.coUninitialize(); }

        @Override public long createEvent() {
            long h = d.createEvent();
            if (h != 0) a(K.EVENT);
            return h;
        }

        @Override public void closeHandle(long handle) {
            if (handle != 0) r(K.EVENT);
            d.closeHandle(handle);
        }

        @Override public int waitForSingleObject(long handle, int timeoutMs) { return d.waitForSingleObject(handle, timeoutMs); }

        @Override public int waitForTwo(long h0, long h1, int timeoutMs) {
            int w = d.waitForTwo(h0, h1, timeoutMs);
            if (w == WAIT_OBJECT_0) capWakes++;
            else if (w == WAIT_OBJECT_0 + 1) renWakes++;
            else if (w == WAIT_TIMEOUT) timeouts++;
            else waitFailed++;
            return w;
        }

        @Override public long mmcssEnter(String task) {
            long h = d.mmcssEnter(task);
            if (h != 0) a(K.MMCSS);
            return h;
        }

        @Override public void mmcssLeave(long handle) {
            if (handle != 0) r(K.MMCSS);
            d.mmcssLeave(handle);
        }

        @Override public ComResult<Enumerator> createEnumerator() {
            ComResult<Enumerator> e = d.createEnumerator();
            if (!e.ok()) return e;
            a(K.ENUMERATOR);
            return ComResult.of(e.hr(), new CEnumerator(e.value()));
        }

        @Override public String hotBindingFailure() { return d.hotBindingFailure(); }

        private ComResult<Device> dev(ComResult<Device> r) {
            if (!r.ok()) return r;
            a(K.DEVICE);
            return ComResult.of(r.hr(), new CDevice(r.value()));
        }

        final class CEnumerator implements Enumerator {
            final Enumerator e;
            boolean done;
            CEnumerator(Enumerator e) { this.e = e; }
            @Override public ComResult<List<MMDeviceEnumerator.DeviceInfo>> enumerate(int f) { return e.enumerate(f); }
            @Override public ComResult<Device> defaultDevice(int f) { return dev(e.defaultDevice(f)); }
            @Override public ComResult<Device> defaultDevice(int f, int role) { return dev(e.defaultDevice(f, role)); }
            @Override public ComResult<Device> device(String id) { return dev(e.device(id)); }
            @Override public void release() { if (!done) { done = true; r(K.ENUMERATOR); } e.release(); }
        }

        final class CDevice implements Device {
            final Device v;
            boolean done;
            CDevice(Device v) { this.v = v; }
            @Override public String id() { return v.id(); }
            @Override public int state() { return v.state(); }
            @Override public ComResult<Client> activate() {
                ComResult<Client> c = v.activate();
                if (!c.ok()) return c;
                a(K.CLIENT);
                return ComResult.of(c.hr(), new CClient(c.value()));
            }
            @Override public void release() { if (!done) { done = true; r(K.DEVICE); } v.release(); }
        }

        final class CClient implements Client {
            final Client c;
            boolean done;
            CClient(Client c) { this.c = c; }
            @Override public boolean hasClient3() { return c.hasClient3(); }
            @Override public int isFormatSupportedExclusive(byte[] f) { return c.isFormatSupportedExclusive(f); }
            @Override public ComResult<MixFormat> mixFormat() { return c.mixFormat(); }
            @Override public ComResult<AudioClient.DevicePeriod> devicePeriod() { return c.devicePeriod(); }
            @Override public ComResult<AudioClient.EnginePeriod> sharedModeEnginePeriod(byte[] f) { return c.sharedModeEnginePeriod(f); }
            @Override public ComResult<Integer> currentSharedModeEnginePeriod() { return c.currentSharedModeEnginePeriod(); }
            @Override public int initialize(int sm, int fl, long b, long p, byte[] f) { return c.initialize(sm, fl, b, p, f); }
            @Override public int initializeSharedAudioStream(int fl, int p, byte[] f) { return c.initializeSharedAudioStream(fl, p, f); }
            @Override public ComResult<Integer> bufferSize() { return c.bufferSize(); }
            @Override public ComResult<Long> streamLatency() { return c.streamLatency(); }
            @Override public int setEventHandle(long h) { return c.setEventHandle(h); }
            @Override public int start() { return c.start(); }
            @Override public int stop() { return c.stop(); }
            @Override public int reset() { return c.reset(); }
            @Override public int currentPadding() { return c.currentPadding(); }
            @Override public int paddingFrames() { return c.paddingFrames(); }
            @Override public ComResult<Capture> captureClient(int maxFrames) {
                ComResult<Capture> r = c.captureClient(maxFrames);
                if (!r.ok()) return r;
                a(K.CAPTURE);
                clientDirect = c.isDirect();
                captureDirect = r.value().isDirect();
                return ComResult.of(r.hr(), new CCapture(r.value()));
            }
            @Override public ComResult<Render> renderClient(int maxFrames) {
                ComResult<Render> r = c.renderClient(maxFrames);
                if (!r.ok()) return r;
                a(K.RENDER);
                clientDirect = c.isDirect();
                renderDirect = r.value().isDirect();
                return ComResult.of(r.hr(), new CRender(r.value()));
            }
            @Override public boolean isDirect() { return c.isDirect(); }
            @Override public void release() { if (!done) { done = true; r(K.CLIENT); } c.release(); }
        }

        final class CCapture implements Capture {
            final Capture c;
            boolean done;
            CCapture(Capture c) { this.c = c; }
            @Override public int getNextPacketSize() { return c.getNextPacketSize(); }
            @Override public int nextPacketFrames() { return c.nextPacketFrames(); }
            @Override public int getBuffer() {
                int hr = c.getBuffer();
                if (hr >= 0 && hr != AUDCLNT_S_BUFFER_EMPTY) {
                    capPackets++;
                    int f = c.flags();
                    if ((f & AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY) != 0) discontinuities++;
                    if ((f & AUDCLNT_BUFFERFLAGS_SILENT) != 0) silentPackets++;
                }
                return hr;
            }
            @Override public int frames() { return c.frames(); }
            @Override public int flags() { return c.flags(); }
            @Override public void copy(byte[] dst, int bytes) { c.copy(dst, bytes); }
            @Override public int releaseBuffer(int frames) { return c.releaseBuffer(frames); }
            @Override public boolean isDirect() { return c.isDirect(); }
            @Override public void release() { if (!done) { done = true; r(K.CAPTURE); } c.release(); }
        }

        final class CRender implements Render {
            final Render v;
            boolean done;
            CRender(Render v) { this.v = v; }
            @Override public int getBuffer(int frames) { return v.getBuffer(frames); }
            @Override public void write(byte[] src, int bytes) {
                renderWrites++;
                int n = Math.min(bytes, src.length);
                boolean loud = false;
                for (int i = 0; i < n; i++) if (src[i] != 0) { loud = true; break; }
                if (loud) {
                    nonSilentWrites.incrementAndGet();
                    Arrays.fill(src, 0, n, (byte) 0);   // 安全网：绝不把非零数据送进设备
                }
                v.write(src, bytes);
            }
            @Override public int releaseBuffer(int frames, int flags) {
                if ((flags & AUDCLNT_BUFFERFLAGS_SILENT) != 0) prefills++;
                return v.releaseBuffer(frames, flags);
            }
            @Override public boolean isDirect() { return v.isDirect(); }
            @Override public void release() { if (!done) { done = true; r(K.RENDER); } v.release(); }
        }
    }

    // ================================================================ 小工具

    private static String name(int hr) { return WasapiIds.name(hr); }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }

    private static boolean classPresent(String n) {
        try {
            Class.forName(n, false, WasapiProbe.class.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String jnaVersion() {
        if (!classPresent("com.sun.jna.Native")) return "MISSING (add jna-5.14.0.jar to -cp)";
        try {
            Class<?> n = Class.forName("com.sun.jna.Native", false, WasapiProbe.class.getClassLoader());
            Package p = n.getPackage();
            String v = p == null ? null : p.getImplementationVersion();
            return (v == null ? "?" : v) + " from " + where(n);
        } catch (Throwable t) {
            return "? (" + t + ")";
        }
    }

    private static String slf4jStatus() {
        if (!classPresent("org.slf4j.LoggerFactory")) return "MISSING";
        try {
            Class<?> n = Class.forName("org.slf4j.LoggerFactory", false, WasapiProbe.class.getClassLoader());
            return "api from " + where(n) + " (no binding = NOP; results are printed to stdout)";
        } catch (Throwable t) {
            return "? (" + t + ")";
        }
    }

    private static String where(Class<?> c) {
        try {
            var cs = c.getProtectionDomain().getCodeSource();
            return cs == null || cs.getLocation() == null ? "?" : cs.getLocation().toString();
        } catch (Throwable t) {
            return "?";
        }
    }
}
