package dev.riffcraft.jam.client;

import dev.riffcraft.api.SongSource;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端：每台录音台（按方块坐标）最近一次收到的 {@link SongState}。
 * 由 {@link DeskClient} 在收到 SongState / SongRemoved 时填写；录音台面板实时读它（Task 9 的投影 / 播放也读它）。
 * 服务器每 {@code SongService.HEARTBEAT_MS} 重发一次状态，超过 {@link #STALE_MS} 没收到就算过期。
 * <p>只在客户端主线程用（网络回调、界面、tick 都在主线程），不加锁。时间单位是本机单调毫秒，由调用方传入。
 * <p>只按坐标存：客户端同一时刻只在一个维度。{@link #tick} 在客户端世界换了（换维度、退出）时清空，
 * 并且每秒最多清理一次过期条目。
 */
public final class DeskStates {
    /** 这么久没收到某台录音台的状态，就当它不在了（关面板、停播放）。 */
    public static final long STALE_MS = 5000;

    /** 客户端唯一的一份。 */
    public static final DeskStates CLIENT = new DeskStates();

    /** 一条记录：状态 + 收到时的本机毫秒。 */
    public record Entry(SongState state, long receivedMs) {}

    /** 两次清理过期条目之间至少隔这么久。 */
    static final long PRUNE_INTERVAL_MS = 1000;

    private final Map<BlockPos, Entry> entries = new HashMap<>();
    private Object level;
    private long nextPrune = Long.MIN_VALUE;

    /** 存（同一坐标的旧状态被替换，收到时间刷新）。 */
    public void put(SongState state, long nowMs) {
        entries.put(state.pos().immutable(), new Entry(state, nowMs));
    }

    public void remove(BlockPos pos) { entries.remove(pos); }

    public void clear() { entries.clear(); }

    public int size() { return entries.size(); }

    /** 最近的状态（可能已过期，要判断就用 {@link #fresh}）；没有为 null。 */
    public SongState get(BlockPos pos) {
        Entry e = entries.get(pos);
        return e == null ? null : e.state();
    }

    public Entry entry(BlockPos pos) { return entries.get(pos); }

    /** 有状态，且距上次收到不超过 {@link #STALE_MS}。 */
    public boolean fresh(BlockPos pos, long nowMs) {
        Entry e = entries.get(pos);
        return e != null && nowMs - e.receivedMs() <= STALE_MS;
    }

    /** 丢掉所有过期的条目。 */
    public void pruneStale(long nowMs) {
        entries.values().removeIf(e -> nowMs - e.receivedMs() > STALE_MS);
    }

    /** 打开面板以后（receivedMs ≥ sinceMs）收到过这台的状态。 */
    public boolean receivedSince(BlockPos pos, long sinceMs) {
        Entry e = entries.get(pos);
        return e != null && e.receivedMs() >= sinceMs;
    }

    /**
     * 客户端每 tick 调用。level = 当前客户端世界（只比引用，没有世界时传 null）：换了就清空，
     * 因为另一个维度里同一个坐标是另一台录音台。过期条目每 {@link #PRUNE_INTERVAL_MS} 最多清一次。
     */
    public void tick(long nowMs, Object level) {
        if (level != this.level) {
            this.level = level;
            entries.clear();
        }
        if (nowMs >= nextPrune) {
            nextPrune = nowMs + PRUNE_INTERVAL_MS;
            pruneStale(nowMs);
        }
    }

    /** 当前所有条目的快照。 */
    public Collection<Entry> all() { return List.copyOf(entries.values()); }

    /**
     * 录音台面板该不该关：
     * <ul>
     * <li>见过状态、现在没了 → 录音台被拆（SongRemoved），立即关；</li>
     * <li>有状态但过期 → 关；</li>
     * <li>这个位置的状态是唱机的（{@link SongSource#PLAYER}，例如拆了录音台、在原地放了唱机）→ 关：录音台面板只给录音台，
     *     唱片的歌是只读快照；</li>
     * <li>从打开起一直没收到 → 等 {@link #STALE_MS}，还没有就关。打开前留下的旧条目（receivedMs < openedMs）
     * 算作"还没收到"，不会让刚打开的面板立刻关掉。</li>
     * </ul>
     * @param seen 面板打开以来是否收到过这台的状态（见 {@link #receivedSince}）
     */
    public boolean shouldClose(BlockPos pos, boolean seen, long openedMs, long nowMs) {
        Entry e = entries.get(pos);
        if (e != null && e.receivedMs() < openedMs) e = null;
        if (e == null) return seen || nowMs - openedMs > STALE_MS;
        if (e.state().source() != SongSource.DESK) return true;
        return nowMs - e.receivedMs() > STALE_MS;
    }
}
