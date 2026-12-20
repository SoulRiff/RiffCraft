package dev.riffcraft.block;

import dev.riffcraft.api.SongSource;
import dev.riffcraft.api.event.RiffEvents;
import dev.riffcraft.api.event.SongPlaybackEvent;
import dev.riffcraft.block.RecordPlayerBlock.Use;
import dev.riffcraft.block.multi.MultiblockRules;
import dev.riffcraft.block.multi.MultiblockShape;
import dev.riffcraft.jam.disc.DiscSnapshot;
import dev.riffcraft.jam.disc.DiscStore;
import dev.riffcraft.jam.disc.MasterDisc;
import dev.riffcraft.jam.disc.RiffSongFixtures;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.Registration;
import dev.riffcraft.jam.song.SongStore;
import dev.riffcraft.testsupport.TestBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** 唱机（Hi-Fi 柜 + 唱机本体，1 × 2）：放入 / 取出唱片、红石、拆除、区块重载、灯。 */
class RecordPlayerBlockTest {
    static final String OW = "minecraft:overworld";
    static final BlockPos MAIN = new BlockPos(5, 64, -3);
    static final DeskKey KEY = new DeskKey(OW, MAIN);
    static final Direction FACING = Direction.EAST;

    static RecordPlayerBlock block;
    static BlockEntityType<RecordPlayerBlockEntity> beType;

    @TempDir Path dir;
    SongService songs;
    DiscSnapshot snap;
    MasterDisc disc;
    final List<String> lamps = new ArrayList<>();
    final List<SongPlaybackEvent> playback = new ArrayList<>();
    final Consumer<SongPlaybackEvent> listener = playback::add;

    @BeforeEach
    void setUp() throws IOException {
        songs = new SongService(new SongStore(dir.resolve("songs")), () -> new SongLimits(8, 60, 4194304, 7), new SongService.Broadcaster() {
            @Override public Collection<UUID> nearby(DeskKey desk) { return List.of(); }
            @Override public void send(UUID player, CustomPacketPayload msg) {}
        });
        DiscStore discs = new DiscStore(dir.resolve("discs"));
        songs.discs(discs);
        snap = discs.importSong(RiffSongFixtures.small(), new UUID(0, 1));
        disc = MasterDisc.of(snap, 0, "Kai");
        songs.lamps((key, playing, rec) -> lamps.add(playing + "/" + rec));
        RiffEvents.SONG_PLAYBACK.register(listener);
    }

    @AfterEach
    void tearDown() { RiffEvents.SONG_PLAYBACK.unregister(listener); }

    static synchronized RecordPlayerBlock block() {
        if (block == null) block = TestBlocks.block(() -> new RecordPlayerBlock(BlockBehaviour.Properties.of()));
        return block;
    }

    static synchronized RecordPlayerBlockEntity entity() {
        RecordPlayerBlock b = block();
        if (beType == null) beType = TestBlocks.blockEntityType(() -> BlockEntityType.Builder.of(
                (pos, st) -> new RecordPlayerBlockEntity(beType, pos, st), b).build(null));
        return new RecordPlayerBlockEntity(beType, MAIN, b.defaultBlockState());
    }

    long start() { return songs.songAt(KEY).orElseThrow().startedAtServerMs(); }

    @Test
    void insertRegistersAndPlays() {
        assertEquals(Use.INSERTED, RecordPlayerBlock.useItem(songs, KEY, true, disc, true, FACING, 1000));
        assertEquals(SongSource.PLAYER, songs.sourceAt(KEY).orElseThrow());
        assertEquals(1000 + SongService.COUNT_IN_LEAD_MS, start());
        assertEquals(1, songs.playingSongs().size());
        assertEquals(1, playback.size(), "inserting is a transport change");
    }

    @Test
    void insertViaTopCellForwardsToMain() {
        BlockPos top = MultiblockShape.RECORD_PLAYER.cellPos(MAIN, FACING, 1);
        assertEquals(MAIN.above(), top);
        BlockState topState = block().defaultBlockState().setValue(RecordPlayerBlock.FACING, FACING).setValue(RecordPlayerBlock.CELL, 1);
        BlockPos main = RecordPlayerBlock.main(topState, top);
        assertEquals(MAIN, main);
        assertEquals(Use.INSERTED, RecordPlayerBlock.useItem(songs, new DeskKey(OW, main), true, disc, true, FACING, 1000));
        assertTrue(songs.sourceAt(KEY).isPresent());
        assertTrue(songs.sourceAt(new DeskKey(OW, top)).isEmpty(), "nothing registered at the upper cell");
    }

