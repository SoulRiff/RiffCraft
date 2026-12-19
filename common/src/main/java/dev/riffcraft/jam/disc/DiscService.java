package dev.riffcraft.jam.disc;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.disc.DiscPayloads.BurnerState;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.Actor;
import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

import dev.riffcraft.block.DiscBurnerBlock;
import dev.riffcraft.block.multi.MultiblockBlock;
import dev.riffcraft.jam.song.SongService.PlayerView;
import dev.riffcraft.net.RateLimiter;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 唱片服务（服务器，主线程调用）。
 * <ul>
 * <li><b>刻录</b>：{@link SongService} 在 BURN 命令过了权限、有音轨、没人在录之后调 {@link #burn}。</li>
 * <li><b>导出</b>（刻录机，Task 11）：{@link #exportRequest} 把主手母带唱片的快照打包成 .riffsong，交给 {@link DiscTransfers}
 *     每人每 tick 1 块地下发；{@link #tick} 推进下发并按进度换刻录机的灯（{@link BurnerLamps}）。</li>
 * <li><b>导入</b>（刻录机，Task 12）：客户端 {@link #importBegin} 声明、{@link #importChunk} 分块上传 .riffsong；
 *     服务器收齐后自己严格解析、按自己的上限检查（{@link #finishImport}），再写快照、扣空白唱片、给母带唱片。
 *     每人同时只有 1 个导入；上传 {@link #IMPORT_TIMEOUT_MS} 没有进展、玩家下线或走出 {@link #RANGE} 格，这次导入作废（{@link #tick}）。</li>
 * <li><b>标签颜色</b>（§19）：{@link #labelColor} 只改主手那张物品的组件，不碰快照。</li>
 * </ul>
 * <p><b>扣卡顺序</b>：先原子地写好快照，再扣 1 张空白唱片，最后给母带唱片；扣卡失败就删掉刚写的快照。
 * 所以"扣了卡就一定给了唱片，没给唱片就不扣卡，不留孤儿快照"。创造模式仍要求有空白唱片，但不扣。
 */
public final class DiscService implements DiscServerSink {
    public static final String NO_BLANK = "riffcraft.disc.error.no_blank";
    public static final String NOTHING_TO_BURN = "riffcraft.disc.error.nothing_to_burn";
    public static final String BUSY = "riffcraft.disc.error.busy";
    public static final String IO = "riffcraft.disc.error.io";
    /** 同一玩家两次刻录之间的冷却还没过（{@link SongService#BURN_COOLDOWN_MS}）。 */
    public static final String COOLDOWN = "riffcraft.disc.error.cooldown";
    /** 服务器上刻录不可用（唱片库打不开，见服务器日志）。 */
    public static final String UNAVAILABLE = "riffcraft.disc.error.unavailable";
    /** 导出：主手不是母带唱片。 */
    public static final String NOT_HOLDING = "riffcraft.disc.error.not_holding";
    /** 主手的母带唱片没有数据组件（创造模式物品栏里拿的），不能导出也不能改色。 */
    public static final String INVALID = "riffcraft.disc.error.invalid";
    /** 导出：离刻录机超过 {@link #RANGE} 格。 */
    public static final String TOO_FAR = "riffcraft.disc.error.too_far";
    /** 导出：这张唱片的快照不在这个世界里（或读不出来）。 */
    public static final String MISSING = "riffcraft.disc.error.missing";
    /** 导出：这个玩家已经有一个导出在进行（每人同时只能 1 个）。和刻录的 {@link #BUSY}（"正在录音"）不是一回事。 */
    public static final String EXPORTING = "riffcraft.disc.error.exporting";
    /** 标签颜色不在 {@link LabelColors#DYES} 里。 */
    public static final String UNKNOWN_COLOR = "riffcraft.disc.error.unknown_color";
    /** 开始导出的提示（参数：歌名）。 */
    public static final String EXPORT_STARTED = "riffcraft.disc.export_started";
    /** 导出：文件超过传输硬上限，排不进队。 */
    public static final String TOO_LARGE = "riffcraft.disc.error.too_large";
    // ───────── 导入：失败原因（语言键；DiscImportResult 带给客户端）与内部返回值 ─────────
    /** 服务器设置里关掉了导入。 */
    public static final String IMPORT_DISABLED = "riffcraft.disc.import.disabled";
    /** 这个玩家已经有一个导入在进行（每人同时只能 1 个）。 */
    public static final String IMPORTING = "riffcraft.disc.import.in_progress";
    /** 声明的文件大小超过按服务器上限算出的最大值（参数：最大字节数）。 */
    public static final String IMPORT_TOO_LARGE = "riffcraft.disc.import.too_large";
    /** 传输出错：块重复 / 越界 / 超出声明的大小，或哈希对不上。 */
    public static final String BAD_TRANSFER = "riffcraft.disc.import.bad_transfer";
    /** 导入时写不了快照（或玩家这一瞬间不在线）。和刻录的 {@link #IO} 分开，提示才不会说"刻录失败"。 */
    public static final String IMPORT_IO = "riffcraft.disc.import.io";
    /** 服务器上同时进行的导入已满（{@link #MAX_CONCURRENT_IMPORTS}）。 */
    public static final String SERVER_BUSY = "riffcraft.disc.import.server_busy";
    /** 导入进行到一半刻录机被拆了。 */
    public static final String BURNER_GONE = "riffcraft.disc.import.burner_gone";
    /** 全服同时进行的导入最多几个（每个最多占 {@code maxFileBytes} 的内存，所以不能随玩家数涨）。 */
    public static final int MAX_CONCURRENT_IMPORTS = 4;
    /** 从 Begin 起算的绝对期限（毫秒）：不管有没有块到，到点就作废（防一块一块地滴灌占内存）。 */
    public static final long IMPORT_DEADLINE_MS = 120_000;
    /** 上传 {@link #IMPORT_TIMEOUT_MS} 没有新块。 */
    public static final String TIMEOUT = "riffcraft.disc.import.timeout";
    /** 导入成功的提示（参数：歌名）。 */
    public static final String IMPORTED = "riffcraft.disc.import.done";
    /** 块不属于任何进行中的导入（内部返回值，不发给客户端：没人在等）。 */
    public static final String NO_IMPORT = "no such import";
    /** 上传这么久（毫秒）没有新块就作废。 */
    public static final long IMPORT_TIMEOUT_MS = 60_000;
    /** 导入的 Begin：每人每秒最多 2 个（F24，同 SongService.Rates 的写法）。 */
    static final int IMPORT_BEGIN_LIMIT = 2;
    /** 导入的块：每人每秒最多 40 块（客户端每 tick 发 1 块 = 20 块/秒）。 */
    static final int IMPORT_CHUNK_LIMIT = 40;

    /** 导出时离刻录机最远多少格。 */
    public static final double RANGE = 8;
    /** 导出请求：每人每 10 秒最多 1 次（打包要读整张唱片）。 */
    static final int EXPORT_LIMIT = 1;
    static final long EXPORT_WINDOW_MS = 10_000;

    /** 玩家位置是否在刻录机主格 {@link #RANGE} 格内（导出和改标签颜色共用这一个判断）。 */
    public static boolean inRange(Vec3 pos, BlockPos burnerMain) {
        return pos.distanceToSqr(burnerMain.getCenter()) <= RANGE * RANGE;
    }

    /** 刻录成功的提示（参数：歌名）。 */
    public static final String BURNED = "riffcraft.disc.burned";

    private final SongService songs;
    private final DiscStore store;
    private final Function<UUID, DiscHands> hands;
    private final Function<DeskKey, Direction> deskFacing;
    /** 刻录时刻用服务器墙钟（唱片悬停显示日期）；测试可换。 */
    private LongSupplier wallClock = System::currentTimeMillis;

    private final DiscTransfers transfers;
    private final BurnerLamps lamps;
    private final Supplier<SongLimits> limits;
    private final Supplier<DiscConfig> config;
    private final ImportQuota quota;
    /** 发包的出口（玩家, 包）；服务器上由 SongService.start 装上，默认丢掉。 */
    private BiConsumer<UUID, CustomPacketPayload> sender = (p, m) -> {};
    /** 进行中的导出（按开始顺序；导入另有 {@link #imports}）。 */
    private final Map<UUID, Job> jobs = new LinkedHashMap<>();
    /** 每台刻录机上次写出的进度（亮着的才在表里）。 */
    private final Map<DeskKey, Integer> lit = new HashMap<>();
    /** 进行中的导入（按玩家，每人 1 个）。成功的那个多留一个 tick，让灯先亮满一下。 */
    private final Map<UUID, Import> imports = new LinkedHashMap<>();
    private java.util.function.Predicate<DeskKey> burnerPresent = k -> true;
    private final Map<UUID, RateLimiter> importBeginLimit = new HashMap<>();
    private final Map<UUID, RateLimiter> importChunkLimit = new HashMap<>();
    private final Map<UUID, RateLimiter> exportLimit = new HashMap<>();
    private final Map<UUID, RateLimiter> colorLimit = new HashMap<>();

    /** 一次在某台刻录机上进行的传输：sent / total 是块数；done = 最后一块这个 tick 发完了（下个 tick 拿掉，灯先亮满一下）。 */
    private static final class Job {
        final DeskKey burner;
        final UUID player;
        final int total;
        int sent;
        boolean done;

        Job(DeskKey burner, UUID player, int total) {
            this.burner = burner;
            this.player = player;
            this.total = total;
        }
    }

    /** 一次进行中的导入：assembler 拼块；lastProgress 是最近一次有进展的服务器毫秒；finished = 已成功（留一个 tick 给灯），shown = 灯已按满格亮过。 */
    private static final class Import {
        final DeskKey burner;
        final UUID player;
        final UUID uploadId;
        final ChunkAssembler assembler;
        final long startedAt;
        long lastProgress;
        boolean finished, shown;

        Import(DeskKey burner, UUID player, UUID uploadId, ChunkAssembler assembler, long now) {
            this.burner = burner;
            this.player = player;
            this.uploadId = uploadId;
            this.assembler = assembler;
            this.startedAt = now;
            this.lastProgress = now;
        }
    }

    public DiscService(SongService songs, DiscStore store, Function<UUID, DiscHands> hands,
                       Function<DeskKey, Direction> deskFacing, DiscTransfers transfers, BurnerLamps lamps,
                       Supplier<SongLimits> limits, Supplier<DiscConfig> config, ImportQuota quota) {
        this.songs = songs;
        this.store = store;
        this.hands = hands;
        this.deskFacing = deskFacing;
        this.transfers = transfers;
        this.lamps = lamps;
        this.limits = limits;
        this.config = config;
        this.quota = quota;
    }

    void wallClock(LongSupplier clock) { wallClock = clock; }

    /** 发包的出口（服务器：按玩家 UUID 找到在线玩家、对方有这个频道才发）。 */
    public void sender(BiConsumer<UUID, CustomPacketPayload> send) { sender = send; }

    /** 新手指南里程碑出口（玩家 UUID，id）；默认什么都不做。 */
    private BiConsumer<UUID, String> milestone = (u, id) -> {};
    public void milestone(BiConsumer<UUID, String> m) { milestone = m; }

    /**
     * 把录音台上的这首歌刻成一张母带唱片给 actor。权限和录音阶段由 {@link SongService#command} 先查过；
     * 这里再拦一次零轨（{@link DiscStore#burn} 本身接受零轨）。
     * @return null = 成功；否则是错误键（同时已在动作栏提示）。
     */
    public String burn(Actor a, DeskKey key, Song song) {
        DiscHands h = hands.apply(a.id());
        if (h == null) return IO;   // 玩家不在线（不该发生：命令就是他发的）
        String err = tryBurn(a, key, song, h);
        if (err != null) h.tell(err);
        else milestone.accept(a.id(), dev.riffcraft.guide.Milestones.DISC_BURNED);
        return err;
    }

    private String tryBurn(Actor a, DeskKey key, Song song, DiscHands h) {
        if (song.tracks().isEmpty()) return NOTHING_TO_BURN;
        if (h.blankCount() < 1) return NO_BLANK;
        Direction facing = deskFacing.apply(key);
        if (facing == null || facing.getAxis().isVertical()) facing = Direction.NORTH;
        DiscSnapshot snap;
        try {
            snap = store.burn(song, facing, songs.store(), a.id());
        } catch (IOException | UncheckedIOException e) {
            RiffCraft.LOG.warn("Cannot burn disc from desk {} for {}: {}", key.pos(), a.name(), e.toString());
            return IO;
        }
        if (!h.creative() && !h.consumeBlank()) {
            // 扣卡失败（例如这一瞬间被丢掉了）：快照作废，不留孤儿
            try {
                store.delete(snap.discId());
            } catch (UncheckedIOException e) {
                RiffCraft.LOG.warn("Cannot delete unused disc snapshot {}: {}", snap.discId(), e.toString());
            }
            return NO_BLANK;
        }
        h.giveMaster(MasterDisc.of(snap, wallClock.getAsLong(), a.name()));
        String name = snap.song().name();
        h.tell(BURNED, name.isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled") : name);
        return null;
    }

    // ───────────── 导出（刻录机） ─────────────

    /**
     * 在刻录机 burner（主格坐标，和 v 同一维度）导出 a 主手的母带唱片：打包成 .riffsong、排队下发。
     * 条件：主手是带组件的母带唱片、在刻录机 {@link #RANGE} 格内、这个玩家没有导出在进行、没超过每 10 秒 1 次、快照在。
     * @return null = 已开始；否则是错误键（同时已在动作栏提示）。
     */
    public String exportRequest(Actor a, PlayerView v, BlockPos burner, long now) {
        DiscHands h = hands.apply(a.id());
        if (h == null) return IO;
        String err = tryExport(a, v, burner, now, h);
        if (err != null) h.tell(err);
        return err;
    }

    private String tryExport(Actor a, PlayerView v, BlockPos burner, long now, DiscHands h) {
        if (!h.holdingMasterItem()) return NOT_HOLDING;
        MasterDisc held = h.heldMaster();
        if (held == null) return INVALID;
        if (v == null || !v.online() || !inRange(v.pos(), burner)) return TOO_FAR;
        for (Job j : jobs.values()) if (j.player.equals(a.id())) return EXPORTING;
        // 便宜的检查都过了才计次：离得太远、手里拿错东西不该让人等 10 秒
        if (!exportLimit.computeIfAbsent(a.id(), k -> new RateLimiter(EXPORT_LIMIT, EXPORT_WINDOW_MS)).allow(now)) return COOLDOWN;
        byte[] file;
        try {
            Optional<DiscSnapshot> snap = store.load(held.discId());
            if (snap.isEmpty()) return MISSING;
            file = RiffSongFile.write(store.toRiffSong(snap.get()).withLabelColor(held.labelColor()));
        } catch (IOException | RuntimeException e) {
            RiffCraft.LOG.warn("Cannot export disc {} for {}: {}", held.discId(), a.name(), e.toString());
            return MISSING;
        }
        UUID id = UUID.randomUUID();
        int chunks;
        try {
            chunks = transfers.enqueue(a.id(), id, file);
        } catch (IllegalArgumentException e) {
            RiffCraft.LOG.warn("Disc export too large for {}: {}", a.name(), e.getMessage());
            return TOO_LARGE;
        }
        jobs.put(id, new Job(new DeskKey(v.dim(), burner.immutable()), a.id(), chunks));
        String name = held.name();
        h.tell(EXPORT_STARTED, name.isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled") : name);
        return null;
    }

    /**
     * 每个服务器 tick：拿掉上个 tick 发完的和下线玩家的传输，每人发 1 块，再按进度换刻录机的灯。
     * 灯：某台刻录机上有任何传输就 active；progress = floor(4 × 已发块数 / 总块数)，按其中最早开始的那个算；
     * 全部结束后 (false, 0)。只在值变了时调用 {@link BurnerLamps}。
     */
    public void tick(long now, Function<UUID, PlayerView> players) {
        for (Iterator<Job> it = jobs.values().iterator(); it.hasNext(); ) {
            Job j = it.next();
            PlayerView v = players.apply(j.player);
            if (j.done) {
                it.remove();
            } else if (v == null || !v.online()) {
                transfers.forget(j.player);
                it.remove();
            }
        }
        tickImports(now, players);
        transfers.tick(sender);
        Map<DeskKey, Integer> now0 = new HashMap<>();
        for (Map.Entry<UUID, Job> e : jobs.entrySet()) {
            Job j = e.getValue();
            int s = transfers.sent(e.getKey());
            if (s < 0) {             // 这个 tick 发完了
                j.sent = j.total;
                j.done = true;
            } else {
                j.sent = s;
            }
            now0.putIfAbsent(j.burner, (int) (4L * j.sent / j.total));   // LinkedHashMap：第一个就是最早开始的
        }
        for (Import j : imports.values()) {
            now0.putIfAbsent(j.burner, (int) (4L * j.assembler.received() / j.assembler.count()));
            if (j.finished) j.shown = true;
        }
        for (Map.Entry<DeskKey, Integer> e : now0.entrySet()) {
            Integer before = lit.put(e.getKey(), e.getValue());
            if (!e.getValue().equals(before)) lamps.set(e.getKey(), true, e.getValue());
        }
        for (Iterator<DeskKey> it = lit.keySet().iterator(); it.hasNext(); ) {
            DeskKey k = it.next();
            if (!now0.containsKey(k)) {
                it.remove();
                lamps.set(k, false, 0);
            }
        }
    }

    /**
     * 导入的每 tick 维护：成功后留了一个 tick 的拿掉；玩家下线（没人收结果，直接丢）、换了维度或走出 {@link #RANGE} 格
     * （{@link #TOO_FAR}）、刻录机被拆（{@link #BURNER_GONE}）、{@link #IMPORT_TIMEOUT_MS} 没有新块或从 Begin 起超过
     * {@link #IMPORT_DEADLINE_MS}（{@link #TIMEOUT}）的作废并发结果。
     */
    private void tickImports(long now, Function<UUID, PlayerView> players) {
        for (Iterator<Import> it = imports.values().iterator(); it.hasNext(); ) {
            Import j = it.next();
            if (j.finished) {
                if (j.shown) it.remove();
                continue;
            }
            PlayerView v = players.apply(j.player);
            if (v == null || !v.online()) {
                it.remove();
                continue;
            }
            String why = !v.dim().equals(j.burner.dim()) || !inRange(v.pos(), j.burner.pos()) ? TOO_FAR
                    : !burnerPresent.test(j.burner) ? BURNER_GONE
                    : now - j.lastProgress >= IMPORT_TIMEOUT_MS || now - j.startedAt >= IMPORT_DEADLINE_MS ? TIMEOUT : null;
            if (why != null) {
                it.remove();
                sendResult(j.player, j.uploadId, false, why, "");
            }
        }
    }

    /** 刻录机主格还在不在（服务器上由 {@code SongService.start} 装上真实的判断；默认永远在）。 */
    public void burnerPresent(java.util.function.Predicate<DeskKey> present) { burnerPresent = present; }

    /** 玩家下线：丢掉他的传输和导入（灯在下一个 tick 跟着变）。 */
    public void forget(UUID player) {
        transfers.forget(player);
        jobs.values().removeIf(j -> j.player.equals(player));
        imports.remove(player);
        exportLimit.remove(player);
        colorLimit.remove(player);
        importBeginLimit.remove(player);
        importChunkLimit.remove(player);
    }

    /** 这台刻录机上有没有传输在进行（区块载入时用来熄掉存档里残留的灯）。 */
    public boolean activeAt(DeskKey burner) {
        for (Job j : jobs.values()) if (j.burner.equals(burner)) return true;
        for (Import j : imports.values()) if (j.burner.equals(burner)) return true;
        return false;
    }

    // ───────────── 导入（刻录机，Task 12） ─────────────

    /**
     * 玩家 a 想在刻录机 m.burner()（主格坐标）导入一个 .riffsong。服务器端的检查全部在任何 I/O 之前：
     * 限速、导入没被关、玩家在 {@link #RANGE} 格内、没有进行中的导入、冷却和每日次数、背包里有空白唱片、
     * 声明的大小不超过按服务器上限算出的最大值。都过了才开始拼装，并从这一刻起算冷却（失败的尝试也计）。
     * @return null = 已开始；否则是失败原因（限速的只返回 {@link SongService#RATE_LIMITED}，其余同时发 {@link DiscImportResult}）。
     */
    public String importBegin(Actor a, PlayerView v, DiscImportBegin m, long now) {
        if (!allowImportBegin(a.id(), now)) return SongService.RATE_LIMITED;
        DiscConfig cfg = config.get();
        DiscHands h = hands.apply(a.id());
        if (h == null) return IO;   // 玩家不在线（不该发生：包就是他发的）
        if (!cfg.importEnabled()) return rejectImport(a, m, IMPORT_DISABLED, "", now);
        if (v == null || !v.online() || !inRange(v.pos(), m.burner())) return rejectImport(a, m, TOO_FAR, "", now);
        Import cur = imports.get(a.id());
        if (cur != null && !cur.finished) return rejectImport(a, m, IMPORTING, "", now);
        String q = quota.check(a.id(), now, cfg);
        if (q != null) return rejectImport(a, m, q, "", now);
        if (h.blankCount() < 1) return rejectImport(a, m, NO_BLANK, "", now);
        int max = RiffSongFile.maxFileBytes(limits.get());
        if (m.totalBytes() > max) return rejectImport(a, m, IMPORT_TOO_LARGE, String.valueOf(max), now);
        int running = 0;
        for (Import o : imports.values()) if (!o.finished) running++;
        if (running >= MAX_CONCURRENT_IMPORTS) return rejectImport(a, m, SERVER_BUSY, "", now);   // 在 quota.started 之前：被拒绝的不占冷却
        ChunkAssembler asm;
        try {
            asm = new ChunkAssembler(max, SongPayloads.CHUNK_BYTES, m.sha256(), m.chunkCount(), m.totalBytes());
        } catch (IllegalArgumentException e) {
            return rejectImport(a, m, BAD_TRANSFER, "", now);
        }
        quota.started(a.id(), now);
        imports.put(a.id(), new Import(new DeskKey(v.dim(), m.burner().immutable()), a.id(), m.uploadId(), asm, now));
        sendBurnerState(a.id(), m.burner(), now);   // 冷却开始了，界面要知道
        return null;
    }

    private boolean allowImportBegin(UUID player, long now) {
        return importBeginLimit.computeIfAbsent(player, k -> new RateLimiter(IMPORT_BEGIN_LIMIT, 1000)).allow(now);
    }

    /** Begin 指向的不是刻录机（或太远）：先过 Begin 限速，再回 {@link #TOO_FAR}（被限速的不回包，防一包换一包）。 */
    boolean replyBadBurner(UUID player, UUID uploadId, long now) {
        if (!allowImportBegin(player, now)) return false;
        sendResult(player, uploadId, false, TOO_FAR, "");
        return true;
    }

    private String rejectImport(Actor a, DiscImportBegin m, String key, String arg, long now) {
        sendResult(a.id(), m.uploadId(), false, key, arg);
        sendBurnerState(a.id(), m.burner(), now);   // 客户端的预检可能是旧的（冷却、次数、设置都可能变了）
        return key;
    }

    /**
     * 收一块。限速每人每秒 40 块。块不属于进行中的导入返回 {@link #NO_IMPORT}（不回包：没人在等）；
     * 块有问题（重复、越界、超出声明大小、哈希不对）、或收齐后文件不合格，这次导入作废并发 {@link DiscImportResult}。
     * @return null = 收下了（或已成功完成）；否则是原因。
     */
    public String importChunk(Actor a, DiscImportChunk m, long now) {
        if (!importChunkLimit.computeIfAbsent(a.id(), k -> new RateLimiter(IMPORT_CHUNK_LIMIT, 1000)).allow(now)) {
            return SongService.RATE_LIMITED;
        }
        Import j = imports.get(a.id());
        if (j == null || j.finished || !j.uploadId.equals(m.uploadId())) return NO_IMPORT;
        if (m.index() != j.assembler.received()) {   // 块必须按顺序到（客户端本来就是这样发的）
            RiffCraft.LOG.debug("Disc import from {} out of order: chunk {} after {}", a.name(), m.index(), j.assembler.received());
            return dropImport(j, BAD_TRANSFER, "");
        }
        ChunkAssembler.Result r = j.assembler.accept(m.index(), m.data());
        switch (r.kind()) {
            case OK -> {
                j.lastProgress = now;
                return null;
            }
            case REJECTED -> {
                RiffCraft.LOG.debug("Disc import from {} rejected: {}", a.name(), r.reason());
                return dropImport(j, BAD_TRANSFER, "");
            }
            default -> {
                return finishImport(a, j, now);
            }
        }
    }

    /**
     * 收齐之后（服务器从不信客户端的预检）：
     * 严格解析 → 按服务器上限检查 → 写快照 → 扣空白唱片（失败就删掉快照）→ 给母带唱片 → 记每日次数 → 发结果。
     * 任何一步拒绝都发 {@code DiscImportResult(ok=false)} 并丢掉这次上传；只有第 5 步之后才算成功。
     */
    private String finishImport(Actor a, Import j, long now) {
        byte[] bytes = j.assembler.result();
        DiscHands h = hands.apply(a.id());
        if (h == null) return dropImport(j, IMPORT_IO, "");
        RiffSong song;
        try {
            song = RiffSongFile.read(bytes);
        } catch (RiffSongException e) {
            return dropImport(j, e.problem().langKey(), e.problem().arg());
        }
        List<RiffSongFile.Problem> bad = RiffSongFile.check(song, limits.get());
        if (!bad.isEmpty()) return dropImport(j, bad.get(0).langKey(), bad.get(0).arg());
        if (h.blankCount() < 1) return dropImport(j, NO_BLANK, "");   // 上传途中把空白唱片丢了：不必写快照
        DiscSnapshot snap;
        try {
            snap = store.importSong(song, a.id());
        } catch (IOException | RuntimeException e) {
            RiffCraft.LOG.warn("Cannot import disc for {}: {}", a.name(), e.toString());
            return dropImport(j, IMPORT_IO, "");
        }
        if (!h.creative() && !h.consumeBlank()) {
            // 数得到、扣不掉（这一瞬间被丢了）：快照作废，不留孤儿
            try {
                store.delete(snap.discId());
            } catch (RuntimeException e) {
                RiffCraft.LOG.warn("Cannot delete unused disc snapshot {}: {}", snap.discId(), e.toString());
            }
            return dropImport(j, NO_BLANK, "");
        }
        // 导入的唱片：制作信息和标签颜色用文件里的，没有刻录者（悬停显示"导入"），刻录时刻 = 现在
        h.giveMaster(MasterDisc.of(snap, wallClock.getAsLong(), "").withLabelColor(song.labelColor()));
        quota.succeeded(a.id());
        milestone.accept(a.id(), dev.riffcraft.guide.Milestones.DISC_BURNED);
        j.finished = true;   // 留一个 tick：灯先亮满，再由 tick 拿掉
        String name = snap.song().name();
        sendResult(a.id(), j.uploadId, true, IMPORTED, name);
        h.tell(IMPORTED, name.isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled") : name);
        sendBurnerState(a.id(), j.burner.pos(), now);
        return null;
    }

    /** 作废这次导入并告诉客户端原因（客户端收到就停止发块）。返回 key，方便直接 return。 */
    private String dropImport(Import j, String key, String arg) {
        imports.remove(j.player, j);
        sendResult(j.player, j.uploadId, false, key, arg);
        return key;
    }

    private void sendResult(UUID player, UUID uploadId, boolean ok, String key, String arg) {
        // 参数里可能有文件里的字符串（未知字段名等）：去掉格式码和控制字符、截断，再发给玩家
        sender.accept(player, new DiscImportResult(uploadId, ok, key, SongService.sanitize(arg, DiscImportResult.MAX_ARG)));
    }

    /** 刻录机的当前状态（能不能导入、冷却、今日剩余、歌上限）；数字夹到包允许的范围内。 */
    public BurnerState burnerState(UUID player, BlockPos burner, long now) {
        DiscConfig c = config.get();
        SongLimits l = limits.get();
        return new BurnerState(burner, c.importEnabled(),
                Math.min(BurnerState.MAX_COOLDOWN_MS, quota.cooldownLeftMs(player, now, c)),
                Math.min(1000, quota.leftToday(player, c)),
                clamp(l.maxTracks(), SongLimits.TRACKS_MIN, SongLimits.TRACKS_MAX),
                clamp(l.maxTrackSeconds(), SongLimits.SECONDS_MIN, SongLimits.SECONDS_MAX),
                clamp(l.maxBytesPerSong(), SongLimits.BYTES_MIN, SongLimits.BYTES_MAX));
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** 把刻录机状态发给玩家（右键刻录机时、导入开始和结束后）。 */
    public void sendBurnerState(UUID player, BlockPos burner, long now) {
        sender.accept(player, burnerState(player, burner, now));
    }

    // ───────────── 标签颜色（§19） ─────────────

    /**
     * 把 a 主手母带唱片的标签换成第 dyeId 种染料（{@link DyeColor#getId()}）。只改物品组件（存染料名），快照不动。
     * nearBurner：调用方已确认玩家在某台刻录机主格 {@link #RANGE} 格内（见 {@link #inRange}）；否则 {@link #TOO_FAR}。
     * @return null = 改好了；否则是错误键（同时已在动作栏提示）。
     */
    public String labelColor(Actor a, boolean nearBurner, int dyeId) {
        DiscHands h = hands.apply(a.id());
        if (h == null) return IO;
        String err = nearBurner ? tryLabelColor(h, dyeId) : TOO_FAR;
        if (err != null) h.tell(err);
        return err;
    }

    private static String tryLabelColor(DiscHands h, int dyeId) {
        if (!h.holdingMasterItem()) return NOT_HOLDING;
        MasterDisc held = h.heldMaster();
        if (held == null) return INVALID;
        if (dyeId < 0 || dyeId >= DyeColor.values().length) return UNKNOWN_COLOR;
        DyeColor dye = DyeColor.byId(dyeId);
        if (dye.getId() != dyeId || !LabelColors.DYES.containsKey(dye)) return UNKNOWN_COLOR;
        return h.replaceHeldMaster(held.withLabelColor(dye)) ? null : NOT_HOLDING;
    }

    // ───────────── 服务器接线（网络包） ─────────────

    private static Actor actorOf(ServerPlayer p) { return new Actor(p.getUUID(), p.getGameProfile().getName(), p.hasPermissions(2)); }

    private static PlayerView viewOf(ServerPlayer p) {
        return new PlayerView(p.level().dimension().location().toString(), p.position(), false, !p.hasDisconnected());
    }

    @Override public void onExportRequest(DiscPayloads.DiscExportRequest msg, ServerPlayer p) {
        BlockPos pos = msg.burner();
        // 不信客户端：远处的不看（也就不会为它载入区块），坐标不是刻录机不理，主格再算一次
        if (p.position().distanceToSqr(pos.getCenter()) > (RANGE + 4) * (RANGE + 4) || !p.level().isLoaded(pos)) return;
        BlockState st = p.level().getBlockState(pos);
        if (!(st.getBlock() instanceof DiscBurnerBlock)) return;
        String why = exportRequest(actorOf(p), viewOf(p), MultiblockBlock.main(st, pos), SongService.nowMs());
        if (why != null) RiffCraft.LOG.debug("Rejected disc export from {}: {}", p.getGameProfile().getName(), why);
    }

    @Override public void onImportBegin(DiscPayloads.DiscImportBegin msg, ServerPlayer p) {
        BlockPos pos = msg.burner();
        // 不信客户端：远处的不看，坐标不是刻录机就告诉它这次导入不成（它在等结果），主格再算一次
        BlockState st = p.position().distanceToSqr(pos.getCenter()) > (RANGE + 4) * (RANGE + 4) || !p.level().isLoaded(pos)
                ? null : p.level().getBlockState(pos);
        if (st == null || !(st.getBlock() instanceof DiscBurnerBlock)) {
            replyBadBurner(p.getUUID(), msg.uploadId(), SongService.nowMs());
            return;
        }
        BlockPos main = MultiblockBlock.main(st, pos);
        String why = importBegin(actorOf(p), viewOf(p),
                new DiscPayloads.DiscImportBegin(main, msg.uploadId(), msg.totalBytes(), msg.chunkCount(), msg.sha256()), SongService.nowMs());
        if (why != null) RiffCraft.LOG.debug("Rejected disc import from {}: {}", p.getGameProfile().getName(), why);
    }

    @Override public void onImportChunk(DiscPayloads.DiscImportChunk msg, ServerPlayer p) {
        String why = importChunk(actorOf(p), msg, SongService.nowMs());
        if (why != null) RiffCraft.LOG.debug("Rejected disc import chunk from {}: {}", p.getGameProfile().getName(), why);
    }

    @Override public void onLabelColor(DiscPayloads.DiscLabelColor msg, ServerPlayer p) {
        if (!colorLimit.computeIfAbsent(p.getUUID(), k -> new RateLimiter(4, 1000)).allow(SongService.nowMs())) return;
        labelColor(actorOf(p), burnerNearby(p), msg.dye());
    }

    /** 玩家 RANGE 格内有没有刻录机主格（只看已载入的方块，和导出用同一个 {@link #inRange}）。 */
    private static boolean burnerNearby(ServerPlayer p) {
        BlockPos c = p.blockPosition();
        int r = (int) Math.ceil(RANGE) + 1;
        for (BlockPos q : BlockPos.betweenClosed(c.offset(-r, -r, -r), c.offset(r, r, r))) {
            if (!p.level().isLoaded(q)) continue;
            BlockState st = p.level().getBlockState(q);
            if (st.getBlock() instanceof DiscBurnerBlock && MultiblockBlock.main(st, q).equals(q) && inRange(p.position(), q)) return true;
        }
        return false;
    }
}
