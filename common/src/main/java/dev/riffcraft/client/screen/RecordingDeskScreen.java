package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.play.PlaybackClient;
import dev.riffcraft.jam.play.SongPlayback;
import dev.riffcraft.jam.play.WavExport;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongPermissions.Role;
import dev.riffcraft.jam.song.TrackMeta;
import dev.riffcraft.platform.Platform;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 录音台操作面板（只在客户端；不用容器菜单）。右键录音台时打开，实时读 {@link DeskStates#CLIENT}：
 * 录音台被拆、或 {@link DeskStates#STALE_MS} 内没收到状态就自己关掉。
 * <p>每个控件只发一条 {@link SongCommand}，真正的权限检查在服务器；这里用同一套规则（{@link DeskControls}）
 * 把当前不能用的控件压暗。客户端不知道 OP 等级，OP 在这里只看到自己真实角色的控件，但他的命令服务器照样接受。
 * <p>面板底图、控件位置来自 tools/gen_desk.py 生成的 panels/recording_desk.txt，排布见 {@link RecordingDeskLayout}。
 */
public class RecordingDeskScreen extends Screen {
    /** 旋钮 / 推子停手这么久才发命令（服务器每人每秒最多 10 条命令）。 */
    private static final long DEBOUNCE_MS = 150;
    /** "添加成员"列出录音台这么多格内的玩家。 */
    private static final double ADD_RANGE = 16;
    private static final int POPUP_NONE = 0, POPUP_ADD = 1, POPUP_REMOVE = 2;
    private static final int LED_GREEN = 0xFF40E060, LED_RED = 0xFFF03028, LED_AMBER = 0xFFF0B030;
    private static final int LIT_MUTE = 0x90F0A020, LIT_SOLO = 0x9040D060;
    private static final int SEG_ON = 0xFFFF3A28, SEG_OFF = 0xFF3A1410;
    private static final int LCD_INK = 0x5AE678, TAPE_INK = 0x202020, TAPE_OWN = 0x1E3C8C, TAPE_EMPTY = 0x9A9484;

    private final BlockPos pos;
    private final long openedMs = DeskClient.nowMs();
    private boolean seen;

    private PanelLayout panel;
    private RecordingDeskLayout layout;
    private int page, popup = POPUP_NONE, popupPage;
    private List<Member> popupEntries = List.of();

    private PanelKey rec, play, stop, rew, metro, clear, add, remove, prev, next;
    private StepKnob tempo, bars;
    private final PanelKey[] mute = new PanelKey[RecordingDeskLayout.STRIPS];
    private final PanelKey[] solo = new PanelKey[RecordingDeskLayout.STRIPS];
    private final PanelKey[] delete = new PanelKey[RecordingDeskLayout.STRIPS];
    private final PanelFader[] faders = new PanelFader[RecordingDeskLayout.STRIPS];
    private EditBox nameBox;
    private Button export, burn;
    /** 导出按钮上次设的提示（键 + 参数），没变就不重建 Tooltip。 */
    private String exportTip = "";
    /** 歌名输入框里用户改过、还没提交的文字（重建控件时保留）；null = 没在改。 */
    private String nameDraft;
    private boolean nameWasFocused, syncingName;

    private boolean settingsPending;
    private long settingsAt, volumeAt;
    private final Map<UUID, Float> volumePending = new HashMap<>();

    private record Member(UUID id, String name) {}

    public RecordingDeskScreen(BlockPos pos) {
        super(Component.translatable("block.riffcraft.recording_desk"));
        this.pos = pos.immutable();
    }

    private static Component tr(String key, Object... args) { return Component.translatable("gui.riffcraft.desk." + key, args); }

    /** 打开面板以后收到的状态；之前留下的旧条目当作还没有（显示"正在连接"）。 */
    private SongState state() { return DeskStates.CLIENT.receivedSince(pos, openedMs) ? DeskStates.CLIENT.get(pos) : null; }

    private UUID me() { return minecraft.player == null ? new UUID(0, 0) : minecraft.player.getUUID(); }

    // ───────────── 控件 ─────────────

    @Override
    protected void init() {
        dev.riffcraft.jam.client.LiveJam.setOutputWarm(true);   // 预热远程输出：开录时节拍器的预备拍第一下不被设备打开吞掉
        nameWasFocused = false;
        panel = PanelView.load("recording_desk");
        if (panel == null) {               // 资源包坏了：第一个 tick 里关掉（不在 init 里切界面）
            layout = null;
            return;
        }
        layout = RecordingDeskLayout.compute(panel, width, height);
        int s = layout.scale();
        rew = key("rew", tr("rewind"), () -> send(Op.REWIND));
        stop = key("stop", tr("stop"), () -> send(Op.STOP));
        play = key("play", tr("play"), () -> send(Op.PLAY));
        rec = key("rec", tr("record"), this::pressRecord);
        metro = key("metro", tr("metronome"), this::toggleMetronome);
        for (PanelLayout.Knob k : panel.knobs()) {
            if (k.param() == 0) {
                tempo = addRenderableWidget(new StepKnob(k, layout.get("knob_tempo"), layout.panelX(), layout.panelY(), s,
                        tr("tempo"), SongLimits.MIN_BPM, SongLimits.MAX_BPM, v -> settingsChanged()));
            } else {
                bars = addRenderableWidget(new StepKnob(k, layout.get("knob_bars"), layout.panelX(), layout.panelY(), s,
                        tr("bars"), SongLimits.MIN_BARS, SongLimits.MAX_BARS, v -> settingsChanged()));
            }
        }
        for (int i = 0; i < RecordingDeskLayout.STRIPS; i++) {
            final int strip = i;
            mute[i] = key("mute" + i, tr("mute"), () -> toggle(strip, Op.MUTE));
            solo[i] = key("solo" + i, tr("solo"), () -> toggle(strip, Op.SOLO));
            delete[i] = key("delete" + i, tr("delete"), () -> confirmDelete(strip));
            faders[i] = addRenderableWidget(new PanelFader(layout.get("fader" + i), s, tr("volume"), v -> volumeChanged(strip, v)));
        }
        add = key("add", tr("add_member"), () -> openPopup(POPUP_ADD));
        remove = key("remove", tr("remove_member"), () -> openPopup(POPUP_REMOVE));
        clear = key("clear", tr("clear"), this::confirmClear);
        prev = key("prev", tr("prev_page"), () -> page--);
        next = key("next", tr("next_page"), () -> page++);

        Rect nb = layout.get("name_box");
        nameBox = addRenderableWidget(new EditBox(font, nb.x(), nb.y(), nb.w(), nb.h(), tr("name")));
        nameBox.setMaxLength(SongPayloads.MAX_NAME);
        nameBox.setHint(tr("name_hint").copy().withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        SongState st = state();
        syncingName = true;
        nameBox.setValue(nameDraft != null ? nameDraft : st == null ? "" : st.song().name());
        syncingName = false;
        nameBox.setResponder(t -> { if (!syncingName) nameDraft = t; });

        Rect ex = layout.get("export");
        export = addRenderableWidget(Button.builder(tr("export"), b -> pressExport()).bounds(ex.x(), ex.y(), ex.w(), ex.h()).build());
        exportTip = "";
        Rect bn = layout.get("burn");
        burn = addRenderableWidget(Button.builder(tr("burn"), b -> pressBurn()).bounds(bn.x(), bn.y(), bn.w(), bn.h())
                .tooltip(Tooltip.create(tr("burn_hint"))).build());
        Rect dn = layout.get("done");
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(dn.x(), dn.y(), dn.w(), dn.h()).build());

        if (popup != POPUP_NONE) buildPopup();
        refresh(DeskClient.nowMs());
    }

    private PanelKey key(String name, Component label, Runnable onPress) {
        return addRenderableWidget(new PanelKey(layout.get(name), label, onPress));
    }

    // ───────────── 每 tick ─────────────

    @Override
    public void tick() {
        if (layout == null) {
            onClose();
            return;
        }
        long now = DeskClient.nowMs();
        if (DeskStates.CLIENT.receivedSince(pos, openedMs)) seen = true;   // 打开前留下的旧状态不算"见过"
        if (DeskStates.CLIENT.shouldClose(pos, seen, openedMs, now)) {
            onClose();
            return;
        }
        if (nameWasFocused && !nameBox.isFocused()) commitName();
        nameWasFocused = nameBox.isFocused();
        flush(now, false);
        refresh(now);
    }

    /** 按当前状态和自己的角色刷新每个控件：可用 / 压暗、点亮、推子和旋钮的值。 */
    private void refresh(long now) {
        SongState st = state();
        refreshExport(st);
        if (st == null) {
            for (var w : List.of(rec, play, stop, rew, metro, clear, add, remove, prev, next)) w.active = false;
            tempo.active = bars.active = burn.active = false;
            for (int i = 0; i < RecordingDeskLayout.STRIPS; i++) showStrip(i, false);
            nameBox.setEditable(false);
            return;
        }
        Song song = st.song();
        DeskControls c = new DeskControls(st, me());
        rec.active = c.recordKey();
        rec.setLabel(c.recordOp() == Op.RECORD ? tr("record") : tr("stop_record"));
        play.active = c.transport(Op.PLAY);
        stop.active = c.transport(Op.STOP);
        rew.active = c.transport(Op.REWIND);
        metro.active = c.metronome();
        tempo.active = c.tempo();
        bars.active = c.bars();
        tempo.sync(song.bpm());
        bars.sync(song.bars());
        clear.active = c.clear();
        burn.active = c.burn(blankDiscs());
        add.active = c.addMember();
        remove.active = c.removeMember();

        int pages = Math.max(1, (song.tracks().size() + RecordingDeskLayout.STRIPS - 1) / RecordingDeskLayout.STRIPS);
        page = Math.max(0, Math.min(page, pages - 1));
        prev.active = page > 0;
        next.active = page < pages - 1;
        for (int i = 0; i < RecordingDeskLayout.STRIPS; i++) {
            TrackMeta t = trackAt(song, i);
            showStrip(i, t != null && popup == POPUP_NONE);
            if (t == null) continue;
            mute[i].active = c.mute(t);
            mute[i].setLit(t.muted() ? LIT_MUTE : 0);
            solo[i].active = c.solo(t);
            solo[i].setLit(t.solo() ? LIT_SOLO : 0);
            delete[i].active = c.delete(t);
            faders[i].active = c.volume(t);
            faders[i].sync(t.volume());
        }

        nameBox.setEditable(c.rename());
        if (nameDraft == null && !nameBox.isFocused() && !nameBox.getValue().equals(song.name())) {
            syncingName = true;
            nameBox.setValue(song.name());
            syncingName = false;
        }
    }

    /**
     * 导出按钮：这台的每条音轨本机都解码好了才能按（谁都能导出，文件存在自己电脑上，不查权限）；
     * 还在下载时提示还差几条；导出进行中压暗并显示"正在导出"（也防止连点开两个）。
     */
    private void refreshExport(SongState st) {
        String tip;
        Component label = tr("export");
        if (WavExport.busy()) {
            export.active = false;
            label = tr("export_busy");
            tip = "export_busy";
        } else if (st == null) {
            export.active = false;
            tip = "";
        } else if (st.song().tracks().isEmpty()) {
            export.active = false;
            tip = "export_empty";
        } else {
            int missing = missingTracks(st);
            export.active = missing == 0;
            tip = missing == 0 ? "export_hint" : "export_downloading:" + missing;
        }
        export.setMessage(label);
        if (tip.equals(exportTip)) return;
        exportTip = tip;
        if (tip.isEmpty()) {
            export.setTooltip(null);
        } else {
            int colon = tip.indexOf(':');
            export.setTooltip(Tooltip.create(colon < 0 ? tr(tip) : tr(tip.substring(0, colon), tip.substring(colon + 1))));
        }
    }

    /** 客户端背包里的空白唱片数（只用来压暗"刻录"键；真正扣卡在服务器）。 */
    private int blankDiscs() {
        Player p = minecraft.player;
        if (p == null) return 0;
        var inv = p.getInventory();
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var s = inv.getItem(i);
            if (s.is(dev.riffcraft.ModRegistry.BLANK_DISC.get())) n += s.getCount();
        }
        return n;
    }

    /** 刻录：只发命令；成功或失败的提示由服务器显示在动作栏。 */
    private void pressBurn() {
        SongState st = state();
        if (st != null && new DeskControls(st, me()).burn(blankDiscs())) send(Op.BURN);
    }

    /** 本机还没解码好的音轨数（回放还没建时 = 全部；回放的音轨表和歌对不上 ID 也算没好）。 */
    private int missingTracks(SongState st) {
        SongPlayback pb = PlaybackClient.PLAYBACKS.get(pos);
        if (pb == null || !pb.songId().equals(st.song().id())) return st.song().tracks().size();
        List<WavExport.Input> in = pb.exportInputs();
        if (in == null) return Math.max(1, pb.missing().size());
        return WavExport.missingInputs(st.song().tracks(), in);   // 按 ID 比，不只比条数
    }

    private void pressExport() {
        SongState st = state();
        if (st == null || WavExport.busy() || missingTracks(st) != 0) return;
        SongPlayback pb = PlaybackClient.PLAYBACKS.get(pos);
        List<WavExport.Input> in = pb == null ? null : pb.exportInputs();
        if (in == null || in.isEmpty()) return;
        WavExport.start(st.song().name(), st.song().loopSamples(), in, deskFacing());
        refreshExport(st);
    }

    /** 录音台朝向（导出声像用）；方块不在（不该发生）时按朝北算。 */
    private Direction deskFacing() {
        BlockState bs = minecraft.level == null ? null : minecraft.level.getBlockState(pos);
        return bs != null && bs.hasProperty(HorizontalDirectionalBlock.FACING) ? bs.getValue(HorizontalDirectionalBlock.FACING) : Direction.NORTH;
    }

    private void showStrip(int i, boolean visible) {
        mute[i].visible = solo[i].visible = delete[i].visible = faders[i].visible = visible;
    }

    private TrackMeta trackAt(Song song, int strip) {
        int idx = page * RecordingDeskLayout.STRIPS + strip;
        return idx < song.tracks().size() ? song.tracks().get(idx) : null;
    }

    // ───────────── 命令 ─────────────

    private void send(Op op) { send(op, null, 0, 0, 0f, false, ""); }

    private void send(Op op, UUID target, int a, int b, float value, boolean flag, String text) {
        var net = Platform.get().network();
        if (!net.serverAccepts(SongCommand.TYPE)) return;
        net.sendToServer(new SongCommand(pos, op, target, a, b, value, flag, text));
    }

    private void pressRecord() {
        SongState st = state();
        if (st != null) {
            Op op = new DeskControls(st, me()).recordOp();
            if (op == Op.RECORD) dev.riffcraft.jam.record.RecordClient.noteRecordRequested();
            send(op);
        }
    }

    private void toggleMetronome() {
        SongState st = state();
        if (st == null) return;
        settingsPending = false;            // 一起带上还没发出的速度 / 小节数
        send(Op.SET_SETTINGS, null, tempo.value(), bars.value(), 0f, !st.song().metronome(), "");
    }

    private void settingsChanged() {
        settingsPending = true;
        settingsAt = DeskClient.nowMs();
    }

    private void toggle(int strip, Op op) {
        SongState st = state();
        TrackMeta t = st == null ? null : trackAt(st.song(), strip);
        if (t == null) return;
        boolean on = op == Op.MUTE ? t.muted() : t.solo();
        send(op, t.id(), 0, 0, 0f, !on, "");
    }

    private void volumeChanged(int strip, float v) {
        SongState st = state();
        TrackMeta t = st == null ? null : trackAt(st.song(), strip);
        if (t == null) return;
        volumePending.put(t.id(), v);
        volumeAt = DeskClient.nowMs();
    }

    /** 停手 DEBOUNCE_MS 后（或 force 时立即）把攒着的设置和音量发出去。 */
    private void flush(long now, boolean force) {
        SongState st = state();
        if (settingsPending && (force || now - settingsAt >= DEBOUNCE_MS)) {
            settingsPending = false;
            if (st != null) send(Op.SET_SETTINGS, null, tempo.value(), bars.value(), 0f, st.song().metronome(), "");
        }
        if (!volumePending.isEmpty() && (force || now - volumeAt >= DEBOUNCE_MS)) {
            for (var e : volumePending.entrySet()) send(Op.VOLUME, e.getKey(), 0, 0, e.getValue(), false, "");
            volumePending.clear();
        }
    }

    private void commitName() {
        if (nameDraft == null) return;
        String name = nameDraft;
        nameDraft = null;
        SongState st = state();
        if (st == null || !new DeskControls(st, me()).rename() || name.equals(st.song().name())) return;
        send(Op.RENAME, null, 0, 0, 0f, false, name);
    }

    private void confirmClear() {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) send(Op.CLEAR);
            minecraft.setScreen(this);
        }, tr("clear_title"), tr("clear_confirm")));
    }

    private void confirmDelete(int strip) {
        SongState st = state();
        TrackMeta t = st == null ? null : trackAt(st.song(), strip);
        if (t == null) return;
        UUID id = t.id();
        String who = DeskStatus.nameOf(st.song(), t.recorder(), this::onlineName);
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) send(Op.DELETE_TRACK, id, 0, 0, 0f, false, "");
            minecraft.setScreen(this);
        }, tr("delete_title"), tr("delete_confirm", who)));
    }

    // ───────────── 成员弹窗 ─────────────

    private void openPopup(int kind) {
        SongState st = state();
        if (st == null) return;
        Song song = st.song();
        List<Member> list = new ArrayList<>();
        if (kind == POPUP_ADD && minecraft.level != null) {
            Vec3 c = Vec3.atCenterOf(pos);
            for (Player p : minecraft.level.players()) {
                if (p.distanceToSqr(c) <= ADD_RANGE * ADD_RANGE && !song.members().contains(p.getUUID())) {
                    list.add(new Member(p.getUUID(), p.getGameProfile().getName()));
                }
            }
        } else {
            for (UUID m : song.members()) if (!m.equals(song.leader())) list.add(new Member(m, DeskStatus.nameOf(song, m, this::onlineName)));
        }
        list.sort(Comparator.comparing(Member::name, String.CASE_INSENSITIVE_ORDER));
        popupEntries = List.copyOf(list);
        popup = kind;
        popupPage = 0;
        rebuildWidgets();        // 歌名输入框里没提交的文字存在 nameDraft，重建后还在
    }

    private void closePopup() {
        popup = POPUP_NONE;
        rebuildWidgets();
    }

    private void buildPopup() {
        Rect r = layout.popup();
        int rows = Math.max(1, layout.popupRows());
        int pages = Math.max(1, (popupEntries.size() + rows - 1) / rows);
        popupPage = Math.max(0, Math.min(popupPage, pages - 1));
        int hb = RecordingDeskLayout.POPUP_HEADER - 2;
        addRenderableWidget(Button.builder(Component.literal("×"), b -> closePopup())
                .bounds(r.right() - hb - 2, r.y() + 1, hb, hb).tooltip(Tooltip.create(CommonComponents.GUI_CANCEL)).build());
        if (pages > 1) {
            Button nx = addRenderableWidget(Button.builder(Component.literal(">"), b -> { popupPage++; rebuildWidgets(); })
                    .bounds(r.right() - 2 * hb - 4, r.y() + 1, hb, hb).build());
            Button pv = addRenderableWidget(Button.builder(Component.literal("<"), b -> { popupPage--; rebuildWidgets(); })
                    .bounds(r.right() - 3 * hb - 6, r.y() + 1, hb, hb).build());
            nx.active = popupPage < pages - 1;
            pv.active = popupPage > 0;
        }
        Op op = popup == POPUP_ADD ? Op.ADD_MEMBER : Op.REMOVE_MEMBER;
        int from = popupPage * rows;
        for (int i = from; i < Math.min(popupEntries.size(), from + rows); i++) {
            Member m = popupEntries.get(i);
            int y = r.y() + RecordingDeskLayout.POPUP_HEADER + (i - from) * RecordingDeskLayout.POPUP_ROW;
            addRenderableWidget(Button.builder(Component.literal(m.name()), b -> {
                send(op, m.id(), 0, 0, 0f, false, "");
                closePopup();
            }).bounds(r.x() + 2, y, r.w() - 4, RecordingDeskLayout.POPUP_ROW - 1).build());
        }
    }

    // ───────────── 绘制 ─────────────

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        if (layout == null) return;
        SongState st = state();
        int s = layout.scale(), px = layout.panelX(), py = layout.panelY();
        Component title = st != null && !st.song().name().isEmpty() ? Component.literal(st.song().name()) : this.title;
        g.drawCenteredString(font, title, width / 2, layout.titleY(), 0xE8C66A);
        PanelView.drawPanel(g, panel, px, py, s);

        var r = panel.rects();
        boolean on = st != null;
        PanelView.drawSevenSeg(g, r.get("bpm"), 3, on ? tempo.value() : -1, SEG_ON, SEG_OFF, px, py, s);
        PanelView.drawSevenSeg(g, r.get("bars"), 2, on ? bars.value() : -1, SEG_ON, SEG_OFF, px, py, s);
        long nowMs = System.currentTimeMillis();
        boolean synced = ClockClient.SYNC.synced();
        long serverNow = synced ? ClockClient.SYNC.serverNowMs(System.nanoTime()) : 0;
        if (on) {
            Song song = st.song();
            boolean playing = song.startedAtServerMs() >= 0;
            PanelView.drawLed(g, r.get("led_play"), playing, LED_GREEN, px, py, s);
            boolean recLit = switch (st.phase()) {
                case COUNT_IN -> nowMs / 125 % 2 == 0;
                case RECORDING -> true;
                case UPLOADING -> nowMs / 500 % 2 == 0;
                case IDLE -> false;
            };
            PanelView.drawLed(g, r.get("led_rec"), recLit, LED_RED, px, py, s);
            boolean click = song.metronome();
            if (click && playing && synced) {        // 在放：每拍闪一下
                long beat = 60_000L / song.bpm(), t = serverNow - song.startedAtServerMs();
                click = t >= 0 && Math.floorMod(t, beat) < beat / 4;
            }
            PanelView.drawLed(g, r.get("led_metro"), click, LED_AMBER, px, py, s);
        }
        drawStatus(g, st, synced, serverNow);
        if (on) {
            drawBand(g, st);
            if (popup == POPUP_NONE) drawStripNames(g, st, mouseX, mouseY);
        }
        if (popup != POPUP_NONE) drawPopupBackdrop(g);
        for (Renderable w : renderables) w.render(g, mouseX, mouseY, pt);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderTransparentBackground(g);       // 只压暗，不做模糊，面板像素清楚
    }

    private void drawStatus(GuiGraphics g, SongState st, boolean synced, long serverNow) {
        Rect w = layout.get("status");
        Component text;
        float progress = -1f;
        if (st == null) {
            text = tr("waiting");
        } else {
            DeskStatus d = DeskStatus.of(st, synced, serverNow, this::onlineName,
                    dev.riffcraft.jam.record.RecordClient.uploadProgress(st.pos()));
            progress = d.progress();
            text = switch (d.phase()) {
                case IDLE -> tr(d.playing() ? "playing" : "stopped", st.song().tracks().size());
                case COUNT_IN -> phaseLine("count_in", d);
                case RECORDING -> phaseLine("recording", d);
                case UPLOADING -> phaseLine("uploading", d);
            };
        }
        int s = layout.scale();
        String line = fit(text.getString(), w.w() - 4 * s);
        g.drawString(font, line, w.x() + 2 * s, w.y() + (w.h() - 8) / 2, LCD_INK, false);
        if (progress >= 0) {
            int x0 = w.x() + s, x1 = w.right() - s, y1 = w.bottom() - s;
            g.fill(x0, y1 - s, x0 + Math.round((x1 - x0) * progress), y1, 0xFF000000 | LCD_INK);
        }
    }

    private static Component phaseLine(String key, DeskStatus d) {
        return d.secondsLeft() >= 0 ? tr(key, d.recorderName(), d.secondsLeft()) : tr(key + "_nosync", d.recorderName());
    }

    private void drawBand(GuiGraphics g, SongState st) {
        Song song = st.song();
        List<String> names = new ArrayList<>();
        names.add(DeskStatus.nameOf(song, song.leader(), this::onlineName));
        List<String> rest = new ArrayList<>();
        for (UUID m : song.members()) if (!m.equals(song.leader())) rest.add(DeskStatus.nameOf(song, m, this::onlineName));
        rest.sort(String.CASE_INSENSITIVE_ORDER);
        names.addAll(rest);
        Role role = new DeskControls(st, me()).role();
        Component text = tr("band", tr("role." + role.name().toLowerCase(java.util.Locale.ROOT)), String.join(", ", names));
        Rect w = layout.get("band");
        int s = layout.scale();
        g.drawString(font, fit(text.getString(), w.w() - 4 * s), w.x() + 2 * s, w.y() + (w.h() - 8) / 2, LCD_INK, false);
    }

    private void drawStripNames(GuiGraphics g, SongState st, int mouseX, int mouseY) {
        Song song = st.song();
        DeskControls c = new DeskControls(st, me());
        for (int i = 0; i < RecordingDeskLayout.STRIPS; i++) {
            Rect w = layout.get("name" + i);
            TrackMeta t = trackAt(song, i);
            int ty = w.y() + (w.h() - 8) / 2;
            if (t == null) {
                g.drawCenteredString(font, Integer.toString(page * RecordingDeskLayout.STRIPS + i + 1), w.x() + w.w() / 2, ty, TAPE_EMPTY);
                continue;
            }
            String name = DeskStatus.nameOf(song, t.recorder(), this::onlineName);
            String shown = fit(name, w.w() - 2);
            g.drawString(font, shown, w.x() + (w.w() - font.width(shown)) / 2, ty, c.own(t) ? TAPE_OWN : TAPE_INK, false);
            if (w.contains(mouseX, mouseY)) {
                g.renderTooltip(font, Component.literal(name).append(" · " + dev.riffcraft.ui.KnobMath.dial(t.volume())), mouseX, mouseY);
            }
        }
    }

    private void drawPopupBackdrop(GuiGraphics g) {
        Rect r = layout.popup();
        g.fill(r.x(), r.y(), r.right(), r.bottom(), 0xF0101418);
        g.renderOutline(r.x(), r.y(), r.w(), r.h(), 0xFF5A5E66);
        Component head = tr(popup == POPUP_ADD ? "add_title" : "remove_title");
        g.drawString(font, fit(head.getString(), r.w() - 50), r.x() + 4, r.y() + 3, 0xE0E0E0, false);
        if (popupEntries.isEmpty()) {
            g.drawString(font, tr(popup == POPUP_ADD ? "nobody_nearby" : "no_members"), r.x() + 4,
                    r.y() + RecordingDeskLayout.POPUP_HEADER + 3, 0x909090, false);
        }
    }

    /** 截到 maxW 像素宽，截了就加省略号。 */
    private String fit(String s, int maxW) {
        if (font.width(s) <= maxW) return s;
        String dots = "…";
        return font.plainSubstrByWidth(s, Math.max(0, maxW - font.width(dots))) + dots;
    }

    private String onlineName(UUID id) {
        var conn = minecraft.getConnection();
        PlayerInfo info = conn == null ? null : conn.getPlayerInfo(id);
        return info == null ? null : info.getProfile().getName();
    }

    // ───────────── 键盘 / 关闭 ─────────────

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (nameBox != null && nameBox.isFocused() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            commitName();
            setFocused(null);
            return true;
        }
        if (popup != POPUP_NONE && key == GLFW.GLFW_KEY_ESCAPE) {
            closePopup();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void removed() {
        dev.riffcraft.jam.client.LiveJam.setOutputWarm(false);   // 不再需要预热（总线上没别的声源就关设备）
        super.removed();
    }

    @Override
    public void onClose() {
        if (layout != null) {
            flush(DeskClient.nowMs(), true);
            commitName();
        }
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
