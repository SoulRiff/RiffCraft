package dev.riffcraft.signal;

import java.util.Collection;

/** 线能不能接这两个插口、插口是否空闲。纯逻辑。 */
public final class JackRules {
    private JackRules() {}

    public static boolean canConnect(CableType t, Jack a, Jack b) {
        if (t.speaker()) return (a == Jack.SPEAKER_OUT && b == Jack.SPEAKER_IN) || (a == Jack.SPEAKER_IN && b == Jack.SPEAKER_OUT);
        return (a == Jack.OUT && b == Jack.IN) || (a == Jack.IN && b == Jack.OUT);
    }

    /** occupied 每个元素为 {方块位置, 插口序号}。 */
    public static boolean free(Jack j, long pos, Collection<long[]> occupied) {
        for (long[] o : occupied) if (o[0] == pos && o[1] == j.ordinal()) return false;
        return true;
    }
}
