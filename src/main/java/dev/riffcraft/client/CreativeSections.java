package dev.riffcraft.client;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.block.AmpHeadBlock;
import dev.riffcraft.block.CabinetBlock;
import dev.riffcraft.block.PedalboardBlock;
import dev.riffcraft.catalog.SectionLayout;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.PedalItem;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 创造模式 RiffCraft 标签页分段：电吉他 / 木吉他 / 效果器 / 效果器板 / 音箱 / 连接线与配件，
 * 每段上方一整行标题。做法：在物品列表里插入整行空位，再在空行上画标题。
 */
@EventBusSubscriber(modid = RiffCraft.MODID, value = Dist.CLIENT)
public final class CreativeSections {
    private CreativeSections() {}

    private static final String[] KEYS = {"electric", "acoustic", "pedals", "boards", "amps", "accessories"};
    private static final int COLUMNS = 9, VISIBLE_ROWS = 5;

    private static Field selectedTab, scrollOffs;
    private static List<Integer> lastSizes = List.of();

    static {
        try {
            selectedTab = CreativeModeInventoryScreen.class.getDeclaredField("selectedTab");
            selectedTab.setAccessible(true);
            scrollOffs = CreativeModeInventoryScreen.class.getDeclaredField("scrollOffs");
            scrollOffs.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            RiffCraft.LOG.warn("Creative tab sections disabled: {}", e.toString());
        }
    }

    private static boolean ourTab() {
        try {
            return selectedTab != null && selectedTab.get(null) == ModRegistry.TAB.get();
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    static int section(ItemStack s) {
        if (s.getItem() instanceof GuitarItem g) return g.isAcoustic() ? 1 : 0;
        if (s.getItem() instanceof PedalItem) return 2;
        if (s.getItem() instanceof BlockItem b) {
            if (b.getBlock() instanceof PedalboardBlock) return 3;
            if (b.getBlock() instanceof AmpHeadBlock || b.getBlock() instanceof CabinetBlock) return 4;
        }
        return 5;
    }

    /** 每帧绘制前：如果物品列表还没分段（切换标签页后会被重置），就重排。 */
    @SubscribeEvent
    public static void beforeRender(ScreenEvent.Render.Pre e) {
        if (!(e.getScreen() instanceof CreativeModeInventoryScreen screen) || !ourTab()) return;
        var items = screen.getMenu().items;
        if (items.isEmpty() || items.get(0).isEmpty()) return;   // 已经分过段（第一格是标题空位）
        List<List<ItemStack>> groups = new ArrayList<>();
        for (int i = 0; i < KEYS.length; i++) groups.add(new ArrayList<>());
        for (ItemStack s : items) if (!s.isEmpty()) groups.get(section(s)).add(s);
        List<Integer> sizes = new ArrayList<>();
        List<ItemStack> flat = new ArrayList<>();
        for (var g : groups) { sizes.add(g.size()); flat.addAll(g); }
        items.clear();
        for (int idx : SectionLayout.layout(sizes, COLUMNS)) items.add(idx >= 0 ? flat.get(idx) : ItemStack.EMPTY);
        lastSizes = sizes;
        try {
            screen.getMenu().scrollTo(scrollOffs == null ? 0f : (float) scrollOffs.get(screen));
        } catch (IllegalAccessException ignored) {
            screen.getMenu().scrollTo(0f);
        }
    }

    /** 绘制后：在可见的标题行上画分类名。 */
    @SubscribeEvent
    public static void afterRender(ScreenEvent.Render.Post e) {
        if (!(e.getScreen() instanceof CreativeModeInventoryScreen screen) || !ourTab() || lastSizes.isEmpty()) return;
        var items = screen.getMenu().items;
        if (items.isEmpty() || !items.get(0).isEmpty()) return;
        int totalRows = (items.size() + COLUMNS - 1) / COLUMNS;
        float scroll;
        try {
            scroll = scrollOffs == null ? 0f : (float) scrollOffs.get(screen);
        } catch (IllegalAccessException ex) {
            scroll = 0f;
        }
        int firstRow = Math.max(0, (int) (scroll * (totalRows - VISIBLE_ROWS) + 0.5f));
        var g = e.getGuiGraphics();
        var font = screen.getMinecraft().font;
        int left = screen.getGuiLeft(), top = screen.getGuiTop();
        for (int[] h : SectionLayout.headerRows(lastSizes, COLUMNS)) {
            int r = h[0] - firstRow;
            if (r < 0 || r >= VISIBLE_ROWS) continue;
            int x = left + 9, y = top + 18 + r * 18;
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            g.fill(x - 1, y - 1, x + COLUMNS * 18 - 1, y + 17, 0xF0303036);
            g.fill(x - 1, y + 16, x + COLUMNS * 18 - 1, y + 17, 0xFFC8A040);
            g.drawString(font, Component.translatable("section.riffcraft." + KEYS[h[1]]), x + 4, y + 5, 0xFFF0E6C8, false);
            g.pose().popPose();
        }
    }
}
