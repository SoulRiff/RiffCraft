package dev.riffcraft.client.screen;

import dev.riffcraft.block.AmpHeadBlockEntity;
import dev.riffcraft.net.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import dev.riffcraft.platform.Platform;

/** 箱头面板：六个旋钮。 */
public class AmpScreen extends Screen {
    private final BlockPos pos;

    public AmpScreen(BlockPos pos) {
        super(titleFor(pos));
        this.pos = pos;
    }

    private static Component titleFor(BlockPos pos) {
        var lvl = Minecraft.getInstance().level;
        return lvl == null ? Component.translatable("block.riffcraft.amp_head_brit") : lvl.getBlockState(pos).getBlock().getName();
    }

    private AmpHeadBlockEntity amp() {
        return Minecraft.getInstance().level != null
                && Minecraft.getInstance().level.getBlockEntity(pos) instanceof AmpHeadBlockEntity a ? a : null;
    }

    private dev.riffcraft.ui.PanelLayout layout;
    private int px, py, scale;
    private static final int STRIP_H = 49;
    private RecordingDeskLayout.Rect view, strip;
    private final java.util.List<PanelKnob> knobs = new java.util.ArrayList<>();

    private void send(int idx, float v) {
        AmpHeadBlockEntity a = amp();
        if (a != null) a.setParam(idx, v);   // 本地立即生效，服务器同步给其他人
        Platform.get().network().sendToServer(new ModNetwork.AmpParam(pos, idx, v));
    }

    @Override
    protected void init() {
        AmpHeadBlockEntity amp = amp();
        if (amp == null) { onClose(); return; }
        knobs.clear();
        var lvl = Minecraft.getInstance().level;
        layout = PanelView.load(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lvl.getBlockState(pos).getBlock()));
        if (layout == null) { initSliders(amp); return; }
        // 整台机身正面（或顶面）整数倍放大居中，旋钮在模型旋钮的位置；下面一条铭牌写旋钮名和读数
        scale = dev.riffcraft.ui.KnobMath.scale(layout.viewW(), layout.viewH(), width, height, 100);
        int vw = layout.viewW() * scale, vh = layout.viewH() * scale;
        int left = (width - vw) / 2, top = Math.max(18, (height - vh - STRIP_H - 34) / 2 + 9);
        px = left + layout.viewX() * scale;
        py = top + layout.viewY() * scale;
        view = new RecordingDeskLayout.Rect(left, top, vw, vh);
        strip = new RecordingDeskLayout.Rect(left, view.bottom() + 8, vw, STRIP_H);
        for (var k : layout.knobs()) {
            final int idx = k.param();
            Component name = knobName(k.name() != null ? k.name() : AmpHeadBlockEntity.KNOBS[idx]);
            knobs.add(addRenderableWidget(new PanelKnob(layout, k, px, py, scale, name, amp.param(idx), AmpHeadBlockEntity.DEFAULTS[idx],
                    v -> send(idx, v))));
        }
        addRenderableWidget(new LabelKey(new RecordingDeskLayout.Rect(width / 2 - 40, strip.bottom() + 6, 80, 16),
                Component.translatable("gui.done"), 0x4A4D55, this::onClose));
    }

    /** 旋钮名：短名按 knob.riffcraft.<名>，带点的当作完整语言键（附属模组）。 */
    private static Component knobName(String n) {
        return Component.translatable(n.contains(".") ? n : "knob.riffcraft." + n);
    }

    /** 没有面板布局时的旧样式（滑条）。 */
    private void initSliders(AmpHeadBlockEntity amp) {
        int w = 120, cols = 3;
        int left = width / 2 - (w * cols + 8 * (cols - 1)) / 2;
        int top = height / 2 - 20;
        for (int i = 0; i < AmpHeadBlockEntity.KNOBS.length; i++) {
            final int idx = amp.model().knobOrder()[i];
            String name = amp.model().knobNames()[i];
            int x = left + (i % cols) * (w + 8), y = top + (i / cols) * 26;
            addRenderableWidget(new KnobSlider(x, y, w, knobName(name), amp.param(idx), v -> send(idx, v)));
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        AmpHeadBlockEntity amp = amp();
        int cabs = amp == null ? 0 : amp.effectiveCabinets();
        Component status = cabs == 0 ? Component.translatable("gui.riffcraft.amp_no_cab")
                : Component.translatable("gui.riffcraft.amp_cabs", cabs);
        if (layout == null) {
            for (var r : renderables) r.render(g, mouseX, mouseY, pt);
            g.drawCenteredString(font, title, width / 2, height / 2 - 56, 0xE8C66A);
            g.drawCenteredString(font, status, width / 2, height / 2 - 42, cabs == 0 ? 0xFFAA55 : 0xAAAAAA);
            return;
        }
        g.drawCenteredString(font, title, width / 2, view.y() - 13, PanelView.GOLD);
        PanelView.drawPanel(g, layout, px, py, scale);
        PanelView.card(g, strip);
        int pitch = knobs.size() < 2 ? strip.w() : Math.round(Math.abs(knobs.get(1).knob().u() - knobs.get(0).knob().u()) * scale);
        boolean tight = knobs.stream().anyMatch(k -> font.width(k.label()) > pitch - 2);   // 窗口太小：名字会挤在一起，只写鼠标停着的那个
        for (PanelKnob k : knobs) {       // 名字、读数、读数条，对着上面的旋钮
            int cx = px + Math.round(k.knob().u() * scale), w = 22;
            boolean hot = k.isHoveredOrFocused();
            if (!tight || hot) g.drawCenteredString(font, k.label(), cx, strip.y() + 5, hot ? 0xFFFFFF : PanelView.INK);
            g.drawCenteredString(font, dev.riffcraft.ui.KnobMath.dial(k.value()), cx, strip.y() + 15, hot ? 0xFFE9A0 : PanelView.GOLD);
            PanelView.bar(g, cx - w / 2, strip.y() + 25, w, k.value(), hot ? 0xF2D27A : 0xB8964A);
        }
        g.fill(strip.x() + 6, strip.y() + 32, strip.right() - 6, strip.y() + 33, 0xFF3A3D45);
        int sw = font.width(status), sx = width / 2 - sw / 2 + 5;      // 箱体状态：绿灯 = 有箱体，琥珀灯 = 还没接
        PanelView.lamp(g, new RecordingDeskLayout.Rect(sx - 9, strip.y() + 38, 4, 4), true, cabs == 0 ? 0xFFFFB040 : 0xFF46E06C);
        g.drawString(font, status, sx, strip.y() + 36, cabs == 0 ? 0xFFB060 : PanelView.INK_DIM, false);
        for (var r : renderables) r.render(g, mouseX, mouseY, pt);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        if (layout == null) { super.renderBackground(g, mouseX, mouseY, pt); return; }
        renderTransparentBackground(g);       // 只压暗，不做模糊，面板像素清楚
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
