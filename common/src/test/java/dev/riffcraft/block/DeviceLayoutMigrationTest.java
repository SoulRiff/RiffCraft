package dev.riffcraft.block;

import dev.riffcraft.block.multi.Cells;
import dev.riffcraft.block.multi.MultiblockShape;
import dev.riffcraft.testsupport.TestBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 设备改版（去家具）的老存档迁移：三个主格方块实体的 NBT 缺省 layout = 改版前，载入后迁移一次——老格子清掉（不掉落）、
 * 主格上的内容（录音台的歌、唱机的唱片、刻录机）保留；录音台清到格子时补偿 2 个监听音箱；迁移幂等。
 */
class DeviceLayoutMigrationTest {
    static final BlockPos MAIN = new BlockPos(5, 64, -3);
    static final HolderLookup.Provider REGS = VanillaRegistries.createLookup();

    static RecordingDeskBlock desk;
    static BlockEntityType<RecordingDeskBlockEntity> deskType;
    static RecordPlayerBlock player;
    static BlockEntityType<RecordPlayerBlockEntity> playerType;
    static DiscBurnerBlock burner;
    static BlockEntityType<DiscBurnerBlockEntity> burnerType;

    static synchronized RecordingDeskBlockEntity deskEntity() {
        if (desk == null) desk = TestBlocks.block(() -> new RecordingDeskBlock(BlockBehaviour.Properties.of()));
        if (deskType == null) deskType = TestBlocks.blockEntityType(() -> BlockEntityType.Builder.of(
                (pos, st) -> new RecordingDeskBlockEntity(deskType, pos, st), desk).build(null));
        return new RecordingDeskBlockEntity(deskType, MAIN, desk.defaultBlockState());
    }

    static synchronized RecordPlayerBlockEntity playerEntity() {
        if (player == null) player = TestBlocks.block(() -> new RecordPlayerBlock(BlockBehaviour.Properties.of()));
        if (playerType == null) playerType = TestBlocks.blockEntityType(() -> BlockEntityType.Builder.of(
                (pos, st) -> new RecordPlayerBlockEntity(playerType, pos, st), player).build(null));
        return new RecordPlayerBlockEntity(playerType, MAIN, player.defaultBlockState());
    }

    static synchronized DiscBurnerBlockEntity burnerEntity() {
        if (burner == null) burner = TestBlocks.block(() -> new DiscBurnerBlock(BlockBehaviour.Properties.of()));
        if (burnerType == null) burnerType = TestBlocks.blockEntityType(() -> BlockEntityType.Builder.of(
                (pos, st) -> new DiscBurnerBlockEntity(burnerType, pos, st), burner).build(null));
        return new DiscBurnerBlockEntity(burnerType, MAIN, burner.defaultBlockState());
    }

    /** 假世界：present 是本套的格子（朝向 + 格号）；clear 把格子拿掉并记下来。 */
    static final class World implements Cells {
        record Cell(Direction facing, int index) {}

        final Map<BlockPos, Cell> present = new HashMap<>();
        final Set<BlockPos> unloaded = new HashSet<>();
        final List<BlockPos> cleared = new ArrayList<>();

        World fill(MultiblockShape s, Direction f) {
            for (int i = 0; i < s.size(); i++) present.put(s.cellPos(MAIN, f, i), new Cell(f, i));
            return this;
        }

        void clear(BlockPos p) {
            present.remove(p);
            cleared.add(p);
        }

        @Override public boolean replaceable(BlockPos p) { return !present.containsKey(p); }

        @Override public boolean loaded(BlockPos p) { return !unloaded.contains(p); }

        @Override public boolean isCell(BlockPos p, Direction f, int i) {
            if (unloaded.contains(p)) return true;
            Cell c = present.get(p);
            return c != null && c.facing() == f && c.index() == i;
        }
    }

