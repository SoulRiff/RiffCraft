package dev.riffcraft.fabric.mixin;

import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.CreativeModeTab;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 创造模式标签页分段要读的私有字段（Fabric 生产环境是 intermediary 名，不能按 mojmap 名反射）。 */
@Mixin(CreativeModeInventoryScreen.class)
public interface CreativeModeInventoryScreenAccessor {
    @Accessor("selectedTab")
    static CreativeModeTab riffcraft$getSelectedTab() { throw new AssertionError(); }

    @Accessor("scrollOffs")
    float riffcraft$getScrollOffs();
}
