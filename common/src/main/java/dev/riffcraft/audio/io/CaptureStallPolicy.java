package dev.riffcraft.audio.io;

/**
 * 输入采集"卡住"（readBlock 超时、设备没断开）时的处理决策，纯逻辑，每次演奏一个实例。
 * 从暂停暂存里恢复的采集卡住 → 重新打开一次（不占用"新开设备"的重试额度）；
 * 新打开的采集卡住 → 再重新打开一次；之后还卡 → 放弃并报告。之后连续 30 秒都正常，重试额度还回来。
 */
public final class CaptureStallPolicy {
    public enum Action { REOPEN, GIVE_UP }

    private boolean freshRetryUsed;

    public Action onStall(boolean resumedFromPark) {
        goodSince = UNSET;
        if (resumedFromPark) return Action.REOPEN;
        if (!freshRetryUsed) { freshRetryUsed = true; return Action.REOPEN; }
        return Action.GIVE_UP;
    }

    /** 连续这么久都读到数据，就当问题过去了，"新开设备"的重试额度还回来（长时间演奏里偶尔卡一次不至于直接放弃）。 */
    public static final long RESET_AFTER_NS = 30_000_000_000L;
    private static final long UNSET = Long.MIN_VALUE;
    private long goodSince = UNSET;

    /** 每读到一块调用一次。 */
    public void onGoodBlock(long nowNs) {
        if (!freshRetryUsed) return;
        if (goodSince == UNSET) goodSince = nowNs;
        else if (nowNs - goodSince >= RESET_AFTER_NS) { freshRetryUsed = false; goodSince = UNSET; }
    }

    /** 采集卡住时的一行诊断（给日志用）。 */
    public static String describe(String device, long captureSamples, long blocksRead, boolean resumedFromPark, long sinceStartMs) {
        return "Input capture stalled: device='" + device + "' ALC_CAPTURE_SAMPLES=" + captureSamples
                + " blocksRead=" + blocksRead + " resumedFromPark=" + resumedFromPark + " sinceStartMs=" + sinceStartMs;
    }
}
