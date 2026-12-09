package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** WasapiProbe 走假 WasapiApi（测试缝）：每个模式都有摘要、输出静音、释放成对、哨兵用独立目录。 */
class WasapiProbeTest {
    @TempDir Path tmp;

    private record Run(int code, String out, List<FakeWasapi> fakes) {}

    private Run run(String... args) {
        List<FakeWasapi> fakes = new ArrayList<>();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(bos, true, StandardCharsets.UTF_8);
        List<String> a = new ArrayList<>(List.of(args));
        a.add("--sentinel-dir");
        a.add(tmp.toString());
        int code = WasapiProbe.run(a.toArray(new String[0]), ps, () -> {
            FakeWasapi f = new FakeWasapi();
            synchronized (fakes) { fakes.add(f); }
            return f;
        });
        return new Run(code, bos.toString(StandardCharsets.UTF_8), fakes);
    }

    private static List<String> probeLines(String out) {
        List<String> l = new ArrayList<>();
        for (String s : out.split("\n")) if (s.startsWith("PROBE ")) l.add(s);
        return l;
    }

    private static String kv(String line, String key) {
        Matcher m = Pattern.compile("(?:^| )" + key + "=(\\S+)").matcher(line);
        assertTrue(m.find(), key + " missing in " + line);
        return m.group(1);
    }

    @Test
    void runsEveryModeSilentlyAndReleasesEverything() {
        Run r = run("--seconds", "0.3", "--in", "JAM BUDDY", "--out", "Speakers (JAM BUDDY II)");
        System.out.println(r.out());   // 留在测试报告里，方便看真实格式
        assertEquals(0, r.code(), r.out());
        List<String> lines = probeLines(r.out());
        assertEquals(3, lines.size(), r.out());
        String[] modes = {"EXCLUSIVE", "SHARED_LOW", "SHARED"};
        for (int i = 0; i < 3; i++) {
            String l = lines.get(i);
            assertEquals(modes[i], kv(l, "mode"));
            assertEquals("OK", kv(l, "result"), l);
            assertEquals("true", kv(l, "pass"), l);
            assertEquals("balanced", kv(l, "releases"), l);
            assertEquals("0", kv(l, "nonSilentWrites"), l);
            assertTrue(Integer.parseInt(kv(l, "renderWakes")) > 0, l);
            assertTrue(Integer.parseInt(kv(l, "captureWakes")) > 0, l);
            assertTrue(Integer.parseInt(kv(l, "processCalls")) > 0, "silent processor was installed: " + l);
        }
        // 明确选的 JAM BUDDY 输出（不是默认设备）：渲染独占；其余模式按起点
        assertEquals("exclusive", kv(lines.get(0), "capture"));
        assertEquals("exclusive", kv(lines.get(0), "render"));
        assertEquals("shared-low", kv(lines.get(1), "render"));
        assertEquals("shared", kv(lines.get(2), "capture"));
        assertTrue(lines.get(2).contains("skipped (probe starts at shared)"), lines.get(2));
        // JSON-ish 摘要块：每个模式一个
        assertEquals(3, count(r.out(), "\"output\": { \"silent\": true"), r.out());
        assertEquals(3, count(r.out(), "\"release\": { \"balanced\": true"), r.out());
        assertTrue(r.out().contains("[select] --in 'JAM BUDDY' -> 'Microphone (JAM BUDDY II)'"), r.out());
        assertTrue(r.out().contains("[sentinel] dir=" + tmp + " leftoverLock=false"), r.out());
        assertTrue(r.out().contains("RESULT OK modesPassed=3/3"), r.out());
        // 假实现自己的账：每个实例都成对
        for (FakeWasapi f : r.fakes()) assertEquals(0, f.totalLive(), f.balance());
        assertFalse(Files.exists(tmp.resolve("riffcraft-wasapi-probe.lock")), "sentinel disarmed");
    }

    @Test
    void defaultOutputCannotBeExclusiveAndSaysWhy() {
        Run r = run("--seconds", "0.2", "--mode", "exclusive");
        assertEquals(0, r.code(), r.out());
        List<String> lines = probeLines(r.out());
        assertEquals(1, lines.size());
        assertEquals("exclusive", kv(lines.get(0), "capture"));
        assertEquals("shared-low", kv(lines.get(0), "render"));
        assertTrue(lines.get(0).contains("output is the system default device"), lines.get(0));
    }

    @Test
    void listOnlyEnumeratesAndOpensNothing() {
        Run r = run("--list-only");
        assertEquals(0, r.code(), r.out());
        assertTrue(r.out().contains("[devices] capture name='Microphone (JAM BUDDY II)' state=unknown id=cap-1"), r.out());
        assertTrue(r.out().contains("[devices] render default eConsole: name='Speakers (Realtek)' id=ren-0"), r.out());
        assertTrue(r.out().contains("[devices] render default eMultimedia:"), r.out());
        assertTrue(r.out().contains("K-menu list (2)"), r.out());
        assertTrue(probeLines(r.out()).isEmpty());
        for (FakeWasapi f : r.fakes()) {
            assertTrue(f.clients.isEmpty(), "no audio client activated");
            assertEquals(0, f.totalLive(), f.balance());
        }
    }

