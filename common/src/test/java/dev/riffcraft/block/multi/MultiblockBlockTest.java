package dev.riffcraft.block.multi;

import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.material.PushReaction;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 多方块的方块属性。测试里造不出 Block（注册表已冻结），所以直接看基类加到 Properties 上的设置：
 * 每一格都算实心（流水冲不掉碰撞箱很小的上排格子，否则整套会被冲掉），活塞推不动。
 */
class MultiblockBlockTest {
    static Object field(Properties p, String name) throws ReflectiveOperationException {
        Field f = Properties.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(p);
    }

    @Test
    void everyCellSolidSoFluidsCannotReplaceIt() throws ReflectiveOperationException {
        Properties p = MultiblockBlock.baseProperties(Properties.of().noOcclusion());
        assertEquals(true, field(p, "forceSolidOn"));
        assertEquals(false, field(p, "forceSolidOff"));
    }

    @Test
    void pistonsCannotPush() throws ReflectiveOperationException {
        assertEquals(PushReaction.BLOCK, field(MultiblockBlock.baseProperties(Properties.of()), "pushReaction"));
    }
}
