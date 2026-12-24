package dev.riffcraft.client.screen;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.client.MicConsent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** 第一次要读取声卡 / 麦克风之前的说明：点"启用音频输入"才会打开采集设备（写进配置，之后不再问）。 */
public class MicConsentScreen extends Screen {
    private static final int W = 300, LINE = 10, GAP = 6, PAD = 10;
    static final String[] BODY = {"gui.riffcraft.mic.body0", "gui.riffcraft.mic.body1", "gui.riffcraft.mic.body2"};

    private final Screen parent;
    private final Runnable onAccept, onDecline;
    private final List<List<FormattedCharSequence>> lines = new ArrayList<>();
    private int top, bottom;

    public MicConsentScreen(Screen parent, Runnable onAccept, Runnable onDecline) {
        super(Component.translatable("gui.riffcraft.mic.title"));
        this.parent = parent;
        this.onAccept = onAccept;
        this.onDecline = onDecline;
    }

    /** 同意过就直接做 action；没同意过先问，点"启用"之后回到 parent 再做。 */
    public static void require(Screen parent, Runnable action) {
        Minecraft mc = Minecraft.getInstance();
        MicConsent.run(ClientConfig.MIC_CONSENT::get,
                accepted -> mc.setScreen(new MicConsentScreen(parent, () -> {
                    mc.setScreen(parent);
                    accepted.run();
                }, () -> mc.setScreen(parent))),
                () -> ClientConfig.MIC_CONSENT.set(true), action);
    }

    @Override
    protected void init() {
        lines.clear();
        int h = 0;
        for (String k : BODY) {
            List<FormattedCharSequence> l = font.split(Component.translatable(k), W);
            lines.add(l);
            h += l.size() * LINE + GAP;
        }
        top = Math.max(8, (height - (20 + h + 6 + 20)) / 2);
        int y = Math.min(top + 20 + h + 6, height - 24);
        bottom = y + 20;
        addRenderableWidget(Button.builder(Component.translatable("gui.riffcraft.mic.enable"), b -> onAccept.run())
                .bounds(width / 2 - W / 2, y, 148, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.riffcraft.mic.decline"), b -> onDecline.run())
                .bounds(width / 2 - W / 2 + 152, y, 148, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.render(g, mouseX, mouseY, pt);
        g.drawCenteredString(font, title, width / 2, top, 0xFFFFFFFF);
        int y = top + 20;
        for (List<FormattedCharSequence> l : lines) {
            for (FormattedCharSequence s : l) {
                g.drawString(font, s, width / 2 - W / 2, y, 0xFFE0E0E0, true);
                y += LINE;
            }
            y += GAP;
        }
    }

    /** 说明文字垫一块深色底：雪地、天空这种亮背景上也看得清。 */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.renderBackground(g, mouseX, mouseY, pt);
        int x = width / 2 - W / 2 - PAD, w = W + 2 * PAD, h = bottom - top + 2 * PAD;
        g.fill(x, top - PAD, x + w, top - PAD + h, 0xD0101010);
        g.renderOutline(x, top - PAD, w, h, 0xFF505050);
    }

    @Override
    public Component getNarrationMessage() {
        var all = title.copy();
        for (String k : BODY) all.append(CommonComponents.NEW_LINE).append(Component.translatable(k));
        return all;
    }

    /** Esc：没有做决定，什么都不记，下次再问。 */
    @Override
    public void onClose() { minecraft.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
