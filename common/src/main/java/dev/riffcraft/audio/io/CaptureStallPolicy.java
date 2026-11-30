package dev.riffcraft.audio.io;

/**
 * 输入采集"卡住"（readBlock 超时、设备没断开）时的处理决策，纯逻辑，每次演奏一个实例。
 * 从暂停暂存里恢复的采集卡住 → 重新打开一次（不占用"新开设备"的重试额度）；
 * 新打开的采集卡住 → 再重新打开一次；之后还卡 → 放弃并报告。
 */
public final class CaptureStallPolicy {
    public enum Action { REOPEN, GIVE_UP }

    private boolean freshRetryUsed;

    public Action onStall(boolean resumedFromPark) {
        if (resumedFromPark) return Action.REOPEN;
        if (!freshRetryUsed) { freshRetryUsed = true; return Action.REOPEN; }
        return Action.GIVE_UP;
    }

    /** 采集卡住时的一行诊断（给日志用）。 */
    public static String describe(String device, long captureSamples, long blocksRead, boolean resumedFromPark, long sinceStartMs) {
        return "Input capture stalled: device='" + device + "' ALC_CAPTURE_SAMPLES=" + captureSamples
                + " blocksRead=" + blocksRead + " resumedFromPark=" + resumedFromPark + " sinceStartMs=" + sinceStartMs;
    }
}
