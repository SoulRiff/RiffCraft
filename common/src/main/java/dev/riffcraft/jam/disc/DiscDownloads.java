package dev.riffcraft.jam.disc;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.play.SafeFiles;
import dev.riffcraft.jam.play.WavExport;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * 客户端收导出的 .riffsong（仅客户端用，核心逻辑不碰 Minecraft，方便测试）：
 * Begin 开一个 {@link ChunkAssembler}（同一时间只收一个，新的 Begin 顶掉旧的），块收齐、sha256 对上之后，
 * 在后台线程用 {@link RiffSongFile#read} 严格解析一遍（服务器发来的也不盲信），按解析出的歌名经
 * {@link WavExport#sanitizeName} 得到文件名，{@link SafeFiles#writeUnique} 原子写进 dir（重名加 -2、-3）。
 * 结果交给 done（后台线程调用）。哈希不对、解析失败都什么也不写。
 */
public final class DiscDownloads {
    /** 结果：成功时 file 是写好的文件；失败时 error 是语言键（解析失败是 {@code riffcraft.riffsong.error.*}）或原因文字。 */
    public record Result(Path file, String error, String errorArg) {}

    public static final String EXT = ".riffsong";
    static final String HASH_ERROR = "riffcraft.disc.export_bad_transfer";
    static final String WRITE_ERROR = "riffcraft.disc.export_write_failed";

    private final Path dir;
    private final Executor background;
    private final Consumer<Result> done;
    private UUID current;
    private ChunkAssembler assembler;
    private volatile boolean writing;

    public DiscDownloads(Path dir, Executor background, Consumer<Result> done) {
        this.dir = dir;
        this.background = background;
        this.done = done;
    }

    /** 主线程：开始收一个新的导出（顶掉收了一半的旧的）。 */
    public void onBegin(DiscExportBegin m) {
        current = m.transferId();
        assembler = new ChunkAssembler(SongPayloads.MAX_TOTAL_HARD, SongPayloads.CHUNK_BYTES, m.sha256(), m.chunkCount(), m.totalBytes());
    }

    /** 主线程：收一块；收齐后交给后台线程解析、写盘。 */
    public void onChunk(DiscExportChunk m) {
        if (assembler == null || !m.transferId().equals(current)) return;   // 旧的或别的传输：不理
        ChunkAssembler a = assembler;
        ChunkAssembler.Result r = a.accept(m.index(), m.data());
        if (r.kind() == ChunkAssembler.Kind.OK) return;
        assembler = null;
        current = null;
        if (r.rejected()) {
            RiffCraft.LOG.warn("Disc export transfer rejected: {}", r.reason());
            done.accept(new Result(null, HASH_ERROR, r.reason()));
            return;
        }
        byte[] bytes = a.result();
        writing = true;
        background.execute(() -> {
            try {
                done.accept(write(bytes));
            } finally {
                writing = false;
            }
        });
    }

    private Result write(byte[] bytes) {
        RiffSong song;
        try {
            song = RiffSongFile.read(bytes);
        } catch (RiffSongException e) {
            RiffCraft.LOG.warn("Exported disc does not parse: {}", e.getMessage());
            return new Result(null, e.problem().langKey(), e.problem().arg());
        }
        try {
            return new Result(SafeFiles.writeUnique(dir, WavExport.sanitizeName(song.name()) + EXT, bytes), null, "");
        } catch (Exception e) {
            RiffCraft.LOG.warn("Cannot write exported disc", e);
            return new Result(null, WRITE_ERROR, String.valueOf(e.getMessage()));
        }
    }

    /** 进度 0…1（收块中；写盘中为 1）；没有在进行的为 -1。 */
    public float progress() {
        ChunkAssembler a = assembler;
        if (a != null) return a.received() / (float) a.count();
        return writing ? 1f : -1f;
    }

    /** 丢掉收了一半的传输（登出时）。 */
    public void clear() {
        assembler = null;
        current = null;
    }

    // ───────────── 客户端接线 ─────────────

    private static DiscDownloads client;
    /** 最近一次导出的结果（界面的状态行显示它）；新的导出开始时清空。 */
    private static volatile Result last;

    public static DiscDownloads client() { return client; }

    public static Result last() { return last; }

    public static void onLogin() {
        Minecraft mc = Minecraft.getInstance();
        Object session = mc.getConnection();
        Path dir = mc.gameDirectory.toPath().resolve("riffcraft").resolve("songs");
        DiscDownloads d = new DiscDownloads(dir, r -> {
            Thread t = new Thread(r, "RiffCraft-DiscExport");
            t.setDaemon(true);
            t.start();
        }, r -> mc.execute(() -> report(mc, session, r)));
        client = d;
        last = null;
        DiscClientSink.install(new DiscClientSink() {
            @Override public void onExportBegin(DiscExportBegin m) {
                last = null;
                d.onBegin(m);
            }

            @Override public void onExportChunk(DiscExportChunk m) { d.onChunk(m); }
        });
    }

    public static void onLogout() {
        if (client != null) client.clear();
        DiscClientSink.install(null);
    }

    /** 主线程：还在同一个连接里才发聊天消息（可点开的文件链接），否则只记日志。 */
    private static void report(Minecraft mc, Object session, Result r) {
        last = r;
        if (r.file() != null) RiffCraft.LOG.info("Exported disc to {}", r.file());
        if (mc.player == null || mc.getConnection() == null || mc.getConnection() != session) return;
        Component msg;
        if (r.file() != null) {
            String abs = r.file().toAbsolutePath().toString();
            Component link = Component.literal(r.file().getFileName().toString()).withStyle(s -> s.withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, abs)));
            msg = Component.translatable("riffcraft.disc.export_done", link);
        } else {
            msg = Component.translatable("riffcraft.disc.export_failed", Component.translatable(r.error(), r.errorArg()));
        }
        mc.gui.getChat().addMessage(msg);
    }
}
