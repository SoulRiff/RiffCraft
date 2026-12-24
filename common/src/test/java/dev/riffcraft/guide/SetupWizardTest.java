package dev.riffcraft.guide;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.riffcraft.client.screen.DeviceList;
import dev.riffcraft.guide.SetupWizard.Os;
import dev.riffcraft.guide.SetupWizard.Page;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SetupWizardTest {
    private static SetupWizard at(Page p) {
        SetupWizard w = new SetupWizard();
        while (w.page() != p) w.next();
        return w;
    }

    @Test
    void nextWalksAllPages() {
        SetupWizard w = new SetupWizard();
        assertEquals(Page.INPUT, w.page());
        Page[] want = {Page.SIGNAL, Page.LISTEN, Page.LATENCY, Page.DONE};
        for (Page p : want) {
            assertFalse(w.finished());
            w.next();
            assertEquals(p, w.page());
        }
        assertFalse(w.finished());
        w.next();
        assertTrue(w.finished());
    }

    @Test
    void backStopsAtFirstPageAndKeepsState() {
        SetupWizard w = at(Page.SIGNAL);
        w.onLevel(0.5f, 0.1f, 0);
        w.onLevel(0.5f, 0.1f, 600);
        w.next();
        w.answerEcho(true);
        w.back();
        w.back();
        w.back();
        assertEquals(Page.INPUT, w.page());
        assertTrue(w.signalSeen());
        assertTrue(w.showEchoHelp());
        assertFalse(w.finished());
    }

    @Test
    void skipFinishesFromAnyPage() {
        for (Page p : Page.values()) {
            SetupWizard w = at(p);
            w.skip();
            assertTrue(w.finished(), p.name());
        }
    }

    @Test
    void signalNeedsHalfSecond() {
        SetupWizard w = new SetupWizard();
        w.onLevel(0.5f, 0.1f, 0);
        w.onLevel(0.5f, 0.1f, 499);
        assertFalse(w.signalSeen());
        w.onLevel(0.5f, 0.1f, 500);
        assertTrue(w.signalSeen());

        // 中途低于门线：重新计时
        SetupWizard v = new SetupWizard();
        v.onLevel(0.5f, 0.1f, 0);
        v.onLevel(0.5f, 0.1f, 400);
        v.onLevel(0.05f, 0.1f, 450);
        v.onLevel(0.5f, 0.1f, 600);
        v.onLevel(0.5f, 0.1f, 1000);
        assertFalse(v.signalSeen());
        v.onLevel(0.5f, 0.1f, 1100);
        assertTrue(v.signalSeen());
    }

    @Test
    void signalGateIgnoresHumBelowFloor() {
        // 默认噪声门 −62 dB 太低：按 −40 dB 判；噪声门设得更高就用噪声门
        assertEquals(0.01f, SetupWizard.signalGate(-62), 1e-6f);
        assertEquals(0.1f, SetupWizard.signalGate(-20), 1e-6f);
    }

    @Test
    void silentHelpAfterTenSeconds() {
        long t0 = 50_000;
        SetupWizard w = at(Page.SIGNAL);
        assertFalse(w.showSilentHelp(t0));          // 第一次看这页的时刻就是 t0
        assertFalse(w.showSilentHelp(t0 + 9_999));
        assertTrue(w.showSilentHelp(t0 + 10_000));

        // 已经有信号：不提示
        SetupWizard s = at(Page.SIGNAL);
        s.showSilentHelp(t0);
        s.onLevel(0.5f, 0.1f, t0);
        s.onLevel(0.5f, 0.1f, t0 + 500);
        assertFalse(s.showSilentHelp(t0 + 20_000));

        // 不在 SIGNAL 页：不提示
        SetupWizard o = new SetupWizard();
        o.showSilentHelp(0);
        assertFalse(o.showSilentHelp(60_000));
    }

    @Test
    void silentHelpKeyPerOs() throws IOException {
        Set<String> keys = new HashSet<>();
        for (Os os : Os.values()) keys.add(SetupWizard.silentHelpKey(os));
        assertEquals(Os.values().length, keys.size());
        for (String lang : new String[]{"zh_cn", "en_us"}) {
            JsonObject l = lang(lang);
            for (String k : keys) assertTrue(l.has(k), lang + " missing " + k);
        }
    }

    @Test
    void everyPageTitleIsTranslated() throws IOException {
        for (String lang : new String[]{"zh_cn", "en_us"}) {
            JsonObject l = lang(lang);
            for (Page p : Page.values()) {
                assertTrue(l.has(SetupWizard.titleKey(p)), lang + " " + p);
                assertTrue(l.has(SetupWizard.bodyKey(p)), lang + " " + p);
            }
        }
    }

    @Test
    void echoAnswerOnlyShowsHelp() {
        SetupWizard w = at(Page.LISTEN);
        assertFalse(w.showEchoHelp());
        w.answerEcho(true);
        assertTrue(w.showEchoHelp());
        assertEquals(Page.LISTEN, w.page());
        assertFalse(w.finished());
        w.answerEcho(false);
        assertFalse(w.showEchoHelp());
        // 状态机只有这些对外的读法，没有任何会改设置的输出
        for (var m : SetupWizard.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(m.getModifiers())) continue;
            assertFalse(m.getName().startsWith("set") || m.getName().startsWith("apply"), m.getName());
        }
    }

    @Test
    void noDevicesStillCompletes() {
        DeviceList none = DeviceList.of(List.of(), "Some Interface", true);
        assertEquals("", none.selected());       // 只剩"系统默认"
        assertEquals("", none.advance());        // 点按钮不抛异常
        assertEquals(1, none.size());
        SetupWizard w = new SetupWizard();
        for (int i = 0; i < 5; i++) w.next();
        assertTrue(w.finished());
    }

    @Test
    void deviceListMatchesKMenuRules() {
        // 输入：按 DeviceNames 宽松匹配；输出：只认完全一致；找不到都回到默认
        DeviceList in = DeviceList.of(List.of("OpenAL Soft on Mic (X)", "B"), "Mic (X)", true);
        assertEquals("OpenAL Soft on Mic (X)", in.selected());
        assertEquals("B", in.advance());
        assertEquals("", in.advance());
        DeviceList out = DeviceList.of(List.of("OpenAL Soft on Mic (X)"), "Mic (X)", false);
        assertEquals("", out.selected());
    }

    private static JsonObject lang(String lang) throws IOException {
        try (InputStream in = SetupWizardTest.class.getResourceAsStream("/assets/riffcraft/lang/" + lang + ".json")) {
            assertNotNull(in, lang);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
