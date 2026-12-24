package dev.riffcraft.client.screen;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.screen.SetupWizardLayout.Box;
import dev.riffcraft.guide.SetupWizard;
import dev.riffcraft.guide.SetupWizard.Page;
import dev.riffcraft.signal.CableType;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 首次设置向导（没做过设置时按 K 打开）：选输入 → 弹几下 → 听一听 → 延迟 → 完成。
 * 设备 / 声道 / 缓冲按钮和电平表与 K 菜单共用（{@link AudioControls}、{@link LevelMeter}）；翻页逻辑在 {@link SetupWizard}。
 * 标题和导航行固定，中间内容放不下时用 {@link ScrollState} 滚动。完成或跳过都写入 setupWizardDone=true。
 */
public class SetupWizardScreen extends Screen {
    /**
     * 截图冒烟用的夹具：给定状态机、电平、延迟和"现在"的时刻，不碰真实的音频引擎。
     * 设备列表固定成一个假的声卡名。
     */
    public record Fixture(SetupWizard wizard, float peak, double latencyMs, long nowMs, String engineStatus) {
        public Fixture(SetupWizard wizard, float peak, double latencyMs, long nowMs) {
            this(wizard, peak, latencyMs, nowMs, "OK");
        }
    }

    static final String FIXTURE_DEVICE = "USB Audio Interface";
    private static final int W = SetupWizardLayout.W;
    private static final int SCROLL_STEP = 24;
    private static final int TRACK_COLOR = 0xFF202020, THUMB_COLOR = 0xFF808080, THUMB_HOT = 0xFFB0B0B0;
    private static final ItemStack[] ROW_ICONS = new ItemStack[3];

    private final Screen parent;
    private final Fixture fixture;
    private final SetupWizard wizard;
    private final LevelMeter meter = new LevelMeter();
    private final ScrollState scroll = new ScrollState();
    /** 跟着滚动的控件和它们没滚动时的 y；导航按钮不在里面。 */
    private final Map<AbstractWidget, Integer> scrolled = new IdentityHashMap<>();
    private final List<Button> nav = new ArrayList<>();
    private DeviceList inputs, outputs;
    private boolean startedEngine;
    /** 拔掉声卡：步骤行变成提示；插回去自己重开引擎。 */
    private final WizardEngineWatch engineWatch = new WizardEngineWatch();
    private Page shownPage;
    private SetupWizardLayout lay;
    private int appliedOffset = Integer.MIN_VALUE;
    private boolean draggingThumb;
    private double dragStartY;
    private int dragStartOffset;

    public SetupWizardScreen(Screen parent) {
        this(parent, null);
    }

    public SetupWizardScreen(Screen parent, Fixture fixture) {
        super(Component.translatable("gui.riffcraft.wizard.title"));
        this.parent = parent;
        this.fixture = fixture;
        this.wizard = fixture != null ? fixture.wizard() : new SetupWizard();
    }