    @Test
    void missingSnapshotKeepsDiscInHand() {
        MasterDisc foreign = new MasterDisc(UUID.randomUUID(), "From another world", 120, 4, 1, List.of("Bob"));
        assertEquals(Use.MISSING, RecordPlayerBlock.useItem(songs, KEY, true, foreign, true, FACING, 1000));
        assertTrue(songs.sourceAt(KEY).isEmpty());
        // 没有 MasterDisc 组件的母带唱片无效，不能放
        assertEquals(Use.MISSING, RecordPlayerBlock.useItem(songs, KEY, true, null, true, FACING, 1000));
        assertTrue(songs.sourceAt(KEY).isEmpty());
        assertEquals(Registration.ABSENT, RecordPlayerBlock.inserted(songs, KEY, null, FACING, 1000));
    }

    @Test
    void emptyHandEjectsAndStops() {
        RecordPlayerBlockEntity be = entity();
        ItemStack stack = new ItemStack(Items.MUSIC_DISC_13);
        assertEquals(Use.INSERTED, RecordPlayerBlock.useItem(songs, KEY, true, disc, be.disc().isEmpty(), FACING, 1000));
        be.setDisc(stack);
        assertSame(stack, be.disc());
        ItemStack out = be.takeDisc();
        assertSame(stack, out, "the very disc comes back");
        assertTrue(be.disc().isEmpty());
        assertTrue(be.takeDisc().isEmpty(), "only once");
        RecordPlayerBlock.ejected(songs, KEY);
        assertTrue(songs.sourceAt(KEY).isEmpty());
        assertTrue(songs.playingSongs().isEmpty());
    }

    @Test
    void nonDiscItemDoesNothing() {
        assertEquals(Use.PASS, RecordPlayerBlock.useItem(songs, KEY, false, null, true, FACING, 1000));
        assertTrue(songs.sourceAt(KEY).isEmpty());
        // 槽里已有唱片：手里的母带唱片不换进去（交给空手逻辑：取出）
        assertEquals(Use.INSERTED, RecordPlayerBlock.useItem(songs, KEY, true, disc, true, FACING, 1000));
        assertEquals(Use.PASS, RecordPlayerBlock.useItem(songs, KEY, true, disc, false, FACING, 2000));
        assertEquals(1400, start(), "not re-inserted");
    }

    @Test
    void redstoneRisingPlaysFallingStops() {
        RecordPlayerBlock.inserted(songs, KEY, disc, FACING, 1000);
        assertFalse(RecordPlayerBlock.redstoneLatch(songs, KEY, true, false, 3000));
        assertEquals(-1, start());
        assertTrue(RecordPlayerBlock.redstoneLatch(songs, KEY, false, true, 5000));
        assertEquals(5000, start());
        assertTrue(RecordPlayerBlock.redstoneLatch(songs, KEY, true, true, 9000));
        assertEquals(5000, start(), "no edge, no restart");
        assertTrue(RecordPlayerBlock.redstoneLatch(null, KEY, false, true, 0), "POWERED follows the signal without a service");
    }

    @Test
    void breakingTopCellDropsDiscAndPlayerOnceAndRemovesSource() {
        RecordPlayerBlockEntity be = entity();
        be.setDisc(new ItemStack(Items.MUSIC_DISC_13));
        RecordPlayerBlock.inserted(songs, KEY, disc, FACING, 1000);
        BlockPos top = MultiblockShape.RECORD_PLAYER.cellPos(MAIN, FACING, 1);
        var plan = MultiblockRules.playerBreak(MultiblockShape.RECORD_PLAYER, top, FACING, 1, false);
        assertEquals(MAIN, plan.dropFrom(), "one record player item, from the main cell");
        assertEquals(List.of(MAIN), plan.removeSilently());
        // 主格被移除时（onRemove）：弹出唱片一次、来源移除
        List<ItemStack> drops = new ArrayList<>();
        RecordPlayerBlock.broken(songs, KEY, be, drops::add);
        RecordPlayerBlock.broken(songs, KEY, be, drops::add);
        assertEquals(1, drops.size());
        assertTrue(drops.get(0).is(Items.MUSIC_DISC_13));
        assertTrue(songs.sourceAt(KEY).isEmpty());
        assertTrue(songs.playingSongs().isEmpty());
        assertNull(MultiblockRules.playerBreak(MultiblockShape.RECORD_PLAYER, top, FACING, 1, true).dropFrom(), "creative: no item");
    }