    @Test
    void oldDeskLosesThreeCellsKeepsSongAndDropsTwoSpeakersOnce() {
        UUID song = new UUID(1, 2);
        CompoundTag old = new CompoundTag();                  // 改版前的存档：有歌，没有 layout（可能带 J3 的 multi 标记）
        old.putUUID("song", song);
        old.putByte("multi", (byte) 1);
        for (Direction f : Direction.Plane.HORIZONTAL) {
            RecordingDeskBlockEntity be = deskEntity();
            be.loadWithComponents(old, REGS);
            assertEquals(0, be.layout(), "an old save reads as the old layout");
            World w = new World().fill(MultiblockShape.LEGACY_DESK, f);
            int n = be.migrateLayout(w, f, w::clear);
            assertEquals(3, n, f.toString());
            assertEquals(Set.of(MAIN), w.present.keySet(), "only the main cell is left: " + f);
            assertEquals(DeviceLayout.DESK_SPEAKERS, be.payOwed(), "two speakers as compensation");
            assertEquals(DeviceLayout.CURRENT, be.layout());
            assertEquals(song, be.songId(), "the song stays linked");
            assertEquals(song, be.saveWithoutMetadata(REGS).getUUID("song"), "and survives a save");
            assertEquals(DeviceLayout.CURRENT, be.saveWithoutMetadata(REGS).getInt(DeviceLayout.TAG));
            // 再跑一次（例如下次载入）：不再清、不再掉
            assertEquals(0, be.migrateLayout(w, f, w::clear));
            assertEquals(0, be.payOwed(), "paid once");
        }
    }

    @Test
    void deskMigratedSaveIsNotMigratedAgain() {
        RecordingDeskBlockEntity be = deskEntity();
        CompoundTag old = new CompoundTag();
        old.putUUID("song", new UUID(3, 4));
        be.loadWithComponents(old, REGS);
        World w = new World().fill(MultiblockShape.LEGACY_DESK, Direction.NORTH);
        be.migrateLayout(w, Direction.NORTH, w::clear);
        RecordingDeskBlockEntity again = deskEntity();
        again.loadWithComponents(be.saveWithoutMetadata(REGS), REGS);
        assertEquals(DeviceLayout.CURRENT, again.layout());
        World other = new World().fill(MultiblockShape.LEGACY_DESK, Direction.NORTH);   // 即便旁边又有同号的格子（别的方块）也不碰
        assertEquals(0, again.migrateLayout(other, Direction.NORTH, other::clear));
        assertTrue(other.cleared.isEmpty());
    }

    @Test
    void freshBlocksAreCurrent() {
        assertEquals(DeviceLayout.CURRENT, deskEntity().layout());
        assertEquals(DeviceLayout.CURRENT, playerEntity().layout());
        assertEquals(DeviceLayout.CURRENT, burnerEntity().layout());
        World w = new World();
        assertEquals(0, deskEntity().migrateLayout(w, Direction.NORTH, w::clear));
    }

    @Test
    void j2SingleCellDeskMigratesWithoutCompensation() {
        // J2 的单格录音台没有老格子：layout 记成当前，不掉音箱
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(new CompoundTag(), REGS);
        World w = new World().fill(MultiblockShape.DESK, Direction.WEST);
        int n = be.migrateLayout(w, Direction.WEST, w::clear);
        assertEquals(0, n);
        assertEquals(0, be.payOwed());
        assertEquals(DeviceLayout.CURRENT, be.layout());
    }

    @Test
    void unloadedStaleCellDefersMigration() {
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(new CompoundTag(), REGS);
        Direction f = Direction.SOUTH;
        World w = new World().fill(MultiblockShape.LEGACY_DESK, f);
        w.unloaded.add(MultiblockShape.LEGACY_DESK.cellPos(MAIN, f, 3));
        assertEquals(2, be.migrateLayout(w, f, w::clear));
        assertEquals(0, be.layout(), "not done: one old cell is in an unloaded chunk");
        w.unloaded.clear();
        assertEquals(1, be.migrateLayout(w, f, w::clear), "finishes at the next load");
        assertEquals(DeviceLayout.CURRENT, be.layout());
    }

    static CompoundTag oldDeskTag(boolean multi) {
        CompoundTag old = new CompoundTag();
        old.putUUID("song", new UUID(5, 6));
        if (multi) old.putByte("multi", (byte) 1);
        return old;
    }

