package dev.riffcraft.client.screen;

import dev.riffcraft.block.AmpHeadBlockEntity;
import dev.riffcraft.net.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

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
    private final java.util.List<PanelKnob> knobs = new java.util.ArrayList<>();

    private void send(int idx, float v) {
        AmpHeadBlockEntity a = amp();
        if (a != null) a.setParam(idx, v);   // 本地立即生效，服务器同步给其他人
        PacketDistributor.sendToServer(new ModNetwork.AmpParam(pos, idx, v));
    }

    @Override
    protected void init() {
        AmpHeadBlockEntity amp = amp();
        if (amp == null) { onClose(); return; }
        knobs.clear();
        var lvl = Minecraft.getInstance().level;
        layout = PanelView.load(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lvl.getBlockState(pos).getBlock()));
        if (layout == null) { initSliders(amp); return; }
        // 实物面板：面板贴图整数倍放大居中，旋钮放在模型旋钮的位置
        scale = dev.riffcraft.ui.KnobMath.scale(layout.cropW(), layout.cropH(), width, height, 96);
        px = (width - layout.cropW() * scale) / 2;
        py = Math.max(26, (height - layout.cropH() * scale - 70) / 2 + 10);
        for (var k : layout.knobs()) {
            final int idx = k.param();
            Component name = knobName(k.name() != null ? k.name() : AmpHeadBlockEntity.KNOBS[idx]);
            knobs.add(addRenderableWidget(new PanelKnob(k, px, py, scale, name, amp.param(idx), AmpHeadBlockEntity.DEFAULTS[idx],
                    v -> send(idx, v))));
        }
        addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(width / 2 - 50, py + layout.cropH() * scale + 36, 100, 20).build());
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
        g.drawCenteredString(font, title, width / 2, py - 18, 0xE8C66A);
        PanelView.drawPanel(g, layout, px, py, scale);
        for (var r : renderables) r.render(g, mouseX, mouseY, pt);
        int ny = py + layout.cropH() * scale + 6;
        for (PanelKnob k : knobs) {       // 旋钮名 + 读数，写在面板下方对应位置
            int cx = px + (int) (k.knob().u() * scale);
            g.drawCenteredString(font, k.label(), cx, ny, 0xE0E0E0);
            g.drawCenteredString(font, dev.riffcraft.ui.KnobMath.dial(k.value()), cx, ny + 10, 0x909090);
        }
        g.drawCenteredString(font, status, width / 2, ny + 22, cabs == 0 ? 0xFFAA55 : 0x909090);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        if (layout == null) { super.renderBackground(g, mouseX, mouseY, pt); return; }
        renderTransparentBackground(g);       // 只压暗，不做模糊，面板像素清楚
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