    @Test
    void overrideClearedOnDiscChange() {
        RecordPlayerBlockEntity be = entity();
        UUID track = new UUID(0, 5);
        be.setDisc(new ItemStack(Items.MUSIC_DISC_13));
        be.overrides().put(track, new net.minecraft.world.phys.Vec3(1, 0, 1), 15f);
        assertTrue(be.overrides().get(track).isPresent());
        be.setDisc(new ItemStack(Items.MUSIC_DISC_CAT));
        assertTrue(be.overrides().get(track).isEmpty(), "new disc: overrides gone");
        be.overrides().put(track, net.minecraft.world.phys.Vec3.ZERO, 0f);
        be.takeDisc();
        assertTrue(be.overrides().isEmpty(), "eject / break: overrides gone");
    }

    @Test
    void overridesSurviveReloadWithSameDisc() {
        HolderLookup.Provider regs = VanillaRegistries.createLookup();
        RecordPlayerBlockEntity be = entity();
        UUID track = new UUID(0, 5);
        be.setDisc(new ItemStack(Items.MUSIC_DISC_13));
        be.overrides().put(track, new net.minecraft.world.phys.Vec3(1.5, 0, -1), 30f);
        RecordPlayerBlockEntity again = entity();
        again.loadWithComponents(be.saveWithoutMetadata(regs), regs);
        assertEquals(30f, again.overrides().get(track).orElseThrow().yaw());
    }

    @Test
    void reloadRestoresPlayingFlag() {
        HolderLookup.Provider regs = VanillaRegistries.createLookup();
        RecordPlayerBlockEntity be = entity();
        be.setDisc(new ItemStack(Items.MUSIC_DISC_13));
        be.playingChanged(false);
        CompoundTag tag = be.saveWithoutMetadata(regs);
        RecordPlayerBlockEntity again = entity();
        again.loadWithComponents(tag, regs);
        assertFalse(again.playing());
        assertTrue(again.disc().is(Items.MUSIC_DISC_13), "the disc survives a reload");
        assertEquals(Registration.OK, RecordPlayerBlock.loaded(songs, KEY, disc, FACING, again.playing(), 1000));
        assertEquals(-1, start(), "stopped before the reload: stays stopped");

        be.playingChanged(true);
        RecordPlayerBlockEntity on = entity();
        on.loadWithComponents(be.saveWithoutMetadata(regs), regs);
        assertTrue(on.playing());
    }

    @Test
    void chunkReloadKeepsStartWithoutRestartEvent() {
        RecordPlayerBlock.inserted(songs, KEY, disc, FACING, 1000);
        playback.clear();
        songs.unregister(KEY, snap.discId());                       // 区块卸载
        assertEquals(Registration.OK, RecordPlayerBlock.loaded(songs, KEY, disc, FACING, true, 60_000));
        assertEquals(1400, start(), "same run: the loop phase is kept");
        assertEquals(Registration.OK, RecordPlayerBlock.loaded(songs, KEY, disc, FACING, true, 70_000));
        assertEquals(1400, start(), "already registered: untouched");
        assertTrue(playback.isEmpty(), "chunk loads are not transport changes");
        assertEquals(1, songs.playingSongs().size());
    }

    @Test
    void firstLoadAfterRestartStartsQuietly() {
        assertEquals(Registration.OK, RecordPlayerBlock.loaded(songs, KEY, disc, FACING, true, 5000));
        assertEquals(5000 + SongService.COUNT_IN_LEAD_MS, start());
        assertTrue(playback.isEmpty());
        assertEquals(Registration.ABSENT, RecordPlayerBlock.loaded(songs, new DeskKey(OW, MAIN.east()),
                new MasterDisc(UUID.randomUUID(), "gone", 120, 4, 1, List.of()), FACING, true, 5000));
    }

    @Test
    void lampFollowsPlaying() {
        RecordPlayerBlock.inserted(songs, KEY, disc, FACING, 1000);
        assertEquals(List.of("true/OFF"), lamps);
        lamps.clear();
        RecordPlayerBlock.ejected(songs, KEY);
        assertEquals(List.of("false/OFF"), lamps);
    }

