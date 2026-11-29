package dev.riffcraft.jam.net;

import dev.riffcraft.ServerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static dev.riffcraft.jam.net.LiveAudioRelay.Candidate;
import static dev.riffcraft.jam.net.LiveAudioRelay.Drop;
import static dev.riffcraft.jam.net.LiveAudioRelay.Pos;
import static org.junit.jupiter.api.Assertions.*;

class LiveAudioRelayTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final Pos ORIGIN = new Pos(0, 64, 0);

    private static Candidate c(int id, String level, double x, double z, boolean tracking) {
        return new Candidate(id, level, new Pos(x, 64, z), tracking);
    }

    private static List<Integer> ids(List<Candidate> l) { return l.stream().map(Candidate::id).toList(); }

    // ---- select ----

    @Test
    void selectsWithinRangeExcludingSender() {
        var cands = List.of(
                c(1, OVERWORLD, 0, 0, true),        // the sender
                c(2, OVERWORLD, 10, 0, true),
                c(3, OVERWORLD, 48, 0, true),       // exactly on the boundary: in
                c(4, OVERWORLD, 48.5, 0, true));    // out
        assertEquals(List.of(2, 3), ids(LiveAudioRelay.select(ORIGIN, OVERWORLD, 1, cands, 48)));
    }

    @Test
    void rangeIsThreeDimensionalDistance() {
        var far = new Candidate(2, OVERWORLD, new Pos(0, 64 + 30, 40), true);   // 50 blocks
        assertTrue(LiveAudioRelay.select(ORIGIN, OVERWORLD, 1, List.of(far), 48).isEmpty());
        assertEquals(1, LiveAudioRelay.select(ORIGIN, OVERWORLD, 1, List.of(far), 50).size());
    }

    @Test
    void excludesOtherLevelsAndNonTracking() {
        var cands = List.of(
                c(2, NETHER, 1, 0, true),           // other dimension
                c(3, OVERWORLD, 1, 0, false),       // not tracking the sender
                c(4, OVERWORLD, 1, 0, true));
        assertEquals(List.of(4), ids(LiveAudioRelay.select(ORIGIN, OVERWORLD, 1, cands, 48)));
    }

    @Test
    void nobodyAroundMeansEmpty() {
        assertTrue(LiveAudioRelay.select(ORIGIN, OVERWORLD, 1, List.of(), 48).isEmpty());
    }

    // ---- admit ----

    private static Drop admit(LiveAudioRelay.State s, long now, int bytes, boolean enabled, boolean playing, boolean spectOrDead, int bps) {
        return s.admit(now, bytes, enabled, playing, spectOrDead, bps);
    }

    @Test
    void acceptsNormalPacket() {
        var s = new LiveAudioRelay.State();
        assertNull(admit(s, 0, 100, true, true, false, 16384));
    }

    @Test
    void disabledByConfig() {
        var s = new LiveAudioRelay.State();
        assertEquals(Drop.DISABLED, admit(s, 0, 100, false, true, false, 16384));
    }

    @Test
    void rejectsWhenNotPlaying() {
        var s = new LiveAudioRelay.State();
        assertEquals(Drop.NOT_PLAYING, admit(s, 0, 100, true, false, false, 16384));
    }

    @Test
    void rejectsSpectatorOrDead() {
        var s = new LiveAudioRelay.State();
        assertEquals(Drop.SPECTATOR_OR_DEAD, admit(s, 0, 100, true, true, true, 16384));
    }

    @Test
    void rateLimitedOverBudgetInOneSecond() {
        var s = new LiveAudioRelay.State();
        int bps = 4096;
        long t = 0;
        int sent = 0;
        // 400-byte packets every 20 ms = 20000 B/s, over the 4096 B/s cap
        for (int i = 0; i < 50; i++, t += 20) {
            if (admit(s, t, 400, true, true, false, bps) == null) sent += 400;
        }
        assertTrue(sent <= bps, "admitted " + sent + " bytes in 1 s");
        assertTrue(sent >= bps - 2 * (400 + LiveAudioRelay.PACKET_OVERHEAD), "should use most of the budget, got " + sent);
        assertEquals(Drop.RATE_LIMITED, admit(s, t - 20, 400, true, true, false, bps));
    }

    @Test
    void tinyFrameSpamIsCappedAtSixtyPacketsPerSecond() {
        var s = new LiveAudioRelay.State();
        int ok = 0;
        // 1-byte frames, 1000 packets in one second, huge byte budget
        for (int i = 0; i < 1000; i++) if (admit(s, i, 1, true, true, false, 65536) == null) ok++;
        assertEquals(LiveAudioRelay.MAX_PACKETS_PER_SECOND, ok);
    }

    @Test
    void perPacketOverheadIsCharged() {
        var s = new LiveAudioRelay.State();
        int ok = 0;
        for (int i = 0; i < 60; i++) if (admit(s, i, 1, true, true, false, 1000) == null) ok++;
        assertEquals(1000 / (1 + LiveAudioRelay.PACKET_OVERHEAD), ok);   // 60 would fit without overhead
    }

    @Test
    void heldItemRuleMatchesPlayRules() {
        assertTrue(LiveAudioRelay.heldOk(true, false, true, true));
        assertFalse(LiveAudioRelay.heldOk(true, false, true, false));    // not strung
        assertFalse(LiveAudioRelay.heldOk(false, false, true, true));    // no pick
        assertFalse(LiveAudioRelay.heldOk(false, true, false, true));    // guitar in main hand
        assertFalse(LiveAudioRelay.heldOk(true, false, false, true));    // no guitar
    }

    @Test
    void budgetRecoversAfterTheWindowSlides() {
        var s = new LiveAudioRelay.State();
        int bps = 4096;
        for (int i = 0; i < 10; i++) admit(s, 0, 400, true, true, false, bps);
        assertEquals(Drop.RATE_LIMITED, admit(s, 500, 400, true, true, false, bps));
        assertNull(admit(s, 1100, 400, true, true, false, bps));
    }

    @Test
    void normalSpeechRateNeverLimited() {
        var s = new LiveAudioRelay.State();
        // 2 frames x 120 bytes per 40 ms packet = 6000 B/s, under the default 16384
        for (long t = 0; t < 10_000; t += 40) assertNull(admit(s, t, 240, true, true, false, 16384));
    }

    @Test
    void dropsAreCountedAndLoggedOncePerMinute() {
        var s = new LiveAudioRelay.State();
        for (int i = 0; i < 5; i++) admit(s, i, 10, false, true, false, 16384);
        assertEquals(5, s.dropped());
        assertTrue(s.shouldLog(1000));         // first one logs
        assertFalse(s.shouldLog(30_000));
        assertTrue(s.shouldLog(61_001));
    }

    @Test
    void forgetRemovesPlayerState() {
        UUID id = UUID.randomUUID();
        var s = LiveAudioRelay.state(id);
        assertSame(s, LiveAudioRelay.state(id));
        LiveAudioRelay.forget(id);
        assertNotSame(s, LiveAudioRelay.state(id));
        LiveAudioRelay.forget(id);
    }

    // ---- server config ----

    @Test
    void serverConfigDefaultsAndClamps(@TempDir Path dir) throws Exception {
        ServerConfig.reloadFrom(dir);
        assertTrue(ServerConfig.LIVE_AUDIO_ENABLED.get());
        assertEquals(48, ServerConfig.LIVE_AUDIO_RANGE.get());
        assertEquals(16384, ServerConfig.LIVE_AUDIO_MAX_BPS.get());
        java.nio.file.Files.writeString(dir.resolve("riffcraft-server.json"),
                "{\"liveAudio\":{\"enabled\":false,\"range\":1000,\"maxBytesPerSecond\":1}}");
        ServerConfig.reloadFrom(dir);
        assertFalse(ServerConfig.LIVE_AUDIO_ENABLED.get());
        assertEquals(128, ServerConfig.LIVE_AUDIO_RANGE.get());
        assertEquals(8192, ServerConfig.LIVE_AUDIO_MAX_BPS.get());
        ServerConfig.LIVE_AUDIO_ENABLED.set(true);
        ServerConfig.reloadFrom(dir);
        assertTrue(ServerConfig.LIVE_AUDIO_ENABLED.get());
    }
}
