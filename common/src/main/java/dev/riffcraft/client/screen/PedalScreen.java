package dev.riffcraft.client.screen;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.item.PedalItem;
import dev.riffcraft.item.PedalSettings;
import dev.riffcraft.net.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import dev.riffcraft.platform.Platform;

/** 手持效果器右键打开：调旋钮、切开关。 */
public class PedalScreen extends Screen {
    private final InteractionHand hand;
    /** 非空 = 调节放在地上的效果器（boardSlot < 0），或效果器板（主块）上第 boardSlot 个槽位的效果器。 */
    private final net.minecraft.core.BlockPos pos;
    private final int boardSlot;
    private Button toggle;

    public PedalScreen(InteractionHand hand) {
        super(Component.empty());
        this.hand = hand;
        this.pos = null;
        this.boardSlot = -1;
    }

    public PedalScreen(net.minecraft.core.BlockPos board, int slot) {
        super(Component.empty());
        this.hand = InteractionHand.MAIN_HAND;
        this.pos = board;
        this.boardSlot = slot;
    }

    public PedalScreen(net.minecraft.core.BlockPos pos) {
        super(Component.empty());
        this.hand = InteractionHand.MAIN_HAND;
        this.pos = pos;
        this.boardSlot = -1;
    }

    private ItemStack stack() {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return ItemStack.EMPTY;
        if (pos != null && boardSlot >= 0) {
            return mc.level != null && mc.level.getBlockEntity(pos) instanceof dev.riffcraft.block.PedalboardBlockEntity be
                    && boardSlot < be.inventory().getContainerSize() ? be.inventory().getItem(boardSlot) : ItemStack.EMPTY;
        }
        if (pos != null) {
            return mc.level != null && mc.level.getBlockEntity(pos) instanceof dev.riffcraft.block.PedalBlockEntity be ? be.pedal() : ItemStack.EMPTY;
        }
        return mc.player.getItemInHand(hand);
    }

    private void send(int idx, float v) {
        if (pos != null && boardSlot >= 0) Platform.get().network().sendToServer(new ModNetwork.BoardPedalParam(pos, boardSlot, idx, v));
        else if (pos != null) Platform.get().network().sendToServer(new ModNetwork.PedalBlockParam(pos, idx, v));
        else Platform.get().network().sendToServer(new ModNetwork.PedalParam(hand == InteractionHand.MAIN_HAND, idx, v));
    }

    private dev.riffcraft.ui.PanelLayout layout;
    private int px, py, scale;
    /** 右边的参数卡（只在有实物面板时）。 */
    private RecordingDeskLayout.Rect card;
    private static final int CARD_W = 122, CARD_GAP = 12, ROW_H = 18, HEAD_H = 34;
    private final java.util.List<PanelKnob> knobs = new java.util.ArrayList<>();

