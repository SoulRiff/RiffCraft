package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 渲染独占在 JAM BUDDY 上、Minecraft 跟随系统默认（minecraftDevice ""）时，用户把 Windows 的默认播放设备（eMultimedia）
 * 换成 JAM BUDDY：后端要察觉（约每秒查一次），引擎据此重开成共享；不锁定设备，换回去之后下次打开照样能独占。
 */
class ExclusiveDefaultDeviceTest {
    private static final String IN = "Microphone (JAM BUDDY II)", OUT = "Speakers (JAM BUDDY II)";

    private static WasapiBackend open(FakeWasapi f, String mc) throws Exception {
        WasapiBackend b = new WasapiBackend(f, 2000, 500);
        b.open(new WasapiBackend.Options(IN, OUT, 128, 0, true, mc, false));
        return b;
    }

    private static void waitFor(java.util.function.BooleanSupplier c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("timed out");
            Thread.sleep(5);
        }
    }

    @Test void defaultMovingOntoTheExclusiveRenderIsNoticed() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.multimediaDefaultRender = "ren-0";
        WasapiBackend b = open(f, "");
        try {
            assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
            int enumerators = f.enumerators.get();
            Thread.sleep(2300);
            assertFalse(b.renderDefaultConflict(), "default is elsewhere: no conflict");
            assertEquals(enumerators, f.enumerators.get(), "the 1 s check reuses the stream's enumerator");
            f.multimediaDefaultRender = "ren-1";   // 用户把默认播放设备换成 JAM BUDDY
            waitFor(b::renderDefaultConflict, 3000);
            assertEquals(WasapiBackend.Health.OK, b.health(), "the stream itself is fine; the engine decides to reopen");
        } finally {
            b.close();
        }
        assertEquals(0, f.totalLive(), f.balance());
        // 重开：渲染不再独占（Minecraft 现在跟着默认设备到了 JAM BUDDY）
        WasapiBackend again = open(f, "");
        try {
            assertNotEquals(WasapiMode.EXCLUSIVE, again.renderMode(), again.modeSummary());
        } finally {
            again.close();
        }
        // 换回去：不锁定，下次打开又能独占
        f.multimediaDefaultRender = "ren-0";
        WasapiBackend back = open(f, "");
        try {
            assertEquals(WasapiMode.EXCLUSIVE, back.renderMode());
        } finally {
            back.close();
        }
        assertEquals(0, f.totalLive(), f.balance());
    }

    @Test void explicitMinecraftDeviceIsNotAffectedByTheDefault() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.multimediaDefaultRender = "ren-0";
        WasapiBackend b = open(f, "OpenAL Soft on Speakers (Realtek)");
        try {
            assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
            f.multimediaDefaultRender = "ren-1";
            Thread.sleep(2300);
            assertFalse(b.renderDefaultConflict(), "Minecraft is pinned to Realtek; the default does not matter");
        } finally {
            b.close();
        }
    }

    @Test void sharedRenderNeverFlags() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = new WasapiBackend(f, 2000, 500);
        b.open(new WasapiBackend.Options(IN, OUT, 128, 0, false, "", false));
        try {
            assertNotEquals(WasapiMode.EXCLUSIVE, b.renderMode());
            f.multimediaDefaultRender = "ren-1";
            Thread.sleep(2300);
            assertFalse(b.renderDefaultConflict());
        } finally {
            b.close();
        }
    }
}
