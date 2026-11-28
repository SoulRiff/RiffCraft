package dev.riffcraft.client.screen;

import dev.riffcraft.menu.PedalboardMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/** 效果器板界面：信号从左（吉他输入）流向右（接箱头）。 */
public class PedalboardScreen extends AbstractContainerScreen<PedalboardMenu> {
    public PedalboardScreen(PedalboardMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 176;
        imageHeight = 166;
        inventoryLabelY = imageHeight - 94;
    }

    @Override
    protected void init() {
        super.init();
        // 每个槽位下方一个"绑定踩钉"小按钮：演奏时按空格切换这个槽位的效果器
        int n = menu.boardSlots();
        for (int i = 0; i < n; i++) {
            final int slot = i;
            int[] xy = PedalboardMenu.slotXY(n, i);
            addRenderableWidget(net.minecraft.client.gui.components.Button.builder(bindLabel(slot), b -> {
                var mc = net.minecraft.client.Minecraft.getInstance();
                if (mc.player == null) return;
                String dim = mc.player.level().dimension().location().toString();
                var t = new dev.riffcraft.client.play.FootswitchTarget(dim, menu.pos().getX(), menu.pos().getY(), menu.pos().getZ(), slot);
                dev.riffcraft.ClientConfig.FOOTSWITCH_TARGET.set(t.format());
                dev.riffcraft.ClientConfig.SPEC.save();
                rebuildWidgets();
            }).bounds(leftPos + xy[0] - 5, topPos + xy[1] + 17, 26, 8).build());
        }
        if (n > 6) inventoryLabelY = 10000;   // 两排槽位时把"物品栏"字样让开
        layoutTopView();
    }

