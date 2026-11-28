package dev.riffcraft.audio.dsp;

/**
 * 拾音器类型的声音特征：谐振频率、谐振峰（dB）、Q、低频（200 Hz 搁架，dB）、输出（dB）。
 * 数值是相对的"性格"，用来把真实吉他的拾音器换成游戏里手上型号的拾音器。
 */
public enum PickupVoice {
    SINGLE("single", 4500, 5, 1.2, -1, -4),
    P90("p90", 3000, 4, 1.0, 0, -1),
    HUMBUCKER("humbucker", 2200, 3, 0.9, 1.5, 0),
    ACTIVE("active", 3500, 1, 0.8, 1, 4),
    FILTERTRON("filtertron", 4000, 3.5, 1.0, -0.5, -3),
    PIEZO("piezo", 6000, 6, 0.7, -2, -6);

    private final String id;
    final double hz, peakDb, q, lowDb, levelDb;

    PickupVoice(String id, double hz, double peakDb, double q, double lowDb, double levelDb) {
        this.id = id;
        this.hz = hz;
        this.peakDb = peakDb;
        this.q = q;
        this.lowDb = lowDb;
        this.levelDb = levelDb;
    }

    public String id() { return id; }

    /** id → 类型；"off"、空或不认识的返回 null（表示不处理）。 */
    public static PickupVoice byId(String s) {
        if (s == null) return null;
        for (PickupVoice p : values()) if (p.id.equals(s)) return p;
        return null;
    }
}
