package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.item.PedalItem;
import dev.riffcraft.menu.PedalboardMenu;
import dev.riffcraft.signal.BoardLayout;
import dev.riffcraft.signal.BoardSize;
import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/**
 * 效果器板（小 1 格 / 中 2 格 / 大 3 格）。主块（PART=0）在输入端（站在正面看的右端）并带方块实体，
 * 其余部分向玩家左手边延伸。信号从右（输入）往左（输出）流，槽位 0 最靠近输入。
 * 手持效果器右键：装上去。空手右键某个效果器：踩开关。潜行空手右键：打开效果器板界面。
 */
public class PedalboardBlock extends HorizontalDirectionalBlock implements EntityBlock, JackHost {
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, 2);
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(new double[]{0, 0, 1.5, 16, 2.5, 14.5});
    public static final MapCodec<PedalboardBlock> CODEC = simpleCodec(p -> new PedalboardBlock(BoardSize.SMALL, p));

    private final BoardSize size;

    public PedalboardBlock(BoardSize size, Properties props) {
        super(props);
        this.size = size;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(PART, 0));
    }

    public BoardSize size() { return size; }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING, PART); }

    /** 站在正面看，向左手边延伸的方向。 */
    public static Direction leftDir(Direction facing) { return facing.getClockWise(); }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction facing = ctx.getHorizontalDirection().getOpposite();
        BlockPos pos = ctx.getClickedPos();
        for (int i = 1; i < size.width(); i++) {
            if (!ctx.getLevel().getBlockState(pos.relative(leftDir(facing), i)).canBeReplaced(ctx)) {
                if (!ctx.getLevel().isClientSide && ctx.getPlayer() != null) {
                    ctx.getPlayer().displayClientMessage(Component.translatable("message.riffcraft.board_no_space", size.width()), true);
                }
                return null;
            }
        }
        return defaultBlockState().setValue(FACING, facing).setValue(PART, 0);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) return;
        Direction left = leftDir(state.getValue(FACING));
        for (int i = 1; i < size.width(); i++) level.setBlock(pos.relative(left, i), state.setValue(PART, i), 3);
    }

    @Override
    public BlockPos masterPos(BlockState state, BlockPos pos) {
        return pos.relative(leftDir(state.getValue(FACING)), -state.getValue(PART));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == 0 ? new PedalboardBlockEntity(pos, state) : null;
    }

    /** 点击位置 → 整块板上的"观众坐标"（0 = 最左，width = 最右）。 */
    private double viewerX(BlockState state, BlockPos pos, Vec3 hit) {
        BlockPos master = masterPos(state, pos);
        double[] l = Shapes.toLocal(state.getValue(FACING), hit.x - master.getX(), hit.z - master.getZ());
        return size.width() - l[0];   // 模型 x = width − 观众 x（主块在观众右端）
    }

    /** 根据点击位置找到对应的槽位，找不到返回 -1。 */
    private int slotAt(BlockState state, BlockPos pos, BlockHitResult hit) {
        BlockPos master = masterPos(state, pos);
        double[] l = Shapes.toLocal(state.getValue(FACING), hit.getLocation().x - master.getX(), hit.getLocation().z - master.getZ());
        double v = size.width() - l[0], z = l[1];
        double[][] slots = BoardLayout.slots(size);
        int best = -1;
        double bestD = 0.2 * 0.2;
        for (int i = 0; i < slots.length; i++) {
            double dx = v - slots[i][0], dz = (z - slots[i][1]) * 0.6;
            double d = dx * dx + dz * dz;
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof PedalItem)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        BlockPos master = masterPos(state, pos);
        if (!(level.getBlockEntity(master) instanceof PedalboardBlockEntity be)) return ItemInteractionResult.FAIL;
        if (!level.isClientSide) {
            int target = slotAt(state, pos, hit);
            if (target < 0 || !be.inventory().getStackInSlot(target).isEmpty()) target = be.firstEmptySlot();
            if (target < 0) {
                player.displayClientMessage(Component.translatable("message.riffcraft.board_full"), true);
                return ItemInteractionResult.CONSUME;
            }
            be.inventory().setStackInSlot(target, stack.copyWithCount(1));
            if (!player.getAbilities().instabuild) stack.shrink(1);
            level.playSound(null, pos, SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.BLOCKS, 0.8f, 1.2f);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        BlockPos master = masterPos(state, pos);
        if (!(level.getBlockEntity(master) instanceof PedalboardBlockEntity be)) return InteractionResult.PASS;
        int slot = slotAt(state, pos, hit);
        boolean onPedal = slot >= 0 && !be.inventory().getStackInSlot(slot).isEmpty();
        switch (BoardRules.click(player.isSecondaryUseActive(), onPedal)) {
            case TOGGLE -> {
                if (!level.isClientSide) be.toggleSlot(slot);   // 踩开关
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            case KNOBS -> {
                if (level.isClientSide) dev.riffcraft.client.ClientAccess.openBoardPedalScreen(master, slot);   // 调这个效果器的旋钮
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            case BOARD_MENU -> { }
        }
        if (!level.isClientSide) {
            player.openMenu(new SimpleMenuProvider(
                    (id, inv, p) -> new PedalboardMenu(id, inv, master),
                    Component.translatable(getDescriptionId())), buf -> {
                        buf.writeBlockPos(master);
                        buf.writeVarInt(level.getBlockEntity(master) instanceof PedalboardBlockEntity pb ? pb.inventory().getSlots() : size.slotCount());
                    });
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.player.Player player) {
        if (player.isCreative() && level.getBlockEntity(masterPos(state, pos)) instanceof PedalboardBlockEntity be) be.creativeBreak = true;
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock())) {
            // 主块：掉落板子本身和上面所有效果器
            if (level.getBlockEntity(pos) instanceof PedalboardBlockEntity be) {
                for (int i = 0; i < be.inventory().getSlots(); i++) {
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.3, pos.getZ() + 0.5, be.inventory().getStackInSlot(i));
                }
                if (!be.creativeBreak) {        // 创造模式拆掉不掉板子本身（与原版方块一致），上面的效果器照常掉
                    Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.3, pos.getZ() + 0.5, new ItemStack(asItem()));
                }
            }
            // 拆掉其余部分，不留残块
            BlockPos master = masterPos(state, pos);
            Direction left = leftDir(state.getValue(FACING));
            for (int i = 0; i < size.width(); i++) {
                BlockPos p = master.relative(left, i);
                if (!p.equals(pos) && level.getBlockState(p).is(this)) level.setBlock(p, Blocks.AIR.defaultBlockState(), 35);
            }
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    // ---------- 插口：输入在右端，输出在左端 ----------
    @Override
    public Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type) {
        if (type.speaker()) return null;
        return viewerX(state, pos, hit) >= size.width() / 2.0 ? Jack.IN : Jack.OUT;
    }

    @Override
    public boolean hasJack(BlockState state, Jack jack) { return state.getValue(PART) == 0 && (jack == Jack.IN || jack == Jack.OUT); }

    @Override
    public Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack) {
        double v = jack == Jack.IN ? BoardLayout.inputX(size) : BoardLayout.outputX(size);
        return JackHost.local(state, pos, size.width() - v, 1.5, 0.5);
    }

    @Override
    public SignalGraph.NodeKind nodeKind() { return SignalGraph.NodeKind.BOARD; }
}
