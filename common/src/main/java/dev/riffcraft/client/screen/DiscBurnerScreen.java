package dev.riffcraft.client.screen;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.DiscBurnerBlock;
import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.jam.disc.DiscDownloads;
import dev.riffcraft.jam.disc.DiscPayloads;
import dev.riffcraft.jam.disc.DiscService;
import dev.riffcraft.jam.disc.LabelColors;
import dev.riffcraft.jam.disc.MasterDisc;
import dev.riffcraft.platform.Platform;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;

/**
 * 刻录机界面（只在客户端；不用容器菜单）：主手拿着母带唱片时，按"导出"让服务器把唱片分块发过来，存成
 * {@code riffcraft/songs/<歌名>.riffsong}；16 个色块换唱片的标签颜色（§19，服务器只改物品组件）。
 * 唱片窗显示主手那张唱片，状态窗显示导出进度和上一次的结果。走远（{@link DiscService#RANGE} 格外）或刻录机被拆就自己关掉。
 * 面板底图和控件位置来自 tools/gen_lathe.py 生成的 panels/disc_burner.txt，排布见 {@link DiscBurnerLayout}。
 */
public class DiscBurnerScreen extends Screen {
    private static final int LCD_INK = 0x5AE678, LCD_DIM = 0x2E7A40, BAR = 0xFFF0B030;

    private final BlockPos pos;
    private PanelLayout panel;
    private DiscBurnerLayout layout;
    private PanelKey export;
    private final PanelKey[] swatches = new PanelKey[DiscBurnerLayout.SWATCHES];

    public DiscBurnerScreen(BlockPos main) {
        super(Component.translatable("block.riffcraft.disc_burner"));
        this.pos = main.immutable();
    }

    private static Component tr(String key, Object... args) { return Component.translatable("gui.riffcraft.burner." + key, args); }

    /** 主手的物品；{@link #held} 是它上面的母带唱片组件（不是母带唱片或没有组件为 null）。 */
    private ItemStack heldStack() { return minecraft == null || minecraft.player == null ? ItemStack.EMPTY : minecraft.player.getMainHandItem(); }

    private MasterDisc held() {
        ItemStack s = heldStack();
        return s.is(ModRegistry.MASTER_DISC.get()) ? s.get(ModRegistry.MASTER_DISC_DATA.get()) : null;
    }

    @Override
    protected void init() {
        panel = PanelView.load("disc_burner");
        if (panel == null) {
            layout = null;
            return;
        }
        layout = DiscBurnerLayout.compute(panel, width, height);
        export = addRenderableWidget(new PanelKey(layout.get("export"), tr("export"), this::pressExport));
        for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) {
            DyeColor d = DyeColor.byId(i);
            swatches[i] = addRenderableWidget(new PanelKey(layout.get("swatch" + i),
                    tr("label_color", Component.translatable("color.minecraft." + d.getSerializedName())), () -> pressColor(d)));
        }
        Rect dn = layout.get("done");
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(dn.x(), dn.y(), dn.w(), dn.h()).build());
        refresh();
    }

    private static void send(CustomPacketPayload msg) {
        var net = Platform.get().network();
        if (net.serverAccepts(msg.type())) net.sendToServer(msg);
    }

    private void pressExport() {
        DiscDownloads d = DiscDownloads.client();
        if (d != null) d.expect();   // 只接收这次请求换来的传输
        send(new DiscPayloads.DiscExportRequest(pos));
    }

    private void pressColor(DyeColor d) { send(new DiscPayloads.DiscLabelColor(d.getId())); }

    @Override
    public void tick() {
        if (layout == null || minecraft == null || minecraft.player == null || minecraft.level == null
                || !(minecraft.level.getBlockState(pos).getBlock() instanceof DiscBurnerBlock)
                || minecraft.player.position().distanceToSqr(pos.getCenter()) > DiscService.RANGE * DiscService.RANGE) {
            onClose();
            return;
        }
        refresh();
    }

    /** 能导出 / 能换色：主手是带组件的母带唱片；导出还要求没有导出在进行。 */
    private void refresh() {
        boolean ok = held() != null;
        DiscDownloads d = DiscDownloads.client();
        export.active = ok && (d == null || d.progress() < 0);
        for (PanelKey k : swatches) k.active = ok;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        if (layout == null) return;
        int s = layout.scale();
        g.drawCenteredString(font, title, width / 2, layout.titleY(), 0xE8C66A);
        PanelView.drawPanel(g, panel, layout.panelX(), layout.panelY(), s);
        MasterDisc disc = held();
        // 唱片窗：歌名（左边一个标签色小方块）
        Rect w = layout.get("disc");
        Component name;
        int ink = LCD_INK;
        if (disc != null) {
            int chip = w.h() - 6 * s;
            g.fill(w.x() + 2 * s, w.y() + 3 * s, w.x() + 2 * s + chip, w.y() + 3 * s + chip, 0xFF000000 | disc.labelRgb());
            name = disc.name().isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled") : Component.literal(disc.name());
            lcd(g, w, name, LCD_INK, 4 * s + chip);
        } else {
            lcd(g, w, tr(heldStack().is(ModRegistry.MASTER_DISC.get()) ? "disc_invalid" : "disc_none"), LCD_DIM, 2 * s);
        }
        // 状态窗 + 进度条
        DiscDownloads d = DiscDownloads.client();
        float p = d == null ? -1f : d.progress();
        DiscDownloads.Result last = DiscDownloads.last();
        Component status;
        if (p >= 0) status = tr("exporting", Math.round(p * 100));
        else if (last != null && last.file() != null) status = tr("saved", last.file().getFileName().toString());
        else if (last != null) status = tr("failed", Component.translatable(last.error(), last.errorArg()));
        else status = disc != null ? tr("ready") : tr("idle");
        lcd(g, layout.get("status"), status, last != null && last.file() == null && p < 0 ? 0xF06040 : ink, 2 * s);
        Rect bar = layout.get("progress");
        if (p >= 0) g.fill(bar.x() + s, bar.y() + s, bar.x() + s + Math.round((bar.w() - 2 * s) * p), bar.bottom() - s, BAR);
        // 色块：染料色填满，选中的那个描白边
        for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) {
            Rect r = layout.get("swatch" + i);
            DyeColor dye = DyeColor.byId(i);
            g.fill(r.x() + s, r.y() + s, r.right() - s, r.bottom() - s, 0xFF000000 | LabelColors.rgb(dye));
            if (disc != null && disc.labelColor() == dye) g.renderOutline(r.x(), r.y(), r.w(), r.h(), 0xFFFFFFFF);
        }
        for (Renderable r : renderables) r.render(g, mouseX, mouseY, pt);
    }

    private void lcd(GuiGraphics g, Rect w, Component text, int rgb, int left) {
        String line = font.plainSubstrByWidth(text.getString(), w.w() - left - 2 * layout.scale());
        g.drawString(font, line, w.x() + left, w.y() + (w.h() - 8) / 2, rgb, false);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderTransparentBackground(g);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
