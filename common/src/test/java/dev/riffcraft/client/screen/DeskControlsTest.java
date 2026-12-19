package dev.riffcraft.client.screen;

import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongPermissions.Role;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 录音台面板上哪些控件可用（与服务器同一套 SongPermissions）。 */
class DeskControlsTest {
    static final BlockPos POS = new BlockPos(0, 64, 0);
    static final UUID LEADER = new UUID(0, 1), MEMBER = new UUID(0, 2), MEMBER2 = new UUID(0, 4), OUTSIDER = new UUID(0, 3);

    static TrackMeta track(UUID id, UUID recorder) {
        return new TrackMeta(id, recorder, "p" + recorder.getLeastSignificantBits(), "", 100, 48000, 1f, false, false,
                Vec3.ZERO, 0f, "", 0, 0, true, new byte[0], "", false);
    }

    static final UUID T_LEADER = new UUID(7, 1), T_MEMBER = new UUID(7, 2);

    static Song song(boolean withTracks) {
        Song s = Song.create(new UUID(9, 9), LEADER).withMembers(Set.of(LEADER, MEMBER, MEMBER2));
        return withTracks ? s.withTracks(List.of(track(T_LEADER, LEADER), track(T_MEMBER, MEMBER))) : s;
    }

    static SongState idle(Song s) { return new SongState(POS, s, null, RecPhase.IDLE, -1); }

    static TrackMeta t(Song s, UUID id) { return s.tracks().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow(); }

    @Test
    void controlsDisabledByRole() {
        Song s = song(true);
        // 外人：只能看
        DeskControls out = new DeskControls(idle(s), OUTSIDER);
        assertEquals(Role.OUTSIDER, out.role());
        assertFalse(out.recordKey(true));
        assertFalse(out.transport(Op.PLAY));
        assertFalse(out.transport(Op.STOP));
        assertFalse(out.transport(Op.REWIND));
        assertFalse(out.mute(t(s, T_MEMBER)));
        assertFalse(out.solo(t(s, T_MEMBER)));
        assertFalse(out.volume(t(s, T_MEMBER)));
        assertFalse(out.delete(t(s, T_MEMBER)));
        assertFalse(out.metronome());
        assertFalse(out.rename());
        assertFalse(out.addMember());
        assertFalse(out.removeMember());
        assertFalse(out.clear());

        // 成员：走带、静音 / 独奏、只能调 / 删自己的轨；不能改设置、改名、管成员、清空
        DeskControls mem = new DeskControls(idle(s), MEMBER);
        assertEquals(Role.MEMBER, mem.role());
        assertTrue(mem.recordKey(true));
        assertEquals(Op.RECORD, mem.recordOp());
        assertTrue(mem.transport(Op.PLAY));
        assertTrue(mem.transport(Op.STOP));
        assertTrue(mem.transport(Op.REWIND));
        assertTrue(mem.mute(t(s, T_LEADER)));
        assertTrue(mem.solo(t(s, T_LEADER)));
        assertTrue(mem.volume(t(s, T_MEMBER)));
        assertTrue(mem.delete(t(s, T_MEMBER)));
        assertFalse(mem.volume(t(s, T_LEADER)), "not own track");
        assertFalse(mem.delete(t(s, T_LEADER)), "not own track");
        assertFalse(mem.tempo());
        assertFalse(mem.bars());
        assertFalse(mem.metronome());
        assertFalse(mem.rename());
        assertFalse(mem.addMember());
        assertFalse(mem.removeMember());
        assertFalse(mem.clear());

        // 队长：全部；但有音轨后 BPM / 小节数锁定（节拍器开关不锁）
        DeskControls lead = new DeskControls(idle(s), LEADER);
        assertEquals(Role.LEADER, lead.role());
        assertTrue(lead.volume(t(s, T_MEMBER)));
        assertTrue(lead.delete(t(s, T_MEMBER)));
        assertTrue(lead.metronome());
        assertTrue(lead.rename());
        assertTrue(lead.addMember());
        assertTrue(lead.removeMember());
        assertTrue(lead.clear());
        assertFalse(lead.tempo(), "locked once there are tracks");
        assertFalse(lead.bars(), "locked once there are tracks");
        DeskControls fresh = new DeskControls(idle(song(false)), LEADER);
        assertTrue(fresh.tempo());
        assertTrue(fresh.bars());

        // 导出 WAV：Task 11 之前对谁都不可用
        assertFalse(lead.export());
    }

