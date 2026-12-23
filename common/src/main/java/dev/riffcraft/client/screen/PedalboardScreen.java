package dev.riffcraft.client.screen;

import dev.riffcraft.menu.PedalboardMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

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
            LabelKey key = addRenderableWidget(new LabelKey(new RecordingDeskLayout.Rect(leftPos + xy[0] - 6, topPos + xy[1] + 17, 28, n > 6 ? 9 : 11), bindLabel(slot), isBound(slot) ? 0x2E6E3C : 0x4A4D55, () -> {
                var mc = net.minecraft.client.Minecraft.getInstance();
                if (mc.player == null) return;
                String dim = mc.player.level().dimension().location().toString();
                var t = new dev.riffcraft.client.play.FootswitchTarget(dim, menu.pos().getX(), menu.pos().getY(), menu.pos().getZ(), slot);
                dev.riffcraft.ClientConfig.FOOTSWITCH_TARGET.set(t.format());
                dev.riffcraft.ClientConfig.save();
                rebuildWidgets();
            }));
            if (isBound(slot)) key.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.riffcraft.footswitch_bound")));
        }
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
        return isBound(slot) ? Component.literal("✔") : Component.translatable("gui.riffcraft.bind_footswitch");   // 键很窄，全文放在悬停提示里
    }

    @Override
    protected void renderBg(GuiGraphics g, float pt, int mouseX, int mouseY) {
        int x = leftPos, y = topPos;
        PanelView.card(g, new RecordingDeskLayout.Rect(x, y, imageWidth, imageHeight));
        // 板面：上下两根铝条夹着魔术贴
        int bx0 = x + 5, bx1 = x + imageWidth - 5, by0 = y + 14, by1 = y + 79;
        for (int ry : new int[]{by0, by1 - 3}) {
            g.fill(bx0, ry, bx1, ry + 3, 0xFF8E9299);
            g.fill(bx0, ry, bx1, ry + 1, 0xFFD0D3D8);
            g.fill(bx0, ry + 2, bx1, ry + 3, 0xFF4C4F55);
            for (int sx : new int[]{bx0 + 3, bx1 - 5}) g.fill(sx, ry + 1, sx + 2, ry + 2, 0xFF3A3C41);    // 螺丝
        }
        g.fill(bx0, by0 + 3, bx1, by1 - 3, 0xFF131417);
        for (int v = by0 + 4; v < by1 - 3; v += 2) {
            for (int u = bx0 + 1 + v / 2 % 2; u < bx1 - 1; u += 3) g.fill(u, v, u + 1, v + 1, 0xFF1E2024);  // 毛面
        }
        int n = menu.boardSlots();
        // 跳线：槽位 i 的输出（左侧）→ 槽位 i+1 的输入（右侧），两头是镀镍插头
        for (int i = 0; i < n - 1; i++) {
            int[] a = PedalboardMenu.slotXY(n, i), b = PedalboardMenu.slotXY(n, i + 1);
            if (a[1] != b[1]) continue;
            int u0 = x + b[0] + 17, u1 = x + a[0] - 1, v = y + a[1] + 7;
            g.fill(u0, v, u1, v + 2, 0xFF33353B);
            g.fill(u0, v, u1, v + 1, 0xFF565A62);
            if (u1 - u0 >= 6) {
                g.fill(u0, v - 1, u0 + 2, v + 3, 0xFFB9BDC4);
                g.fill(u1 - 2, v - 1, u1, v + 3, 0xFFB9BDC4);
            }
        }
        for (int i = 0; i < n; i++) {
            int[] xy = PedalboardMenu.slotXY(n, i);
            PanelView.slot(g, x + xy[0] - 1, y + xy[1] - 1);
        }
        for (int row = 0; row < 4; row++) {         // 玩家物品栏
            for (int col = 0; col < 9; col++) PanelView.slot(g, x + 7 + col * 18, y + (row < 3 ? 83 + row * 18 : 141));
        }
        Component in = Component.translatable("gui.riffcraft.input");
        int inX = x + imageWidth - 8 - font.width(in);
        g.drawString(font, in, inX, y + 6, PanelView.INK_DIM, false);
        // 输出端：单排在板子左下；双排时信号从上排左端出去，左下是按键，写在标题右边
        Component out = Component.translatable("gui.riffcraft.output");
        if (n <= 6) {
            g.drawString(font, out, x + 9, y + 66, PanelView.INK_DIM, false);
        } else {
            int outX = x + titleLabelX + font.width(title) + 5;
            if (outX + font.width(out) + 4 <= inX) g.drawString(font, out, outX, y + 6, PanelView.INK_DIM, false);   // 铁砧改过的长名字：放不下就不写，不叠字
        }
    }

    /** 标题金色，物品栏字样浅灰（原版的深灰字在深色卡片上看不见）。 */
    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, titleLabelX, titleLabelY, PanelView.GOLD, false);
    }

    // ---------- 板子俯视图（界面上方）：每个槽位画该效果器的顶面小图 + 开关灯，之间画跳线；点一下打开它的面板 ----------
    private int miniH, miniW, miniY;
    private int[] miniX = new int[0];

    private void layoutTopView() {
        int n = menu.boardSlots();
        BoardViewLayout at = BoardViewLayout.of(n, width, topPos, minecraft == null ? 1 : minecraft.getWindow().getGuiScale());
        miniW = at.w();
        miniH = at.h();
        miniScale = at.scale();
        if (miniH == 0) { miniX = new int[0]; return; }              // 放不下就不画
        miniY = topPos - miniH - 7;
        miniX = new int[n];
        int right = width / 2 + (n * miniW + (n - 1) * GAP) / 2 - miniW;
        for (int i = 0; i < n; i++) miniX[i] = right - i * (miniW + GAP);       // 槽位 0 在右边（吉他输入在右）
    }

    private static final int ART_W = BoardViewLayout.ART_W, ART_H = BoardViewLayout.ART_H, GAP = BoardViewLayout.GAP;
    private float miniScale;

    private void renderTopView(GuiGraphics g, int mouseX, int mouseY) {
        if (miniH == 0) return;
        int n = menu.boardSlots();
        PanelView.card(g, new RecordingDeskLayout.Rect(miniX[n - 1] - 5, miniY - 4, miniX[0] + miniW - miniX[n - 1] + 10, miniH + 8));
        for (int i = 0; i < n - 1; i++) {                       // 跳线：右边一台的输出（左侧）→ 左边一台的输入（右侧）
            int y = miniY + miniH / 3;
            g.fill(miniX[i + 1] + miniW - 2, y, miniX[i] + 2, y + 2, 0xFF565A62);
        }
        ItemStack hovered = ItemStack.EMPTY;
        for (int i = 0; i < n; i++) {
            var st = menu.getSlot(i).getItem();
            boolean hot = mouseX >= miniX[i] && mouseX < miniX[i] + miniW && mouseY >= miniY && mouseY < miniY + miniH;
            if (!(st.getItem() instanceof dev.riffcraft.item.PedalItem)) {
                g.renderOutline(miniX[i] + 2, miniY + 2, miniW - 4, miniH - 4, 0xFF34373E);      // 空位
                continue;
            }
            var lay = PanelView.load(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()));
            if (lay == null) {
                g.renderItem(st, miniX[i] + (miniW - 16) / 2, miniY + (miniH - 16) / 2);
            } else {
                var ps = dev.riffcraft.item.PedalItem.settings(st);
                float k = miniScale * Math.min((float) ART_W / lay.viewW(), (float) ART_H / lay.viewH());
                g.pose().pushPose();
                g.pose().translate(miniX[i], miniY, 0);
                g.pose().scale(k, k, 1);
                PanelView.drawPanel(g, lay, lay.viewX(), lay.viewY(), 1, ps != null && ps.on());
                for (var kn : lay.knobs()) {
                    if (ps != null && kn.param() < ((dev.riffcraft.item.PedalItem) st.getItem()).type().knobCount()) {
                        PanelView.drawKnob(g, lay, kn, ps.knob(kn.param(), ((dev.riffcraft.item.PedalItem) st.getItem()).type().defaultValue(kn.param())),
                                lay.viewX(), lay.viewY(), 1, false);
                    }
                }
                if (lay.gui() == null) PanelView.drawLed(g, lay.led(), ps != null && ps.on(), 0, 0, 1);
                g.pose().popPose();
            }
            if (hot) {
                g.renderOutline(miniX[i] - 1, miniY - 1, miniW + 2, miniH + 2, 0xFF000000 | PanelView.GOLD);
                hovered = st;
            }
        }
        if (!hovered.isEmpty()) {
            g.renderTooltip(font, java.util.List.of(hovered.getHoverName(), Component.translatable("gui.riffcraft.board_click_panel")),
                    java.util.Optional.empty(), mouseX, mouseY);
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
        g.drawString(font, hint, leftPos + (imageWidth - font.width(hint)) / 2, topPos + imageHeight + 5, 0xFF000000 | PanelView.INK_DIM, true);
        renderTooltip(g, mouseX, mouseY);
    }
}
