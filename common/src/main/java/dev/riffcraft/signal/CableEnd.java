package dev.riffcraft.signal;

import java.util.Optional;
import java.util.UUID;

/**
 * 线的一端：某个方块的某个插口，或者插在某位玩家手里的某一把吉他上（吉他用唯一 id 区分）。纯数据。
 */
public record CableEnd(long pos, Jack jack, Optional<UUID> player, Optional<UUID> guitar) {
    public static CableEnd block(long pos, Jack jack) { return new CableEnd(pos, jack, Optional.empty(), Optional.empty()); }

    public static CableEnd guitar(UUID player, UUID guitar) {
        return new CableEnd(0L, Jack.OUT, Optional.of(player), Optional.of(guitar));
    }

    public boolean isPlayer() { return player.isPresent(); }

    /** 这根线是否插在 id 为 guitarId 的那把吉他上。 */
    public boolean pluggedInto(UUID guitarId) {
        return guitarId != null && guitar.isPresent() && guitar.get().equals(guitarId);
    }
}