    @Test
    void recordGreyedWhileOtherRecording() {
        Song s = song(true);
        for (RecPhase ph : new RecPhase[]{RecPhase.COUNT_IN, RecPhase.RECORDING, RecPhase.UPLOADING}) {
            SongState st = new SongState(POS, s, MEMBER, ph, 1000);
            DeskControls other = new DeskControls(st, MEMBER2);
            assertFalse(other.recordKey(true), ph + ": another member is recording");
            assertFalse(new DeskControls(st, LEADER).recordKey(true), ph + ": leader uses STOP, not REC, for someone else's take");
            assertFalse(new DeskControls(st, OUTSIDER).recordKey(true));
            // 录音者自己：录音键变成"停止录音"
            DeskControls me = new DeskControls(st, MEMBER);
            assertTrue(me.recordKey(true), ph.name());
            assertEquals(Op.STOP_RECORD, me.recordOp());
            // 走带键不受录音影响
            assertTrue(other.transport(Op.STOP));
        }
        assertTrue(new DeskControls(idle(s), MEMBER2).recordKey(true), "free again when idle");
    }

    static TrackMeta sized(UUID recorder, int bytes) {
        return new TrackMeta(UUID.randomUUID(), recorder, "x", "", bytes, 48000, 1f, false, false,
                Vec3.ZERO, 0f, "", 0, 0, true, new byte[0], "", false);
    }

    @Test
    void recordGreyedAtVisibleLimits() {
        SongLimits lim = SongLimits.DEFAULTS;
        Song base = song(false);
        List<TrackMeta> full = new java.util.ArrayList<>();
        for (int i = 0; i < lim.maxTracks(); i++) full.add(sized(MEMBER, 10));
        assertFalse(new DeskControls(idle(base.withTracks(full)), MEMBER).recordKey(true), "track limit");
        assertTrue(new DeskControls(idle(base.withTracks(full.subList(1, full.size()))), MEMBER).recordKey(true));
        assertFalse(new DeskControls(idle(base.withTracks(List.of(sized(MEMBER, lim.maxBytesPerSong())))), MEMBER).recordKey(true),
                "song size limit");
        // 40 BPM × 32 小节 = 192 秒，超过默认每轨 60 秒
        assertFalse(new DeskControls(idle(base.withBpm(40).withBars(32)), MEMBER).recordKey(true), "loop too long");
    }

