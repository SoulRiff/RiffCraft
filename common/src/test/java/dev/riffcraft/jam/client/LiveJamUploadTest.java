package dev.riffcraft.jam.client;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 什么时候编码并上传自己的演奏（纯判定），以及"附近玩家能听到你"的一次性提示。 */
class LiveJamUploadTest {
    // uploadAllowed(session, shareLive, serverHasChannel, serverEnabled, singleplayer, publishedToLan)

    @Test void uploadsOnlyWhenEverythingAgrees() {
        assertTrue(LiveJam.uploadAllowed(true, true, true, true, false, false), "dedicated 0.1.1 server, live audio on");
        assertFalse(LiveJam.uploadAllowed(false, true, true, true, false, false), "not in a session");
    }

    @Test void oldServerWithoutTheChannelGetsNothing() {
        // 0.1.0 服务器：没有 live_audio_up 频道，也不会发 LiveAudioConfig
        assertFalse(LiveJam.uploadAllowed(true, true, false, false, false, false));
        assertFalse(LiveJam.uploadAllowed(true, true, false, true, false, false), "flag alone is not enough");
    }

    @Test void serverMustSayLiveAudioIsEnabled() {
        assertFalse(LiveJam.uploadAllowed(true, true, true, false, false, false), "liveAudio.enabled = false (or no config yet)");
    }

    @Test void shareLiveOffMeansNoUpload() {
        assertFalse(LiveJam.uploadAllowed(true, false, true, true, false, false));
    }

    @Test void soloSingleplayerSkipsTheEncoderUntilPublishedToLan() {
        assertFalse(LiveJam.uploadAllowed(true, true, true, true, true, false), "singleplayer, not on LAN");
        assertTrue(LiveJam.uploadAllowed(true, true, true, true, true, true), "opened to LAN");
    }

    @Test void serverConfigFlagIsRememberedUntilLogout() {
        ServerLiveAudio.reset();
        assertFalse(ServerLiveAudio.enabled(), "no config received yet → off");
        ServerLiveAudio.update(true, 32);
        assertTrue(ServerLiveAudio.enabled());
        assertEquals(32, ServerLiveAudio.range());
        ServerLiveAudio.update(false, 48);
        assertFalse(ServerLiveAudio.enabled());
        ServerLiveAudio.update(true, 48);
        ServerLiveAudio.reset();
        assertFalse(ServerLiveAudio.enabled());
    }

    @Test void sharingIsOffUntilThePlayerTurnsItOnEvenWithAnOldConfig(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        // 0.2.0 存过盘的配置：shareLive=true 是默认值写进去的，不能当成玩家同意
        java.nio.file.Files.writeString(dir.resolve("riffcraft-client.json"), "{\"play\":{\"shareLive\":true,\"hearOthers\":false}}");
        dev.riffcraft.ClientConfig.reloadFrom(dir);
        assertFalse(dev.riffcraft.ClientConfig.SHARE_LIVE.get());
        assertFalse(dev.riffcraft.ClientConfig.MIC_CONSENT.get(), "upgraded players are asked too");
        assertFalse(dev.riffcraft.ClientConfig.HEAR_OTHERS.get(), "other settings are kept");
        dev.riffcraft.ClientConfig.SHARE_LIVE.set(true);
        dev.riffcraft.ClientConfig.MIC_CONSENT.set(true);
        dev.riffcraft.ClientConfig.reloadFrom(dir);
        assertTrue(dev.riffcraft.ClientConfig.SHARE_LIVE.get(), "the player's own choice is remembered");
        assertTrue(dev.riffcraft.ClientConfig.MIC_CONSENT.get());
    }

    @Test void offNoticeOnlyWhenItWouldHelpAndOnlyOnce() {
        assertTrue(LiveShareNotice.offNoticeDue(true, false, true, false));
        assertFalse(LiveShareNotice.offNoticeDue(false, false, true, false), "not playing");
        assertFalse(LiveShareNotice.offNoticeDue(true, true, true, false), "already sharing");
        assertFalse(LiveShareNotice.offNoticeDue(true, false, false, false), "singleplayer or server without live audio");
        assertFalse(LiveShareNotice.offNoticeDue(true, false, true, true), "shown before");
    }

    // ---------------- 一次性提示：每个服务器只提示一次

    @Test void noticeShowsOncePerServer() {
        List<String> store = new ArrayList<>();
        assertTrue(LiveShareNotice.take("play.example.net", () -> store, v -> { store.clear(); store.addAll(v); }));
        assertFalse(LiveShareNotice.take("play.example.net", () -> store, v -> { store.clear(); store.addAll(v); }), "same server: once");
        assertTrue(LiveShareNotice.take("other.example.net:25570", () -> store, v -> { store.clear(); store.addAll(v); }));
        assertEquals(List.of("play.example.net", "other.example.net:25570"), store);
    }

    @Test void noticeMemoryIsBounded() {
        List<String> store = new ArrayList<>();
        for (int i = 0; i < LiveShareNotice.MAX_REMEMBERED + 10; i++) {
            assertTrue(LiveShareNotice.take("s" + i, () -> store, v -> { store.clear(); store.addAll(v); }));
        }
        assertEquals(LiveShareNotice.MAX_REMEMBERED, store.size());
        assertEquals("s" + (LiveShareNotice.MAX_REMEMBERED + 9), store.get(store.size() - 1), "newest kept, oldest dropped");
    }

    @Test void serverKeyIsTheAddressOrTheLocalWorld() {
        assertEquals("play.example.net", LiveShareNotice.serverKey(false, null, " Play.Example.NET "));
        assertEquals("local:My World", LiveShareNotice.serverKey(true, "My World", null));
        assertEquals("unknown", LiveShareNotice.serverKey(false, null, null));
    }

    @Test void validEntries() {
        assertTrue(LiveShareNotice.validEntry("play.example.net"));
        assertFalse(LiveShareNotice.validEntry(""));
        assertFalse(LiveShareNotice.validEntry("x".repeat(300)));
    }
}
