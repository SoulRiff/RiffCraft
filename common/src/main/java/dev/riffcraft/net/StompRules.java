package dev.riffcraft.net;

/** 服务端校验踩钉包：同一维度、32 格以内、槽位合法。纯逻辑。 */
public final class StompRules {
    public static final double MAX_DISTANCE = 32;

    private StompRules() {}

    /** 另外要求：不是旁观者、副手拿着吉他（正在演奏的人才会踩）。 */
    public static boolean valid(double distanceSq, int slot, int slotCount, boolean sameDimension, boolean spectator, boolean holdingGuitar) {
        return !spectator && holdingGuitar && valid(distanceSq, slot, slotCount, sameDimension);
    }

    public static boolean valid(double distanceSq, int slot, int slotCount, boolean sameDimension) {
        return sameDimension && distanceSq <= MAX_DISTANCE * MAX_DISTANCE && slot >= 0 && slot < slotCount;
    }
}
