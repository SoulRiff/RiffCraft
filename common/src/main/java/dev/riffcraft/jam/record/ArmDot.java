package dev.riffcraft.jam.record;

import dev.riffcraft.jam.net.SongPayloads.ArmState;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;

import java.util.UUID;

/** HUD 点的状态（纯逻辑）：预留位 + 录音台状态 → 颜色 / 是否闪。 */
public final class ArmDot {
    private ArmDot() {}

    public enum State { NONE, READY, COUNT_IN, RECORDING, UPLOADING, WAITING }

    public static final int READY_COLOR = 0xFF40C060, RED = 0xFFE04040, UPLOADING_COLOR = 0xFF909090, WAITING_COLOR = 0xFFE0C040;
    /** 预备拍的闪烁周期的一半（亮 250 ms、灭 250 ms）。 */
    public static final long FLASH_MS = 250;

    /**
     * @param s         服务器发来的自己的预留位状态
     * @param desk      预留位那台录音台的状态（还没收到为 null）
     * @param uploading 本机正在为这台录音台上传
     */
    public static State of(ArmState s, SongState desk, UUID me, boolean uploading) {
        if (s == null || !s.reserved()) return State.NONE;
        if (desk != null && me.equals(desk.recorder())) {
            if (desk.phase() == RecPhase.COUNT_IN) return State.COUNT_IN;
            if (desk.phase() == RecPhase.RECORDING) return State.RECORDING;
            if (desk.phase() == RecPhase.UPLOADING) return State.UPLOADING;
        }
        if (uploading) return State.UPLOADING;
        return s.busyByOther() ? State.WAITING : State.READY;
    }

    public static int color(State st) {
        return switch (st) {
            case READY -> READY_COLOR;
            case COUNT_IN, RECORDING -> RED;
            case UPLOADING -> UPLOADING_COLOR;
            case WAITING -> WAITING_COLOR;
            case NONE -> 0;
        };
    }

    /** 这一刻点是否亮着（只有预备拍闪）。 */
    public static boolean lit(State st, long nowMs) {
        return st != State.NONE && (st != State.COUNT_IN || Math.floorDiv(nowMs, FLASH_MS) % 2 == 0);
    }
}
