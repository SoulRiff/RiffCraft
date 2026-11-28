package dev.riffcraft.client.play;

import java.util.Optional;

/** 踩钉绑定的目标：哪个维度、哪块效果器板、第几个槽位。存成 "dimension|x|y|z|slot"。纯逻辑。 */
public record FootswitchTarget(String dimension, int x, int y, int z, int slot) {
    public static Optional<FootswitchTarget> parse(String s) {
        if (s == null) return Optional.empty();
        String[] p = s.split("\\|");
        if (p.length != 5 || p[0].isEmpty()) return Optional.empty();
        try {
            int slot = Integer.parseInt(p[4]);
            if (slot < 0) return Optional.empty();
            return Optional.of(new FootswitchTarget(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]), slot));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    public String format() {
        return dimension + "|" + x + "|" + y + "|" + z + "|" + slot;
    }
}
