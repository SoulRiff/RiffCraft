package dev.riffcraft.jam.disc;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.song.Song;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * 唱片服务（服务器，主线程调用）。
 * <ul>
 * <li><b>刻录</b>：{@link SongService} 在 BURN 命令过了权限、有音轨、没人在录之后调 {@link #burn}。</li>
 * <li><b>导出</b>（刻录机，Task 11）：{@link #exportRequest} 把主手母带唱片的快照打包成 .riffsong，交给 {@link DiscTransfers}
 *     每人每 tick 1 块地下发；{@link #tick} 推进下发并按进度换刻录机的灯（{@link BurnerLamps}）。</li>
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
    /** 发包的出口（玩家, 包）；服务器上由 SongService.start 装上，默认丢掉。 */
    private BiConsumer<UUID, CustomPacketPayload> sender = (p, m) -> {};
    /** 进行中的导出（按开始顺序；Task 12 的导入也进这张表）。 */
    private final Map<UUID, Job> jobs = new LinkedHashMap<>();
    /** 每台刻录机上次写出的进度（亮着的才在表里）。 */
    private final Map<DeskKey, Integer> lit = new HashMap<>();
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

    public DiscService(SongService songs, DiscStore store, Function<UUID, DiscHands> hands,
                       Function<DeskKey, Direction> deskFacing, DiscTransfers transfers, BurnerLamps lamps) {
        this.songs = songs;
        this.store = store;
        this.hands = hands;
        this.deskFacing = deskFacing;
        this.transfers = transfers;
        this.lamps = lamps;
    }

    void wallClock(LongSupplier clock) { wallClock = clock; }

    /** 发包的出口（服务器：按玩家 UUID 找到在线玩家、对方有这个频道才发）。 */
    public void sender(BiConsumer<UUID, CustomPacketPayload> send) { sender = send; }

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

    /** 玩家下线：丢掉他的传输（灯在下一个 tick 跟着变）。 */
    public void forget(UUID player) {
        transfers.forget(player);
        jobs.values().removeIf(j -> j.player.equals(player));
        exportLimit.remove(player);
        colorLimit.remove(player);
    }

    /** 这台刻录机上有没有传输在进行（区块载入时用来熄掉存档里残留的灯）。 */
    public boolean activeAt(DeskKey burner) {
        for (Job j : jobs.values()) if (j.burner.equals(burner)) return true;
        return false;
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
