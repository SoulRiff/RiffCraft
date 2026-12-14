package dev.riffcraft.client.screen;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.audio.AudioEngine;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.wasapi.WasapiNotice;
import dev.riffcraft.client.ClientAudio;
import net.minecraft.client.gui.GuiGraphics;
import dev.riffcraft.jam.client.HeardPlayers;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** 按 K 打开：防回声提醒、输入/输出设备、通道、缓冲、后端、增益、电平表、估算延迟。 */
public class AudioSettingsScreen extends Screen {
    private static final String[] BACKENDS = AudioEngine.backendChoices();
    private static final int[] BUFFERS = {64, 128, 256, 512};
    private static final int W = 300;
    /** 多久之内有声音就算"正在听到"。 */
    private static final long HEARD_WINDOW_NANOS = 3_000_000_000L;
    private static final int MAX_HEARD_ROWS = 4;

    private final Screen parent;
    private List<String> inputs = new ArrayList<>(), outputs = new ArrayList<>();
    private int inputIndex, outputIndex;
    private boolean testing;
    private List<FormattedCharSequence> warnLines = List.of();
    private int warnTop, meterY, infoY, devY, levelY, pickY, othersY, listY, outStatusY;
    private List<java.util.UUID> shownHeard = List.of();
    private final List<net.minecraft.client.gui.components.AbstractWidget> othersWidgets = new ArrayList<>();
    private List<HeardPlayers.Row> shownRows = List.of();
    private int left, rowCap = 4, hiddenRows;
    /** Windows 且当前后端会走 WASAPI：多一行独占开关 + 状态行。 */
    private boolean wasapiUi;
    private int wasapiStatusY = -1;
    private Button retryButton;
    private float peakHoldDb = -60f;
    private long peakHoldAt;
    /** 窗口放不下时内容竖向滚动；放在字段里，rebuildWidgets / 改窗口大小重新 init 时偏移保留。 */
    private final ScrollState scroll = new ScrollState();
    /** 每个控件没滚动时的 y（新建的控件都按没滚动的位置摆，第一次见到就记下来）。 */
    private final java.util.Map<AbstractWidget, Integer> baseY = new java.util.IdentityHashMap<>();
    private AudioScreenLayout lay;
    private int appliedOffset = Integer.MIN_VALUE;
    private boolean draggingThumb;
    private double dragStartY;
    private int dragStartOffset;
    /** 滚轮一格滚多少像素（大约一行控件）。 */
    private static final int SCROLL_STEP = 24;
    /** 滚动条：细的深色轨道 + 浅色滑块，和电平表同一套平面颜色。 */
    private static final int BAR_W = 4, BAR_GAP = 4;
    private static final int TRACK_COLOR = 0xFF202020, THUMB_COLOR = 0xFF808080, THUMB_HOT = 0xFFB0B0B0;