    /** 打开向导。没同意过读取声卡 / 麦克风就先问；选"暂不启用"等于跳过向导，进入完整设置（只听别人弹也用得上）。 */
    public static void open(Screen parent) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        dev.riffcraft.client.MicConsent.run(ClientConfig.MIC_CONSENT::get,
                accepted -> mc.setScreen(new MicConsentScreen(parent, accepted, () -> {
                    ClientConfig.SETUP_WIZARD_DONE.set(true);
                    mc.setScreen(new AudioSettingsScreen(parent));
                })),
                () -> ClientConfig.MIC_CONSENT.set(true),
                () -> mc.setScreen(new SetupWizardScreen(parent)));
    }

    // ---------------- 文本（每帧按当前状态折行）

    /** 本页要画的文字：说明、提示、完成页三行。 */
    private record Text(List<FormattedCharSequence> body, List<FormattedCharSequence> help, boolean bluetooth,
                        List<List<FormattedCharSequence>> rows) {
        int helpLines() { return help.size() + (bluetooth ? 1 : 0); }

        int[] rowLines() {
            int[] r = new int[rows.size()];
            for (int i = 0; i < r.length; i++) r[i] = rows.get(i).size();
            return r;
        }
    }

    private Text text() {
        Page p = wizard.page();
        List<FormattedCharSequence> body = font.split(Component.translatable(SetupWizard.bodyKey(p)), W);
        List<FormattedCharSequence> help = List.of();
        boolean bt = false;
        List<List<FormattedCharSequence>> rows = List.of();
        int helpW = W - 2 * 4;
        switch (p) {
            case SIGNAL -> {
                if (wizard.showSilentHelp(now())) help = font.split(Component.translatable(SetupWizard.silentHelpKey(os())), helpW);
            }
            case LISTEN -> {
                bt = fixture == null && AudioControls.bluetoothHandsFree(inputs.selected(), outputs.selected());
                if (wizard.showEchoHelp()) help = font.split(Component.translatable("gui.riffcraft.wizard.listen.help"), helpW);
            }
            case DONE -> {
                rows = new ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    rows.add(font.split(Component.translatable("gui.riffcraft.wizard.done.row" + i,
                            dev.riffcraft.client.KeyHints.advancements()), W - SetupWizardLayout.ICON_W));
                }
            }
            default -> { }
        }
        return new Text(body, help, bt, rows);
    }

    private SetupWizardLayout layout(Text t) {
        return SetupWizardLayout.compute(width, height, wizard.page(), t.body().size(), t.helpLines(), t.rowLines());
    }

    static SetupWizard.Os os() {
        return switch (Util.getPlatform()) {
            case OSX -> SetupWizard.Os.MAC;
            case WINDOWS -> SetupWizard.Os.WINDOWS;
            default -> SetupWizard.Os.OTHER;
        };
    }

    private long now() {
        return fixture != null ? fixture.nowMs() : System.currentTimeMillis();
    }

    // ---------------- 控件

    @Override
    protected void init() {
        if (inputs == null) reloadDevices();   // 只在打开时枚举一次；翻页、改窗口大小不重新枚举
        if (fixture == null && ClientConfig.MIC_CONSENT.get() && !startedEngine && !ClientAudio.isPlaying() && !ClientAudio.ENGINE.isRunning()) {
            ClientAudio.startEngine();   // 电平表要动、要能听到自己：和 K 菜单的"测试输入"一样
            startedEngine = true;
        }
        scrolled.clear();
        nav.clear();
        appliedOffset = Integer.MIN_VALUE;
        Page p = wizard.page();
        lay = layout(text());
        switch (p) {
            case INPUT -> {
                Box in = lay.box("input"), ch = lay.box("channel");
                scroll(AudioControls.inputButton(inputs, in.x(), in.y(), in.w()));
                scroll(AudioControls.channelButton(ch.x(), ch.y(), ch.w()));
            }
            case LISTEN -> {
                Box yes = lay.box("yes"), no = lay.box("no");
                scroll(Button.builder(Component.translatable("gui.riffcraft.wizard.listen.yes"), b -> wizard.answerEcho(true))
                        .bounds(yes.x(), yes.y(), yes.w(), yes.h()).build());
                scroll(Button.builder(Component.translatable("gui.riffcraft.wizard.listen.no"), b -> wizard.answerEcho(false))
                        .bounds(no.x(), no.y(), no.w(), no.h()).build());
            }
            case LATENCY -> {
                Box buf = lay.box("buffer");
                scroll(AudioControls.bufferButton(buf.x(), buf.y(), buf.w()));
            }
            default -> { }
        }
        Box back = lay.box("back"), skip = lay.box("skip"), next = lay.box("next");
        Button backB = navButton(Button.builder(Component.translatable("gui.riffcraft.wizard.back"), b -> {
            wizard.back();
            rebuildWidgets();
        }).bounds(back.x(), back.y(), back.w(), back.h()).build());
        backB.active = p != Page.INPUT;
        navButton(Button.builder(Component.translatable("gui.riffcraft.wizard.skip"), b -> {
            wizard.skip();
            finish(true);
        }).bounds(skip.x(), skip.y(), skip.w(), skip.h()).build());
        navButton(Button.builder(Component.translatable(p == Page.DONE ? "gui.done" : "gui.riffcraft.wizard.next"), b -> {
            wizard.next();
            if (wizard.finished()) finish(false); else rebuildWidgets();
        }).bounds(next.x(), next.y(), next.w(), next.h()).build());

        scroll.setBounds(lay.viewTop(), lay.viewBottom(), lay.contentBottom());
        if (shownPage != p) scroll.setOffset(0);   // 换页回到顶；同一页改窗口大小保留偏移
        shownPage = p;
        applyScroll(true);
    }

    private void scroll(AbstractWidget w) {
        addRenderableWidget(w);
        scrolled.put(w, w.getY());
    }

    private Button navButton(Button b) {
        nav.add(addRenderableWidget(b));
        return b;
    }

    private void reloadDevices() {
        if (fixture != null) {
            inputs = DeviceList.of(List.of(FIXTURE_DEVICE), FIXTURE_DEVICE, true);
            outputs = DeviceList.of(List.of(), "", false);
            return;
        }
        dev.riffcraft.audio.io.BluetoothCallMode.clearCache();
        String backend = ClientConfig.BACKEND.get();
        inputs = DeviceList.of(ClientAudio.ENGINE.inputDevices(backend), ClientConfig.INPUT_DEVICE.get(), true);
        outputs = DeviceList.of(ClientAudio.ENGINE.outputDevices(backend), ClientConfig.OUTPUT_DEVICE.get(), false);
    }

    /** 按当前偏移挪控件；整个滚出视口的控件设成不可用。 */
    private void applyScroll(boolean force) {
        if (!force && appliedOffset == scroll.offset()) return;
        appliedOffset = scroll.offset();
        for (Map.Entry<AbstractWidget, Integer> e : scrolled.entrySet()) {
            AbstractWidget w = e.getKey();
            w.setY(scroll.toScreen(e.getValue()));
            w.active = scroll.visible(e.getValue(), w.getHeight());
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (fixture != null) return;
        watchEngine(System.currentTimeMillis());
        float peak = ClientAudio.ENGINE.isRunning() ? ClientAudio.ENGINE.inputPeak() : 0;
        wizard.onLevel(peak, SetupWizard.signalGate(ClientConfig.GATE_THRESHOLD_DB.get()), now());
    }

    /** 自己开的引擎停了（声卡拔掉后引擎会停下）：每 2 秒看一眼配置的输入设备回来没有，回来了就重开。 */
    private void watchEngine(long now) {
        if (!startedEngine || ClientAudio.isPlaying() || ClientAudio.ENGINE.isRunning() || !engineWatch.dueForCheck(now)) return;
        boolean present;
        try {
            present = InputStatus.deviceAvailable(ClientAudio.ENGINE.inputDevices(ClientConfig.BACKEND.get()), ClientConfig.INPUT_DEVICE.get());
        } catch (Throwable t) {
            present = false;
        }
        if (engineWatch.shouldRestart(true, false, present, now)) {
            ClientAudio.startEngine();
            reloadDevices();   // 设备列表也跟着刷新（插回去的设备名可能变了）
            rebuildWidgets();
        }
    }

    /** 步骤行要显示的提示（null = 显示"第几步"）。 */
    private String engineAlert() {
        if (fixture != null) return WizardEngineWatch.alert(true, false, fixture.engineStatus());
        return WizardEngineWatch.alert(startedEngine, ClientAudio.ENGINE.isRunning(), ClientAudio.ENGINE.status());
    }

    // ---------------- 结束

    /** 完成或跳过：写入标志并存盘。跳过时进入完整设置（K 菜单）。 */
    private void finish(boolean toFullSettings) {
        ClientConfig.SETUP_WIZARD_DONE.set(true);
        ClientConfig.save();
        if (toFullSettings) {
            minecraft.setScreen(new AudioSettingsScreen(parent));
        } else {
            minecraft.setScreen(parent);
            ClientAudio.prewarm();
        }
    }

    /** Esc：不算完成，下次按 K 还是向导。 */
    @Override
    public void onClose() {
        ClientConfig.save();
        minecraft.setScreen(parent);
        ClientAudio.prewarm();   // 设备可能改了：现在就在后台换好
    }

    /** 不管怎么离开（完成、跳过、Esc、被别的界面顶掉），自己开的引擎都关掉。 */
    @Override
    public void removed() {
        super.removed();
        if (startedEngine && !ClientAudio.isPlaying()) ClientAudio.ENGINE.stop();
        startedEngine = false;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    // ---------------- 绘制

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        Text t = text();
        lay = layout(t);   // 提示出现 / 消失会改内容高度（控件位置不变）
        scroll.setBounds(lay.viewTop(), lay.viewBottom(), lay.contentBottom());
        applyScroll(false);
        renderBackground(g, mouseX, mouseY, pt);
        int cx = width / 2;
        Page p = wizard.page();
        g.drawCenteredString(font, title, cx, lay.titleY(), 0xFFFFFF);
        String alert = engineAlert();
        if (alert != null) {   // 声卡拔掉 / 引擎出错：步骤行换成红色提示（一直看得见，不跟着滚）
            g.drawCenteredString(font, Language.getInstance().getVisualOrder(font.substrByWidth(ClientAudio.text(alert), width - 8)),
                    cx, lay.stepY(), 0xFFFF6060);
        } else {
            g.drawCenteredString(font, Component.translatable("gui.riffcraft.wizard.step", p.ordinal() + 1, Page.values().length,
                    Component.translatable(SetupWizard.titleKey(p))), cx, lay.stepY(), 0xFFB0B0B0);
        }

        boolean inView = scroll.inViewport(mouseY) && !overScrollbar(mouseX, mouseY);
        int my = inView ? mouseY : -10_000;
        g.enableScissor(0, scroll.viewTop(), width, scroll.viewBottom());
        for (Renderable r : renderables) {
            if (r instanceof AbstractWidget w && scrolled.containsKey(w)) w.render(g, mouseX, my, pt);
        }
        g.pose().pushPose();
        g.pose().translate(0, -scroll.offset(), 0);   // 自己画的内容用没滚动的坐标，整体平移
        drawContent(g, t, mouseX, inView ? mouseY + scroll.offset() : -10_000);
        g.pose().popPose();
        g.disableScissor();
        for (Button b : nav) b.render(g, mouseX, mouseY, pt);
        drawScrollbar(g, mouseX, mouseY);
    }

    /** 跟着滚动的内容（内容坐标；mouseY 也是内容坐标，视口外是 -10000）。 */
    private void drawContent(GuiGraphics g, Text t, int mouseX, int mouseY) {
        Box body = lay.box("body");
        for (int i = 0; i < t.body().size(); i++) g.drawString(font, t.body().get(i), body.x(), body.y() + i * 10, 0xFFE0E0E0, false);
        switch (wizard.page()) {
            case INPUT -> drawMeter(g, lay.box("meter"), mouseX, mouseY);
            case SIGNAL -> {
                drawMeter(g, lay.box("meter"), mouseX, mouseY);
                Box st = lay.box("status");
                boolean seen = wizard.signalSeen();
                g.drawString(font, Component.translatable(seen ? "gui.riffcraft.wizard.signal.detected" : "gui.riffcraft.wizard.signal.waiting"),
                        st.x() + 2, st.y() + 1, seen ? 0xFF60E060 : 0xFF888888, false);
                drawHelp(g, t, mouseX, mouseY);
            }
            case LISTEN -> drawHelp(g, t, mouseX, mouseY);
            case LATENCY -> {
                Box l = lay.box("latency");
                boolean running = fixture != null || ClientAudio.ENGINE.isRunning();
                if (running) {
                    double ms = fixture != null ? fixture.latencyMs() : ClientAudio.ENGINE.latency().totalMs();
                    String backend = fixture != null ? "Java Sound" : ClientAudio.ENGINE.backendName();
                    g.drawString(font, AudioControls.latencyText(ms, backend), l.x() + 2, l.y() + 1, AudioControls.latencyColor(ms) | 0xFF000000, false);
                } else {
                    g.drawString(font, Component.translatable("gui.riffcraft.wizard.latency.off"), l.x() + 2, l.y() + 1, 0xFF888888, false);
                }
            }
            case DONE -> {
                for (int i = 0; i < t.rows().size(); i++) {
                    Box r = lay.box("row" + i);
                    List<FormattedCharSequence> lines = t.rows().get(i);
                    g.renderItem(rowIcon(i), r.x(), r.y() + (r.h() - 16) / 2);
                    int ty = r.y() + (r.h() - lines.size() * 10) / 2 + 1;
                    for (int j = 0; j < lines.size(); j++) {
                        g.drawString(font, lines.get(j), r.x() + SetupWizardLayout.ICON_W, ty + j * 10, 0xFFFFFFFF, false);
                    }
                }
            }
        }
    }

    private void drawMeter(GuiGraphics g, Box m, int mouseX, int mouseY) {
        float peak = fixture != null ? fixture.peak() : ClientAudio.ENGINE.isRunning() ? ClientAudio.ENGINE.inputPeak() : 0;
        double gate = ClientConfig.GATE_THRESHOLD_DB.get();
        meter.draw(g, m.x(), m.y(), m.w(), peak, gate, now());
        if (LevelMeter.hovered(m.x(), m.y(), m.w(), mouseX, mouseY)) setTooltipForNextRenderPass(meter.tooltip(gate));
    }

    /** 提示框：和 K 菜单的防回声提醒同一套颜色。LISTEN 页第一行可能是蓝牙通话模式提示。 */
    private void drawHelp(GuiGraphics g, Text t, int mouseX, int mouseY) {
        Box h = lay.box("help");
        if (h == null) return;
        g.fill(h.x(), h.y(), h.x() + h.w(), h.y() + h.h(), 0x55FFC040);
        g.renderOutline(h.x(), h.y(), h.w(), h.h(), 0xFFFFC040);
        int y = h.y() + SetupWizardLayout.BOX_PAD + 1;
        if (t.bluetooth()) {
            if (AudioControls.drawBluetoothHint(g, font, h.x() + h.w() / 2, y, mouseX, mouseY)) {
                setTooltipForNextRenderPass(AudioControls.bluetoothTip(font));
            }
            y += 10;
        }
        for (FormattedCharSequence line : t.help()) {
            g.drawString(font, line, h.x() + 4, y, 0xFFFFE080, false);
            y += 10;
        }
    }

    private static ItemStack rowIcon(int i) {
        if (ROW_ICONS[i] == null) {
            ROW_ICONS[i] = switch (i) {
                case 0 -> new ItemStack(ModRegistry.GUITAR_ST.get());
                case 1 -> new ItemStack(ModRegistry.CABLES.get(CableType.INSTRUMENT_3M).get());
                default -> new ItemStack(Items.KNOWLEDGE_BOOK);
            };
        }
        return ROW_ICONS[i];
    }

    // ---------------- 滚动

    private boolean overScrollbar(double mx, double my) {
        int x = lay.scrollbarX();
        return scroll.scrollable() && mx >= x - 2 && mx < x + SetupWizardLayout.BAR_W + 2 && scroll.inViewport(my);
    }

    private void drawScrollbar(GuiGraphics g, int mouseX, int mouseY) {
        if (!scroll.scrollable()) return;
        int x = lay.scrollbarX();
        g.fill(x, scroll.viewTop(), x + SetupWizardLayout.BAR_W, scroll.viewBottom(), TRACK_COLOR);
        int t = scroll.thumbTop(), th = scroll.thumbHeight();
        boolean hot = draggingThumb || (overScrollbar(mouseX, mouseY) && mouseY >= t && mouseY < t + th);
        g.fill(x, t, x + SetupWizardLayout.BAR_W, t + th, hot ? THUMB_HOT : THUMB_COLOR);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && overScrollbar(mx, my)) {
            int t = scroll.thumbTop(), th = scroll.thumbHeight();
            if (my < t || my >= t + th) {   // 点在轨道空白处：滑块中心跳到鼠标那里，再接着拖
                scroll.setOffset(scroll.offsetForDrag(scroll.offset(), my - (t + th / 2.0)));
                applyScroll(false);
            }
            draggingThumb = true;
            dragStartY = my;
            dragStartOffset = scroll.offset();
            return true;
        }
        if (!scroll.inViewport(my)) {   // 视口外只能点导航按钮，点不到被裁掉的那半截控件
            for (Button b : nav) {
                if (b.mouseClicked(mx, my, button)) {
                    setFocused(b);
                    return true;
                }
            }
            return false;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingThumb) {
            scroll.setOffset(scroll.offsetForDrag(dragStartOffset, my - dragStartY));
            applyScroll(false);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (draggingThumb && button == 0) {
            draggingThumb = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (scroll.scrollable() && sy != 0) {
            scroll.scrollBy((int) Math.round(-sy * SCROLL_STEP));
            applyScroll(false);
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }
}
