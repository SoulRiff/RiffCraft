package dev.riffcraft.client.screen;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.audio.AudioEngine;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.wasapi.WasapiNotice;
import dev.riffcraft.client.ClientAudio;
import net.minecraft.client.gui.GuiGraphics;
import dev.riffcraft.jam.client.HeardPlayers;
import net.minecraft.client.gui.components.AbstractSliderButton;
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

    public AudioSettingsScreen(Screen parent) {
        super(Component.translatable("gui.riffcraft.audio_settings"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        reloadDevices();
        int left = width / 2 - W / 2;
        warnLines = font.split(Component.translatable("gui.riffcraft.warning_echo"), W - 12);
        warnTop = 20;
        wasapiUi = AudioEngine.usesWasapi(ClientConfig.BACKEND.get());
        AudioScreenLayout lay = AudioScreenLayout.compute(height, warnLines.size(), wasapiUi);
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
    }

    /** 只重建"其他玩家"的行按钮；不动别的控件，更不重新枚举设备。 */
    private void buildOthers() {
        for (var w : othersWidgets) removeWidget(w);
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
            g.renderTooltip(font, font.split(tip, 260), mouseX, mouseY);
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
        super.render(g, mouseX, mouseY, pt);
        int cx = width / 2, left = cx - W / 2;
        g.drawCenteredString(font, title, cx, 6, 0xFFFFFF);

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
            case RETRYING, WAITING -> 0xFFE0C040;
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
            g.renderTooltip(font, Component.translatable("gui.riffcraft.meter_tip", String.format("%.0f", peakHoldDb),
                    String.format("%.0f", ClientConfig.GATE_THRESHOLD_DB.get())), mouseX, mouseY);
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
                g.renderTooltip(font, font.split(Component.translatable(ClientAudio.bluetoothAdviceKey()), 260), mouseX, mouseY);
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