    /**
     * Task 9 复审：区块载入时登记失败（快照不在 = ABSENT、服务没起来 / 读盘出错 = RETRY）不会再试，
     * 存下来的"在放"和电源灯不能留着（灯亮却没声音）：清掉"在放"，灯由 setLevel 排的任务熄掉。成功时照旧。
     */
    @Test
    void failedChunkLoadClearsPlayingFlag() {
        RecordPlayerBlockEntity retry = entity();
        retry.playingChanged(true);
        assertEquals(Registration.RETRY, retry.reload(null, KEY, disc, FACING, 1000));
        assertFalse(retry.playing(), "no service: not playing any more");

        RecordPlayerBlockEntity absent = entity();
        absent.playingChanged(true);
        MasterDisc foreign = new MasterDisc(UUID.randomUUID(), "From another world", 120, 4, 1, List.of("Bob"));
        assertEquals(Registration.ABSENT, absent.reload(songs, KEY, foreign, FACING, 1000));
        assertFalse(absent.playing(), "snapshot gone: not playing");
        assertTrue(songs.sourceAt(KEY).isEmpty());

        RecordPlayerBlockEntity ok = entity();
        ok.playingChanged(true);
        assertEquals(Registration.OK, ok.reload(songs, KEY, disc, FACING, 1000));
        assertTrue(ok.playing(), "registered: keeps playing");
        assertEquals(1000 + SongService.COUNT_IN_LEAD_MS, start());
    }

    /**
     * Task 9 复审：创造模式放入再取出不能复制唱片。放入时总是从手里拿走一张（不按 consumeAndReturn 的"创造模式不扣"），
     * 取出时还回来的就是那一张。
     */
    @Test
    void insertTakesTheDiscFromTheHandEvenInCreative() {
        ItemStack hand = new ItemStack(Items.MUSIC_DISC_13);
        ItemStack slot = RecordPlayerBlock.takeFromHand(hand);
        assertTrue(hand.isEmpty(), "the hand no longer holds the disc");
        assertEquals(1, slot.getCount());
        assertTrue(slot.is(Items.MUSIC_DISC_13));
        RecordPlayerBlockEntity be = entity();
        be.setDisc(slot);
        assertSame(slot, be.takeDisc(), "ejecting gives back the one disc, no copy");
    }

    /**
     * 复审 Important 2：登记失败后排的熄灯任务的判断（纯函数）。已经重新登记、方块实体已移除、不是唱机主格、灯本来就灭，
     * 都不改（null）；否则返回灭灯的状态。
     */
    @Test
    void lampOffAfterFailedLoadGuard() {
        BlockState lit = block().defaultBlockState().setValue(RecordPlayerBlock.FACING, FACING).setValue(RecordPlayerBlock.PLAYING, true);
        BlockState off = RecordPlayerBlockEntity.lampOffAfterFailedLoad(false, false, lit);
        assertNotNull(off);
        assertFalse(off.getValue(RecordPlayerBlock.PLAYING));
        assertEquals(FACING, off.getValue(RecordPlayerBlock.FACING), "only the lamp changes");
        assertNull(RecordPlayerBlockEntity.lampOffAfterFailedLoad(true, false, lit), "registered again meanwhile (eject + insert)");
        assertNull(RecordPlayerBlockEntity.lampOffAfterFailedLoad(false, true, lit), "block entity gone");
        assertNull(RecordPlayerBlockEntity.lampOffAfterFailedLoad(false, false, lit.setValue(RecordPlayerBlock.PLAYING, false)), "already off");
        assertNull(RecordPlayerBlockEntity.lampOffAfterFailedLoad(false, false, lit.setValue(RecordPlayerBlock.CELL, 1)), "not the main cell");
        assertNull(RecordPlayerBlockEntity.lampOffAfterFailedLoad(false, false, Blocks.STONE.defaultBlockState()), "not a record player");
    }

    /** 复审 Important 1：渲染包围盒存在方块实体上，每帧不再新建。 */
    @Test
    void renderBoxIsCachedOnTheBlockEntity() {
        RecordPlayerBlockEntity be = entity();
        AABB box = be.renderBox();
        assertSame(box, be.renderBox());
        assertEquals(RecordPlayerBlockEntity.renderBox(MAIN), box);
    }
}
