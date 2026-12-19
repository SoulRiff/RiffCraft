package dev.riffcraft.client.screen;

import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongPermissions;
import dev.riffcraft.jam.song.SongPermissions.Role;
import dev.riffcraft.jam.song.TrackMeta;

import java.util.UUID;

/**
 * 录音台面板上哪些控件可用（纯逻辑，不依赖客户端）。权限判断全部转给服务器用的同一套
 * {@link SongPermissions}，这里不重复规则，只加上界面自己的几条：录音键在别人录音时变灰；
 * BPM / 小节数在有音轨后锁定（{@link Song#settingsLocked()}）；录满上限时录音键变灰（{@link SongLimits#recordProblem}，
 * 上限是 SongState 里带来的服务器当前设置）；乐队满员时"添加成员"变灰。
 * <p><b>OP</b>：客户端不知道自己的 OP 等级，一律按 opLevel2 = false 判断，所以 OP（服务器视同队长）在这里只看到
 * 自己真实角色（多半是成员或外人）的控件；但他发的命令服务器照样接受。
 */
public final class DeskControls {
    private final Song song;
    private final UUID viewer;
    private final UUID recorder;
    private final RecPhase phase;
    private final SongLimits limits;

    public DeskControls(SongState state, UUID viewer) {
        this.song = state.song();
        this.viewer = viewer;
        this.recorder = state.recorder();
        this.phase = state.phase();
        this.limits = state.limits();
    }

    private boolean may(Op op, UUID target) { return SongPermissions.allowed(song, viewer, false, op, target); }

    public Role role() { return SongPermissions.role(song, viewer, false); }

    /** 录音键此刻发的命令：空闲时开录，录音者自己按则是停止（作废）这一条。 */
    public Op recordOp() { return phase == RecPhase.IDLE ? Op.RECORD : Op.STOP_RECORD; }

    /**
     * 录音键可按：空闲时有录音权限、没录满上限、并且吉他输入已连接（{@link InputStatus}）；
     * 有人在录时只有录音者自己能按（停止，不看输入：断开了也能作废这一条）。队长要打断别人用停止键。
     */
    public boolean recordKey(boolean inputConnected) {
        if (phase == RecPhase.IDLE) return inputConnected && may(Op.RECORD, null) && limits.recordProblem(song) == null;
        return viewer.equals(recorder) && may(Op.STOP_RECORD, null);
    }

    /** 空闲、自己有权开录、没录满——只差输入没连上（界面据此显示"按 K 选输入设备"的提示）。 */
    public boolean couldRecordButForInput() {
        return phase == RecPhase.IDLE && may(Op.RECORD, null) && limits.recordProblem(song) == null;
    }

    /** "新建音轨"键此刻的动作。 */
    public enum RecAction { NONE, RESERVE, CANCEL, STOP }

    /**
     * 新建音轨键：自己在录 → 停止；自己有预留位 → 取消；否则要已接入这台、有录音权限、没录满、录音台空闲才能预留。
     * @param linkedHere   本机的链终点是这台录音台
     * @param reservedHere 自己在这台录音台有预留位
     */
    public RecAction recAction(boolean linkedHere, boolean reservedHere) {
        if (phase != RecPhase.IDLE && viewer.equals(recorder)) return may(Op.STOP_RECORD, null) ? RecAction.STOP : RecAction.NONE;
        if (reservedHere) return RecAction.CANCEL;
        if (phase == RecPhase.IDLE && linkedHere && may(Op.RECORD, null) && limits.recordProblem(song) == null) return RecAction.RESERVE;
        return RecAction.NONE;
    }

    /** 走带键：PLAY / STOP / REWIND。 */
    public boolean transport(Op op) { return may(op, null); }

    public boolean mute(TrackMeta t) { return may(Op.MUTE, t.id()); }

    public boolean solo(TrackMeta t) { return may(Op.SOLO, t.id()); }

    public boolean volume(TrackMeta t) { return may(Op.VOLUME, t.id()); }

    public boolean delete(TrackMeta t) { return may(Op.DELETE_TRACK, t.id()); }

    /** BPM 旋钮：能改设置，且还没有音轨。 */
    public boolean tempo() { return may(Op.SET_SETTINGS, null) && !song.settingsLocked(); }

    /** 小节数旋钮：同 BPM。 */
    public boolean bars() { return tempo(); }

    /** 节拍器开关：能改设置就行（有音轨也能开关）。 */
    public boolean metronome() { return may(Op.SET_SETTINGS, null); }

    public boolean clear() { return may(Op.CLEAR, null); }

    public boolean rename() { return may(Op.RENAME, null); }

    /** 唱片信息（艺人、制作人、备注，§19）：和改歌名一样只有队长。 */
    public boolean credits() { return may(Op.SET_CREDITS, null); }

    /** 添加成员：队长，且乐队没满（与服务器同一个上限 SongPayloads.MAX_MEMBERS）。 */
    public boolean addMember() { return may(Op.ADD_MEMBER, null) && song.members().size() < SongPayloads.MAX_MEMBERS; }

    public boolean removeMember() { return may(Op.REMOVE_MEMBER, null); }

    /**
     * 刻录唱片：成员或队长（§16）、至少 1 条音轨、没人在录（预备拍和上传中也算）、背包里有空白唱片。
     * 和服务器 {@code SongService} 的 BURN 检查一致；空白唱片数由界面从客户端背包数。
     */
    public boolean burn(int blankDiscs) {
        return may(Op.BURN, null) && !song.tracks().isEmpty() && phase == RecPhase.IDLE && blankDiscs > 0;
    }

    /** 旧的"导出"键权限（J2 留下的，恒为 false）；导出 WAV 现在在"更多"抽屉里，按本机音轨是否就绪判断（{@link DeskDrawer#enabled}）。 */
    public boolean export() { return false; }

    /** 是自己录的音轨（界面上名字换个颜色）。 */
    public boolean own(TrackMeta t) { return t.recorder().equals(viewer); }
}
