package dev.riffcraft.jam.disc;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.Actor;
import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * 唱片服务（服务器，主线程调用）。本任务只做"在录音台刻录"：{@link SongService} 在 BURN 命令过了权限、
 * 有音轨、没人在录之后调 {@link #burn}。
 * <p><b>扣卡顺序</b>：先原子地写好快照，再扣 1 张空白唱片，最后给母带唱片；扣卡失败就删掉刚写的快照。
 * 所以"扣了卡就一定给了唱片，没给唱片就不扣卡，不留孤儿快照"。创造模式仍要求有空白唱片，但不扣。
 */
public final class DiscService {
    public static final String NO_BLANK = "riffcraft.disc.error.no_blank";
    public static final String NOTHING_TO_BURN = "riffcraft.disc.error.nothing_to_burn";
    public static final String BUSY = "riffcraft.disc.error.busy";
    public static final String IO = "riffcraft.disc.error.io";
    /** 同一玩家两次刻录之间的冷却还没过（{@link SongService#BURN_COOLDOWN_MS}）。 */
    public static final String COOLDOWN = "riffcraft.disc.error.cooldown";
    /** 服务器上刻录不可用（唱片库打不开，见服务器日志）。 */
    public static final String UNAVAILABLE = "riffcraft.disc.error.unavailable";
    /** 刻录成功的提示（参数：歌名）。 */
    public static final String BURNED = "riffcraft.disc.burned";

    private final SongService songs;
    private final DiscStore store;
    private final Function<UUID, DiscHands> hands;
    private final Function<DeskKey, Direction> deskFacing;
    /** 刻录时刻用服务器墙钟（唱片悬停显示日期）；测试可换。 */
    private LongSupplier wallClock = System::currentTimeMillis;

    public DiscService(SongService songs, DiscStore store, Function<UUID, DiscHands> hands,
                       Function<DeskKey, Direction> deskFacing) {
        this.songs = songs;
        this.store = store;
        this.hands = hands;
        this.deskFacing = deskFacing;
    }

    void wallClock(LongSupplier clock) { wallClock = clock; }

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
}
