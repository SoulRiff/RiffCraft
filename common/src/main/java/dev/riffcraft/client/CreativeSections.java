package dev.riffcraft.client;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.block.AmpHeadBlock;
import dev.riffcraft.block.CabinetBlock;
import dev.riffcraft.block.PedalboardBlock;
import dev.riffcraft.block.RecordPlayerBlock;
import dev.riffcraft.block.RecordingDeskBlock;
import dev.riffcraft.catalog.SectionLayout;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.MasterDiscItem;
import dev.riffcraft.item.PedalItem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 创造模式 RiffCraft 标签页分段：电吉他 / 木吉他 / 效果器 / 效果器板 / 音箱 / 录音 / 连接线与配件，
 * 每段上方一整行标题。做法：在物品列表里插入整行空位，再在空行上画标题。
 */
public final class CreativeSections {
    private CreativeSections() {}

    private static final String[] KEYS = {"electric", "acoustic", "pedals", "boards", "amps", "studio", "accessories"};
    private static final int COLUMNS = 9, VISIBLE_ROWS = 5;

    private static List<Integer> lastSizes = List.of();

    /**
     * 读取创造模式界面的非公开状态。默认实现按 mojmap 字段名反射（NeoForge 运行时就是 mojmap 名）；
     * Fabric 生产环境是 intermediary 名，反射找不到，由 Fabric 端用 mixin @Accessor 换掉（{@link #setAccess}）。
     */
    public interface Access {
        /** 当前选中的标签页；读不到时 null（不分段）。 */
        CreativeModeTab selectedTab();

        /** 滚动位置 0..1。 */
        float scrollOffs(CreativeModeInventoryScreen screen);

        int leftPos(CreativeModeInventoryScreen screen);

        int topPos(CreativeModeInventoryScreen screen);
    }

    private static Access access;

    /** 由加载器在客户端初始化时调用；不调用则首次使用时退回反射实现。 */
    public static void setAccess(Access a) { access = a; }

    private static Access access() {
        if (access == null) access = new ReflectionAccess();
        return access;
    }

    /** 拆模块前的反射读取方式，原样保留（NeoForge 用它）。 */
    private static final class ReflectionAccess implements Access {
        private Field selectedTab, scrollOffs;
        /** 原版 AbstractContainerScreen 的 leftPos/topPos 是 protected（NeoForge 另加了 getGuiLeft/Top，common 里用不到），这里反射读取。 */
        private Field leftPos, topPos;

        ReflectionAccess() {
            try {
                selectedTab = CreativeModeInventoryScreen.class.getDeclaredField("selectedTab");
                selectedTab.setAccessible(true);
                scrollOffs = CreativeModeInventoryScreen.class.getDeclaredField("scrollOffs");
                scrollOffs.setAccessible(true);
            } catch (ReflectiveOperationException e) {
                selectedTab = scrollOffs = null;
                RiffCraft.LOG.warn("Creative tab sections disabled: {}", e.toString());
            }
            try {
                leftPos = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class.getDeclaredField("leftPos");
                leftPos.setAccessible(true);
                topPos = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class.getDeclaredField("topPos");
                topPos.setAccessible(true);
            } catch (ReflectiveOperationException e) {
                leftPos = topPos = null;
            }
        }

        @Override public CreativeModeTab selectedTab() {
            try {
                return selectedTab == null ? null : (CreativeModeTab) selectedTab.get(null);
            } catch (IllegalAccessException e) {
                return null;
            }
        }

        @Override public float scrollOffs(CreativeModeInventoryScreen screen) {
            try {
                return scrollOffs == null ? 0f : (float) scrollOffs.get(screen);
            } catch (IllegalAccessException e) {
                return 0f;
            }
        }

        @Override public int leftPos(CreativeModeInventoryScreen screen) { return guiPos(leftPos, screen, (screen.width - 195) / 2); }

        @Override public int topPos(CreativeModeInventoryScreen screen) { return guiPos(topPos, screen, (screen.height - 136) / 2); }

        private static int guiPos(Field f, CreativeModeInventoryScreen screen, int fallback) {
            try {
                return f == null ? fallback : f.getInt(screen);
            } catch (IllegalAccessException e) {
                return fallback;
            }
        }
    }

    private static boolean ourTab() {
        return access().selectedTab() == ModRegistry.TAB.get();
    }

    static int section(ItemStack s) {
        if (s.getItem() instanceof GuitarItem g) return g.isAcoustic() ? 1 : 0;
        if (s.getItem() instanceof PedalItem) return 2;
        if (s.getItem() instanceof MasterDiscItem || s.is(ModRegistry.BLANK_DISC.get())) return 5;   // 唱片和录音台同在"录音"段
        if (s.getItem() instanceof BlockItem b) {
            if (b.getBlock() instanceof PedalboardBlock) return 3;
            if (b.getBlock() instanceof AmpHeadBlock || b.getBlock() instanceof CabinetBlock) return 4;
            if (b.getBlock() instanceof RecordingDeskBlock || b.getBlock() instanceof RecordPlayerBlock
                    || b.getBlock() instanceof dev.riffcraft.block.DiscBurnerBlock) return 5;   // 录音台、唱机、刻录机
        }
        return 6;
    }

    /** 每帧绘制前：如果物品列表还没分段（切换标签页后会被重置），就重排。 */
    public static void beforeRender(Screen current) {
        if (!(current instanceof CreativeModeInventoryScreen screen) || !ourTab()) return;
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
        screen.getMenu().scrollTo(access().scrollOffs(screen));
    }

    /** 绘制后：在可见的标题行上画分类名。 */
    public static void afterRender(Screen current, GuiGraphics g) {
        if (!(current instanceof CreativeModeInventoryScreen screen) || !ourTab() || lastSizes.isEmpty()) return;
        var items = screen.getMenu().items;
        if (items.isEmpty() || !items.get(0).isEmpty()) return;
        int totalRows = (items.size() + COLUMNS - 1) / COLUMNS;
        float scroll = access().scrollOffs(screen);
        int firstRow = Math.max(0, (int) (scroll * (totalRows - VISIBLE_ROWS) + 0.5f));
        var font = net.minecraft.client.Minecraft.getInstance().font;
        int left = access().leftPos(screen), top = access().topPos(screen);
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
