package dev.riffcraft.block;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import dev.riffcraft.block.multi.Cells;
import dev.riffcraft.block.multi.MultiblockRules;
import dev.riffcraft.block.multi.MultiblockRules.MainCheck;
import dev.riffcraft.block.multi.MultiblockShape;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateHolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * J2 的单格录音台（方块实体没有 multi 标记）载入后长成 2×2 整套；长不出来就保持只有主格继续能用；
 * 新的整套（multi = 1）缺了格就整体拆掉、只掉一个物品（构建者决定 13、Review Focus 2）。
 */
class RecordingDeskMigrationTest {
    static final BlockPos MAIN = new BlockPos(5, 64, -3);
    static final MultiblockShape S = MultiblockShape.DESK;

    /** 假世界：present 是录音台的格子（朝向 + 格号），occupied 是别的方块（石头），unloaded 是没加载的区块。 */
    static final class World implements Cells {
        record Cell(Direction facing, int index) {}

        final Map<BlockPos, Cell> present = new HashMap<>();
        final Set<BlockPos> occupied = new HashSet<>();
        final Set<BlockPos> unloaded = new HashSet<>();

        @Override public boolean replaceable(BlockPos p) {
            return !unloaded.contains(p) && !present.containsKey(p) && !occupied.contains(p);
        }

        @Override public boolean loaded(BlockPos p) { return !unloaded.contains(p); }

        @Override public boolean isCell(BlockPos p, Direction f, int i) {
            if (unloaded.contains(p)) return true;          // 同 LevelCells：没加载的格子算"在"
            Cell c = present.get(p);
            return c != null && c.facing() == f && c.index() == i;
        }

        World set(BlockPos main, Direction f) {
            for (int i = 0; i < S.size(); i++) present.put(S.cellPos(main, f, i), new Cell(f, i));
            return this;
        }
    }

    /** 假的主格方块实体：记 multi 标记被写了几次、日志打了几次。 */
    static final class Desk implements RecordingDeskBlock.LegacyState {
        boolean multi;
        int marks;
        boolean noticed;

        @Override public boolean multi() { return multi; }

        @Override public void markMulti() {
            if (multi) return;
            multi = true;
            marks++;
        }

        @Override public boolean firstLoneNotice() {
            if (noticed) return false;
            noticed = true;
            return true;
        }
    }

    @TempDir Path dir;
    SongService songs;
    DeskKey key = new DeskKey("minecraft:overworld", MAIN);
    UUID song;
    int destroyed, placed, loneLogs;

    @BeforeEach
    void setUp() {
        songs = new SongService(new SongStore(dir), () -> new SongLimits(8, 60, 4194304, 7), new SongService.Broadcaster() {
            @Override public Collection<UUID> nearby(DeskKey desk) { return List.of(); }
            @Override public void send(UUID player, CustomPacketPayload msg) {}
        });
        song = RecordingDeskBlock.placed(songs, key, new UUID(0, 7));
    }

    static World lone(Direction f) {
        World w = new World();
        w.present.put(MAIN, new World.Cell(f, 0));
        return w;
    }

    /**
     * 主格的一次 tick，走和 MultiblockBlock.tick 同一段代码（MultiblockRules.runMainCheck）和录音台自己的钩子
     * （afterFill / afterLone）；世界写入落在假世界上，拆主格和游戏里一样经 onRemove → broken 转孤立歌。
     */
    MainCheck tick(World w, Direction f, Desk d) {
        return MultiblockRules.runMainCheck(w, S, MAIN, f, RecordingDeskBlock.isLegacy(d), new MultiblockRules.Actions() {
            @Override public void place(BlockPos p, int cell) {
                placed++;
                w.present.put(p, new World.Cell(f, cell));
            }

            @Override public void destroyMain() {
                destroyed++;
                w.present.remove(MAIN);
                RecordingDeskBlock.broken(songs, key);
            }

            @Override public void filled() { RecordingDeskBlock.afterFill(w, MAIN, f, d); }

            @Override public void keptLone() { if (RecordingDeskBlock.afterLone(d)) loneLogs++; }
        });
    }

    void assertSongKept() {
        assertEquals(song, songs.songAt(key).orElseThrow().id(), "the song stays linked to the main cell");
        assertFalse(Files.exists(dir.resolve("orphaned").resolve(song.toString())), "nothing is orphaned");
    }

