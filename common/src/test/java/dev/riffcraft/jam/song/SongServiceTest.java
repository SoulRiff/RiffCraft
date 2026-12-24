package dev.riffcraft.jam.song;

import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadChunk;
import dev.riffcraft.jam.song.SongService.Actor;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.PlayerView;
import dev.riffcraft.jam.song.SongService.RecordingPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SongServiceTest {
    static final String OW = "minecraft:overworld";
    static final DeskKey DESK = new DeskKey(OW, new BlockPos(0, 64, 0));
    static final Vec3 NEAR = new Vec3(3, 64, 3);
    static final Actor LEADER = new Actor(new UUID(0, 1), "Leader", false);
    static final Actor MEMBER = new Actor(new UUID(0, 2), "Member", false);
    static final Actor OUTSIDER = new Actor(new UUID(0, 3), "Outsider", false);
    // 120 BPM、4 小节：一小节 2000 ms，一轮 8000 ms
    static final long BAR = 2000, LOOP = 8000;
    /** 歌没在放时，预备拍从"按下录音 + 400 ms"开始（给客户端收状态、开输出设备的时间）。 */
    static final long LEAD = SongService.COUNT_IN_LEAD_MS;

    @TempDir Path dir;
    SongLimits limits = new SongLimits(8, 60, 4194304, 7);
    final List<Sent> sent = new ArrayList<>();
    final Set<UUID> nearby = new java.util.HashSet<>();
    final Map<UUID, PlayerView> views = new HashMap<>();
    SongService svc;

    record Sent(UUID to, CustomPacketPayload msg) {}

    final SongService.Broadcaster capture = new SongService.Broadcaster() {
        @Override public Collection<UUID> nearby(DeskKey desk) { return Set.copyOf(nearby); }
        @Override public void send(UUID player, CustomPacketPayload msg) { sent.add(new Sent(player, msg)); }
    };

    @BeforeEach
    void setUp() {
        svc = newService();
        views.put(LEADER.id(), view(NEAR, true));
        views.put(MEMBER.id(), view(NEAR, true));
        views.put(OUTSIDER.id(), view(NEAR, true));
    }

    SongService newService() { return new SongService(new SongStore(dir), () -> limits, capture); }

    static PlayerView view(Vec3 pos, boolean playing) { return new PlayerView(OW, pos, playing, true); }

    UUID newSong() {
        UUID id = svc.create(DESK, LEADER.id());
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.ADD_MEMBER, MEMBER.id(), 0, 0, 0f, false, ""), 0));
        return id;
    }

    /** 已经接入的人：tick 时替他们续心跳（客户端每 2 秒声明一次，测试里一次推进好几秒）。 */
    final Set<UUID> linkedPlayers = new java.util.LinkedHashSet<>();

    /** 接入录音台 + 建预留位（不经过 RECORD 命令）；预留失败（轨数满）时静默，由后面的命令报真正的原因。 */
    void arm(Actor a, long now) {
        svc.clock(now);
        svc.links().link(a.id(), DESK);
        svc.links().reserve(a.id(), DESK, song().tracks().size(), limits.maxTracks());
        linkedPlayers.add(a.id());
    }

    String cmd(Actor a, SongCommand c, long now) {
        if (c.op() == Op.RECORD) arm(a, now);   // 开录需要先接入 + 预留位：已有测试默认已经就位
        return rawCmd(a, c, now);
    }
    String cmd(Actor a, Op op, long now) { return cmd(a, SongCommand.of(DESK.pos(), op), now); }
    /** 不补接入 / 预留位的命令。 */
    String rawCmd(Actor a, Op op, long now) { return svc.command(a, views.get(a.id()), SongCommand.of(DESK.pos(), op), now); }
    String rawCmd(Actor a, SongCommand c, long now) { return svc.command(a, views.get(a.id()), c, now); }

    void tick(long now) {
        svc.clock(now);
        for (UUID id : linkedPlayers) svc.links().link(id, DESK);
        svc.tick(now, views::get);
    }

    Song song() { return svc.songAt(DESK).orElseThrow(); }

    // ---------- 上传数据 ----------

    record Payload(byte[] all, int timelineLength) {}

    /** 约 opusBytes 字节的音频（切成 ≤ 1000 字节的帧）加一帧时间线。 */
    static Payload payload(int opusBytes) {
        List<byte[]> frames = new ArrayList<>();
        for (int left = opusBytes; left > 0; left -= 1000) frames.add(new byte[Math.min(1000, left)]);
        byte[] opus = new OpusTrackFile(0, frames).encode();
        byte[] tl = Timeline.encode(List.of(new TimelineFrame(0, true, (byte) 5, 0f, 0f, 0f, 0f, Vec3.ZERO)));
        byte[] all = new byte[opus.length + tl.length];
        System.arraycopy(opus, 0, all, 0, opus.length);
        System.arraycopy(tl, 0, all, opus.length, tl.length);
        return new Payload(all, tl.length);
    }

    static TrackUploadBegin begin(UUID uploadId, Payload p, int samples, byte[] skin) {
        int count = SongPayloads.split(p.all(), SongPayloads.CHUNK_BYTES).size();
        return new TrackUploadBegin(DESK.pos(), uploadId, p.all().length, count, ChunkAssembler.sha256Hex(p.all()),
                samples, p.timelineLength(), new Vec3(1, 0, 2), 45f, "riffcraft:strat", 0xFF0000, 0x00FF00, true,
                skin, "", false);
    }

    /** 上传全部分块，返回最后一块的结果。 */
    String upload(Actor a, TrackUploadBegin b, Payload p, long now) {
        String r = svc.uploadBegin(a, views.get(a.id()), b, now);
        if (r != null) return r;
        List<byte[]> chunks = SongPayloads.split(p.all(), SongPayloads.CHUNK_BYTES);
        for (int i = 0; i < chunks.size(); i++) {
            r = svc.uploadChunk(a, new TrackUploadChunk(b.uploadId(), i, chunks.get(i)), now + 1 + i * 30L);
            if (r != null) return r;
        }
        return null;
    }

    /** 从空闲开始录一条（歌没在放、也没有音轨），推进到 UPLOADING，返回录音结束时刻。 */
    long recordToUploading(Actor a, long now) {
        assertNull(cmd(a, Op.RECORD, now));
        assertEquals(RecordingPhase.COUNT_IN, svc.phase(DESK));
        tick(now + LEAD + BAR);
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK));
        tick(now + LEAD + BAR + LOOP);
        assertEquals(RecordingPhase.UPLOADING, svc.phase(DESK));
        return now + LEAD + BAR + LOOP;
    }

    static byte[] png(int w, int h) {
        byte[] b = new byte[64];
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        System.arraycopy(sig, 0, b, 0, sig.length);
        b[16] = (byte) (w >>> 24); b[17] = (byte) (w >>> 16); b[18] = (byte) (w >>> 8); b[19] = (byte) w;
        b[20] = (byte) (h >>> 24); b[21] = (byte) (h >>> 16); b[22] = (byte) (h >>> 8); b[23] = (byte) h;
        return b;
    }

    List<Path> filesIn(UUID song) throws IOException {
        Path d = dir.resolve(song.toString());
        if (!Files.isDirectory(d)) return List.of();
        try (Stream<Path> s = Files.list(d)) { return s.filter(p -> !p.getFileName().toString().equals("song.json")).toList(); }
    }

    // ---------- 状态机 ----------

    @Test
    void fullTakeSavesTrackAndReturnsToIdle() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        UUID trackId = UUID.randomUUID();
        assertNull(upload(MEMBER, begin(trackId, p, 48000, png(64, 32)), p, end + 10));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        TrackMeta t = song().tracks().get(0);
        assertEquals(trackId, t.id());
        assertEquals(MEMBER.id(), t.recorder());
        assertEquals("Member", t.recorderName());
        assertEquals(p.all().length, t.bytes());
        assertEquals(2, filesIn(id).size());
        assertEquals(song(), new SongStore(dir).load(id).orElseThrow(), "saved to disk");
    }

    @Test
    void secondRecorderRejectedWhileBusy() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        assertNotNull(cmd(LEADER, Op.RECORD, 1001));
        assertEquals(MEMBER.id(), svc.recorder(DESK));
        tick(1000 + LEAD + BAR);
        assertNotNull(cmd(LEADER, Op.RECORD, 1000 + LEAD + BAR + 1), "busy while recording too");
    }

    // ---------- 自由站位录音：接入 + 预留位 ----------

    @Test
    void recordNeedsLinkAndReservation() {
        newSong();
        assertEquals("not linked", rawCmd(MEMBER, Op.RECORD, 1000));
        svc.links().link(MEMBER.id(), DESK);
        assertEquals("no reservation", rawCmd(MEMBER, Op.RECORD, 1000));
        assertNull(svc.links().reserve(MEMBER.id(), DESK, 0, 8));
        assertNull(rawCmd(MEMBER, Op.RECORD, 1000));
        assertEquals(RecordingPhase.COUNT_IN, svc.phase(DESK));
    }

    @Test
    void secondArmedPlayerWaits() {
        newSong();
        arm(MEMBER, 1000);
        arm(LEADER, 1000);
        assertNull(rawCmd(MEMBER, Op.RECORD, 1000));
        assertEquals("busy", rawCmd(LEADER, Op.RECORD, 1001));
        assertEquals(DESK, svc.links().reservation(LEADER.id()).orElseThrow(), "B keeps the reservation");
        assertEquals(MEMBER.id(), svc.recorder(DESK));
    }

    @Test
    void disconnectMidTakeAbandons() {
        newSong();
        arm(MEMBER, 1000);
        assertNull(rawCmd(MEMBER, Op.RECORD, 1000));
        svc.tick(1000 + LEAD + BAR, views::get);   // 录音中（心跳刚好还没过期）
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK));
        svc.tick(1000 + 5001, views::get);   // 5 秒没有续心跳
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertTrue(song().tracks().isEmpty());
        assertEquals(DESK, svc.links().reservation(MEMBER.id()).orElseThrow(), "reservation stays");
    }

    @Test
    void recordRangeIs32() {
        newSong();
        views.put(MEMBER.id(), view(new Vec3(0.5 + 31, 64.5, 0.5), true));
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        assertNull(cmd(MEMBER, Op.STOP_RECORD, 1001));
        views.put(MEMBER.id(), view(new Vec3(0.5 + 33, 64.5, 0.5), true));
        assertEquals("too far to record", cmd(MEMBER, Op.RECORD, 1002));
    }

    @Test
    void reservationClearedAfterCommit() {
        newSong();
        long end = recordToUploading(MEMBER, 1000);
        assertTrue(svc.links().reservation(MEMBER.id()).isPresent());
        Payload p = payload(100);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        assertEquals(1, song().tracks().size());
        assertTrue(svc.links().reservation(MEMBER.id()).isEmpty());
    }

    @Test
    void armStateFollowsReservationAndPhase() {
        newSong();
        arm(MEMBER, 1000);
        arm(LEADER, 1000);
        sent.clear();
        // 经过服务的入口建预留位：发 ArmState
        svc.links().cancel(MEMBER.id());
        assertNull(svc.deskLink(MEMBER, views.get(MEMBER.id()), true, DESK, SongPayloads.LinkOp.RESERVE, 1100));
        assertEquals(new SongPayloads.ArmState(DESK.pos(), true, false), lastArm(MEMBER.id()));
        assertNull(svc.deskLink(LEADER, views.get(LEADER.id()), true, DESK, SongPayloads.LinkOp.RESERVE, 1100));
        // 成员开录：队长的点变黄，成员自己不是
        assertNull(rawCmd(MEMBER, Op.RECORD, 1200));
        assertEquals(new SongPayloads.ArmState(DESK.pos(), true, true), lastArm(LEADER.id()));
        assertEquals(new SongPayloads.ArmState(DESK.pos(), true, false), lastArm(MEMBER.id()));
        // 取消预留位：回到"没有"
        assertNull(svc.deskLink(LEADER, views.get(LEADER.id()), true, DESK, SongPayloads.LinkOp.CANCEL, 1300));
        assertEquals(SongPayloads.ArmState.NONE, lastArm(LEADER.id()));
    }

    @Test
    void outsiderCannotReserve() {
        newSong();
        sent.clear();
        svc.clock(1000);
        svc.links().link(OUTSIDER.id(), DESK);
        assertEquals("denied", svc.deskLink(OUTSIDER, views.get(OUTSIDER.id()), true, DESK, SongPayloads.LinkOp.RESERVE, 1000));
        assertTrue(svc.links().reservation(OUTSIDER.id()).isEmpty());
        assertEquals(0, svc.links().reservedCount(DESK));
        SongPayloads.ArmState a = lastArm(OUTSIDER.id());
        assertTrue(a == null || a.equals(SongPayloads.ArmState.NONE));
    }

    @Test
    void removedMemberLosesReservation() {
        newSong();
        arm(MEMBER, 1000);
        assertNull(svc.deskLink(MEMBER, views.get(MEMBER.id()), true, DESK, SongPayloads.LinkOp.RESERVE, 1000));
        assertTrue(svc.links().reservation(MEMBER.id()).isPresent());
        sent.clear();
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.REMOVE_MEMBER, MEMBER.id(), 0, 0, 0f, false, ""), 1100));
        assertTrue(svc.links().reservation(MEMBER.id()).isEmpty());
        assertEquals(SongPayloads.ArmState.NONE, lastArm(MEMBER.id()));
    }

    @Test
    void disconnectAndCancelSkipDistanceAndLoadedChecks() {
        newSong();
        arm(MEMBER, 1000);
        BlockPos far = new BlockPos(500, 64, 0);
        // 离得很远、区块没载入：DISCONNECT / CANCEL 也照样释放自己的状态
        assertNull(svc.deskLinkAt(MEMBER, views.get(MEMBER.id()), true, far, () -> false, p -> null, SongPayloads.LinkOp.CANCEL, 1100));
        assertTrue(svc.links().reservation(MEMBER.id()).isEmpty());
        assertNull(svc.deskLinkAt(MEMBER, views.get(MEMBER.id()), true, far, () -> false, p -> null, SongPayloads.LinkOp.DISCONNECT, 1200));
        assertTrue(svc.links().linked(MEMBER.id()).isEmpty());
        // 限速仍然生效
        String r = null;
        for (int i = 0; i < 30 && r == null; i++)
            r = svc.deskLinkAt(MEMBER, views.get(MEMBER.id()), true, far, () -> false, p -> null, SongPayloads.LinkOp.DISCONNECT, 1300);
        assertEquals(SongService.RATE_LIMITED, r);
    }

    SongPayloads.ArmState lastArm(UUID to) {
        SongPayloads.ArmState r = null;
        for (Sent s : sent) if (s.to().equals(to) && s.msg() instanceof SongPayloads.ArmState a) r = a;
        return r;
    }

    @Test
    void heartbeatChecksDistanceGuitarAndRate() {
        newSong();
        var hb = SongPayloads.LinkOp.HEARTBEAT;
        assertEquals("no guitar", svc.deskLink(MEMBER, views.get(MEMBER.id()), false, DESK, hb, 1000));
        views.put(MEMBER.id(), view(new Vec3(40, 64, 0), true));
        assertEquals("too far to link", svc.deskLink(MEMBER, views.get(MEMBER.id()), true, DESK, hb, 1000));
        views.put(MEMBER.id(), view(NEAR, true));
        assertNull(svc.deskLink(MEMBER, views.get(MEMBER.id()), true, DESK, hb, 1000));
        assertEquals(DESK, svc.links().linked(MEMBER.id()).orElseThrow());
        assertEquals(SongService.RATE_LIMITED, send5(MEMBER, hb));
    }

    @Test
    void deskLinkAtValidatesBeforeReadingTheBlock() {
        newSong();
        var hb = SongPayloads.LinkOp.HEARTBEAT;
        int[] reads = {0};
        java.util.function.Function<BlockPos, DeskKey> resolve = pos -> { reads[0]++; return DESK; };
        // 太远：不看区块、不读方块
        BlockPos far = new BlockPos(500, 64, 0);
        assertEquals("too far to link", svc.deskLinkAt(MEMBER, views.get(MEMBER.id()), true, far,
                () -> { reads[0] += 100; return true; }, resolve, hb, 1000));
        assertEquals(0, reads[0]);
        // 没载入：不读方块
        assertEquals("not loaded", svc.deskLinkAt(MEMBER, views.get(MEMBER.id()), true, DESK.pos(), () -> false, resolve, hb, 1000));
        assertEquals(0, reads[0]);
        // 限速在最前面：用完配额后连距离都不查
        for (int i = 0; i < 4; i++) svc.deskLinkAt(MEMBER, views.get(MEMBER.id()), true, DESK.pos(), () -> true, resolve, hb, 2000);
        int before = reads[0];
        assertEquals(SongService.RATE_LIMITED, svc.deskLinkAt(MEMBER, views.get(MEMBER.id()), true, DESK.pos(), () -> true, resolve, hb, 2000));
        assertEquals(before, reads[0]);
        // 通过：读一次方块并接入
        assertNull(svc.deskLinkAt(OUTSIDER, views.get(OUTSIDER.id()), true, DESK.pos(), () -> true, resolve, hb, 3000));
        assertEquals(DESK, svc.links().linked(OUTSIDER.id()).orElseThrow());
        assertEquals("not a desk", svc.deskLinkAt(LEADER, views.get(LEADER.id()), true, DESK.pos(), () -> true, p -> null, hb, 3000));
    }

    @Test
    void cancelMidTakeAbandons() {
        newSong();
        arm(MEMBER, 1000);
        assertNull(rawCmd(MEMBER, Op.RECORD, 1000));
        tick(1000 + LEAD + BAR);
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK));
        assertNull(svc.deskLink(MEMBER, views.get(MEMBER.id()), true, DESK, SongPayloads.LinkOp.CANCEL, 1000 + LEAD + BAR + 10));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertTrue(song().tracks().isEmpty());
        assertTrue(svc.links().reservation(MEMBER.id()).isEmpty());
    }

    private String send5(Actor a, SongPayloads.LinkOp op) {
        String r = null;
        for (int i = 0; i < 5; i++) r = svc.deskLink(a, views.get(a.id()), true, DESK, op, 2000);
        return r;
    }

    @Test
    void firstHeartbeatGrantsDeskConnectedOnce() {
        newSong();
        List<String> granted = new ArrayList<>();
        svc.milestone((id, m) -> granted.add(id + ":" + m));
        var hb = SongPayloads.LinkOp.HEARTBEAT;
        svc.deskLink(MEMBER, views.get(MEMBER.id()), true, DESK, hb, 1000);
        svc.deskLink(MEMBER, views.get(MEMBER.id()), true, DESK, hb, 3000);
        assertEquals(List.of(MEMBER.id() + ":desk_connected"), granted);
    }

    @Test
    void orphanedDeskDropsReservations() {
        newSong();
        arm(MEMBER, 1000);
        svc.orphan(DESK);
        assertTrue(svc.links().reservation(MEMBER.id()).isEmpty());
        assertTrue(svc.links().linked(MEMBER.id()).isEmpty());
    }

    @Test
    void recordRequiresNearAndPlaying() {
        newSong();
        views.put(MEMBER.id(), view(NEAR, false));
        assertNotNull(cmd(MEMBER, Op.RECORD, 1000));
        views.put(MEMBER.id(), view(new Vec3(40, 64, 0), true));
        assertNotNull(cmd(MEMBER, Op.RECORD, 1000));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
    }

    @Test
    void stateBroadcastToNearbyOnChange() {
        newSong();
        nearby.add(OUTSIDER.id());
        sent.clear();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        var states = sent.stream().filter(s -> s.msg() instanceof SongPayloads.SongState).toList();
        assertEquals(1, states.size());
        var st = (SongPayloads.SongState) states.get(0).msg();
        assertEquals(OUTSIDER.id(), states.get(0).to());
        assertEquals(SongPayloads.RecPhase.COUNT_IN, st.phase());
        assertEquals(MEMBER.id(), st.recorder());
        assertEquals(1000 + LEAD, st.phaseStartedAtServerMs(), "count-in starts after the lead");
    }

    @Test
    void newcomerGetsStateOnTick() {
        newSong();
        sent.clear();
        nearby.add(OUTSIDER.id());
        tick(5000);
        assertEquals(1, sent.size());
        assertEquals(OUTSIDER.id(), sent.get(0).to());
        tick(6000);
        assertEquals(1, sent.size(), "not re-sent while still nearby");
    }

    @Test
    void sendStateGoesStraightToThatPlayer() {
        newSong();
        sent.clear();
        svc.sendState(DESK, OUTSIDER.id());
        assertEquals(1, sent.size());
        assertEquals(OUTSIDER.id(), sent.get(0).to());
        var st = (SongPayloads.SongState) sent.get(0).msg();
        assertEquals(DESK.pos(), st.pos());
        assertEquals(song(), st.song());
        sent.clear();
        svc.sendState(new DeskKey(OW, DESK.pos().above()), OUTSIDER.id());
        assertTrue(sent.isEmpty(), "no desk there");
    }

    @Test
    void heartbeatResendsStateToEveryoneNearby() {
        newSong();
        nearby.add(OUTSIDER.id());
        nearby.add(MEMBER.id());
        tick(1000);
        sent.clear();
        tick(1000 + SongService.HEARTBEAT_MS - 1);
        assertTrue(sent.isEmpty(), "not before the heartbeat");
        tick(1000 + SongService.HEARTBEAT_MS);
        var to = sent.stream().filter(s -> s.msg() instanceof SongPayloads.SongState).map(Sent::to).collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of(OUTSIDER.id(), MEMBER.id()), to);
        assertTrue(SongService.HEARTBEAT_MS * 2 < dev.riffcraft.jam.client.DeskStates.STALE_MS,
                "clients treat a desk as stale after missing two heartbeats");
    }

    /** 灯（方块状态 playing / rec）：只在值变了时通知，顺序跟着走带和录音阶段走。 */
    @Test
    void lampsFollowPhaseAndTransport() {
        List<String> lamps = new ArrayList<>();
        svc.lamps((key, playing, rec) -> {
            assertEquals(DESK, key);
            lamps.add(playing + "/" + rec);
            return true;
        });
        newSong();
        assertEquals(List.of("false/OFF"), lamps, "a new desk reports its lamps once");
        lamps.clear();
        assertNull(cmd(LEADER, Op.PLAY, 100));
        tick(150);
        assertEquals(List.of("true/OFF"), lamps);
        lamps.clear();
        assertNull(cmd(LEADER, Op.STOP, 200));
        assertEquals(List.of("false/OFF"), lamps);
        lamps.clear();

        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, png(64, 32)), p, end + 10));
        tick(end + 500);
        assertEquals(List.of("true/COUNT_IN", "true/RECORDING", "true/UPLOADING", "true/OFF"), lamps,
                "recording on a stopped song starts the transport for the take");
        lamps.clear();

        assertNull(cmd(LEADER, Op.STOP, end + 600));
        assertEquals(List.of("false/OFF"), lamps);
        lamps.clear();

        assertNull(cmd(MEMBER, Op.RECORD, end + 1000));
        views.remove(MEMBER.id());
        tick(end + 1100);
        assertEquals(List.of("true/COUNT_IN", "false/OFF"), lamps, "recorder gone: take abandoned, transport restored");
        lamps.clear();
        for (int i = 0; i < 5; i++) tick(end + 2000 + i * 50);
        assertEquals(List.of(), lamps, "no repeats while nothing changes");
    }

    /** 区块重新载入后，服务里的状态是这台录音台灯的唯一来源（例如服务器停在录音中，存档里留着 rec=recording）。 */
    @Test
    void lampsReportedAgainAfterReload() {
        UUID id = newSong();
        svc.unregister(DESK, id);
        List<String> lamps = new ArrayList<>();
        svc.lamps((key, playing, rec) -> lamps.add(playing + "/" + rec));
        assertEquals(SongService.Registration.OK, svc.register(DESK, id, 5000));
        tick(5050);
        assertEquals(List.of("false/OFF"), lamps);
    }

    /** 灯没写成（主格暂时没加载、写的时候出错）：不算报过，下一 tick 再试，直到写成为止。 */
    @Test
    void lampsRetryUntilWritten() {
        List<String> lamps = new ArrayList<>();
        int[] failures = {2};
        svc.lamps((key, playing, rec) -> {
            lamps.add(playing + "/" + rec);
            if (failures[0] == 2) {
                failures[0]--;
                return false;                                   // 跳过（例如主格没加载）
            }
            if (failures[0] == 1) {
                failures[0]--;
                throw new IllegalStateException("boom");       // 写的时候出错
            }
            return true;
        });
        newSong();
        tick(100);
        tick(150);
        tick(200);
        assertEquals(List.of("false/OFF", "false/OFF", "false/OFF"), lamps, "retried until the write succeeded");
        tick(250);
        assertEquals(3, lamps.size(), "then quiet");
    }

    @Test
    void abandonsOnDisconnect() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        views.remove(MEMBER.id());
        tick(1100);
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertNull(cmd(LEADER, Op.RECORD, 1200), "someone else can record now");
        svc.logout(LEADER.id());
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK), "logout abandons immediately");
    }

    @Test
    void abandonsOnLeave32() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        tick(1000 + LEAD + BAR);
        views.put(MEMBER.id(), view(new Vec3(0.5, 64.5, 32.4), true));
        tick(1000 + LEAD + BAR + 50);
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK), "32 blocks is still inside");
        views.put(MEMBER.id(), view(new Vec3(0.5, 64.5, 32.6), true));
        tick(1000 + LEAD + BAR + 100);
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertNull(cmd(LEADER, Op.RECORD, 5000));
    }

    @Test
    void abandonsOnStopPlaying() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        tick(1000 + LEAD + BAR + 10);
        views.put(MEMBER.id(), view(NEAR, false));
        tick(1000 + LEAD + BAR + 60);
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertNull(cmd(LEADER, Op.RECORD, 5000));
    }

    @Test
    void uploadTimesOutAfter30s() {
        newSong();
        long end = recordToUploading(MEMBER, 1000);
        views.put(MEMBER.id(), view(new Vec3(100, 64, 0), false));   // 上传期间离开、停弹都不算作废
        tick(end + 29_999);
        assertEquals(RecordingPhase.UPLOADING, svc.phase(DESK));
        tick(end + 30_000);
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
    }

    @Test
    void countInLeadOnlyWhenNotAlignedToPlayingLoop() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        assertEquals(1000 + LEAD, svc.phaseStartedAtMs(DESK));
        assertEquals(1000 + LEAD + BAR, svc.recordStartMs(DESK));
        tick(1000 + BAR);
        assertEquals(RecordingPhase.COUNT_IN, svc.phase(DESK), "still counting in (lead + one bar)");
        tick(1000 + LEAD + BAR);
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK));
        tick(1000 + LEAD + BAR + LOOP);
        assertEquals(RecordingPhase.UPLOADING, svc.phase(DESK), "upload phase still follows record end");
    }

    @Test
    void firstTakeStartsAfterOneBarAndStartsPlayback() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        assertEquals(1000 + LEAD + BAR, svc.recordStartMs(DESK));
        assertEquals(1000 + LEAD + BAR, song().startedAtServerMs(), "loop 0 lines up with the first take");
    }

    @Test
    void recordStartsOnNextLoopWhenPlaying() {
        newSong();
        long end = recordToUploading(MEMBER, 1000);          // 歌从 3400 开始放（400 ms 提前量 + 1 小节）
        Payload p = payload(50);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        long started = song().startedAtServerMs();
        assertEquals(3000 + LEAD, started);
        // 在放、按 loop 对齐（不加提前量）。现在 = 13500：下一轮 19400，预备拍 17400 ≥ 13500 → 19400
        assertNull(cmd(LEADER, Op.RECORD, 13_500));
        assertEquals(started + 2 * LOOP, svc.recordStartMs(DESK));
        assertEquals(started + 2 * LOOP - BAR, svc.phaseStartedAtMs(DESK), "count-in starts one bar before");
        assertEquals(started, song().startedAtServerMs(), "playback not disturbed");
        assertNull(cmd(LEADER, Op.STOP_RECORD, 13_600));
        // 现在 = 17500：19400 的预备拍已经开始（17400）→ 再下一轮 27400
        assertNull(cmd(LEADER, Op.RECORD, 17_500));
        assertEquals(started + 3 * LOOP, svc.recordStartMs(DESK));
        tick(started + 2 * LOOP);
        assertEquals(RecordingPhase.COUNT_IN, svc.phase(DESK));
        tick(started + 3 * LOOP);
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK));
        tick(started + 4 * LOOP);
        assertEquals(RecordingPhase.UPLOADING, svc.phase(DESK));
    }

    @Test
    void settingsLockedAfterFirstTrack() {
        newSong();
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 100, 2, 0f, true, ""), 100));
        assertEquals(100, song().bpm());
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 120, 4, 0f, true, ""), 200));
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(50);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        assertTrue(song().settingsLocked());
        assertNotNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 90, 4, 0f, true, ""), end + 2000));
        assertNotNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 120, 8, 0f, true, ""), end + 2001));
        assertEquals(120, song().bpm());
        assertEquals(4, song().bars());
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 120, 4, 0f, false, ""), end + 2002),
                "metronome is not locked");
        assertFalse(song().metronome());
        assertNull(cmd(LEADER, Op.CLEAR, end + 2003));
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 90, 4, 0f, true, ""), end + 2004),
                "unlocked after clear");
    }

    @Test
    void rejectsSettingsOutOfRangeOrLoopTooLong() {
        newSong();
        assertNotNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 39, 4, 0f, true, ""), 100));
        assertNotNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 120, 33, 0f, true, ""), 200));
        // 40 BPM × 32 小节 = 192 秒 > 60 秒
        assertNotNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_SETTINGS, null, 40, 32, 0f, true, ""), 300));
        assertEquals(120, song().bpm());
    }

    // ---------- 上传校验 ----------

    @Test
    void rejectsUploadFromNonRecorder() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        assertNotNull(upload(LEADER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        assertNotNull(svc.uploadChunk(LEADER, new TrackUploadChunk(UUID.randomUUID(), 0, new byte[]{1}), end + 20));
        assertEquals(RecordingPhase.UPLOADING, svc.phase(DESK), "the real recorder's take survives");
        assertTrue(filesIn(id).isEmpty());
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 100));
        assertEquals(1, song().tracks().size());
    }

    @Test
    void rejectsUploadOutsideUploadingPhase() {
        newSong();
        Payload p = payload(100);
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        assertNotNull(svc.uploadBegin(MEMBER, views.get(MEMBER.id()), begin(UUID.randomUUID(), p, 48000, new byte[0]), 1100));
        assertEquals(RecordingPhase.COUNT_IN, svc.phase(DESK));
    }

    @Test
    void rejectsBadSha() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        TrackUploadBegin good = begin(UUID.randomUUID(), p, 48000, new byte[0]);
        TrackUploadBegin bad = new TrackUploadBegin(good.pos(), good.uploadId(), good.totalBytes(), good.chunkCount(),
                "00".repeat(32), good.samples(), good.timelineLength(), good.offset(), good.yaw(), good.guitarId(),
                good.color(), good.strapColor(), good.strung(), good.skinPng(), good.skinTextures(), good.slimArms());
        assertNotNull(upload(MEMBER, bad, p, end + 10));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK), "a broken upload kills the take");
        assertTrue(song().tracks().isEmpty());
        assertTrue(filesIn(id).isEmpty());
    }

    @Test
    void rejectsUndecodableAudioOrTimeline() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload good = payload(100);
        byte[] junk = good.all().clone();
        junk[0] = 'X';   // 坏魔数
        Payload bad = new Payload(junk, good.timelineLength());
        assertNotNull(upload(MEMBER, begin(UUID.randomUUID(), bad, 48000, new byte[0]), bad, end + 10));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));

        end = recordToUploading(MEMBER, end + 1000);
        byte[] junk2 = good.all().clone();
        junk2[junk2.length - good.timelineLength()] = 9;   // 时间线版本号错
        Payload bad2 = new Payload(junk2, good.timelineLength());
        assertNotNull(upload(MEMBER, begin(UUID.randomUUID(), bad2, 48000, new byte[0]), bad2, end + 10));
        assertTrue(song().tracks().isEmpty());
        assertTrue(filesIn(id).isEmpty());
    }

    @Test
    void rejectsBadSkin() {
        newSong();
        Payload p = payload(100);
        long now = 1000;
        for (byte[] skin : List.of(png(64, 128), png(32, 32), new byte[]{1, 2, 3}, new byte[16384])) {
            long end = recordToUploading(MEMBER, now);
            assertNotNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, skin), p, end + 10));
            assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
            now = end + 100_000;
        }
        assertTrue(song().tracks().isEmpty());
    }

    @Test
    void rejectsTrackOverLimits() {
        // 61 秒
        newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        assertTrue(upload(MEMBER, begin(UUID.randomUUID(), p, 61 * 48000, new byte[0]), p, end + 10).contains("maxTrackSeconds"));
        assertTrue(song().tracks().isEmpty());

        // 单条超过 4 MB（上限调小，测试数据不用真有 4 MB）
        limits = new SongLimits(8, 60, 65536, 7);
        end = recordToUploading(MEMBER, end + 1000);
        Payload big = payload(70_000);
        assertTrue(upload(MEMBER, begin(UUID.randomUUID(), big, 48000, new byte[0]), big, end + 10).contains("maxBytesPerSong"));
        assertTrue(song().tracks().isEmpty());

        // 累计超过上限：先存一条 40 KB，再来一条 40 KB
        end = recordToUploading(MEMBER, end + 1000);
        Payload mid = payload(40_000);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), mid, 48000, new byte[0]), mid, end + 10));
        assertEquals(1, song().tracks().size());
        end = recordToUploadingWhilePlaying(MEMBER, end + 1000);
        assertEquals("song size limit", upload(MEMBER, begin(UUID.randomUUID(), mid, 48000, new byte[0]), mid, end + 10));
        assertEquals(1, song().tracks().size());

        // 第 9 轨：已有 8 轨时不让开录
        limits = new SongLimits(8, 60, 4194304, 7);
        Song full = song();
        for (int i = 0; i < 7; i++) full = full.withTrack(SongPermissionsTest.track(UUID.randomUUID(), MEMBER.id()));
        assertEquals(8, full.tracks().size());
        new SongStore(dir).save(full);
        svc = newService();
        assertTrue(svc.register(DESK, full.id(), 0).ok());
        assertEquals("track limit", cmd(MEMBER, Op.RECORD, 500_000));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
    }

    /** 歌在放时开录：推进到 UPLOADING，返回结束时刻。 */
    long recordToUploadingWhilePlaying(Actor a, long now) {
        assertNull(cmd(a, Op.RECORD, now));
        long start = svc.recordStartMs(DESK);
        tick(start);
        tick(start + LOOP);
        assertEquals(RecordingPhase.UPLOADING, svc.phase(DESK));
        return start + LOOP;
    }

    @Test
    void oneUploadInFlightPerPlayer() {
        newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        assertNull(svc.uploadBegin(MEMBER, views.get(MEMBER.id()), begin(UUID.randomUUID(), p, 48000, new byte[0]), end + 1));
        assertNotNull(svc.uploadBegin(MEMBER, views.get(MEMBER.id()), begin(UUID.randomUUID(), p, 48000, new byte[0]), end + 2));
    }

    @Test
    void chunkRateLimited() {
        newSong();
        long end = recordToUploading(MEMBER, 1000);
        UUID up = UUID.randomUUID();
        int n = 0;
        for (int i = 0; i < 60; i++) {
            if (svc.uploadChunk(MEMBER, new TrackUploadChunk(up, i, new byte[]{1}), end + 5) == SongService.RATE_LIMITED) n++;
        }
        assertEquals(20, n, "40 per second");
    }

    // ---------- 命令与权限 ----------

    @Test
    void memberDeletesOwnTrackFiles() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        UUID t = UUID.randomUUID();
        assertNull(upload(MEMBER, begin(t, p, 48000, new byte[0]), p, end + 10));
        assertNotNull(cmd(OUTSIDER, new SongCommand(DESK.pos(), Op.DELETE_TRACK, t, 0, 0, 0f, false, ""), end + 2000));
        assertEquals(1, song().tracks().size());
        assertNull(cmd(MEMBER, new SongCommand(DESK.pos(), Op.DELETE_TRACK, t, 0, 0, 0f, false, ""), end + 2001));
        assertTrue(song().tracks().isEmpty());
        assertTrue(filesIn(id).isEmpty());
    }

    @Test
    void renameStripsFormattingAndTruncates() {
        newSong();
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.RENAME, null, 0, 0, 0f, false, "§cRed §lSong"), 100));
        assertEquals("Red Song", song().name());
        assertEquals("ab", SongService.sanitize("§ka§rb§", 16));
        assertEquals(16, SongService.sanitize("x".repeat(40), 16).length());
        assertEquals("a", SongService.sanitize("a🎸", 2), "no split surrogate pair");
    }

    @Test
    void onlyLeaderSetsCredits() {
        newSong();
        String text = Credits.encode(new Credits("§cKessoku§r Band", "Seika", "first take"));
        SongCommand set = new SongCommand(DESK.pos(), Op.SET_CREDITS, null, 0, 0, 0f, false, text);
        assertNotNull(cmd(MEMBER, set, 100), "members cannot edit credits (same as rename)");
        assertNotNull(cmd(OUTSIDER, set, 200));
        assertEquals(Credits.EMPTY, song().credits());
        assertNull(cmd(LEADER, set, 300));
        assertEquals(new Credits("Kessoku Band", "Seika", "first take"), song().credits(), "formatting codes stripped");
        // 超长截断；少了字段（旧客户端 / 坏包）按空
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.SET_CREDITS, null, 0, 0, 0f, false,
                "a".repeat(40) + "\n" + "p".repeat(40)), 400));
        assertEquals(new Credits("a".repeat(Credits.MAX_ARTIST), "p".repeat(Credits.MAX_PRODUCER), ""), song().credits());
    }

    @Test
    void outsiderCannotPlay() {
        newSong();
        assertNotNull(cmd(OUTSIDER, Op.PLAY, 100));
        assertEquals(-1, song().startedAtServerMs());
        assertNull(cmd(MEMBER, Op.PLAY, 200));
        assertEquals(200, song().startedAtServerMs());
        assertNull(cmd(MEMBER, Op.STOP, 300));
        assertEquals(-1, song().startedAtServerMs());
    }

    @Test
    void commandRateLimited() {
        newSong();
        int ok = 0;
        for (int i = 0; i < 15; i++) if (cmd(MEMBER, Op.PLAY, 10_000) != SongService.RATE_LIMITED) ok++;
        assertEquals(10, ok);
    }

    // ---------- 音轨下发 ----------

    @Test
    void servesTrackToNearbyRequester() {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(70_000);
        UUID t = UUID.randomUUID();
        assertNull(upload(MEMBER, begin(t, p, 48000, png(64, 64)), p, end + 10));
        sent.clear();
        assertNull(svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), new SongPayloads.TrackRequest(id, t), end + 5000));
        var b = (SongPayloads.TrackDataBegin) sent.get(0).msg();
        assertEquals(p.all().length, b.totalBytes());
        assertEquals(p.timelineLength(), b.timelineLength());
        assertEquals(64, b.skinPng().length);
        assertEquals(1 + b.chunkCount(), sent.size());
        var asm = new ChunkAssembler(b.totalBytes(), SongPayloads.CHUNK_BYTES, b.sha256(), b.chunkCount(), b.totalBytes());
        ChunkAssembler.Result r = null;
        for (var s : sent.subList(1, sent.size())) {
            var c = (SongPayloads.TrackDataChunk) s.msg();
            r = asm.accept(c.index(), c.data());
        }
        assertEquals(ChunkAssembler.Kind.DONE, r.kind());
        assertArrayEquals(p.all(), asm.result());

        sent.clear();
        views.put(OUTSIDER.id(), view(new Vec3(0, 64, 70), true));
        assertNotNull(svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), new SongPayloads.TrackRequest(id, t), end + 6000));
        assertTrue(sent.isEmpty(), "too far away");
    }

    // ---------- 重启 ----------

    @Test
    void recordingNotRestoredAfterRestart() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(40_000);   // 两块：只传第一块
        TrackUploadBegin b = begin(UUID.randomUUID(), p, 48000, new byte[0]);
        assertNull(svc.uploadBegin(MEMBER, views.get(MEMBER.id()), b, end + 1));
        assertNull(svc.uploadChunk(MEMBER, new TrackUploadChunk(b.uploadId(), 0, SongPayloads.split(p.all(), 30720).get(0)), end + 2));

        svc = newService();   // 服务器重启：内存状态全丢
        assertTrue(svc.register(DESK, id, 50).ok());
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertNull(svc.recorder(DESK));
        assertTrue(song().tracks().isEmpty());
        assertTrue(filesIn(id).isEmpty(), "no half-written track");
        assertNull(cmd(LEADER, Op.RECORD, 100), "desk is free");
    }

    @Test
    void playingSongResumesFromStartTimeAfterRestart() {
        UUID id = newSong();
        assertNull(cmd(MEMBER, Op.PLAY, 123_456_789));
        svc = newService();
        // 新进程的单调时钟从别的值开始：按“载入时刻 = 开始时刻”重定基准，歌继续在放
        assertTrue(svc.register(DESK, id, 42).ok());
        assertEquals(42, song().startedAtServerMs());
        assertTrue(svc.register(DESK, id, 9999).ok(), "re-register in the same session is a no-op");
        assertEquals(42, song().startedAtServerMs(), "no re-base within a session (chunk reload)");

        // 停着的歌重启后仍是停着
        assertNull(cmd(MEMBER, Op.STOP, 10_000));
        svc = newService();
        assertTrue(svc.register(DESK, id, 7).ok());
        assertEquals(-1, song().startedAtServerMs());
    }

    @Test
    void orphanMovesSongAndForgetsDesk() {
        UUID id = newSong();
        svc.orphan(DESK);
        assertTrue(svc.songAt(DESK).isEmpty());
        assertTrue(Files.isDirectory(dir.resolve("orphaned").resolve(id.toString())));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
    }

    @Test
    void sameSongCannotBeRegisteredAtTwoDesks() {
        UUID id = newSong();
        assertFalse(svc.register(new DeskKey(OW, new BlockPos(5, 64, 5)), id, 0).ok());
        assertFalse(svc.register(new DeskKey("minecraft:the_nether", DESK.pos()), id, 0).ok(), "dimension is part of the key");
    }

    // ---------- 终审修复：读歌出错不丢歌 ----------

    @Test
    void transientLoadErrorKeepsSongForRetry() throws IOException {
        UUID id = newSong();
        Path json = dir.resolve(id.toString()).resolve("song.json");
        byte[] before = Files.readAllBytes(json);
        int[] failures = {1};
        SongStore flaky = new SongStore(dir, SongStore.ATOMIC_MOVE, p -> {
            if (failures[0]-- > 0) throw new IOException("disk busy");
            return Files.readString(p);
        });
        svc = new SongService(flaky, () -> limits, capture);   // 重启后第一次读盘失败
        SongService.Registration r = svc.register(DESK, id, 0);
        assertEquals(SongService.Registration.RETRY, r);
        assertFalse(r.dropsSong(), "transient error: the desk keeps its song id");
        assertTrue(svc.songAt(DESK).isEmpty());
        assertArrayEquals(before, Files.readAllBytes(json), "song file untouched");
        assertEquals(SongService.Registration.OK, svc.register(DESK, id, 0), "retry succeeds");
        assertEquals(id, song().id());
    }

    @Test
    void corruptSongJsonIsRetriedNotDropped() throws IOException {
        UUID id = newSong();
        Path json = dir.resolve(id.toString()).resolve("song.json");
        Files.writeString(json, "{ not json");
        svc = newService();
        SongService.Registration r = svc.register(DESK, id, 0);
        assertEquals(SongService.Registration.RETRY, r);
        assertFalse(r.dropsSong());
        assertEquals("{ not json", Files.readString(json), "never overwritten");
    }

    @Test
    void missingOrClaimedSongIsDropped() {
        svc = newService();
        SongService.Registration absent = svc.register(DESK, UUID.randomUUID(), 0);
        assertEquals(SongService.Registration.ABSENT, absent);
        assertTrue(absent.dropsSong());
        UUID id = newSong();
        SongService.Registration claimed = svc.register(new DeskKey(OW, new BlockPos(5, 64, 5)), id, 0);
        assertEquals(SongService.Registration.CLAIMED, claimed);
        assertTrue(claimed.dropsSong());
    }

    // ---------- 终审修复：服务器在录音中途停止 ----------

    @Test
    void shutdownMidTakeRestoresStoppedSong() {
        UUID id = newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));   // 歌停着：开录时为对齐把开始时刻设成录音起点
        assertTrue(song().startedAtServerMs() >= 0);
        tick(1000 + LEAD + BAR);
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK));
        svc.shutdown();
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        svc = newService();   // 重启
        assertTrue(svc.register(DESK, id, 50).ok());
        assertEquals(-1, song().startedAtServerMs(), "stopped song stays stopped after a restart");
    }

    @Test
    void shutdownWhileUploadingAlsoRestores() {
        UUID id = newSong();
        recordToUploading(MEMBER, 1000);
        svc.shutdown();
        svc = newService();
        assertTrue(svc.register(DESK, id, 50).ok());
        assertEquals(-1, song().startedAtServerMs());
    }

    // ---------- 站位调整（录音台面板方向键） ----------

    /** 成员 MEMBER 录一条音轨（偏移 (1,0,2)、yaw 45），返回它的 id。 */
    UUID memberTrack() {
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        UUID id = UUID.randomUUID();
        assertNull(upload(MEMBER, begin(id, p, 48000, new byte[0]), p, end + 10));
        return id;
    }

    String move(Actor a, UUID track, int dx, int dz, int dyaw, net.minecraft.core.Direction facing, long now) {
        return svc.moveTrack(a, views.get(a.id()), new SongPayloads.MoveProjection(DESK.pos(), track, dx, dz, dyaw, false), facing, now);
    }

    @Test
    void moveTrackPermissions() {
        newSong();
        UUID t = memberTrack();
        long now = 100_000;
        Actor other = new Actor(new UUID(0, 9), "Other", false);
        views.put(other.id(), view(NEAR, true));
        assertEquals("denied", move(OUTSIDER, t, 1, 0, 0, net.minecraft.core.Direction.NORTH, now));
        // 另一个乐队成员：改不了别人的音轨
        assertNull(cmd(LEADER, new SongCommand(DESK.pos(), Op.ADD_MEMBER, other.id(), 0, 0, 0f, false, ""), now));
        assertEquals("denied", move(other, t, 1, 0, 0, net.minecraft.core.Direction.NORTH, now + 1000));
        assertEquals(new Vec3(1, 0, 2), song().tracks().get(0).offset());
        assertNull(move(MEMBER, t, 1, 0, 0, net.minecraft.core.Direction.NORTH, now + 2000), "本人可以");
        assertEquals(new Vec3(0.5, 0, 2), song().tracks().get(0).offset(), "朝北：玩家的右 = −X");
        assertNull(move(LEADER, t, 0, -1, 1, net.minecraft.core.Direction.EAST, now + 3000), "队长可以改全部");
        TrackMeta m = song().tracks().get(0);
        assertEquals(new Vec3(0.0, 0, 2), m.offset(), "朝东：远离玩家（↑）= −X");
        assertEquals(60f, m.yaw());
    }

    @Test
    void moveTrackRejectsOutOfRangeAndUnknown() {
        newSong();
        UUID t = memberTrack();
        long now = 100_000;
        // 一直往 +X 挪到 MAX_OFFSET 附近再越界：被拒，偏移不变
        for (int i = 0; i < 80; i++) move(MEMBER, t, 1, 0, 0, net.minecraft.core.Direction.NORTH, now += 200);
        Vec3 edge = song().tracks().get(0).offset();
        assertTrue(edge.length() <= SongService.MAX_OFFSET);
        assertEquals("offset too far", move(MEMBER, t, 1, 0, 0, net.minecraft.core.Direction.NORTH, now += 200));
        assertEquals(edge, song().tracks().get(0).offset());
        assertEquals("no such track", move(LEADER, UUID.randomUUID(), 1, 0, 0, net.minecraft.core.Direction.NORTH, now += 200));
        assertEquals("no reset on desk", svc.moveTrack(LEADER, views.get(LEADER.id()),
                new SongPayloads.MoveProjection(DESK.pos(), t, 0, 0, 0, true), net.minecraft.core.Direction.NORTH, now += 200));
    }

    @Test
    void moveTrackBroadcastsAndPersists() {
        newSong();
        UUID t = memberTrack();
        nearby.add(LEADER.id());
        sent.clear();
        assertNull(move(MEMBER, t, 0, 1, -1, net.minecraft.core.Direction.SOUTH, 100_000));
        assertFalse(sent.isEmpty(), "附近玩家收到新状态（刻录读的也是这份）");
        assertEquals(new Vec3(1, 0, 2.5), song().tracks().get(0).offset(), "朝南：↓（朝玩家）= +Z");
        assertEquals(30f, song().tracks().get(0).yaw());
    }

    // ---------- 终审修复：往在放的歌里录，预备拍也要留出提前量 ----------

    @Test
    void countInLeadKeptWhenRecordingIntoPlayingSong() {
        newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        long s0 = song().startedAtServerMs();
        assertTrue(s0 >= 0, "song plays from the first take");
        // 下一轮开头离现在只有 1 小节 + 100 ms：预备拍若从"现在 + 100 ms"开始，客户端收到状态时第一下咔嗒已经过了
        long now = s0 + 3 * LOOP - BAR - 100;
        assertNull(cmd(MEMBER, Op.RECORD, now));
        long start = svc.recordStartMs(DESK);
        assertTrue(start >= now + LEAD + BAR, "count-in starts at least " + LEAD + " ms after the press: start " + (start - now));
        assertEquals(s0 + 4 * LOOP, start, "next loop boundary that leaves the lead");
        assertEquals(0, Math.floorMod(start - s0, LOOP));
    }

    // ---------- 终审修复：区块重载不重定开始时刻 ----------

    @Test
    void chunkReloadDoesNotRebaseLoopStart() {
        UUID id = newSong();
        assertNull(cmd(MEMBER, Op.PLAY, 5000));
        svc = newService();                          // 重启
        assertTrue(svc.register(DESK, id, 42).ok());
        assertEquals(42, song().startedAtServerMs(), "first register after a restart re-bases");
        svc.unregister(DESK, id);                    // 区块卸载
        assertTrue(svc.register(DESK, id, 9000).ok());   // 区块重载
        assertEquals(42, song().startedAtServerMs(), "chunk reload keeps the loop phase");
        assertEquals(42, svc.playingSongs().get(0).startedAtServerMs(), "addons see the same start");
    }

    // ---------- 终审修复：孤立歌每天也清一次 ----------

    @Test
    void orphanPurgeRunsDailyFromTick() {
        UUID id = newSong();
        svc.orphan(DESK);
        Path orphan = dir.resolve("orphaned").resolve(id.toString());
        assertTrue(Files.isDirectory(orphan));
        java.time.Instant[] wall = {java.time.Instant.now().plus(java.time.Duration.ofDays(8))};   // 已孤立 8 天 > 7
        svc.wallClock(() -> wall[0]);
        tick(1000);
        assertTrue(Files.isDirectory(orphan), "startup already purged; the next one is a day later");
        tick(1000 + SongService.PURGE_INTERVAL_MS - 1);
        assertTrue(Files.isDirectory(orphan));
        tick(1000 + SongService.PURGE_INTERVAL_MS);
        assertFalse(Files.exists(orphan), "purged by the daily tick");
    }

    // ---------- 复审第 1 轮 ----------

    @Test
    void uploadBeginRightAfterRecordEndWithoutTick() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        tick(1000 + LEAD + BAR);
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK));
        long end = 1000 + LEAD + BAR + LOOP;
        nearby.add(OUTSIDER.id());
        sent.clear();
        Payload p = payload(100);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 1), "no tick between record end and begin");
        assertEquals(1, song().tracks().size());
        var phases = sent.stream().filter(x -> x.msg() instanceof SongPayloads.SongState)
                .map(x -> ((SongPayloads.SongState) x.msg()).phase()).toList();
        assertEquals(List.of(SongPayloads.RecPhase.UPLOADING, SongPayloads.RecPhase.IDLE), phases);
    }

    @Test
    void uploadBeginSlightlyEarlyAccepted() {
        newSong();
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        tick(1000 + LEAD + BAR);
        long end = 1000 + LEAD + BAR + LOOP;
        Payload p = payload(100);
        assertNotNull(svc.uploadBegin(MEMBER, views.get(MEMBER.id()), begin(UUID.randomUUID(), p, 48000, new byte[0]), end - 300));
        assertEquals(RecordingPhase.RECORDING, svc.phase(DESK), "too early: still recording");
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end - 100), "clock skew allowance");
        assertEquals(1, song().tracks().size());
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
    }

    @Test
    void abandonedTakeRestoresPreviousPlayback() {
        newSong();
        // 停着的歌：开录时开始放，作废后回到停止
        assertNull(cmd(MEMBER, Op.RECORD, 1000));
        assertEquals(1000 + LEAD + BAR, song().startedAtServerMs());
        assertNull(cmd(MEMBER, Op.STOP_RECORD, 1100));
        assertEquals(-1, song().startedAtServerMs());
        assertNull(cmd(MEMBER, Op.RECORD, 2000));
        views.remove(MEMBER.id());
        tick(2100);
        assertEquals(-1, song().startedAtServerMs(), "abandoned by tick too");
        assertEquals(-1, new SongStore(dir).load(song().id()).orElseThrow().startedAtServerMs(), "saved");
        // 在放（还没有音轨）：作废后回到原来的开始时刻
        views.put(MEMBER.id(), view(NEAR, true));
        assertNull(cmd(MEMBER, Op.PLAY, 3000));
        assertNull(cmd(MEMBER, Op.RECORD, 4000));
        assertEquals(4000 + LEAD + BAR, song().startedAtServerMs());
        assertNull(cmd(MEMBER, Op.STOP_RECORD, 4100));
        assertEquals(3000, song().startedAtServerMs());
        // 有人在预备拍里按了回到开头：不再回滚
        assertNull(cmd(MEMBER, Op.STOP, 5000));
        assertNull(cmd(MEMBER, Op.RECORD, 6000));
        assertNull(cmd(LEADER, Op.REWIND, 6100));
        assertEquals(-1, song().startedAtServerMs(), "rewind abandons the take, which restores the stopped song");
    }

    @Test
    void uploadTimeTrackLimit() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(100);
        assertNull(upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        end = recordToUploadingWhilePlaying(MEMBER, end + 1000);
        limits = new SongLimits(1, 60, 4194304, 7);   // 上传期间上限被调低：第 2 轨在开始上传时被拒
        assertEquals("track limit", upload(MEMBER, begin(UUID.randomUUID(), p, 48000, new byte[0]), p, end + 10));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertEquals(1, song().tracks().size());
        assertEquals(2, filesIn(id).size());
    }

    @Test
    void limitsRecheckedAfterAssembly() throws IOException {
        UUID id = newSong();
        long end = recordToUploading(MEMBER, 1000);
        Payload p = payload(40_000);   // 两块
        TrackUploadBegin b = begin(UUID.randomUUID(), p, 48000, new byte[0]);
        List<byte[]> chunks = SongPayloads.split(p.all(), SongPayloads.CHUNK_BYTES);
        assertNull(svc.uploadBegin(MEMBER, views.get(MEMBER.id()), b, end + 1));
        assertNull(svc.uploadChunk(MEMBER, new TrackUploadChunk(b.uploadId(), 0, chunks.get(0)), end + 2));
        limits = new SongLimits(0, 60, 4194304, 7);   // 上传期间上限被调低：拼完后再卡一次
        assertEquals("track limit", svc.uploadChunk(MEMBER, new TrackUploadChunk(b.uploadId(), 1, chunks.get(1)), end + 3));
        assertEquals(RecordingPhase.IDLE, svc.phase(DESK));
        assertTrue(song().tracks().isEmpty());
        assertTrue(filesIn(id).isEmpty());
    }

    @Test
    void orphanBroadcastsRemoval() {
        newSong();
        nearby.add(OUTSIDER.id());
        sent.clear();
        svc.orphan(DESK);
        assertEquals(List.of(new Sent(OUTSIDER.id(), new SongPayloads.SongRemoved(DESK.pos()))), sent);
    }

    UUID recordOneTrack(Payload p, long now) {
        long end = recordToUploading(MEMBER, now);
        UUID t = UUID.randomUUID();
        assertNull(upload(MEMBER, begin(t, p, 48000, new byte[0]), p, end + 10));
        return t;
    }

    @Test
    void duplicateTrackRequestRefusedFor10s() {
        UUID id = newSong();
        UUID t = recordOneTrack(payload(70_000), 1000);
        var req = new SongPayloads.TrackRequest(id, t);
        sent.clear();
        assertNull(svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), req, 100_000));
        int perServe = sent.size();
        assertEquals(4, perServe, "begin + 3 chunks");
        assertEquals("duplicate request", svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), req, 109_999));
        assertEquals(perServe, sent.size());
        assertNull(svc.trackRequest(LEADER, views.get(LEADER.id()), req, 100_001), "other players are not affected");
        assertNull(svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), req, 110_000));
        assertEquals(3 * perServe, sent.size());
    }

    @Test
    void verifiedTrackServedFromCacheAndEvictedOnDelete() throws IOException {
        UUID id = newSong();
        UUID t = recordOneTrack(payload(5000), 1000);
        var req = new SongPayloads.TrackRequest(id, t);
        assertNull(svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), req, 100_000));
        assertEquals(1, svc.trackServer().cachedTracks());
        for (Path f : filesIn(id)) Files.delete(f);   // 第二次不再读盘
        assertNull(svc.trackRequest(LEADER, views.get(LEADER.id()), req, 100_001));
        assertNull(cmd(MEMBER, new SongCommand(DESK.pos(), Op.DELETE_TRACK, t, 0, 0, 0f, false, ""), 100_002));
        assertEquals(0, svc.trackServer().cachedTracks());
    }

    @Test
    void cacheEvictedOnClearAndOrphan() {
        UUID id = newSong();
        UUID t = recordOneTrack(payload(5000), 1000);
        assertNull(svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), new SongPayloads.TrackRequest(id, t), 100_000));
        assertEquals(1, svc.trackServer().cachedTracks());
        assertNull(cmd(LEADER, Op.CLEAR, 100_001));
        assertEquals(0, svc.trackServer().cachedTracks());

        UUID t2 = recordOneTrack(payload(5000), 150_000);
        assertNull(svc.trackRequest(OUTSIDER, views.get(OUTSIDER.id()), new SongPayloads.TrackRequest(id, t2), 200_000));
        assertEquals(1, svc.trackServer().cachedTracks());
        svc.orphan(DESK);
        assertEquals(0, svc.trackServer().cachedTracks());
    }
}