    private void toggle() {
        ItemStack st = stack();
        if (!(st.getItem() instanceof PedalItem)) return;
        PedalSettings cur = PedalItem.settings(st);
        st.set(ModRegistry.PEDAL_SETTINGS.get(), cur.withOn(!cur.on()));
        if (toggle != null) toggle.setMessage(toggleLabel(!cur.on()));
        send(-1, 0);
        net.minecraft.client.Minecraft.getInstance().getSoundManager().play(
                net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.STONE_BUTTON_CLICK_ON, 1.6f, 0.4f));
    }

    @Override
    protected void init() {
        ItemStack stack = stack();
        if (!(stack.getItem() instanceof PedalItem pedal)) { onClose(); return; }
        PedalSettings s = PedalItem.settings(stack);
        knobs.clear();
        toggle = null;
        layout = PanelView.load(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()));
        if (layout != null) {
            // 左边是整台效果器（旋钮在模型旋钮的位置，点脚踏开关 = 开/关），右边一张参数卡：名字、接通 / 旁通（灯看左边机身上的）、每个旋钮的读数
            scale = dev.riffcraft.ui.KnobMath.scale(layout.viewW(), layout.viewH(), width - CARD_W - CARD_GAP, height, 12);
            int vw = layout.viewW() * scale, vh = layout.viewH() * scale;
            int left = (width - vw - CARD_GAP - CARD_W) / 2, top = Math.max(2, (height - vh) / 2);
            px = left + layout.viewX() * scale;
            py = top + layout.viewY() * scale;
            boolean ground = pos != null && boardSlot < 0;
            int rows = (int) layout.knobs().stream().filter(k -> k.param() < pedal.type().knobCount()).count();
            int cardH = HEAD_H + (rows > 0 ? rows * ROW_H : 34) + (ground ? 24 : 4);
            card = new RecordingDeskLayout.Rect(left + vw + CARD_GAP, Math.max(2, (height - cardH) / 2), CARD_W, cardH);
            for (var k : layout.knobs()) {
                final int idx = k.param();
                if (idx >= pedal.type().knobCount()) continue;
                knobs.add(addRenderableWidget(new PanelKnob(layout, k, px, py, scale, Component.translatable(pedal.type().knobKey(idx)),
                        s.knob(idx, pedal.type().defaultValue(idx)), pedal.type().defaultValue(idx), v -> {
                    ItemStack st = stack();
                    if (st.getItem() instanceof PedalItem) {
                        st.set(ModRegistry.PEDAL_SETTINGS.get(), PedalItem.settings(st).withKnob(idx, v, pedal.type()));
                    }
                    send(idx, v);
                })));
            }
            if (ground) {
                addRenderableWidget(new LabelKey(new RecordingDeskLayout.Rect(card.x() + 6, card.bottom() - 21, CARD_W - 12, 15),
                        bindLabel(), 0x4A4D55, this::bindFootswitch));
            }
            return;
        }
        int n = pedal.type().knobCount();
        int w = 110;
        int left = width / 2 - (w * n + 8 * (n - 1)) / 2;
        for (int i = 0; i < n; i++) {
            final int idx = i;
            addRenderableWidget(new KnobSlider(left + i * (w + 8), height / 2 - 10, w,
                    Component.translatable(pedal.type().knobKey(i)), s.knob(i, pedal.type().defaultValue(i)), v -> {
                ItemStack st = stack();
                if (st.getItem() instanceof PedalItem) {
                    st.set(ModRegistry.PEDAL_SETTINGS.get(), PedalItem.settings(st).withKnob(idx, v, pedal.type()));
                }
                send(idx, v);
            }));
        }
        toggle = addRenderableWidget(Button.builder(toggleLabel(s.on()), b -> {
            ItemStack st = stack();
            if (!(st.getItem() instanceof PedalItem)) return;
            PedalSettings cur = PedalItem.settings(st);
            st.set(ModRegistry.PEDAL_SETTINGS.get(), cur.withOn(!cur.on()));
            b.setMessage(toggleLabel(!cur.on()));
            send(-1, 0);
        }).bounds(width / 2 - 50, height / 2 + 20, 100, 20).build());
        if (pos != null && boardSlot < 0) addBindButton(height / 2 + 44);
    }

    /** 地上的效果器也可以绑定踩钉（槽位记为 0）。 */
    private void addBindButton(int y) {
        {
            addRenderableWidget(Button.builder(bindLabel(), b -> bindFootswitch())
                    .bounds(width / 2 - 50, y, 100, 20).build());
        }
    }

    private Component bindLabel() {
        return Component.translatable("key.riffcraft.footswitch").append(" · ")
                .append(Component.translatable(bound() ? "gui.riffcraft.footswitch_bound" : "gui.riffcraft.bind_footswitch"));
    }

    private void bindFootswitch() {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var t = new dev.riffcraft.client.play.FootswitchTarget(mc.player.level().dimension().location().toString(),
                pos.getX(), pos.getY(), pos.getZ(), 0);
        dev.riffcraft.ClientConfig.FOOTSWITCH_TARGET.set(t.format());
        dev.riffcraft.ClientConfig.save();
        rebuildWidgets();
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (layout != null && layout.footswitch() != null && button == 0) {
            float[] f = layout.footswitch();
            if (mx >= px + f[0] * scale && mx < px + f[2] * scale && my >= py + f[1] * scale && my < py + f[3] * scale
                    && knobs.stream().noneMatch(k -> k.isMouseOver(mx, my))) {
                toggle();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private boolean bound() {
        return pos != null && dev.riffcraft.client.play.FootswitchTarget.parse(dev.riffcraft.ClientConfig.FOOTSWITCH_TARGET.get())
                .filter(t -> t.x() == pos.getX() && t.y() == pos.getY() && t.z() == pos.getZ()).isPresent();
    }

    private static Component toggleLabel(boolean on) {
        return Component.translatable(on ? "tooltip.riffcraft.on" : "tooltip.riffcraft.off");
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        if (layout == null) { super.renderBackground(g, mouseX, mouseY, pt); return; }
        renderTransparentBackground(g);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        if (layout != null) { renderPanel(g, mouseX, mouseY, pt); return; }
        super.render(g, mouseX, mouseY, pt);
        ItemStack stack = stack();
        g.drawCenteredString(font, stack.getHoverName(), width / 2, height / 2 - 50, 0xFFFFFF);
        g.pose().pushPose();
        g.pose().translate(width / 2f - 16, height / 2f - 44, 0);
        g.pose().scale(2, 2, 1);
        g.renderItem(stack, 0, 0);
        g.pose().popPose();
    }

    private void renderPanel(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        ItemStack stack = stack();
        boolean on = PedalItem.settings(stack) != null && PedalItem.settings(stack).on();
        PanelView.drawPanel(g, layout, px, py, scale, on);
        if (layout.gui() == null) PanelView.drawLed(g, layout.led(), on, px, py, scale);
        float[] f = layout.footswitch();
        if (f != null && mouseX >= px + f[0] * scale && mouseX < px + f[2] * scale && mouseY >= py + f[1] * scale && mouseY < py + f[3] * scale) {
            g.renderOutline(px + (int) (f[0] * scale), py + (int) (f[1] * scale), (int) ((f[2] - f[0]) * scale), (int) ((f[3] - f[1]) * scale), 0x80FFFFFF);
            g.renderTooltip(font, Component.translatable(on ? "gui.riffcraft.footswitch_off" : "gui.riffcraft.footswitch_on"), mouseX, mouseY);
        }
        if (layout.screen() != null) drawTunerWindow(g, layout.screen(), on);
        for (var r : renderables) r.render(g, mouseX, mouseY, pt);
        drawCard(g, stack, on);
    }

    /** 参数卡：名字、接通 / 旁通（灯看左边机身上的）、每个旋钮一行（名字、0–10 读数、读数条）；鼠标停在哪个旋钮上，哪一行就点亮。 */
    private void drawCard(GuiGraphics g, ItemStack stack, boolean on) {
        PanelView.card(g, card);
        int x0 = card.x() + 8, x1 = card.right() - 8;
        String name = stack.getHoverName().getString();
        if (font.width(name) > x1 - x0) name = font.plainSubstrByWidth(name, x1 - x0 - font.width("…")) + "…";
        g.drawString(font, name, x0, card.y() + 7, PanelView.GOLD, false);
        g.drawString(font, Component.translatable(on ? "gui.riffcraft.pedal_on" : "gui.riffcraft.pedal_bypass"), x0, card.y() + 19,
                on ? PanelView.INK : PanelView.INK_DIM, false);
        g.fill(x0, card.y() + 31, x1, card.y() + 32, 0xFF3A3D45);
        int y = card.y() + HEAD_H + 2;
        if (knobs.isEmpty()) {          // 没有旋钮的（调音表）：说明它开着时静音
            for (var line : font.split(Component.translatable("gui.riffcraft.tuner_hint"), x1 - x0)) {
                g.drawString(font, line, x0, y, PanelView.INK_DIM, false);
                y += 10;
            }
            return;
        }
        for (PanelKnob k : knobs) {
            boolean hot = k.isHoveredOrFocused();
            String v = dev.riffcraft.ui.KnobMath.dial(k.value());
            g.drawString(font, k.label(), x0, y, hot ? 0xFFFFFF : PanelView.INK, false);
            g.drawString(font, v, x1 - font.width(v), y, hot ? 0xFFE9A0 : PanelView.GOLD, false);
            PanelView.bar(g, x0, y + 10, x1 - x0, k.value(), hot ? 0xF2D27A : 0xB8964A);
            y += ROW_H;
        }
    }

    /** 调音表显示窗：开着并且在演奏时显示音名和指针（与 HUD 同一份读数）。 */
    private void drawTunerWindow(GuiGraphics g, float[] r, boolean on) {
        int x0 = px + (int) (r[0] * scale), y0 = py + (int) (r[1] * scale), x1 = px + (int) (r[2] * scale), y1 = py + (int) (r[3] * scale);
        g.fill(x0 + scale, y0 + scale, x1 - scale, y1 - scale, 0xFF0E1412);
        float hz = dev.riffcraft.audio.dsp.TunerReadout.hz();
        boolean live = on && dev.riffcraft.audio.dsp.TunerReadout.active() && hz > 0;
        int cx = (x0 + x1) / 2;
        if (!live) {
            g.drawCenteredString(font, Component.translatable(on ? "gui.riffcraft.tuner_listening" : "gui.riffcraft.tuner_off"), cx, (y0 + y1) / 2 - 4, 0xFF2E6A40);
            return;
        }
        float c = dev.riffcraft.audio.dsp.Notes.cents(hz);
        int col = Math.abs(c) <= 3 ? 0xFF46EB6E : Math.abs(c) <= 15 ? 0xFFFFD040 : 0xFFFF5040;
        g.pose().pushPose();
        g.pose().translate(cx, y0 + 3 * scale, 0);
        g.pose().scale(2, 2, 1);
        g.drawCenteredString(font, dev.riffcraft.audio.dsp.Notes.name(hz), 0, 0, col);
        g.pose().popPose();
        int w = x1 - x0 - 4 * scale, nx = cx + Math.round(Math.max(-50, Math.min(50, c)) / 50f * w / 2);
        g.fill(cx, y1 - 5 * scale, cx + 1, y1 - 2 * scale, 0xFF808080);
        g.fill(nx - 1, y1 - 6 * scale, nx + 2, y1 - 2 * scale, col);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