    @Test
    void compensationOwedEvenWhenNoStaleCellIsLeft() {
        // 老 2×2 的老格子在迁移前已经自己没了（n == 0）：照样欠 2 个，付一次
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(oldDeskTag(true), REGS);
        assertEquals(2, be.owed());
        World w = new World().fill(MultiblockShape.DESK, Direction.NORTH);
        assertEquals(0, be.migrateLayout(w, Direction.NORTH, w::clear));
        assertEquals(2, be.payOwed());
        assertEquals(0, be.payOwed());
    }

    @Test
    void j2DeskWithoutMultiOwesNothing() {
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(oldDeskTag(false), REGS);
        assertEquals(0, be.owed());
        assertEquals(0, be.payOwed());
    }

    @Test
    void compensationTwoPassesPaysTwoInTotal() {
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(oldDeskTag(true), REGS);
        Direction f = Direction.EAST;
        World w = new World().fill(MultiblockShape.LEGACY_DESK, f);
        w.unloaded.add(MultiblockShape.LEGACY_DESK.cellPos(MAIN, f, 3));
        be.migrateLayout(w, f, w::clear);                     // 第一遍：老格 3 的区块没加载，layout 仍是老的
        int total = be.payOwed();                             // 迁移任务付清
        RecordingDeskBlockEntity reloaded = deskEntity();
        reloaded.loadWithComponents(be.saveWithoutMetadata(REGS), REGS);
        assertEquals(0, reloaded.layout());
        w.unloaded.clear();
        reloaded.migrateLayout(w, f, w::clear);               // 第二遍清最后 1 格
        total += reloaded.payOwed();
        assertEquals(2, total, "two speakers in total, not four");
    }

    @Test
    void owedSurvivesSaveBeforePaymentAndIsNotPaidTwiceAfter() {
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(oldDeskTag(true), REGS);
        RecordingDeskBlockEntity beforePay = deskEntity();      // 付之前存档重载（例如迁移任务排好前区块就卸载了）
        beforePay.loadWithComponents(be.saveWithoutMetadata(REGS), REGS);
        assertEquals(2, beforePay.owed());
        assertEquals(2, beforePay.payOwed());
        RecordingDeskBlockEntity afterPay = deskEntity();       // 付之后存档重载
        afterPay.loadWithComponents(beforePay.saveWithoutMetadata(REGS), REGS);
        assertEquals(0, afterPay.owed());
        assertEquals(0, afterPay.payOwed());
    }

    @Test
    void crossChunkRetryFinishesOnSecondPassAndPaysOnce() {
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(oldDeskTag(true), REGS);
        Direction f = Direction.EAST;
        World w = new World().fill(MultiblockShape.LEGACY_DESK, f);
        w.unloaded.add(MultiblockShape.LEGACY_DESK.cellPos(MAIN, f, 3));
        int[] spawned = {0};
        assertTrue(be.pending());
        assertFalse(be.migrate(w, f, w::clear, n -> { spawned[0] += n; return true; }), "neighbour chunk unloaded: not done, caller must retry");
        assertEquals(0, be.layout());
        assertEquals(2, spawned[0], "speakers are paid on the first pass");
        w.unloaded.clear();                                   // 方块 tick 来时邻区块已完整
        assertTrue(be.migrate(w, f, w::clear, n -> { spawned[0] += n; return true; }), "second pass finishes");
        assertEquals(Set.of(MAIN), w.present.keySet(), "all stale cells cleared");
        assertEquals(DeviceLayout.CURRENT, be.layout());
        assertEquals(2, spawned[0], "paid exactly once");
        assertFalse(be.pending());
        assertTrue(be.migrate(w, f, w::clear, n -> { spawned[0] += n; return true; }), "nothing left: no retry");
    }