    public AudioSettingsScreen(Screen parent) {
        super(Component.translatable("gui.riffcraft.audio_settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        baseY.clear();   // clearWidgets 已经把旧控件全拿掉了
        appliedOffset = Integer.MIN_VALUE;
        reloadDevices();
        int left = width / 2 - W / 2;
        warnLines = font.split(Component.translatable("gui.riffcraft.warning_echo"), W - 12);
        warnTop = 20;
        wasapiUi = AudioEngine.usesWasapi(ClientConfig.BACKEND.get());
        AudioScreenLayout lay = AudioScreenLayout.compute(height, warnLines.size(), wasapiUi);
        this.lay = lay;
        meterY = lay.meterY();
        int y = lay.devY();
        devY = y;

        addRenderableWidget(Button.builder(inputLabel(), b -> {
            inputIndex = (inputIndex + 1) % inputs.size();
            ClientConfig.INPUT_DEVICE.set(inputs.get(inputIndex));
            b.setMessage(inputLabel());
            restartIfRunning();
        }).bounds(left, y, 148, 20).build());
        addRenderableWidget(Button.builder(outputLabel(), b -> {
            outputIndex = (outputIndex + 1) % outputs.size();
            ClientConfig.OUTPUT_DEVICE.set(outputs.get(outputIndex));
            b.setMessage(outputLabel());
            restartIfRunning();
        }).bounds(left + 152, y, 148, 20).build());
        y += 24;

        boolean win = java.util.Arrays.asList(BACKENDS).contains("wasapi");   // Windows：后端名更长，给它多留点宽度
        addRenderableWidget(Button.builder(channelLabel(), b -> {
            ClientConfig.INPUT_CHANNEL.set(1 - ClientConfig.INPUT_CHANNEL.get());
            b.setMessage(channelLabel());
            restartIfRunning();
        }).bounds(left, y, win ? 76 : 96, 20).build());
        addRenderableWidget(Button.builder(bufferLabel(), b -> {
            ClientConfig.BUFFER_FRAMES.set(next(BUFFERS, ClientConfig.BUFFER_FRAMES.get()));
            b.setMessage(bufferLabel());
            restartIfRunning();
        }).bounds(left + (win ? 80 : 100), y, 96, 20).build());
        addRenderableWidget(Button.builder(backendLabel(), b -> {
            String cur = ClientConfig.BACKEND.get();
            int i = 0;
            while (i < BACKENDS.length && !BACKENDS[i].equals(cur)) i++;
            ClientConfig.BACKEND.set(BACKENDS[(i + 1) % BACKENDS.length]);
            b.setMessage(backendLabel());
            // 设备名在不同后端里不一样：切换后重新枚举
            rebuildWidgets();
            restartIfRunning();
        }).bounds(left + (win ? 180 : 200), y, win ? 120 : 100, 20).build());
        y += 24;
        wasapiStatusY = lay.statusY();
        retryButton = null;
        if (wasapiUi) {
            addRenderableWidget(Button.builder(exclusiveLabel(), b -> {
                ClientConfig.WASAPI_EXCLUSIVE.set(!ClientConfig.WASAPI_EXCLUSIVE.get());
                b.setMessage(exclusiveLabel());
                ClientAudio.ENGINE.clearWasapiFailure();   // 改了设置：之前的失败记录作废，重新试
                restartIfRunning();   // 开关是 WASAPI 设置键的一部分：不在播放就下次开始时自动重试
                rebuildWidgets();     // 设备列表按新状态重新取
            }).tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.riffcraft.wasapi_exclusive.tip")))
                    .bounds(left, y, 148, 20).build());
            retryButton = addRenderableWidget(Button.builder(Component.translatable("gui.riffcraft.wasapi_retry"), b -> {
                ClientAudio.ENGINE.retryWasapi();
                dev.riffcraft.jam.client.LiveJam.retryWasapiOutput();   // 其他玩家的输出也重新试 WASAPI
                rebuildWidgets();   // 设备列表缓存清了：重新枚举
                restartIfRunning();
            }).bounds(left + 152, y, 148, 20).build());
            retryButton.visible = ClientAudio.ENGINE.wasapiNeedsRetry() || dev.riffcraft.jam.client.LiveJam.wasapiOutputNeedsRetry();
            y += 24;
            if (lay.statusY() >= 0) y += 11;   // 矮窗口：状态行放到底部信息区，不挤占控件
        }
        levelY = y;

        addRenderableWidget(new KnobSlider(left, y, 148, Component.translatable("gui.riffcraft.input_gain"),
                (float) (ClientConfig.INPUT_GAIN.get() / 8.0), v -> {
            ClientConfig.INPUT_GAIN.set(v * 8.0);
            ClientAudio.ENGINE.setGains(ClientConfig.INPUT_GAIN.get(), ClientConfig.OUTPUT_VOLUME.get());
        }));
        addRenderableWidget(new KnobSlider(left + 152, y, 148, Component.translatable("gui.riffcraft.output_volume"),
                (float) (ClientConfig.OUTPUT_VOLUME.get() / 2.0), v -> {
            ClientConfig.OUTPUT_VOLUME.set(v * 2.0);
            ClientAudio.ENGINE.setGains(ClientConfig.INPUT_GAIN.get(), ClientConfig.OUTPUT_VOLUME.get());
        }));
        y += 24;

        pickY = y;
        addRenderableWidget(Button.builder(pickupLabel(), b -> {
            String[] o = ClientConfig.PICKUP_OPTIONS;
            String cur = ClientConfig.REAL_PICKUP.get();
            int i = java.util.Arrays.asList(o).indexOf(cur);
            ClientConfig.REAL_PICKUP.set(o[(i + 1) % o.length]);
            b.setMessage(pickupLabel());
        }).tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.riffcraft.real_pickup.tip")))
                .bounds(left, y, W, 20).build());
        y += 24;

        othersY = y;
        addRenderableWidget(Button.builder(hearLabel(), b -> {
            ClientConfig.HEAR_OTHERS.set(!ClientConfig.HEAR_OTHERS.get());
            b.setMessage(hearLabel());
        }).bounds(left, y, 148, 20).build());
        addRenderableWidget(new PercentSlider(left + 152, y, 148, Component.translatable("gui.riffcraft.others_volume"),
                ClientConfig.OTHER_PLAYERS_VOLUME.get() / 2.0, v -> ClientConfig.OTHER_PLAYERS_VOLUME.set(v * 2.0)));
        y += 24;
        // 让附近玩家听到我（关掉就不编码、不上传）
        addRenderableWidget(Button.builder(shareLabel(), b -> {
            ClientConfig.SHARE_LIVE.set(!ClientConfig.SHARE_LIVE.get());
            b.setMessage(shareLabel());
        }).bounds(left, y, W, 20).build());
        y += 24;

        listY = y;
        this.left = left;
        rowCap = lay.rowCap();   // 窗口矮就只留一排
        buildOthers();
        y += rowCap / 2 * 14 + 12;
        outStatusY = y - 2;   // "其他玩家声音输出"状态行
        y += 10;

        addRenderableWidget(Button.builder(testLabel(), b -> {
            if (ClientAudio.isPlaying()) return;
            testing = !testing;
            if (testing) ClientAudio.startEngine(); else ClientAudio.ENGINE.stop();
            b.setMessage(testLabel());
        }).bounds(left, y, 148, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(left + 152, y, 148, 20).build());
        infoY = y + 26;
        // 窗口大小 / GUI 缩放 / 行数变了：偏移重新夹住（不回到顶），控件按偏移摆好
        updateScrollBounds();
        applyScroll(true);
    }

    /** 底部信息区这一帧有几行（和 render 里画的条件一致）。 */
    private int infoLineCount() {
        int n = 1;   // 平台提示总在
        if (wasapiUi && wasapiStatusY < 0) n++;
        if (ClientAudio.ENGINE.isRunning()) n += 2;
        String warn = ClientAudio.ENGINE.warning(), st = ClientAudio.ENGINE.status();
        if (!warn.isEmpty() || (!st.isEmpty() && !"OK".equals(st))) n++;
        if (bluetoothHandsFree()) n++;
        if (ClientAudio.timeBasedEffectsActive()) n++;
        return n;
    }

    private void updateScrollBounds() {
        if (lay == null) return;
        scroll.setBounds(AudioScreenLayout.VIEW_TOP, lay.viewBottom(height), lay.contentBottom(infoLineCount()));
    }

    /** 按当前偏移挪控件；整个滚出视口的控件设成不可用（Tab / 回车也选不中它）。 */
    private void applyScroll(boolean force) {
        if (!force && appliedOffset == scroll.offset()) return;
        appliedOffset = scroll.offset();
        for (GuiEventListener c : children()) {
            if (!(c instanceof AbstractWidget w)) continue;
            int by = baseY.computeIfAbsent(w, AbstractWidget::getY);
            w.setY(scroll.toScreen(by));
            w.active = scroll.visible(by, w.getHeight());
        }
    }

    /** 只重建"其他玩家"的行按钮；不动别的控件，更不重新枚举设备。 */
    private void buildOthers() {
        for (var w : othersWidgets) { removeWidget(w); baseY.remove(w); }
        othersWidgets.clear();
        List<HeardPlayers.Row> all = HeardPlayers.rows(System.nanoTime(), HEARD_WINDOW_NANOS);
        hiddenRows = Math.max(0, all.size() - rowCap);
        shownRows = all.subList(0, Math.min(all.size(), rowCap));
        List<java.util.UUID> ids = new ArrayList<>();
        for (int i = 0; i < shownRows.size(); i++) {
            HeardPlayers.Row r = shownRows.get(i);
            ids.add(r.id());
            int bx = left + (i % 2) * 152 + 148 - 50, by = listY + (i / 2) * 14;
            othersWidgets.add(addRenderableWidget(Button.builder(muteLabel(r.id()), b -> {
                HeardPlayers.toggleMuted(r.id(), r.name());
                b.setMessage(muteLabel(r.id()));
            }).bounds(bx, by, 50, 12).build()));
        }
        shownHeard = ids;
        applyScroll(true);   // 新的行按钮也跟着偏移
    }

    private Component exclusiveLabel() {
        return Component.translatable("gui.riffcraft.wasapi_exclusive",
                ClientConfig.WASAPI_EXCLUSIVE.get() ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
    }

    /** WASAPI 状态行（一行）：返回 文字 + 颜色；没有可说的就是 null。 */
    private Component wasapiLine(int[] color) {
        WasapiNotice.State st = ClientAudio.ENGINE.wasapiState();
        WasapiNotice.Line l = WasapiNotice.line(st);
        switch (l.kind()) {
            case ACTIVE -> {
                Component modes = l.split()
                        ? Component.translatable("gui.riffcraft.wasapi.split", Component.translatable(WasapiNotice.modeKey(l.modeA())),
                                Component.translatable(WasapiNotice.modeKey(l.modeB())))
                        : Component.translatable(WasapiNotice.modeKey(l.modeB()));
                MutableComponent c = Component.translatable("gui.riffcraft.wasapi.status", modes, l.period(), l.roundTrip());
                if (l.reason() != null) c.append(" · ").append(Component.translatable(l.reason().langKey()));
                color[0] = l.reason() == null ? 0xFF80C080 : 0xFFE0C040;
                return c;
            }
            case FALLBACK -> {
                color[0] = 0xFFE0C040;
                return Component.translatable("gui.riffcraft.wasapi.fallback", Component.translatable(l.reason().langKey()));
            }
            default -> {
                color[0] = 0xFF888888;
                return Component.translatable("gui.riffcraft.wasapi.idle");
            }
        }
    }

    private void drawWasapiLine(GuiGraphics g, int x, int y, int mouseX, int mouseY) {
        int[] color = new int[1];
        Component line = wasapiLine(color);
        String full = line.getString();
        net.minecraft.network.chat.FormattedText cut = font.width(line) > W - 4
                ? net.minecraft.network.chat.FormattedText.composite(font.substrByWidth(line, W - 4 - font.width("…")),
                        net.minecraft.network.chat.FormattedText.of("…"))
                : line;
        g.drawString(font, net.minecraft.locale.Language.getInstance().getVisualOrder(cut), x + 2, y, color[0], false);
        if (mouseX >= x && mouseX < x + W && mouseY >= y - 1 && mouseY < y + 10) {
            String sum = ClientAudio.ENGINE.wasapiSummary();
            Component tip = ClientAudio.ENGINE.wasapiCrashNotice()
                    ? Component.translatable("message.riffcraft.wasapi_crash")
                    : Component.literal(sum.isEmpty() ? full : full + "\n" + sum);
            setTooltipForNextRenderPass(font.split(tip, 260));   // 推迟到裁剪和平移之外再画
        }
    }

    private Component hearLabel() {
        return Component.translatable("gui.riffcraft.hear_others",
                ClientConfig.HEAR_OTHERS.get() ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
    }

    private Component shareLabel() {
        return Component.translatable("gui.riffcraft.share_live",
                ClientConfig.SHARE_LIVE.get() ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
    }

    private static Component muteLabel(java.util.UUID id) {
        return Component.translatable(HeardPlayers.isMuted(id) ? "gui.riffcraft.unmute" : "gui.riffcraft.mute");
    }

    /** 列表成员（按稳定顺序）有变化才只重排那几行。 */
    @Override
    public void tick() {
        super.tick();
        if (retryButton != null) retryButton.visible = ClientAudio.ENGINE.wasapiNeedsRetry() || dev.riffcraft.jam.client.LiveJam.wasapiOutputNeedsRetry();
        List<java.util.UUID> now = new ArrayList<>();
        for (HeardPlayers.Row r : HeardPlayers.rows(System.nanoTime(), HEARD_WINDOW_NANOS)) now.add(r.id());
        now = now.subList(0, Math.min(now.size(), rowCap));
        if (!now.equals(shownHeard)) buildOthers();
    }

    private void reloadDevices() {
        dev.riffcraft.audio.io.BluetoothCallMode.clearCache();
        String backend = ClientConfig.BACKEND.get();
        inputs = new ArrayList<>();
        inputs.add("");
        inputs.addAll(ClientAudio.ENGINE.inputDevices(backend));
        outputs = new ArrayList<>();
        outputs.add("");
        outputs.addAll(ClientAudio.ENGINE.outputDevices(backend));
        String in = dev.riffcraft.audio.io.DeviceNames.resolve(ClientConfig.INPUT_DEVICE.get(), inputs.subList(1, inputs.size()));
        inputIndex = Math.max(0, inputs.indexOf(in == null ? ClientConfig.INPUT_DEVICE.get() : in));
        outputIndex = Math.max(0, outputs.indexOf(ClientConfig.OUTPUT_DEVICE.get()));
    }

    private static int next(int[] opts, int cur) {
        for (int i = 0; i < opts.length; i++) if (opts[i] == cur) return opts[(i + 1) % opts.length];
        return opts[1];
    }

    /** 引擎在运行就重启（startEngine 内部先 stop 再 start，保证只有一个音频线程）。 */
    private void restartIfRunning() {
        if (ClientAudio.ENGINE.isRunning()) ClientAudio.startEngine();
    }

    private Component deviceName(String d) {
        return d.isEmpty() ? Component.translatable("gui.riffcraft.default_device") : Component.literal(dev.riffcraft.audio.io.DeviceNames.display(d));
    }

    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase().contains("mac");

    private Component inputLabel() { return Component.translatable("gui.riffcraft.device", deviceName(inputs.get(inputIndex))); }
    private Component outputLabel() { return Component.translatable("gui.riffcraft.output_device", deviceName(outputs.get(outputIndex))); }
    private Component channelLabel() { return Component.translatable("gui.riffcraft.channel", ClientConfig.INPUT_CHANNEL.get() + 1); }

    private Component bufferLabel() {
        int f = ClientConfig.BUFFER_FRAMES.get();
        return Component.translatable("gui.riffcraft.buffer", f, String.format("%.1f", f / 48.0));
    }

    private Component backendLabel() {
        return Component.translatable("gui.riffcraft.backend",
                Component.translatable("gui.riffcraft.backend." + ClientConfig.BACKEND.get()));
    }

    private Component pickupLabel() {
        return Component.translatable("gui.riffcraft.real_pickup",
                Component.translatable("pickup.riffcraft." + ClientConfig.REAL_PICKUP.get()));
    }

    private Component testLabel() {
        return Component.translatable(testing ? "gui.riffcraft.test_stop" : "gui.riffcraft.test_start");
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        updateScrollBounds();   // 信息区行数每帧可能变（警告、蓝牙提示……）：随时重新夹住
        applyScroll(false);
        renderBackground(g, mouseX, mouseY, pt);
        int cx = width / 2, left = cx - W / 2;
        g.drawCenteredString(font, title, cx, 6, 0xFFFFFF);   // 标题固定，不滚

        // 视口外（标题行、滚动条上）的鼠标不算悬停在被裁掉的控件上
        boolean inView = scroll.inViewport(mouseY) && !overScrollbar(mouseX, mouseY);
        int my = inView ? mouseY : -10_000;
        g.enableScissor(0, scroll.viewTop(), width, scroll.viewBottom());
        for (Renderable r : renderables) r.render(g, mouseX, my, pt);   // 控件已经按偏移挪好了
        g.pose().pushPose();
        g.pose().translate(0, -scroll.offset(), 0);   // 自己画的文字、电平表用没滚动的坐标画，整体平移
        drawContent(g, mouseX, inView ? mouseY + scroll.offset() : -10_000, cx, left);
        g.pose().popPose();
        g.disableScissor();
        drawScrollbar(g, mouseX, mouseY);
    }

    private int barX() { return width / 2 + W / 2 + BAR_GAP; }

    /** 滚动条的可点范围比画出来的宽一点，好抓。 */
    private boolean overScrollbar(double mx, double my) {
        int x = barX();
        return scroll.scrollable() && mx >= x - 2 && mx < x + BAR_W + 2 && scroll.inViewport(my);
    }

    private void drawScrollbar(GuiGraphics g, int mouseX, int mouseY) {
        if (!scroll.scrollable()) return;   // 放得下就不显示
        int x = barX();
        g.fill(x, scroll.viewTop(), x + BAR_W, scroll.viewBottom(), TRACK_COLOR);
        int t = scroll.thumbTop(), th = scroll.thumbHeight();
        boolean hot = draggingThumb || (overScrollbar(mouseX, mouseY) && mouseY >= t && mouseY < t + th);
        g.fill(x, t, x + BAR_W, t + th, hot ? THUMB_HOT : THUMB_COLOR);
    }

    /** 跟着滚动的内容（内容坐标；mouseY 也已换成内容坐标，视口外是 -10000）。 */
    private void drawContent(GuiGraphics g, int mouseX, int mouseY, int cx, int left) {
        // 防回声提醒框
        int boxBottom = warnTop + warnLines.size() * 10 + 6;
        g.fill(left, warnTop, left + W, boxBottom, 0x55FFC040);
        g.renderOutline(left, warnTop, W, boxBottom - warnTop, 0xFFFFC040);
        for (int i = 0; i < warnLines.size(); i++) {
            g.drawString(font, warnLines.get(i), left + 6, warnTop + 4 + i * 10, 0xFFFFE080);
        }

        // 分组标题写在左边空白处（不占竖向空间）
        int hx = left - 6;
        heading(g, "gui.riffcraft.group_level", hx, meterY);
        heading(g, "gui.riffcraft.group_device", hx, devY + 6);
        heading(g, "gui.riffcraft.group_gain", hx, levelY + 6);
        heading(g, "gui.riffcraft.group_guitar", hx, pickY + 6);
        heading(g, "gui.riffcraft.group_others", hx, othersY + 6);
        if (shownRows.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("gui.riffcraft.nobody_playing"), cx, listY + 8, 0xFF888888);
        }
        for (int i = 0; i < shownRows.size(); i++) {
            HeardPlayers.Row r = shownRows.get(i);
            String n = font.plainSubstrByWidth(r.name(), 148 - 50 - 6);
            g.drawString(font, n, left + (i % 2) * 152 + 2, listY + (i / 2) * 14 + 2,
                    r.active() && !r.muted() ? 0xFFFFFFFF : 0xFF808080);
        }
        if (hiddenRows > 0) {
            g.drawString(font, Component.translatable("gui.riffcraft.more_players", hiddenRows),
                    left + 2, listY + rowCap / 2 * 14 + 2, 0xFF888888);
        }
        var os = dev.riffcraft.jam.client.LiveJam.outputStatus();
        Component outSt = Component.translatable("gui.riffcraft.others_output",
                Component.translatable(dev.riffcraft.jam.client.OutputStatus.key(os.state())));
        if (!os.reason().isEmpty() && os.state() != dev.riffcraft.jam.client.OutputStatus.State.OK) {
            outSt = outSt.copy().append(" (" + os.reason() + ")");
        }
        int stColor = switch (os.state()) {
            case OK -> 0xFF80C080;
            case RETRYING -> 0xFFE0C040;
            case GAVE_UP -> 0xFFE06060;
            case OFF -> 0xFF888888;
        };
        g.drawString(font, net.minecraft.locale.Language.getInstance().getVisualOrder(font.substrByWidth(outSt, W - 4)),
                left + 2, outStatusY, stColor, false);

        // 输入电平表：−60…0 dB，刻度、峰值保持（1.5 秒）、降噪门限（蓝线）
        float peak = ClientAudio.ENGINE.isRunning() ? ClientAudio.ENGINE.inputPeak() : 0;
        double db = 20 * Math.log10(Math.max(peak, 1e-5));
        long now = System.currentTimeMillis();
        if (db >= peakHoldDb || now - peakHoldAt > 1500) { peakHoldDb = (float) Math.max(-60, db); peakHoldAt = now; }
        g.fill(left, meterY, left + W, meterY + 11, 0xFF202020);
        int color = db > -3 ? 0xFFE04040 : db > -12 ? 0xFFE0C040 : 0xFF40C060;
        g.fill(left + 1, meterY + 1, left + 1 + (int) ((W - 2) * frac(db)), meterY + 10, color);
        for (int t : new int[]{-48, -36, -24, -12, -6, -3}) {
            int tx = left + 1 + (int) ((W - 2) * frac(t));
            g.fill(tx, meterY + 8, tx + 1, meterY + 11, 0xFF606060);
        }
        int hxp = left + 1 + (int) ((W - 2) * frac(peakHoldDb));
        if (peakHoldDb > -59) g.fill(hxp - 1, meterY + 1, hxp + 1, meterY + 10, 0xFFFFFFFF);
        int gx = left + 1 + (int) ((W - 2) * frac(ClientConfig.GATE_THRESHOLD_DB.get()));
        g.fill(gx, meterY - 1, gx + 1, meterY + 12, 0xFF4090FF);
        if (mouseX >= left && mouseX < left + W && mouseY >= meterY && mouseY < meterY + 11) {
            setTooltipForNextRenderPass(Component.translatable("gui.riffcraft.meter_tip", String.format("%.0f", peakHoldDb),
                    String.format("%.0f", ClientConfig.GATE_THRESHOLD_DB.get())));
        }

        if (wasapiUi && wasapiStatusY >= 0) drawWasapiLine(g, left, wasapiStatusY, mouseX, mouseY);
        int y = infoY;
        if (wasapiUi && wasapiStatusY < 0) { drawWasapiLine(g, left, y, mouseX, mouseY); y += 11; }
        if (ClientAudio.ENGINE.isRunning()) {
            LatencyEstimate l = ClientAudio.ENGINE.latency();
            double ms = l.totalMs();
            int lc = ms <= 25 ? 0x60E060 : ms <= 40 ? 0xE0C040 : 0xE05050;
            g.drawCenteredString(font, Component.translatable("gui.riffcraft.latency",
                    String.format("%.1f", ms), ClientAudio.ENGINE.backendName()), cx, y, lc);
            y += 11;
            String in = ClientAudio.ENGINE.actualInput(), out = ClientAudio.ENGINE.actualOutput();
            g.drawCenteredString(font, Component.translatable("gui.riffcraft.in_use",
                    deviceName(in), deviceName(out)), cx, y, 0xAAAAAA);
            y += 11;
        }
        String warn = ClientAudio.ENGINE.warning();
        String st = ClientAudio.ENGINE.status();
        if (!warn.isEmpty()) { g.drawCenteredString(font, ClientAudio.text(warn), cx, y, 0xFF6060); y += 11; }
        else if (!st.isEmpty() && !"OK".equals(st)) { g.drawCenteredString(font, ClientAudio.text(st), cx, y, 0xFF6060); y += 11; }
        if (bluetoothHandsFree()) {   // 蓝牙耳机通话模式：一行短提示，悬停看按平台的完整建议
            Component bt = Component.translatable("gui.riffcraft.bt_handsfree.short");
            int bw = font.width(bt);
            g.drawCenteredString(font, bt, cx, y, 0xFFFF55);
            if (mouseX >= cx - bw / 2 && mouseX < cx + bw / 2 + 1 && mouseY >= y - 1 && mouseY < y + 10) {
                setTooltipForNextRenderPass(font.split(Component.translatable(ClientAudio.bluetoothAdviceKey()), 260));
            }
            y += 11;
        }
        if (ClientAudio.timeBasedEffectsActive()) {
            g.drawCenteredString(font, Component.translatable("gui.riffcraft.echo_from_fx"), cx, y, 0xFFA040);
            y += 11;
        }
        g.drawCenteredString(font, Component.translatable(MAC ? "gui.riffcraft.mac_hint" : "gui.riffcraft.win_hint"), cx, y, 0x888888);
    }

    /** 选中的（或正在用的）输入/输出是蓝牙耳机的通话模式。 */
    private boolean bluetoothHandsFree() {
        if (dev.riffcraft.audio.io.BluetoothCallMode.active(inputs.get(inputIndex), outputs.get(outputIndex))) return true;
        return ClientAudio.ENGINE.isRunning() && ClientAudio.usingBluetoothHandsFree();
    }

    private static float frac(double db) {
        return (float) Math.max(0, Math.min(1, (db + 60) / 60));
    }

    private void heading(GuiGraphics g, String key, int rightX, int y) {
        Component c = Component.translatable(key);
        g.drawString(font, c, rightX - font.width(c), y, 0xFFB0B0B0, false);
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
        if (!scroll.inViewport(my)) return false;   // 视口外：不能点到被裁掉的那半截控件
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingThumb) {
            scroll.setOffset(scroll.offsetForDrag(dragStartOffset, my - dragStartY));
            applyScroll(false);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);   // 正在拖的滑条拖出视口也照常收到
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

    @Override
    public void onClose() {
        if (testing && !ClientAudio.isPlaying()) ClientAudio.ENGINE.stop();
        ClientConfig.save();
        ClientAudio.prewarm();   // 设备可能改了：现在（关菜单时）就在后台换好，别等到右键演奏时再开
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    /** 0～200% 的滑条。 */
    private static final class PercentSlider extends AbstractSliderButton {
        private final Component label;
        private final java.util.function.DoubleConsumer onChange;

        PercentSlider(int x, int y, int w, Component label, double value, java.util.function.DoubleConsumer onChange) {
            super(x, y, w, 20, Component.empty(), Math.max(0, Math.min(1, value)));
            this.label = label;
            this.onChange = onChange;
            updateMessage();
        }

        @Override
        protected void updateMessage() { setMessage(label.copy().append(String.format(": %d%%", Math.round(value * 200)))); }

        @Override
        protected void applyValue() { onChange.accept(value); }
    }
}
