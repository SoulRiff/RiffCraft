package dev.riffcraft.jam.song;

import dev.riffcraft.api.PlayingSong;
import dev.riffcraft.api.RiffCraftApi;
import dev.riffcraft.api.SongSource;
import dev.riffcraft.jam.disc.DiscStore;
import dev.riffcraft.jam.disc.RiffSongFixtures;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.Registration;
import dev.riffcraft.api.event.RiffEvents;
import dev.riffcraft.api.event.SongPlaybackEvent;
import dev.riffcraft.api.event.TrackRecordedEvent;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.song.SongServiceTest.Payload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.riffcraft.jam.song.SongServiceTest.DESK;
import static dev.riffcraft.jam.song.SongServiceTest.LEADER;
import static dev.riffcraft.jam.song.SongServiceTest.LEAD;
import static dev.riffcraft.jam.song.SongServiceTest.MEMBER;
import static org.junit.jupiter.api.Assertions.*;

/** 公开 API：TRACK_RECORDED、SONG_PLAYBACK、currentSongs()。复用 SongServiceTest 的夹具（同一个临时目录）。 */
class ApiEventsTest {
    @TempDir Path dir;
    SongServiceTest h;
    final List<TrackRecordedEvent> recorded = new ArrayList<>();
    final List<SongPlaybackEvent> playback = new ArrayList<>();
    final List<Runnable> cleanup = new ArrayList<>();

    <E> void listen(dev.riffcraft.api.event.EventHolder<E> holder, Consumer<E> l) {
        holder.register(l);
        cleanup.add(() -> holder.unregister(l));
    }

    @BeforeEach
    void setUp() {
        h = new SongServiceTest();
        h.dir = dir;
        h.setUp();
        listen(RiffEvents.TRACK_RECORDED, recorded::add);
        listen(RiffEvents.SONG_PLAYBACK, playback::add);
    }

    @AfterEach
    void tearDown() { cleanup.forEach(Runnable::run); }

    String cmd(SongService.Actor a, Op op, long now) { return h.cmd(a, op, now); }

    @Test
    void trackRecordedFiresOnceAfterSave() {
        UUID song = h.newSong();
        long end = h.recordToUploading(MEMBER, 1000);
        Payload p = SongServiceTest.payload(100);
        UUID trackId = UUID.randomUUID();
        boolean[] savedWhenFired = {false};
        listen(RiffEvents.TRACK_RECORDED, e -> {
            // 触发时音轨文件和 song.json 都已经写好
            Path d = dir.resolve(song.toString());
            savedWhenFired[0] = Files.isRegularFile(d.resolve(trackId + ".opus"))
                    && new SongStore(dir).load(song).orElseThrow().tracks().stream().anyMatch(t -> t.id().equals(trackId));
        });
        assertNull(h.upload(MEMBER, SongServiceTest.begin(trackId, p, 48000, new byte[0]), p, end + 10));
        assertEquals(1, recorded.size());
        assertTrue(savedWhenFired[0], "fired after the files were saved");
        TrackRecordedEvent e = recorded.get(0);
        assertEquals(DESK.pos(), e.getPos());
        assertEquals(song, e.getSongId());
        assertEquals(MEMBER.id(), e.getRecorder());
        assertEquals(trackId, e.getTrack().id());
        assertEquals(MEMBER.id(), e.getTrack().recorder());
        assertEquals("Member", e.getTrack().recorderName());
        assertEquals(48000, e.getTrack().samples());
        assertNull(e.getLevel(), "no server level in tests");
        // 之后的 tick、命令都不会再发
        h.tick(end + 5000);
        assertNull(cmd(LEADER, Op.STOP, end + 6000));
        assertEquals(1, recorded.size());
    }

