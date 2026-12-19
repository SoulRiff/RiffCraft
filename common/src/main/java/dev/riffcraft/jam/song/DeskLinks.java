package dev.riffcraft.jam.song;

import dev.riffcraft.jam.song.SongService.DeskKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 玩家和录音台的接入状态与预留位（纯逻辑，只在服务器内存里，不落盘）。
 * <p>接入：客户端每 2 秒声明一次"我的链终点是这台录音台"，服务器 {@link #LINK_TIMEOUT_MS} 毫秒没收到就当断开。
 * 服务器看不到信号链，只信客户端的声明（距离 / 手持 / 方块由调用方先校验）。
 * <p>预留位：一个玩家同一时间最多在一台录音台有一个；占用音轨名额，但不写进歌文件。
 */
public final class DeskLinks {
    /** 心跳超时（毫秒）。 */
    public static final long LINK_TIMEOUT_MS = 5000;

    private record Link(DeskKey desk, long lastMs) {}

    private final LongSupplier nowMs;
    private final Map<UUID, Link> links = new HashMap<>();
    private final Map<UUID, DeskKey> reservations = new HashMap<>();
    /** 本次运行里已经上报过"第一次接入"的玩家（下线也不清）。 */
    private final Set<UUID> reported = new HashSet<>();

    public DeskLinks(LongSupplier nowMs) {
        this.nowMs = nowMs;
    }

    /** 刷新心跳。@return true = 这个玩家本次服务器运行里第一次接入（用于发 milestone）。 */
    public boolean link(UUID player, DeskKey desk) {
        links.put(player, new Link(desk, nowMs.getAsLong()));
        return reported.add(player);
    }

    public void unlink(UUID player) {
        links.remove(player);
    }

    /** 当前接入的录音台；超过 5000 ms 没心跳返回空。 */
    public Optional<DeskKey> linked(UUID player) {
        Link l = links.get(player);
        if (l == null || nowMs.getAsLong() - l.lastMs() > LINK_TIMEOUT_MS) return Optional.empty();
        return Optional.of(l.desk());
    }

    /**
     * 建预留位。@return null = 成功（已在这台有预留位也算成功）；否则拒绝原因：
     * "not linked"、"reserved elsewhere"、"track limit"（预留位 + 已有音轨 ≤ 上限）。
     */
    public String reserve(UUID player, DeskKey desk, int existingTracks, int maxTracks) {
        if (!linked(player).filter(desk::equals).isPresent()) return "not linked";
        DeskKey mine = reservations.get(player);
        if (desk.equals(mine)) return null;
        if (mine != null) return "reserved elsewhere";
        if (existingTracks + reservedCount(desk) + 1 > maxTracks) return "track limit";
        reservations.put(player, desk);
        return null;
    }

    public void cancel(UUID player) {
        reservations.remove(player);
    }

    public Optional<DeskKey> reservation(UUID player) {
        return Optional.ofNullable(reservations.get(player));
    }

    public int reservedCount(DeskKey desk) {
        int n = 0;
        for (DeskKey d : reservations.values()) if (d.equals(desk)) n++;
        return n;
    }

    /** 这台录音台上有预留位的玩家。 */
    public List<UUID> reservedPlayers(DeskKey desk) {
        List<UUID> out = new ArrayList<>();
        for (Map.Entry<UUID, DeskKey> e : reservations.entrySet()) if (e.getValue().equals(desk)) out.add(e.getKey());
        return out;
    }

    /** 玩家下线：接入和预留位都清掉（"第一次接入"的记录保留，不重复上报）。 */
    public void forget(UUID player) {
        links.remove(player);
        reservations.remove(player);
    }

    /** 录音台被拆：指向它的接入和预留位都清掉。 */
    public void deskRemoved(DeskKey desk) {
        links.values().removeIf(l -> l.desk().equals(desk));
        reservations.values().removeIf(desk::equals);
    }
}
