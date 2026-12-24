package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.disc.DiscPayloads.BurnerState;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import net.minecraft.core.BlockPos;

import java.util.Arrays;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 客户端上传 .riffsong（核心逻辑不碰 Minecraft，方便测试）：{@link #start} 给出 Begin 包，之后客户端每 tick（{@link #pump}，
 * 不靠界面，关掉刻录机界面上传也继续）调一次 {@link #nextChunk}
 * 发 1 块（约 600 KB/s，和导出下发同一个速度）；收到匹配的 {@link DiscImportResult} 就停；发完后 {@link #NO_RESPONSE_MS}
 * 没有回音就放弃。同一时间只有一个上传。块在发的时候才从整份字节里切，不预先拷一份。
 */
public final class DiscUploads {
    /** 一次导入的结果：ok = 服务器已经给了唱片；key / arg 是语言键和参数（成功时是提示和歌名）。 */
    public record Result(boolean ok, String key, String arg) {}

    /** 发完所有块后等服务器结果的最长时间（毫秒）。 */
    public static final long NO_RESPONSE_MS = 30_000;
    /** 本地放弃时的语言键。 */
    public static final String NO_RESPONSE = "riffcraft.disc.import.no_response";

    private final LongSupplier clockMs;
    private UUID id;
    private byte[] bytes;
    private int count;
    private int next;
    private long sentAllAt;
    private Result last;

    public DiscUploads(LongSupplier clockMs) { this.clockMs = clockMs; }

    /** 开始上传 bytes（至多 {@link SongPayloads#MAX_TOTAL_HARD}）。已有上传在进行、或文件为空 / 太大返回 null。清掉上一次的结果。 */
    public DiscImportBegin start(BlockPos burner, byte[] bytes) {
        if (id != null || bytes.length < 1 || bytes.length > SongPayloads.MAX_TOTAL_HARD) return null;
        this.bytes = bytes;
        this.count = (bytes.length + SongPayloads.CHUNK_BYTES - 1) / SongPayloads.CHUNK_BYTES;
        this.next = 0;
        this.sentAllAt = 0;
        this.id = UUID.randomUUID();
        this.last = null;
        return new DiscImportBegin(burner, id, bytes.length, count, ChunkAssembler.sha256Hex(bytes));
    }

    /** 下一块；没有在上传或已经发完返回 null。每 tick 调一次。 */
    public DiscImportChunk nextChunk() {
        if (id == null || next >= count) return null;
        int from = next * SongPayloads.CHUNK_BYTES;
        DiscImportChunk c = new DiscImportChunk(id, next, Arrays.copyOfRange(bytes, from, Math.min(bytes.length, from + SongPayloads.CHUNK_BYTES)));
        if (++next == count) sentAllAt = clockMs.getAsLong();
        return c;
    }

    /** 发完全部块后一直没有结果就放弃（每 tick 调）。 */
    public void tick() {
        if (id != null && next >= count && clockMs.getAsLong() - sentAllAt >= NO_RESPONSE_MS) finish(new Result(false, NO_RESPONSE, ""));
    }

    /** 服务器的结果：只认当前这次上传的。 */
    public void onResult(DiscImportResult m) {
        if (id == null || !id.equals(m.uploadId())) return;
        finish(new Result(m.ok(), m.key(), m.arg()));
    }

    /** 不再上传（登出），不产生结果。服务器那边靠超时和走远作废。 */
    public void cancel() {
        id = null;
        bytes = null;
    }

    private void finish(Result r) {
        last = r;
        cancel();
    }

    public boolean active() { return id != null; }

    public UUID uploadId() { return id; }

    /** 已发出的块占总块数的比例 0…1；没有在上传为 0。 */
    public float progress() { return id == null ? 0f : next / (float) count; }

    /** 最近一次导入的结果（新的导入开始时清掉）。 */
    public Result lastResult() { return last; }

    /** 开始导出时忘掉上一次导入的结果：刻录机的状态行只说最近做的那件事。 */
    public void clearResult() { last = null; }

    // ───────────── 客户端接线 ─────────────

    private static volatile DiscUploads client;
    private static volatile BurnerState state;
    private static volatile long stateAtMs;

    public static DiscUploads client() { return client; }

    /** 服务器最近发来的刻录机状态（右键时和每次导入前后）；没有为 null。 */
    public static BurnerState state() { return state; }

    /** 收到那一刻的本机毫秒（冷却倒计时用）。 */
    public static long stateAtMs() { return stateAtMs; }

    /** 客户端每 tick（ClientHooks.onClientTick）：发下一块、检查超时。和界面开没开无关。 */
    public static void pump(java.util.function.Consumer<DiscImportChunk> send) {
        DiscUploads u = client;
        if (u == null) return;
        u.tick();
        DiscImportChunk c = u.nextChunk();
        if (c != null) send.accept(c);
    }

    public static void onLogin() {
        client = new DiscUploads(System::currentTimeMillis);
        state = null;
    }

    public static void onLogout() {
        client = null;
        state = null;
    }

    public static void onBurnerState(BurnerState m) {
        state = m;
        stateAtMs = System.currentTimeMillis();
    }

    public static void onImportResult(DiscImportResult m) {
        DiscUploads u = client;
        if (u != null) u.onResult(m);
    }
}