    @Test
    void trackRecordedNotFiredOnRejection() {
        h.newSong();
        long end = h.recordToUploading(MEMBER, 1000);
        Payload p = SongServiceTest.payload(100);
        var good = SongServiceTest.begin(UUID.randomUUID(), p, 48000, new byte[0]);
        var badHash = new dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin(good.pos(), good.uploadId(), good.totalBytes(),
                good.chunkCount(), "00".repeat(32), good.samples(), good.timelineLength(), good.offset(), good.yaw(),
                good.guitarId(), good.color(), good.strapColor(), good.strung(), good.skinPng(), good.skinTextures(), good.slimArms());
        assertNotNull(h.upload(MEMBER, badHash, p, end + 10));
        assertTrue(recorded.isEmpty());
        assertTrue(h.song().tracks().isEmpty());
        // 录音作废也不发
        assertNull(cmd(MEMBER, Op.RECORD, end + 100));
        assertNull(cmd(MEMBER, Op.STOP_RECORD, end + 200));
        assertTrue(recorded.isEmpty());
    }

    @Test
    void songPlaybackFiresOnStartStop() {
        h.newSong();
        assertTrue(playback.isEmpty(), "a new song is stopped");
        assertNull(cmd(MEMBER, Op.PLAY, 1000));
        assertEquals(1, playback.size());
        assertTrue(playback.get(0).isPlaying());
        assertEquals(1000, playback.get(0).getStartedAtServerMs());
        assertEquals(DESK.pos(), playback.get(0).getPos());
        assertEquals(h.song().id(), playback.get(0).getSongId());

        assertNull(cmd(MEMBER, Op.PLAY, 1100));           // 已经在放：不动，不发
        assertEquals(1, playback.size());
        assertNull(cmd(MEMBER, Op.REWIND, 1200));         // 回到开头：新的开始时刻
        assertEquals(2, playback.size());
        assertTrue(playback.get(1).isPlaying());
        assertEquals(1200, playback.get(1).getStartedAtServerMs());

        assertNull(cmd(MEMBER, Op.STOP, 1300));
        assertEquals(3, playback.size());
        assertFalse(playback.get(2).isPlaying());
        assertEquals(-1, playback.get(2).getStartedAtServerMs());
        assertNull(cmd(MEMBER, Op.STOP, 1400));           // 已经停着：不发
        assertEquals(3, playback.size());

        // 红石：上升沿开始、下降沿停止
        assertTrue(h.svc.redstone(DESK, true, 2000));
        assertTrue(h.svc.redstone(DESK, true, 2100));
        assertTrue(h.svc.redstone(DESK, false, 2200));
        assertEquals(5, playback.size());
        assertTrue(playback.get(3).isPlaying());
        assertEquals(2000, playback.get(3).getStartedAtServerMs());
        assertFalse(playback.get(4).isPlaying());
    }

    @Test
    void songPlaybackCoversRecordAlignmentAndAbandon() {
        h.newSong();
        // 停着的歌按录音：开始时刻定在预备拍之后（将来），算开始
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        assertEquals(1, playback.size());
        assertTrue(playback.get(0).isPlaying());
        assertEquals(1000 + LEAD + SongServiceTest.BAR, playback.get(0).getStartedAtServerMs());
        // 作废：恢复成停着，算停止
        assertNull(cmd(MEMBER, Op.STOP_RECORD, 1500));
        assertEquals(2, playback.size());
        assertFalse(playback.get(1).isPlaying());
        assertTrue(h.svc.playingSongs().isEmpty());
    }

    @Test
    void loadAndUnloadFireNothing() {
        UUID song = h.newSong();
        assertNull(cmd(MEMBER, Op.PLAY, 1000));
        playback.clear();
        h.svc.unregister(DESK, song);                     // 区块卸载：不是走带变化，不发
        assertTrue(playback.isEmpty());
        assertTrue(h.svc.playingSongs().isEmpty(), "presence comes from currentSongs()");
        assertTrue(h.svc.register(DESK, song, 5000).ok());     // 重新载入：也不发
        assertTrue(playback.isEmpty());
        assertEquals(1, h.svc.playingSongs().size());
        assertEquals(5000, h.svc.playingSongs().get(0).startedAtServerMs());
    }