    private boolean isBound(int slot) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return false;
        return dev.riffcraft.client.play.FootswitchTarget.parse(dev.riffcraft.ClientConfig.FOOTSWITCH_TARGET.get())
                .filter(t -> t.slot() == slot && t.x() == menu.pos().getX() && t.y() == menu.pos().getY() && t.z() == menu.pos().getZ()
                        && t.dimension().equals(mc.player.level().dimension().location().toString()))
                .isPresent();
    }

    private Component bindLabel(int slot) {
        return Component.translatable(isBound(slot) ? "gui.riffcraft.footswitch_bound" : "gui.riffcraft.bind_footswitch");
    }

    @Override
    protected void renderBg(GuiGraphics g, float pt, int mouseX, int mouseY) {
        int x = leftPos, y = topPos;
        g.fill(x, y, x + imageWidth, y + imageHeight, 0xFF1E1E22);
        g.fill(x + 2, y + 2, x + imageWidth - 2, y + imageHeight - 2, 0xFF2C2C33);
        // 板面（魔术贴质感的深灰）
        g.fill(x + 6, y + 18, x + imageWidth - 6, y + 64, 0xFF141416);
        int n = menu.boardSlots();
        // 跳线：槽位 i 的输出（左侧）→ 槽位 i+1 的输入（右侧）
        for (int i = 0; i < n - 1; i++) {
            int[] a = PedalboardMenu.slotXY(n, i), b = PedalboardMenu.slotXY(n, i + 1);
            if (a[1] == b[1]) g.fill(x + b[0] + 17, y + a[1] + 7, x + a[0] - 1, y + a[1] + 9, 0xFF3A3A3A);
        }
        for (int i = 0; i < n; i++) {
            int[] xy = PedalboardMenu.slotXY(n, i);
            int sx = x + xy[0] - 1, sy = y + xy[1] - 1;
            g.fill(sx, sy, sx + 18, sy + 18, 0xFF8B8B8B);
            g.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0xFF373737);
        }
        // 玩家物品栏
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 9; col++) {
                int sx = x + 7 + col * 18, sy = y + (row < 3 ? 83 + row * 18 : 141);
                g.fill(sx, sy, sx + 18, sy + 18, 0xFF8B8B8B);
                g.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0xFF373737);
            }
        }
        Component in = Component.translatable("gui.riffcraft.input");
        g.drawString(font, in, x + imageWidth - 8 - font.width(in), y + 6, 0xFF999999, false);
        g.drawString(font, Component.translatable("gui.riffcraft.output"), x + 8, y + 64, 0xFF777777, false);
    }

    private static final int SLOT_Y_MID = PedalboardMenu.SLOT_Y + 7;

    // ---------- 板子俯视图（界面上方）：每个槽位画该效果器的顶面小图 + 开关灯，之间画跳线；点一下打开它的面板 ----------
    private int miniH, miniW, miniY;
    private int[] miniX = new int[0];

    private void layoutTopView() {
        int n = menu.boardSlots();
        miniH = Math.min(52, topPos - 10);
        miniW = Math.round(miniH * 64f / 104f);
        int gap = 6;
        int total = n * miniW + (n - 1) * gap;
        if (miniH < 22 || total > width - 8) { miniH = 0; miniX = new int[0]; return; }   // 放不下就不画
        miniY = topPos - miniH - 4;
        miniX = new int[n];
        int right = width / 2 + total / 2 - miniW;
        for (int i = 0; i < n; i++) miniX[i] = right - i * (miniW + gap);       // 槽位 0 在右边（吉他输入在右）
    }

    private void renderTopView(GuiGraphics g, int mouseX, int mouseY) {
        if (miniH == 0) return;
        int n = menu.boardSlots();
        g.fill(miniX[n - 1] - 4, miniY - 3, miniX[0] + miniW + 4, miniY + miniH + 3, 0xFFACAEB2);   // 铝框
        g.fill(miniX[n - 1] - 3, miniY - 2, miniX[0] + miniW + 3, miniY + miniH + 2, 0xFF18181A);   // 魔术贴面
        for (int i = 0; i < n - 1; i++) {                       // 跳线：右边一台的输出（左侧）→ 左边一台的输入（右侧）
            int y = miniY + miniH * 2 / 3;
            g.fill(miniX[i + 1] + miniW, y, miniX[i], y + 2, 0xFF3C3C40);
        }
        for (int i = 0; i < n; i++) {
            var st = menu.getSlot(i).getItem();
            if (!(st.getItem() instanceof dev.riffcraft.item.PedalItem pedal)) {
                g.renderOutline(miniX[i], miniY, miniW, miniH, 0xFF3A3A3A);
                continue;
            }
            var lay = PanelView.load(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()));
            if (lay == null) { g.renderItem(st, miniX[i] + (miniW - 16) / 2, miniY + (miniH - 16) / 2); continue; }
            g.blit(PanelView.textureOf(lay), miniX[i], miniY, miniW, miniH, lay.cropX(), lay.cropY(), lay.cropW(), lay.cropH(), 128, 128);
            var ps = dev.riffcraft.item.PedalItem.settings(st);
            float[] led = lay.led();
            if (led != null) {
                float k = miniW / (float) lay.cropW();
                int lx = miniX[i] + Math.round((led[0] + led[2]) / 2 * k), ly = miniY + Math.round((led[1] + led[3]) / 2 * k);
                g.fill(lx - 1, ly - 1, lx + 2, ly + 2, ps != null && ps.on() ? 0xFFF03028 : 0xFF5A1414);
            }
            if (mouseX >= miniX[i] && mouseX < miniX[i] + miniW && mouseY >= miniY && mouseY < miniY + miniH) {
                g.renderOutline(miniX[i] - 1, miniY - 1, miniW + 2, miniH + 2, 0xC0FFFFFF);
                g.renderTooltip(font, java.util.List.of(st.getHoverName(), Component.translatable("gui.riffcraft.board_click_panel")),
                        java.util.Optional.empty(), mouseX, mouseY);
            }
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && miniH > 0) {
            for (int i = 0; i < miniX.length; i++) {
                if (mx >= miniX[i] && mx < miniX[i] + miniW && my >= miniY && my < miniY + miniH
                        && menu.getSlot(i).getItem().getItem() instanceof dev.riffcraft.item.PedalItem && menu.getCarried().isEmpty()) {
                    var board = menu.pos();
                    final int slot = i;
                    onClose();                                   // 先正常关掉容器（通知服务器），再打开效果器面板
                    dev.riffcraft.client.ClientAccess.openBoardPedalScreen(board, slot);
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.render(g, mouseX, mouseY, pt);
        layoutTopView();
        renderTopView(g, mouseX, mouseY);
        // 提示：板上的效果器怎么调旋钮（放在界面下方，上方留给俯视图）
        Component hint = Component.translatable("gui.riffcraft.board_knob_hint");
        g.drawString(font, hint, leftPos + (imageWidth - font.width(hint)) / 2, topPos + imageHeight + 3, 0xFFE0E0E0, true);
        renderTooltip(g, mouseX, mouseY);
    }
}
