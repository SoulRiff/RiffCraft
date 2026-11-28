package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;

/** 玻璃吉他展示柜：两格高。 */
public class GuitarDisplayCaseBlock extends TallGuitarDisplayBlock {
    public static final MapCodec<GuitarDisplayCaseBlock> CODEC = simpleCodec(GuitarDisplayCaseBlock::new);

    public GuitarDisplayCaseBlock(Properties props) {
        super(props, new double[]{0, 0, 0, 16, 16, 16});
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }
}
