package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.multi.MultiblockBlock;
import dev.riffcraft.block.multi.MultiblockShape;
import dev.riffcraft.jam.disc.MasterDisc;
import dev.riffcraft.jam.disc.PlayerDiscHands;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.Registration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 唱机（"SPINWELL SW-12"）：单格设备，只剩黑胶唱机本体（cell 0，带方块实体），坐在方块底面上，{@link MultiblockShape#RECORD_PLAYER}。
 * 改版前是 Hi-Fi 柜 + 唱机的 1 × 2 整套，老存档载入后由方块实体迁移掉上面那格（见 {@link RecordPlayerBlockEntity#migrateLayout}）。
 * 手持母带唱片右键放入（快照登记成只读来源，开始循环演奏），
 * 空手右键取出。红石只看主格：上升沿播放、下降沿停止，不受权限限制。没有界面，谁都能用（像原版唱片机）。
 * 方块状态 playing（电源灯）只在主格上有意义，由服务器的换灯出口（{@link SongService#lamps}）改。
 * 唱盘、唱片、唱臂由方块实体渲染器画（Task 10）；外观由 tools/gen_turntable.py 生成。
 */
public class RecordPlayerBlock extends MultiblockBlock {
    public static final MapCodec<RecordPlayerBlock> CODEC = simpleCodec(RecordPlayerBlock::new);
    /** 取值范围保持 0..1（老存档里的老格子仍是合法状态）；现在的形状只有格 0，格 1 是待迁移清掉的老格子。 */
    public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, 1);
    /** 上一次看到的红石信号，用来判断边沿（外观不变）。 */
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    /** 在放：电源灯亮。 */
    public static final BooleanProperty PLAYING = BooleanProperty.create("playing");

    /**
     * 碰撞箱（朝北、格内坐标），与 tools/gen_compact.py 一致：唱机本体坐在底面上，底座 z 1.5…14、铰链到 14.5，
     * 唱盘、唱臂最高约 5（取到 7 留出余量）。
     */
    private static final Map<Direction, VoxelShape> SHAPE = Shapes.horizontal(new double[]{0, 0, 1.5, 16, 7, 14.5});

    public RecordPlayerBlock(Properties props) {
        super(props, MultiblockShape.RECORD_PLAYER);
        registerDefaultState(defaultBlockState().setValue(POWERED, false).setValue(PLAYING, false));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected MultiblockShape legacyShape() { return MultiblockShape.LEGACY_RECORD_PLAYER; }

    @Override
    public IntegerProperty cellProperty() { return CELL; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        super.createBlockStateDefinition(b);
        b.add(POWERED, PLAYING);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState s = super.getStateForPlacement(ctx);
        // 放在已有信号旁边：记下当前信号，之后的变化才触发
        return s == null ? null : s.setValue(POWERED, ctx.getLevel().hasNeighborSignal(ctx.getClickedPos()));
    }

    @Override
    protected VoxelShape cellShape(Direction facing, int cell) { return SHAPE.get(facing); }

    @Override
    protected BlockEntity newMainEntity(BlockPos pos, BlockState state) { return new RecordPlayerBlockEntity(pos, state); }

    // ───────────── 交互（任一格都转发到主格） ─────────────

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (cell(state) >= shape().size()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;   // 改版前遗留的老格子
        BlockPos main = main(state, pos);
        if (!(level.getBlockEntity(main) instanceof RecordPlayerBlockEntity be)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        boolean master = stack.is(ModRegistry.MASTER_DISC.get());
        if (!master || !be.disc().isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;   // 槽里有唱片：按空手取出
        if (level.isClientSide) return ItemInteractionResult.SUCCESS;
        MasterDisc data = stack.get(ModRegistry.MASTER_DISC_DATA.get());
        Use r = useItem(SongService.get(), DeskKey.of(level, main), true, data, true, mainFacing(level, main, state), SongService.nowMs());
        if (r == Use.INSERTED) {
            be.setDisc(takeFromHand(stack));
            if (player instanceof ServerPlayer sp) dev.riffcraft.guide.Milestones.grant(sp, dev.riffcraft.guide.Milestones.DISC_PLAYED);
            player.displayClientMessage(Component.translatable("riffcraft.record_player.inserted", title(data)), true);
        } else {
            player.displayClientMessage(Component.translatable("riffcraft.record_player.missing"), true);
        }
        return ItemInteractionResult.CONSUME;
    }

    /** 空手右键：打开唱机面板（没有唱片也开，面板里写"没有唱片"）；取出唱片在面板里（{@link #ejectTo}）。 */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (cell(state) >= shape().size()) return InteractionResult.PASS;     // 改版前遗留的老格子：不开面板、不发状态
        BlockPos main = main(state, pos);
        if (level.isClientSide) {
            dev.riffcraft.client.ClientAccess.openRecordPlayer(main);
        } else {
            SongService songs = SongService.get();
            if (songs != null) songs.sendState(DeskKey.of(level, main), player.getUUID());   // 不等补发，面板马上有内容
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** 面板的"取出唱片"（服务器端，前置检查已过）：来源移除、唱片交给玩家（手满了就掉在地上）。槽是空的什么也不做。 */
    public static void ejectTo(Level level, BlockPos main, ServerPlayer player) {
        if (!(level.getBlockEntity(main) instanceof RecordPlayerBlockEntity be) || be.disc().isEmpty()) return;
        ejected(SongService.get(), DeskKey.of(level, main));
        ItemStack disc = be.takeDisc();
        PlayerDiscHands.give(player, disc);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moving) {
        super.neighborChanged(state, level, pos, block, from, moving);
        if (level.isClientSide || cell(state) != 0) return;
        boolean was = state.getValue(POWERED);
        boolean powered = redstoneLatch(SongService.get(), DeskKey.of(level, pos), was, level.hasNeighborSignal(pos), SongService.nowMs());
        // 重新读方块状态：redstoneLatch 里服务已经改过灯（playing），不能用旧的 state 把灯盖回去
        BlockState now = level.getBlockState(pos);
        if (powered != was && now.is(this)) level.setBlock(pos, now.setValue(POWERED, powered), Block.UPDATE_CLIENTS);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        // 只在主格真正拆掉时（玩家、爆炸、/setblock）弹出唱片、移除来源；同一方块换状态（灯、红石）不算。区块卸载不走这里。
        if (!level.isClientSide && cell(state) == 0 && !state.is(newState.getBlock())
                && level.getBlockEntity(pos) instanceof RecordPlayerBlockEntity be) {
            broken(SongService.get(), DeskKey.of(level, pos), be,
                    disc -> Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5, disc));
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    /**
     * 放入时从手里拿走一张唱片，创造模式也拿（不用 consumeAndReturn：它在创造模式下不扣，放入再取出就复制了一张）。
     */
    static ItemStack takeFromHand(ItemStack held) { return held.split(1); }

    private static Direction mainFacing(Level level, BlockPos main, BlockState fallback) {
        BlockState s = level.getBlockState(main);
        return (s.getBlock() instanceof RecordPlayerBlock ? s : fallback).getValue(FACING);
    }

    private static Component title(MasterDisc d) {
        return d.name().isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled") : Component.literal(d.name());
    }

    // ───────────── 与歌服务的约定（纯逻辑，测试直接调用） ─────────────

    /** 手持物品右键的结果：PASS = 不处理（交给空手逻辑），INSERTED = 放进去了，MISSING = 快照不在 / 唱片无效，唱片留在手上。 */
    public enum Use { PASS, INSERTED, MISSING }

    /**
     * 手持物品右键（主格坐标 key）：masterItem = 手里是母带唱片，data = 它的组件（没有组件的母带唱片无效），
     * slotEmpty = 唱片槽空。只有登记成功（OK）才算放进去。
     */
    static Use useItem(SongService songs, DeskKey key, boolean masterItem, @Nullable MasterDisc data, boolean slotEmpty,
                       Direction facing, long now) {
        if (!masterItem || !slotEmpty) return Use.PASS;
        return inserted(songs, key, data, facing, now) == Registration.OK ? Use.INSERTED : Use.MISSING;
    }

    /** 放入唱片：登记成只读来源并开始放（开始时刻 = now + 400 ms）。没有组件 = ABSENT；服务没在运行 = RETRY。 */
    public static Registration inserted(SongService songs, DeskKey key, @Nullable MasterDisc disc, Direction facing, long now) {
        if (disc == null) return Registration.ABSENT;
        if (songs == null) return Registration.RETRY;
        return songs.registerPlayer(key, disc.discId(), facing, true, now);
    }

    /** 区块载入（读完 NBT 之后）时唱机里有唱片：安静地重新登记（{@link SongService#loadPlayer}），playing = 存下来的"在放"。 */
    public static Registration loaded(SongService songs, DeskKey key, @Nullable MasterDisc disc, Direction facing, boolean playing, long now) {
        return loaded(songs, key, disc, facing, playing, now, null);
    }

    /** 同上，带上方块实体存下来的站位覆盖。 */
    public static Registration loaded(SongService songs, DeskKey key, @Nullable MasterDisc disc, Direction facing, boolean playing, long now,
                                      @Nullable dev.riffcraft.jam.disc.PlayerOverrides overrides) {
        if (disc == null) return Registration.ABSENT;
        if (songs == null) return Registration.RETRY;
        return songs.loadPlayer(key, disc.discId(), facing, playing, now, overrides);
    }

    /** 取出唱片：来源移除（在放的话停止），灯熄灭。 */
    public static void ejected(SongService songs, DeskKey key) {
        if (songs != null) songs.ejectPlayer(key);
    }

    /** 红石锁存，和录音台同一个语义：只在边沿上播放 / 停止（songs 为 null 时只跟踪信号）。返回新的 POWERED 值。 */
    public static boolean redstoneLatch(SongService songs, DeskKey key, boolean was, boolean now, long nowMs) {
        if (was != now && songs != null) songs.redstone(key, now, nowMs);
        return now;
    }

    /** 主格被拆掉：弹出唱片（交给 drop，恰好一次），来源移除。 */
    static void broken(SongService songs, DeskKey key, RecordPlayerBlockEntity be, Consumer<ItemStack> drop) {
        ejected(songs, key);
        ItemStack disc = be.takeDisc();
        if (!disc.isEmpty()) drop.accept(disc);
    }
}
