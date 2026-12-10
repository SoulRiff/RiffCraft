package dev.riffcraft.jam.client;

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
 * <p>只按坐标存：客户端同一时刻只在一个维度，换维度 / 登出时由调用方 {@link #clear()}，漏掉的旧条目也会过期。
 */
public final class DeskStates {
    /** 这么久没收到某台录音台的状态，就当它不在了（关面板、停播放）。 */
    public static final long STALE_MS = 5000;

    /** 客户端唯一的一份。 */
    public static final DeskStates CLIENT = new DeskStates();

    /** 一条记录：状态 + 收到时的本机毫秒。 */
    public record Entry(SongState state, long receivedMs) {}

    private final Map<BlockPos, Entry> entries = new HashMap<>();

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

    /** 当前所有条目的快照。 */
    public Collection<Entry> all() { return List.copyOf(entries.values()); }

    /**
     * 录音台面板该不该关：
     * <ul>
     * <li>见过状态、现在没了 → 录音台被拆（SongRemoved），立即关；</li>
     * <li>有状态但过期 → 关；</li>
     * <li>从打开起一直没收到 → 等 {@link #STALE_MS}，还没有就关。</li>
     * </ul>
     * @param seen 面板打开以来是否收到过这台的状态
     */
    public boolean shouldClose(BlockPos pos, boolean seen, long openedMs, long nowMs) {
        Entry e = entries.get(pos);
        if (e == null) return seen || nowMs - openedMs > STALE_MS;
        return nowMs - e.receivedMs() > STALE_MS;
    }
}
