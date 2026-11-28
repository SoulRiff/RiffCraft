package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;

/** 地面三脚吉他架：两格高（立杆和琴颈卡口在上半格），正面朝放置的玩家。 */
public class GuitarStandBlock extends TallGuitarDisplayBlock {
    public static final MapCodec<GuitarStandBlock> CODEC = simpleCodec(GuitarStandBlock::new);

    public GuitarStandBlock(Properties props) {
        super(props, new double[]{3, 0, 3, 13, 16, 13});
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }
}
