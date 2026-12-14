package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * 多方块的通用基类（录音台、唱机、刻录机）：像床一样整体放下、整体拆掉、整体掉落一个物品，只有主格（cell 0）有方块实体。
 * 规则都在 {@link MultiblockRules}，这里只做调用和世界读写。
 * <ul>
 *   <li>放置：所有格子都可替换才能放（不能放时返回 null，物品不扣），放下后其余格子由 setPlacedBy 补上。</li>
 *   <li>玩家拆任意一格：其余格子不掉落地移除；生存模式拆非主格时从主格掉一次，拆主格由战利品表（cell=0 条件）掉。</li>
 *   <li>非玩家原因少了一格（爆炸、/setblock）：非主格看到主格没了就变空气；主格看到缺格就排 1 tick 检查，
 *       在 tick 里 destroyBlock(主格, true) 掉一次。</li>
 *   <li>活塞推不动；每一格都算实心，流水冲不掉；中键取方块给同一个物品（原版默认）。交互请用 {@link #main} 转发到主格。</li>
 *   <li>因为实现了 EntityBlock，每一格的方块状态都报 {@code hasBlockEntity() == true}，但只有主格真的创建方块实体
 *       （其余格 newBlockEntity 返回 null，原版允许）。别假设每一格都有方块实体——先用 {@link #main} 找主格。</li>
 * </ul>
 * 子类：每个子类一个静态常量 {@code CELL = IntegerProperty.create("cell", 0, n - 1)}，由 {@link #cellProperty()} 返回
 * （父类构造时就会用到，所以必须是静态常量）；加别的方块状态属性时覆盖 createBlockStateDefinition 并先调 super。
 */
public abstract class MultiblockBlock extends HorizontalDirectionalBlock implements EntityBlock {
    private final MultiblockShape shape;

    protected MultiblockBlock(Properties props, MultiblockShape shape) {
        super(baseProperties(props));
        this.shape = shape;
        if (cellProperty().getPossibleValues().size() != shape.size()) {
            throw new IllegalArgumentException("cell property must have " + shape.size() + " values");
        }
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(cellProperty(), 0));
    }

    /**
     * 所有多方块共用的属性：活塞推不动；每一格都算实心（forceSolidOn）——上排格子的碰撞箱只包住实际部件，
     * 不算实心的话流水会把它当成可替换的格子冲掉，整套就跟着拆了。
     */
    static Properties baseProperties(Properties props) {
        return props.pushReaction(PushReaction.BLOCK).forceSolidOn();
    }

    public MultiblockShape shape() { return shape; }

    /** 本方块的格号属性（静态常量）。 */
    public abstract IntegerProperty cellProperty();

    /** 朝 facing 时第 cell 格的碰撞箱 / 选中框。 */
    protected abstract VoxelShape cellShape(Direction facing, int cell);

    /** 主格的方块实体。 */
    protected abstract BlockEntity newMainEntity(BlockPos pos, BlockState state);

    /** 主格缺格时是否按旧方块处理（补格或保持只有主格），默认否；只有录音台（J2 的单格旧存档）覆盖。 */
    protected boolean legacy(Level level, BlockPos main) { return false; }

    /** 旧方块（{@link #legacy}）的缺格刚在 tick 里补上之后调用（例如录音台写 multi 标记），默认什么都不做。 */
    protected void filled(ServerLevel level, BlockPos main, BlockState mainState) {}

    /** 旧方块缺的格子被占、只能保持只有主格时调用（例如录音台打一次日志），默认什么都不做。 */
    protected void keptLone(ServerLevel level, BlockPos main) {}

    public int cell(BlockState state) { return state.getValue(cellProperty()); }

    /** 交互都转发到主格：给任一格的状态和坐标，返回主格坐标（不是多方块时原样返回）。 */
    public static BlockPos main(BlockState s, BlockPos p) {
        if (!(s.getBlock() instanceof MultiblockBlock b)) return p;
        return b.shape.mainOf(p, s.getValue(FACING), b.cell(s));
    }

    protected Cells cells(LevelReader level) { return new LevelCells(level, this, FACING, cellProperty()); }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING, cellProperty()); }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction f = ctx.getHorizontalDirection().getOpposite();
        BlockPos clicked = ctx.getClickedPos();
        Cells world = cells(ctx.getLevel());
        // 点中的那格原版已经按放置上下文判过能不能替换（例如雪层），这里只认它
        Cells w = new Cells() {
            @Override public boolean replaceable(BlockPos p) { return p.equals(clicked) || world.replaceable(p); }

            @Override public boolean isCell(BlockPos p, Direction facing, int i) { return world.isCell(p, facing, i); }

            @Override public boolean loaded(BlockPos p) { return world.loaded(p); }
        };
        if (!MultiblockRules.canPlace(w, shape, clicked, f)) return null;
        return defaultBlockState().setValue(FACING, f).setValue(cellProperty(), 0);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide) return;
        Direction f = state.getValue(FACING);
        for (int i = 1; i < shape.size(); i++) {
            level.setBlock(shape.cellPos(pos, f, i), state.setValue(cellProperty(), i), Block.UPDATE_ALL);
        }
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction dir, BlockState neighborState, LevelAccessor level,
                                     BlockPos pos, BlockPos neighborPos) {
        Direction f = state.getValue(FACING);
        int i = cell(state);
        switch (MultiblockRules.siblingChanged(cells(level), shape, pos, f, i)) {
            case REMOVE_SELF -> { return Blocks.AIR.defaultBlockState(); }
            case CHECK_MAIN -> level.scheduleTick(pos, this, 1);
            // 对角格（和主格不相邻）的变化只有相邻的非主格收得到：替主格排一次检查（主格没加载时不排），完整就什么都不做
            case KEEP -> MultiblockRules.mainCheckFor(cells(level), shape, pos, f, i, neighborPos)
                    .ifPresent(main -> level.scheduleTick(main, this, 1));
        }
        return super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (cell(state) != 0) return;
        Direction f = state.getValue(FACING);
        switch (MultiblockRules.mainCheck(cells(level), shape, pos, f, legacy(level, pos))) {
            case DESTROY -> level.destroyBlock(pos, true);       // 主格按战利品表掉 1 个；其余格子看到主格没了自己变空气
            case FILL -> {
                Cells w = cells(level);
                for (int i = 1; i < shape.size(); i++) {
                    BlockPos p = shape.cellPos(pos, f, i);
                    if (!w.isCell(p, f, i)) level.setBlock(p, state.setValue(cellProperty(), i), Block.UPDATE_ALL);
                }
                filled(level, pos, state);
            }
            case KEEP_LONE -> keptLone(level, pos);
            case OK -> { }
        }
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            Direction f = state.getValue(FACING);
            var plan = MultiblockRules.playerBreak(shape, pos, f, cell(state), player.isCreative());
            if (plan.dropFrom() != null) {
                BlockState mainState = level.getBlockState(plan.dropFrom());
                // 和原版一样：工具不对就不掉（本模组的多方块不要求工具，这里只是保持一致）
                if (mainState.is(this) && player.hasCorrectToolForDrops(mainState)) {
                    Block.dropResources(mainState, level, plan.dropFrom(), level.getBlockEntity(plan.dropFrom()),
                            player, player.getMainHandItem());
                }
            }
            for (BlockPos p : plan.removeSilently()) {
                if (level.getBlockState(p).is(this)) {
                    level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
                }
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return cellShape(state.getValue(FACING), cell(state));
    }

    @Override
    public final @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return cell(state) == 0 ? newMainEntity(pos, state) : null;
    }
}