    @Test
    void openFailureIsReportedWithExitCodeOne() {
        List<FakeWasapi> fakes = new ArrayList<>();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int code = WasapiProbe.run(new String[]{"--seconds", "0.2", "--mode", "SHARED", "--sentinel-dir", tmp.toString()},
                new PrintStream(bos, true, StandardCharsets.UTF_8), () -> {
                    FakeWasapi f = new FakeWasapi();
                    if (!fakes.isEmpty()) f.fail("activate:render", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
                    fakes.add(f);
                    return f;
                });
        String out = bos.toString(StandardCharsets.UTF_8);
        assertEquals(1, code, out);
        String l = probeLines(out).get(0);
        assertEquals("OPEN_FAILED", kv(l, "result"));
        assertEquals("balanced", kv(l, "releases"), l);
        assertTrue(out.contains("AUDCLNT_E_DEVICE_IN_USE"), out);
        assertTrue(out.contains("RESULT FAILED modesPassed=0/1"), out);
    }

    @Test
    void leftoverLockIsReported() throws Exception {
        Files.writeString(tmp.resolve("riffcraft-wasapi-probe.lock"), "wasapi-init\n");
        Files.writeString(tmp.resolve("riffcraft-wasapi-probe.mode"), "EXCLUSIVE");
        Run r = run("--list-only");
        assertTrue(r.out().contains("leftoverLock=true (previous probe run died inside WASAPI during EXCLUSIVE)"), r.out());
    }

    @Test
    void listOnlyPrintsIndices() {
        Run r = run("--list-only");
        assertTrue(r.out().contains("[devices] capture #1 'Microphone (JAM BUDDY II)'  (--in-index 1)"), r.out());
        assertTrue(r.out().contains("[devices] render #0 'Speakers (Realtek)'"), r.out());
    }

    @Test
    void devicesCanBePickedByIndexAndDiagnosticsArePrinted() {
        Run r = run("--seconds", "0.3", "--mode", "SHARED", "--in-index", "1", "--out-index", "1", "--mc-device-index", "0");
        assertEquals(0, r.code(), r.out());
        assertTrue(r.out().contains("[select] --in-index 1 -> 'Microphone (JAM BUDDY II)'"), r.out());
        assertTrue(r.out().contains("[select] --out-index 1 -> 'Speakers (JAM BUDDY II)'"), r.out());
        assertTrue(r.out().contains("mcDevice='Speakers (Realtek)'"), r.out());
        assertTrue(r.out().contains("DIAG mode=SHARED capture: packets="), r.out());
        assertTrue(r.out().contains("underruns="), r.out());
        assertTrue(r.out().contains("DIAG mode=SHARED wakeMs capture min/avg/max="), r.out());
        assertTrue(r.out().contains("DIAG mode=SHARED input("), r.out());
        assertTrue(r.out().contains("HINT mode=SHARED capture delivered"), r.out());
        assertTrue(r.out().contains("\"diag\": {"), r.out());
        // 探针 2：两个"输入峰值"定义不同，名字要说清楚（处理器看到的 vs 采集原始值）
        assertTrue(r.out().contains(" maxAbsProcessorIn="), r.out());
        assertFalse(r.out().contains(" maxAbsIn="), r.out());
        assertTrue(r.out().contains("DIAG mode=SHARED input(") && r.out().contains("): rawMax="), r.out());
        assertTrue(r.out().contains("renderPadding min/max=") && r.out().contains("fill target "), r.out());
    }

    @Test
    void indexOutOfRangeFails() {
        Run r = run("--seconds", "0.2", "--in-index", "9");
        assertEquals(1, r.code());
        assertTrue(r.out().contains("--in-index 9 is out of range (2 devices"), r.out());
    }

    @Test
    void flagNamesAreReadable() {
        assertEquals("DISCONTINUITY|SILENT|TIMESTAMP_ERROR", WasapiProbe.flagNames(7));
        assertEquals("0", WasapiProbe.flagNames(0));
    }

    @Test
    void badArgumentsExitOne() {
        Run r = run("--bogus");
        assertEquals(1, r.code());
        assertTrue(r.out().contains("unknown argument: --bogus"), r.out());
    }

    /**
     * 看门狗：假绑定层的独占循环一直欠载（像 iVCam），探针只报告（[watchdog] tripped + JSON），不改模式、不写游戏的锁定。
     * 每个模式打印一次 describe()（探针里 slf4j 是 NOP，"WASAPI started" 那行不会出现）；JSON 里有积压 / 平滑积压 / 流延迟 / 周期。
     */
    @Test
    void reportsTheWatchdogDescribeAndLatencyParts() {
        Run r = run("--seconds", "5", "--mode", "EXCLUSIVE", "--in", "JAM BUDDY", "--out", "Speakers (JAM BUDDY II)");
        String out = r.out();
        assertTrue(out.contains("[describe] WASAPI started: capture=exclusive render=exclusive"), out);
        assertTrue(out.contains("[watchdog] tripped "), out);
        assertTrue(out.contains("\"watchdogTripped\": true"), out);
        for (String k : new String[]{"\"backlog\": ", "\"backlogAvg\": ", "\"capLatMs\": 1.00", "\"renLatMs\": 1.00",
                "\"capPeriodMs\": 3.00", "\"renPeriodMs\": 3.00", "\"startupRawPeaks\": [", "\"startupProcPeaks\": [", "\"captureHoldFrames\": 38400"})
            assertTrue(out.contains(k), k + " missing:\n" + out);
        assertEquals("exclusive", kv(probeLines(out).get(0), "capture"), "probe only reports; it does not switch modes");
        try (var files = Files.list(tmp)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().contains("lockout")), "probe never writes a lock-out");
        } catch (java.io.IOException e) { fail(e); }
    }

    @Test
    void sharedRunsReportTheWatchdogAsNotTripped() {
        Run r = run("--seconds", "0.3", "--mode", "SHARED_LOW", "--in", "JAM BUDDY", "--out", "Speakers (JAM BUDDY II)");
        assertTrue(r.out().contains("\"watchdogTripped\": false"), r.out());
        assertFalse(r.out().contains("[watchdog] tripped"), r.out());
        assertTrue(r.out().contains("[describe] WASAPI started: capture=shared-low render=shared-low"), r.out());
    }

    private static int count(String s, String sub) {
        int n = 0;
        for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + 1)) n++;
        return n;
    }

    /**
     * 终审 W2：真机上 PROBE 行 underruns=0，DIAG 却是 ringEmpty=5 gatePriming=2。原因：流出错（电池没电 → 设备失效）后音频线程
     * 把循环体拆掉了，PROBE / JSON 的计数快照从后端现取循环体，拿到 null 就全是 0；DIAG 读的是打开时留下的那个循环体。
     * 现在两边读同一个循环体、同一时刻（音频线程 join 之后），数字必须一致。
     */
    @Test
    void probeCountersMatchTheDiagEvenAfterTheStreamFails() {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(bos, true, StandardCharsets.UTF_8);
        int code = WasapiProbe.run(new String[]{"--seconds", "1.5", "--mode", "EXCLUSIVE", "--in", "JAM BUDDY",
                "--out", "Speakers (JAM BUDDY II)", "--sentinel-dir", tmp.toString()}, ps, () -> {
            FakeWasapi f = new FakeWasapi();
            Thread t = new Thread(() -> {
                try { Thread.sleep(400); } catch (InterruptedException e) { return; }
                f.renderHr = WasapiIds.AUDCLNT_E_DEVICE_INVALIDATED;   // 跑到一半设备没了
            });
            t.setDaemon(true);
            t.start();
            return f;
        });
        String out = bos.toString(StandardCharsets.UTF_8);
        String probe = probeLines(out).get(0);
        assertTrue(probe.contains("result=RUN_DISCONNECTED"), probe);
        String diag = null;
        for (String l : out.split("\n")) if (l.startsWith("DIAG mode=EXCLUSIVE glitches(real)=")) diag = l;
        assertNotNull(diag, out);
        int diagUnderruns = Integer.parseInt(kv(diag, "underruns"));
        assertTrue(diagUnderruns > 0, "the fake's exclusive loop underruns: " + diag);
        assertEquals(diagUnderruns, Integer.parseInt(kv(probe, "underruns")), "PROBE vs DIAG\n" + probe + "\n" + diag);
        assertTrue(out.contains("\"underruns\": " + diagUnderruns + ","), "JSON counters agree too:\n" + out);
        assertNotEquals(0, code, "a failed run is not a pass");
    }

    @Test
    void remoteOutputModeOpensOnlyTheSharedRemoteStreamAndReportsIt() {
        Run r = run("--remote-output", "--seconds", "0.3");
        assertEquals(0, r.code(), r.out());
        assertTrue(r.out().contains("[remote] opened 'Speakers (Realtek)' WASAPI shared-low"), r.out());
        assertTrue(r.out().contains("PROBE remote-output mode=shared-low period=128 buffer=256"), r.out());
        assertTrue(r.out().contains("RESULT remote-output OK"), r.out());
        assertTrue(r.out().contains("hot path: client direct=true render direct=true"), r.out());
        FakeWasapi f = r.fakes().get(r.fakes().size() - 1);
        assertNull(f.lastClient("capture"), "no capture stream");
        assertEquals(0, f.totalLive(), f.balance());
    }
}