    @Test
    void failedSpawnKeepsTheDebtUntilItSucceeds() {
        RecordingDeskBlockEntity be = deskEntity();
        be.loadWithComponents(oldDeskTag(true), REGS);
        Direction f = Direction.NORTH;
        World w = new World().fill(MultiblockShape.LEGACY_DESK, f);
        assertFalse(be.migrate(w, f, w::clear, n -> false), "spawn refused: still pending");
        assertEquals(DeviceLayout.CURRENT, be.layout(), "cells are cleared regardless");
        assertEquals(2, be.owed(), "debt kept");
        RecordingDeskBlockEntity reloaded = deskEntity();      // 债随存档
        reloaded.loadWithComponents(be.saveWithoutMetadata(REGS), REGS);
        assertEquals(2, reloaded.owed());
        int[] spawned = {0};
        assertTrue(reloaded.migrate(w, f, w::clear, n -> { spawned[0] += n; return true; }));
        assertEquals(2, spawned[0], "later success pays exactly 2");
        assertEquals(0, reloaded.owed());
        assertTrue(reloaded.migrate(w, f, w::clear, n -> { spawned[0] += n; return true; }));
        assertEquals(2, spawned[0]);
    }

    @Test
    void emptySpeakerPairStillSendsANonEmptyUpdateTag() {
        RecordingDeskBlockEntity server = deskEntity();
        assertEquals(SpeakerPairing.Pair.EMPTY, server.speakers());
        CompoundTag tag = server.getUpdateTag(REGS);
        assertFalse(tag.isEmpty(), "vanilla / NeoForge skip empty update tags");
        RecordingDeskBlockEntity client = deskEntity();
        client.setSpeakers(new SpeakerPairing.Pair(MAIN.east(2), MAIN.west(2)));
        client.loadWithComponents(tag, REGS);
        assertEquals(SpeakerPairing.Pair.EMPTY, client.speakers(), "losing both speakers reaches the client");
        // 带着配对的标签照常
        server.setSpeakers(new SpeakerPairing.Pair(MAIN.east(2), MAIN.west(2)));
        RecordingDeskBlockEntity c2 = deskEntity();
        c2.loadWithComponents(server.getUpdateTag(REGS), REGS);
        assertEquals(server.speakers(), c2.speakers());
    }

    @Test
    void oldRecordPlayerLosesTheTopCellKeepsDisc() {
        CompoundTag old = new CompoundTag();
        RecordPlayerBlockEntity src = playerEntity();
        src.setDisc(new ItemStack(Items.MUSIC_DISC_13));
        src.playingChanged(true);
        old = src.saveWithoutMetadata(REGS);
        old.remove(DeviceLayout.TAG);                        // 改版前的存档没有 layout
        for (Direction f : Direction.Plane.HORIZONTAL) {
            RecordPlayerBlockEntity be = playerEntity();
            be.loadWithComponents(old, REGS);
            assertEquals(0, be.layout());
            World w = new World().fill(MultiblockShape.LEGACY_RECORD_PLAYER, f);
            assertEquals(1, be.migrateLayout(w, f, w::clear), f.toString());
            assertEquals(List.of(MAIN.above()), w.cleared);
            assertEquals(Set.of(MAIN), w.present.keySet());
            assertTrue(be.disc().is(Items.MUSIC_DISC_13), "the disc stays in the slot");
            assertTrue(be.playing());
            assertEquals(DeviceLayout.CURRENT, be.layout());
            assertEquals(0, be.migrateLayout(w, f, w::clear), "idempotent");
            RecordPlayerBlockEntity again = playerEntity();
            again.loadWithComponents(be.saveWithoutMetadata(REGS), REGS);
            assertTrue(again.disc().is(Items.MUSIC_DISC_13));
            assertEquals(DeviceLayout.CURRENT, again.layout());
        }
    }

    @Test
    void oldBurnerLosesTheUpperRowKeepsTheTwoLowerCells() {
        for (Direction f : Direction.Plane.HORIZONTAL) {
            DiscBurnerBlockEntity be = burnerEntity();
            be.loadWithComponents(new CompoundTag(), REGS);
            assertEquals(0, be.layout());
            World w = new World().fill(MultiblockShape.LEGACY_BURNER, f);
            assertEquals(2, be.migrateLayout(w, f, w::clear), f.toString());
            assertEquals(Set.of(MAIN, MultiblockShape.BURNER.cellPos(MAIN, f, 1)), w.present.keySet(), "main and the right cell stay: " + f);
            assertEquals(DeviceLayout.CURRENT, be.layout());
            assertEquals(0, be.migrateLayout(w, f, w::clear), "idempotent");
        }
    }
}
