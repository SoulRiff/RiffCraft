package dev.riffcraft.block;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import dev.riffcraft.block.multi.Cells;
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

    /** 假世界：present 是录音台的格子（朝向 + 格号），occupied 是别的方块（石头）。 */
    static final class World implements Cells {
        record Cell(Direction facing, int index) {}

        final Map<BlockPos, Cell> present = new HashMap<>();
        final Set<BlockPos> occupied = new HashSet<>();

        @Override public boolean replaceable(BlockPos p) { return !present.containsKey(p) && !occupied.contains(p); }

        @Override public boolean loaded(BlockPos p) { return true; }

        @Override public boolean isCell(BlockPos p, Direction f, int i) {
            Cell c = present.get(p);
            return c != null && c.facing() == f && c.index() == i;
        }

        /** 照 MultiblockBlock.tick 的 FILL 分支补上缺的格子。 */
        void fill(Direction f) {
            for (int i = 1; i < S.size(); i++) {
                BlockPos p = S.cellPos(MAIN, f, i);
                if (!isCell(p, f, i)) present.put(p, new Cell(f, i));
            }
        }
    }

    static World lone(Direction f) {
        World w = new World();
        w.present.put(MAIN, new World.Cell(f, 0));
        return w;
    }

    @Test
    void legacyDeskCompletedOnce() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            World w = lone(f);
            assertEquals(MainCheck.FILL, RecordingDeskBlock.legacyCheck(w, MAIN, f, false), f.toString());
            w.fill(f);
            assertEquals(4, w.present.size(), f.toString());
            // 补完写 multi = 1；再查一次是完整的整套
            assertEquals(MainCheck.OK, RecordingDeskBlock.legacyCheck(w, MAIN, f, true), f.toString());
        }
    }

    @Test
    void legacyBlockedStaysLone(@TempDir Path dir) {
        SongService songs = new SongService(new SongStore(dir), () -> new SongLimits(8, 60, 4194304, 7), new SongService.Broadcaster() {
            @Override public Collection<UUID> nearby(DeskKey desk) { return List.of(); }
            @Override public void send(UUID player, CustomPacketPayload msg) {}
        });
        DeskKey key = new DeskKey("minecraft:overworld", MAIN);
        UUID song = RecordingDeskBlock.placed(songs, key, new UUID(0, 7));
        for (Direction f : Direction.Plane.HORIZONTAL) {
            for (int blocked = 1; blocked < S.size(); blocked++) {
                World w = lone(f);
                w.occupied.add(S.cellPos(MAIN, f, blocked));
                assertEquals(MainCheck.KEEP_LONE, RecordingDeskBlock.legacyCheck(w, MAIN, f, false), f + " cell " + blocked);
                // KEEP_LONE 什么都不做：主格还在、没有补上任何一格
                assertEquals(Set.of(MAIN), w.present.keySet());
            }
        }
        // 歌还挂在主格上，没有进孤立目录
        assertEquals(song, songs.songAt(key).orElseThrow().id());
        assertFalse(Files.exists(dir.resolve("orphaned").resolve(song.toString())));
    }

    @Test
    void nonLegacyMissingCellDestroysWithOneDrop() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            for (int missing = 1; missing < S.size(); missing++) {
                World w = lone(f);
                w.fill(f);
                w.present.remove(S.cellPos(MAIN, f, missing));
                // 新的整套（multi = 1）：主格检查给 DESTROY，destroyBlock(主格, true) 按战利品表（cell = 0）只掉一次
                assertEquals(MainCheck.DESTROY, RecordingDeskBlock.legacyCheck(w, MAIN, f, true), f + " cell " + missing);
            }
        }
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
