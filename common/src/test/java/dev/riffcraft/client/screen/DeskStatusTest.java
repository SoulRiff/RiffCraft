package dev.riffcraft.client.screen;

import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 状态行：谁在录、哪个阶段、还剩几秒（按服务器时钟；没对上时钟就不显示秒数）。 */
class DeskStatusTest {
    static final BlockPos POS = BlockPos.ZERO;
    static final UUID LEADER = new UUID(0, 1), REC = new UUID(0, 2);
    // 120 BPM、4 小节：一小节 2000 ms，一轮 8000 ms
    static final Song SONG = Song.create(new UUID(9, 9), LEADER);

    static SongState st(RecPhase ph, long started) { return new SongState(POS, SONG, REC, ph, started); }

    @Test
    void countdownsUseServerClock() {
        DeskStatus c = DeskStatus.of(st(RecPhase.COUNT_IN, 10_000), true, 10_500, id -> "Kai");
        assertEquals(RecPhase.COUNT_IN, c.phase());
        assertEquals("Kai", c.recorderName());
        assertEquals(2, c.secondsLeft(), "1500 ms left rounds up");
        assertEquals(0.25f, c.progress(), 1e-6);

        DeskStatus r = DeskStatus.of(st(RecPhase.RECORDING, 10_000), true, 17_999, id -> "Kai");
        assertEquals(1, r.secondsLeft());
        DeskStatus u = DeskStatus.of(st(RecPhase.UPLOADING, 10_000), true, 10_000, id -> "Kai");
        assertEquals(SongService.UPLOAD_TIMEOUT_MS / 1000, u.secondsLeft());
        DeskStatus over = DeskStatus.of(st(RecPhase.RECORDING, 10_000), true, 99_000, id -> "Kai");
        assertEquals(0, over.secondsLeft(), "never negative");
        assertEquals(1f, over.progress());
    }

    @Test
    void noCountdownWhenClockNotSynced() {
        DeskStatus c = DeskStatus.of(st(RecPhase.RECORDING, 10_000), false, 0, id -> "Kai");
        assertEquals(RecPhase.RECORDING, c.phase());
        assertEquals("Kai", c.recorderName());
        assertEquals(-1, c.secondsLeft());
        assertEquals(-1f, c.progress());
    }

    @Test
    void idleHasNoRecorder() {
        DeskStatus i = DeskStatus.of(new SongState(POS, SONG, null, RecPhase.IDLE, -1), true, 5, id -> "x");
        assertEquals(RecPhase.IDLE, i.phase());
        assertEquals("", i.recorderName());
        assertEquals(-1, i.secondsLeft());
        assertFalse(i.playing());
        assertTrue(DeskStatus.of(new SongState(POS, SONG.withStartedAt(3), null, RecPhase.IDLE, -1), true, 5, id -> "x").playing());
    }

    @Test
    void namesFallBackToTrackThenShortUuid() {
        UUID other = UUID.fromString("12345678-0000-0000-0000-000000000000");
        TrackMeta t = new TrackMeta(new UUID(7, 7), REC, "Bob", "", 1, 1, 1f, false, false, Vec3.ZERO, 0f, "", 0, 0, true,
                new byte[0], "", false);
        Song s = SONG.withTracks(List.of(t));
        assertEquals("Online", DeskStatus.nameOf(s, REC, id -> "Online"));
        assertEquals("Bob", DeskStatus.nameOf(s, REC, id -> null), "offline: name from one of their tracks");
        assertEquals("12345678", DeskStatus.nameOf(s, other, id -> null));
    }

    /** 录音者本机知道真实上传进度（已发 / 总包数）：有就用它；别人仍看"已用时间 / 超时上限"。 */
    @Test
    void recorderSeesRealUploadProgress() {
        DeskStatus own = DeskStatus.of(st(RecPhase.UPLOADING, 10_000), true, 13_000, id -> "Kai", 0.75);
        assertEquals(0.75f, own.progress(), 1e-6);
        DeskStatus other = DeskStatus.of(st(RecPhase.UPLOADING, 10_000), true, 13_000, id -> "Kai", -1);
        assertEquals(3000f / SongService.UPLOAD_TIMEOUT_MS, other.progress(), 1e-6);
        DeskStatus rec = DeskStatus.of(st(RecPhase.RECORDING, 10_000), true, 12_000, id -> "Kai", 0.75);
        assertEquals(0.25f, rec.progress(), 1e-6, "only the upload phase uses it");
        DeskStatus nosync = DeskStatus.of(st(RecPhase.UPLOADING, 10_000), false, 0, id -> "Kai", 0.5);
        assertEquals(0.5f, nosync.progress(), 1e-6, "own progress needs no clock");
    }
}