    @Test
    void recordUsesTheServersLimits() {
        List<TrackMeta> nine = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) nine.add(sized(MEMBER, 10));
        Song s = song(false).withTracks(nine);
        SongLimits raised = new SongLimits(12, 60, 4194304, 7);
        assertTrue(new DeskControls(new SongState(POS, s, null, RecPhase.IDLE, -1, raised), MEMBER).recordKey(true),
                "server allows 12 tracks: REC stays lit at 9");
        assertFalse(new DeskControls(new SongState(POS, s, null, RecPhase.IDLE, -1, new SongLimits(9, 60, 4194304, 7)), MEMBER)
                .recordKey(true), "server limit of 9 reached");
        // 40 BPM × 8 小节 = 48 秒：默认 60 秒内；服务器调低到 30 秒时就录不了
        Song slow = song(false).withBpm(40).withBars(8);
        assertTrue(new DeskControls(idle(slow), MEMBER).recordKey(true));
        assertFalse(new DeskControls(new SongState(POS, slow, null, RecPhase.IDLE, -1, new SongLimits(8, 30, 4194304, 7)), MEMBER)
                .recordKey(true));
    }

    @Test
    void addMemberGreyedWhenBandFull() {
        java.util.Set<UUID> band = new java.util.HashSet<>();
        band.add(LEADER);
        for (int i = 0; band.size() < dev.riffcraft.jam.net.SongPayloads.MAX_MEMBERS; i++) band.add(new UUID(5, i));
        Song full = song(false).withMembers(band);
        DeskControls lead = new DeskControls(idle(full), LEADER);
        assertFalse(lead.addMember());
        assertTrue(lead.removeMember());
    }

    @Test
    void burnEnabledRules() {
        Song s = song(true);
        // 外人：有轨、空闲、有空白唱片也不行
        assertFalse(new DeskControls(idle(s), OUTSIDER).burn(1));
        // 成员、队长：有轨、空闲、有空白唱片
        assertTrue(new DeskControls(idle(s), MEMBER).burn(1));
        assertTrue(new DeskControls(idle(s), LEADER).burn(5));
        // 0 轨
        assertFalse(new DeskControls(idle(song(false)), MEMBER).burn(1), "no tracks");
        // 在录（预备拍、录音中、上传中都算）
        for (RecPhase ph : new RecPhase[]{RecPhase.COUNT_IN, RecPhase.RECORDING, RecPhase.UPLOADING}) {
            assertFalse(new DeskControls(new SongState(POS, s, MEMBER2, ph, 1000), MEMBER).burn(1), ph.name());
        }
        // 0 张空白唱片
        assertFalse(new DeskControls(idle(s), MEMBER).burn(0), "no blank disc");
    }

    @Test
    void recordNeedsInputOnlyToStart() {
        Song s = song(true);
        DeskControls mem = new DeskControls(idle(s), MEMBER);
        assertFalse(mem.recordKey(false), "idle member without guitar input cannot start a take");
        assertTrue(mem.recordKey(true));
        // 录音者自己在录：断开输入也能按"停止录音"（作废这一条）
        for (RecPhase ph : new RecPhase[]{RecPhase.COUNT_IN, RecPhase.RECORDING, RecPhase.UPLOADING}) {
            DeskControls me = new DeskControls(new SongState(POS, s, MEMBER, ph, 1000), MEMBER);
            assertTrue(me.recordKey(false), ph.name());
            assertEquals(Op.STOP_RECORD, me.recordOp());
        }
    }

    @Test
    void onlyLeaderEditsCredits() {
        Song s = song(true);
        assertTrue(new DeskControls(idle(s), LEADER).credits());
        assertFalse(new DeskControls(idle(s), MEMBER).credits());
        assertFalse(new DeskControls(idle(s), OUTSIDER).credits());
    }

    @Test void recActionReserveCancelStop() {
        DeskControls idle = new DeskControls(idle(song(false)), MEMBER);
        assertEquals(DeskControls.RecAction.NONE, idle.recAction(false, false));
        assertEquals(DeskControls.RecAction.RESERVE, idle.recAction(true, false));
        assertEquals(DeskControls.RecAction.CANCEL, idle.recAction(true, true));
        DeskControls mine = new DeskControls(new SongState(POS, song(false), MEMBER, RecPhase.RECORDING, 0), MEMBER);
        assertEquals(DeskControls.RecAction.STOP, mine.recAction(true, true));
        DeskControls other = new DeskControls(new SongState(POS, song(false), MEMBER2, RecPhase.RECORDING, 0), MEMBER);
        assertEquals(DeskControls.RecAction.NONE, other.recAction(true, false));
        assertEquals(DeskControls.RecAction.CANCEL, other.recAction(true, true));
        assertEquals(DeskControls.RecAction.NONE, new DeskControls(idle(song(false)), OUTSIDER).recAction(true, false));
    }
}