    @Test
    void legacyDeskCompletedOnce() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            World w = lone(f);
            Desk d = new Desk();
            assertEquals(MainCheck.FILL, RecordingDeskBlock.legacyCheck(w, MAIN, f, d.multi()), f.toString());
            assertEquals(MainCheck.FILL, tick(w, f, d), f.toString());
            assertEquals(new World().set(MAIN, f).present, w.present, "all three cells added: " + f);
            assertEquals(1, d.marks, "multi written once: " + f);
            // 补完再查一次：完整的整套，不再补、不再写
            assertEquals(MainCheck.OK, RecordingDeskBlock.legacyCheck(w, MAIN, f, d.multi()), f.toString());
            assertEquals(MainCheck.OK, tick(w, f, d), f.toString());
            assertEquals(1, d.marks, f.toString());
        }
        assertEquals(3 * 4, placed);
        assertEquals(0, destroyed);
        assertSongKept();
    }

    @Test
    void fillIntoUnloadedChunkStaysLegacy() {
        Direction f = Direction.NORTH;
        World w = lone(f);
        w.unloaded.add(S.cellPos(MAIN, f, 1));         // 右边那格的区块没加载：不往那里放，也不算长成
        Desk d = new Desk();
        assertEquals(MainCheck.FILL, tick(w, f, d));
        assertEquals(2, placed);
        assertEquals(0, d.marks, "multi is not written while a cell is unloaded");
        assertTrue(RecordingDeskBlock.isLegacy(d));
        // 区块载入后那格是空的：下一次检查补上，才写 multi
        w.unloaded.clear();
        assertEquals(MainCheck.FILL, tick(w, f, d));
        assertEquals(1, d.marks);
        assertSongKept();
    }

    @Test
    void legacyAlreadyCompleteIsMarked() {
        Direction f = Direction.SOUTH;
        World w = new World().set(MAIN, f);              // 例如 /setblock 的主格旁边正好是对的三格
        Desk d = new Desk();
        assertEquals(MainCheck.OK, tick(w, f, d));
        assertEquals(1, d.marks);
        assertEquals(0, placed);
    }

    @Test
    void legacyBlockedStaysLone() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            for (int blocked = 1; blocked < S.size(); blocked++) {
                World w = lone(f);
                w.occupied.add(S.cellPos(MAIN, f, blocked));
                Desk d = new Desk();
                assertEquals(MainCheck.KEEP_LONE, RecordingDeskBlock.legacyCheck(w, MAIN, f, d.multi()), f + " cell " + blocked);
                assertEquals(MainCheck.KEEP_LONE, tick(w, f, d), f + " cell " + blocked);
                assertEquals(MainCheck.KEEP_LONE, tick(w, f, d), f + " cell " + blocked);   // 邻居一变就再查一次
                assertEquals(Set.of(MAIN), w.present.keySet(), "no cell added, main kept");
                assertEquals(0, d.marks);
                assertTrue(RecordingDeskBlock.isLegacy(d), "stays legacy: a later neighbour change never destroys it");
            }
        }
        assertEquals(0, placed);
        assertEquals(0, destroyed);
        assertEquals(4 * 3, loneLogs, "one log per desk load, not per check");
        assertSongKept();
    }

    @Test
    void nonLegacyMissingCellDestroysWithOneDrop() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            for (int missing = 1; missing < S.size(); missing++) {
                World w = new World().set(MAIN, f);
                w.present.remove(S.cellPos(MAIN, f, missing));
                Desk d = new Desk();
                d.multi = true;
                int before = destroyed;
                // 新的整套缺了格：主格检查给 DESTROY，destroyBlock(主格, true) 按战利品表（cell = 0）只掉一次
                assertEquals(MainCheck.DESTROY, RecordingDeskBlock.legacyCheck(w, MAIN, f, true), f + " cell " + missing);
                assertEquals(MainCheck.DESTROY, tick(w, f, d), f + " cell " + missing);
                assertEquals(before + 1, destroyed);
                assertEquals(0, d.marks);
            }
        }
        assertEquals(0, placed);
    }

    @Test
    void breakingLoneDeskLeavesNeighbouringJ2Desk() {
        Direction f = Direction.NORTH;
        World w = lone(f);
        BlockPos other = S.cellPos(MAIN, f, 1);
        w.present.put(other, new World.Cell(f, 0));      // 旁边另一台 J2 录音台的主格挡住了右格
        // 拆这台"半张桌子"时要一起移除的格子：一个都没有（那台的主格不是本台的格 1）
        assertEquals(List.of(), MultiblockRules.ownCells(w, S, MAIN, f, 0));
        assertTrue(MultiblockRules.ownCells(w, S, other, f, 0).isEmpty());
    }

    @Test
    void breakingLoneDeskLeavesNeighbouringSet() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            World w = lone(f);
            BlockPos otherMain = S.cellPos(MAIN, f, 1);  // 右边一整套 J3 录音台：它的格 0、格 2 落在本台的格 1、格 3 上
            w.set(otherMain, f);
            assertEquals(List.of(), MultiblockRules.ownCells(w, S, MAIN, f, 0), f.toString());
            // 那一整套自己拆的时候照样拆干净
            assertEquals(List.of(S.cellPos(otherMain, f, 1), S.cellPos(otherMain, f, 2), S.cellPos(otherMain, f, 3)),
                    MultiblockRules.ownCells(w, S, otherMain, f, 0), f.toString());
            // 朝向不同的邻居也不算
            World w2 = lone(f);
            w2.present.put(S.cellPos(MAIN, f, 2), new World.Cell(f.getOpposite(), 2));
            assertEquals(List.of(), MultiblockRules.ownCells(w2, S, MAIN, f, 0), f.toString());
        }
    }

    @Test
    void ownCellsSkipsUnloaded() {
        Direction f = Direction.EAST;
        World w = new World().set(MAIN, f);
        w.unloaded.add(S.cellPos(MAIN, f, 3));           // 没加载的格子不去改（会同步载入区块）
        assertEquals(List.of(S.cellPos(MAIN, f, 1), S.cellPos(MAIN, f, 2)), MultiblockRules.ownCells(w, S, MAIN, f, 0));
        assertEquals(List.of(MAIN, S.cellPos(MAIN, f, 2)), MultiblockRules.ownCells(w, S, MAIN, f, 1));
    }

    @Test
    void oldPaletteDefaultsToMain() throws ReflectiveOperationException {
        RecordingDeskBlock block = unregisteredDesk();
        // J2 存档里的方块状态只有 facing、powered
        JsonObject props = new JsonObject();
        props.addProperty("facing", "east");
        props.addProperty("powered", "true");
        BlockState s = propertiesCodec(block.defaultBlockState()).codec().parse(JsonOps.INSTANCE, props).getOrThrow();
        assertEquals(Direction.EAST, s.getValue(RecordingDeskBlock.FACING));
        assertTrue(s.getValue(RecordingDeskBlock.POWERED));
        assertEquals(0, s.getValue(RecordingDeskBlock.CELL));
        assertFalse(s.getValue(RecordingDeskBlock.PLAYING));
        assertEquals(DeskRec.OFF, s.getValue(RecordingDeskBlock.REC));
    }

    @Test
    void deskRecSerializedNames() {
        assertEquals(List.of("off", "count_in", "recording", "uploading"),
                List.of(DeskRec.values()).stream().map(DeskRec::getSerializedName).toList());
    }

    // ───────────── 测试里造一个没注册的方块（注册表已冻结，原版的方块构造函数要先建一个"侵入式"holder） ─────────────

    @SuppressWarnings("unchecked")
    static <S extends StateHolder<?, S>> MapCodec<S> propertiesCodec(S state) throws ReflectiveOperationException {
        Field f = StateHolder.class.getDeclaredField("propertiesCodec");
        f.setAccessible(true);
        return (MapCodec<S>) f.get(state);
    }

    @SuppressWarnings("unchecked")
    static RecordingDeskBlock unregisteredDesk() throws ReflectiveOperationException {
        MappedRegistry<Block> reg = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        Field frozen = MappedRegistry.class.getDeclaredField("frozen");
        Field holders = MappedRegistry.class.getDeclaredField("unregisteredIntrusiveHolders");
        frozen.setAccessible(true);
        holders.setAccessible(true);
        boolean wasFrozen = frozen.getBoolean(reg);
        Object oldHolders = holders.get(reg);
        frozen.setBoolean(reg, false);
        if (oldHolders == null) holders.set(reg, new java.util.IdentityHashMap<>());
        try {
            RecordingDeskBlock b = new RecordingDeskBlock(BlockBehaviour.Properties.of());
            ((Map<Block, ?>) holders.get(reg)).remove(b);        // 不留下"没注册的 holder"，以免下次解冻时报错
            return b;
        } finally {
            if (oldHolders == null) holders.set(reg, null);
            frozen.setBoolean(reg, wasFrozen);
        }
    }
}