    /** 例外（文档里写明）：录音中卸载区块，这条作废，为对齐录音定下的开始时刻恢复成停着，所以报一次停止。 */
    @Test
    void unloadingMidTakeAbandonsAndReportsStop() {
        UUID song = h.newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));         // 停着的歌按录音：报开始
        assertEquals(1, playback.size());
        h.svc.unregister(DESK, song);
        assertEquals(2, playback.size());
        assertFalse(playback.get(1).isPlaying());
        assertEquals(-1, playback.get(1).getStartedAtServerMs());
        assertTrue(h.svc.register(DESK, song, 5000).ok());
        assertTrue(h.svc.playingSongs().isEmpty(), "take is gone, song is stopped");
    }

    @Test
    void breakingAPlayingDeskFiresStop() {
        h.newSong();
        assertNull(cmd(MEMBER, Op.PLAY, 1000));
        playback.clear();
        h.svc.orphan(DESK);
        assertEquals(1, playback.size());
        assertFalse(playback.get(0).isPlaying());
        assertEquals(-1, playback.get(0).getStartedAtServerMs());
        assertTrue(h.svc.playingSongs().isEmpty());
        // 停着的录音台被拆：不发
        h.newSong();
        playback.clear();
        h.svc.orphan(DESK);
        assertTrue(playback.isEmpty());
    }

    @Test
    void throwingListenerIsIsolated() {
        listen(RiffEvents.SONG_PLAYBACK, e -> { throw new IllegalStateException("addon bug"); });
        int[] later = {0};
        listen(RiffEvents.SONG_PLAYBACK, e -> later[0]++);
        listen(RiffEvents.TRACK_RECORDED, e -> { throw new IllegalStateException("addon bug"); });
        h.newSong();
        assertDoesNotThrow(() -> assertNull(cmd(MEMBER, Op.PLAY, 1000)));
        assertEquals(1, later[0], "later listener still runs");
        assertEquals(1, playback.size(), "earlier listener still ran");
        assertEquals(1, h.svc.playingSongs().size(), "server state unaffected");
        // 上传成功路径上监听器抛异常：上传照样成功，状态回到空闲
        assertNull(cmd(MEMBER, Op.STOP, 1100));
        long end = h.recordToUploading(MEMBER, 2000);
        Payload p = SongServiceTest.payload(100);
        assertNull(h.upload(MEMBER, SongServiceTest.begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        assertEquals(1, recorded.size());
        assertEquals(SongService.RecordingPhase.IDLE, h.svc.phase(DESK));
        assertEquals(1, h.song().tracks().size());
    }

    @Test
    void currentSongsIsImmutableSnapshot() {
        assertTrue(RiffCraftApi.currentSongs().isEmpty(), "no server running");
        assertThrows(UnsupportedOperationException.class, () -> RiffCraftApi.currentSongs().add(null));

        UUID song = h.newSong();
        assertNull(h.cmd(LEADER, new dev.riffcraft.jam.net.SongPayloads.SongCommand(DESK.pos(), Op.RENAME, null, 0, 0, 0f,
                false, "Jam"), 900));
        assertNull(cmd(MEMBER, Op.PLAY, 1000));
        List<PlayingSong> snap = h.svc.playingSongs();
        assertEquals(1, snap.size());
        PlayingSong s = snap.get(0);
        assertEquals(SongServiceTest.OW, s.dimension());
        assertEquals(DESK.pos(), s.pos());
        assertEquals(song, s.songId());
        assertEquals("Jam", s.name());
        assertEquals(120, s.bpm());
        assertEquals(4, s.bars());
        assertEquals(1000, s.startedAtServerMs());
        assertEquals(h.song().loopSamples(), s.loopSamples());
        assertEquals(0, s.trackCount());
        assertThrows(UnsupportedOperationException.class, () -> snap.add(s));
        assertThrows(UnsupportedOperationException.class, snap::clear);
        // 快照不随之后的变化而变
        assertNull(cmd(MEMBER, Op.STOP, 1100));
        assertEquals(1, snap.size());
        assertTrue(h.svc.playingSongs().isEmpty());
    }

    // ───────────── 唱机（J3）：来源种类 ─────────────

    static final DeskKey PLAYER = new DeskKey(SongServiceTest.OW, new net.minecraft.core.BlockPos(30, 64, 0));

    /** 接上唱片库并导入一张快照，返回 discId。 */
    UUID disc() throws java.io.IOException {
        DiscStore ds = new DiscStore(dir.resolve("discs"));
        h.svc.discs(ds);
        return ds.importSong(RiffSongFixtures.small(), new UUID(0, 1)).discId();
    }

    @Test
    void playerInsertEjectFiresPlayback() throws java.io.IOException {
        UUID disc = disc();
        assertEquals(Registration.OK, h.svc.registerPlayer(PLAYER, disc, net.minecraft.core.Direction.EAST, true, 1000));
        assertEquals(1, playback.size());
        SongPlaybackEvent e = playback.get(0);
        assertTrue(e.isPlaying());
        assertEquals(SongSource.PLAYER, e.getSource());
        assertEquals(PLAYER.pos(), e.getPos());
        h.svc.ejectPlayer(PLAYER);
        assertEquals(2, playback.size());
        assertFalse(playback.get(1).isPlaying());
        assertEquals(SongSource.PLAYER, playback.get(1).getSource());
        // 录音台的事件来源是 DESK
        h.newSong();
        assertNull(cmd(MEMBER, Op.PLAY, 3000));
        assertEquals(SongSource.DESK, playback.get(2).getSource());
    }

    @Test
    void currentSongsListsPlayersWithSource() throws java.io.IOException {
        UUID disc = disc();
        h.newSong();
        assertNull(cmd(MEMBER, Op.PLAY, 1000));
        assertEquals(Registration.OK, h.svc.registerPlayer(PLAYER, disc, net.minecraft.core.Direction.EAST, true, 1000));
        List<PlayingSong> l = h.svc.playingSongs();
        assertEquals(2, l.size());
        for (PlayingSong s : l) {
            assertEquals(s.pos().equals(PLAYER.pos()) ? SongSource.PLAYER : SongSource.DESK, s.source());
        }
        assertEquals(1, l.stream().filter(s -> s.source() == SongSource.PLAYER).count());
    }

    @Test
    void redstoneOnPlayerFires() throws java.io.IOException {
        UUID disc = disc();
        assertEquals(Registration.OK, h.svc.registerPlayer(PLAYER, disc, net.minecraft.core.Direction.EAST, false, 1000));
        assertTrue(playback.isEmpty(), "inserted stopped: no event");
        assertTrue(h.svc.redstone(PLAYER, true, 2000));
        assertEquals(1, playback.size());
        assertTrue(playback.get(0).isPlaying());
        assertEquals(SongSource.PLAYER, playback.get(0).getSource());
        assertTrue(h.svc.redstone(PLAYER, false, 3000));
        assertEquals(2, playback.size());
        assertFalse(playback.get(1).isPlaying());
        assertEquals(SongSource.PLAYER, playback.get(1).getSource());
    }

    @Test
    void chunkUnloadOfPlayerDoesNotFire() throws java.io.IOException {
        UUID disc = disc();
        assertEquals(Registration.OK, h.svc.registerPlayer(PLAYER, disc, net.minecraft.core.Direction.EAST, true, 1000));
        playback.clear();
        h.svc.unregister(PLAYER, disc);
        assertTrue(playback.isEmpty());
        assertTrue(h.svc.playingSongs().isEmpty());
        assertEquals(Registration.OK, h.svc.loadPlayer(PLAYER, disc, net.minecraft.core.Direction.EAST, true, 5000));
        assertTrue(playback.isEmpty());
        assertEquals(SongSource.PLAYER, h.svc.playingSongs().get(0).source());
    }
}
