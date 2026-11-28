package dev.riffcraft.block;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 箱头接了几台箱体：叠放在下面的 + 用音箱线接出的，同一台只算一次，最多 max 台。纯逻辑。 */
public final class CabinetCount {
    private CabinetCount() {}

    public static int count(List<Long> stacked, List<Long> cabled, int max) {
        Set<Long> seen = new HashSet<>();
        for (Long p : stacked) { if (seen.size() >= max) break; seen.add(p); }
        for (Long p : cabled) { if (seen.size() >= max) break; seen.add(p); }
        return seen.size();
    }
}
