package dev.riffcraft.signal;

/** 连接线种类与最大长度（格）。 */
public enum CableType {
    INSTRUMENT_3M(8, false), INSTRUMENT_6M(16, false), PATCH(2, false), SPEAKER(6, true);

    private final double maxLength;
    private final boolean speaker;

    CableType(double maxLength, boolean speaker) {
        this.maxLength = maxLength;
        this.speaker = speaker;
    }

    public double maxLength() { return maxLength; }
    public boolean speaker() { return speaker; }
}
