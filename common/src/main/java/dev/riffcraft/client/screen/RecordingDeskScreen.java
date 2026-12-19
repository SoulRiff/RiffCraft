package dev.riffcraft.client.screen;

import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.ClientConfig;
import dev.riffcraft.client.render.DeskVisuals;
import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.play.PlaybackClient;
import dev.riffcraft.jam.play.SongPlayback;
import dev.riffcraft.jam.play.WavExport;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.TrackMeta;
import dev.riffcraft.platform.Platform;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import java.util.function.Supplier;

/**
 * 录音台操作面板 = 简易版"库乐队"（§18，只在客户端；不用容器菜单）。右键录音台时打开，实时读 {@link DeskStates#CLIENT}：
 * 录音台被拆、或 {@link DeskStates#STALE_MS} 内没收到状态就自己关掉。
 * <p>主界面只放最常用的：走带（回到开头、播放 / 停止、录音 / 停止录音）、三颗灯、BPM / 小节数（在数码管上拖或滚）、节拍器、
 * 吉他输入状态灯（只显示，没连上时录音键变灰并提示按 K 选设备）、音轨列表（头像和名字、电平条、静音、独奏、音量推子、删除要点两次）、
 * 列表后面的"新建音轨"。其余的（成员、歌名、唱片信息、清空、导出 WAV、刻录唱片）在"更多"抽屉里（{@link DeskDrawer}）。
 * 输入设备 / 增益 / 延迟只在 K 菜单、音色在效果器 / 箱头、鼓机设置在鼓机、.riffsong 在刻录机——这里都不出现。
 * <p>每个控件只发一条 J2 已有的 {@link SongCommand}（唱片信息是 §19 新增的 SET_CREDITS），真正的权限检查在服务器；
 * 这里用同一套规则（{@link DeskControls}）把当前不能用的控件压暗。
 * <p>面板底图、控件位置来自 tools/gen_desk.py 生成的 panels/recording_desk.txt，排布见 {@link RecordingDeskLayout}。
 */
public class RecordingDeskScreen extends Screen {
    /** 截图夹具（{@code test/ScreenShots}）：固定的输入状态、一打开就展开抽屉、固定的电平表读数。平时为 null。 */
    public record Fixture(InputStatus input, boolean drawerOpen, float[] meters, boolean linked, int selectedTrack) {
        public Fixture(InputStatus input, boolean drawerOpen, float[] meters, boolean linked) { this(input, drawerOpen, meters, linked, -1); }
    }

    /** 旋钮 / 推子停手这么久才发命令（服务器每人每秒最多 10 条命令）。 */
    private static final long DEBOUNCE_MS = 150;
    /** 删除、清空要在这么久内点第二次才算数。 */
    static final long CONFIRM_MS = 2000;
    /** "添加成员"列出录音台这么多格内的玩家。 */
    private static final double ADD_RANGE = 16;
    private static final int LED_GREEN = 0xFF50F070, LED_RED = 0xFFFF3A2C, LED_AMBER = 0xFFFFB830;
    private static final int LIT_MUTE = 0x90F0A020, LIT_SOLO = 0x9040D060, LIT_ARMED = 0xA0F03028, LIT_METRO = 0x80F0B030;
    private static final int SEG_ON = 0xFFFF3A28, SEG_OFF = PanelView.SEG_GHOST;
    private static final int LCD_INK = 0x5AE678, LCD_DIM = 0x2E7A40, LCD_WARN = 0xF0B030;
    private static final int INK = 0xE2E2DC, INK_DIM = 0x8A8C92, TAPE_INK = 0x202020, TAPE_OWN = 0x1E3C8C;
    private static final int METER_G = 0xFF46DC64, METER_Y = 0xFFECC83C, METER_R = 0xFFEC3C32;
    private static final int DRAWER = 0x44464C, DRAWER_ITEM = 0x56585F, SHEET = 0x2C2E33, BAY_DIM = 0xA0303236;
    private static final int GLASS = 0x12201A, FACE = 0x3A3C42;

    private enum Sheet { NONE, MEMBERS, RENAME, CREDITS }

    private final BlockPos pos;
    private final Fixture fixture;
    private final long openedMs = DeskClient.nowMs();
    private boolean seen;

    private PanelLayout panel;
    private RecordingDeskLayout layout;
    private int page;
    private boolean drawerOpen, addMenuOpen;
    private long drawerOpenedAt;
    private Sheet sheet = Sheet.NONE;

    private PanelKey rec, play, rew, metro, more, done, prev, next, addTrack, addRec;
    /** 选中的音轨（点名字那一格选中，再点取消）；选中时底栏出现站位键，见 {@link RecordingDeskLayout#MOVE_KEYS}。 */
    private UUID selected;
    private boolean selectedFromFixture;
    private final Map<String, PanelKey> moveKeys = new java.util.LinkedHashMap<>();
    private StepKnob tempo, bars;
    private final PanelKey[] mute = new PanelKey[RecordingDeskLayout.ROWS];
    private final PanelKey[] solo = new PanelKey[RecordingDeskLayout.ROWS];
    private final PanelKey[] delete = new PanelKey[RecordingDeskLayout.ROWS];
    private final PanelFader[] faders = new PanelFader[RecordingDeskLayout.ROWS];
    private final Map<String, PanelKey> drawerKeys = new HashMap<>();
    /** 抽屉页（成员 / 歌名 / 唱片信息）上的键和输入框。 */
    private final List<SheetRow> sheetRows = new ArrayList<>();
    private PanelKey sheetSave, sheetBack;
    private EditBox nameBox, artistBox, producerBox, notesBox;
    /** 输入框里用户改过、还没保存的文字（重建控件时保留）；null = 没在改。 */
    private String nameDraft, artistDraft, producerDraft, notesDraft;

    /** 删除要点两次：第一次点的那条音轨和时刻。 */
    private UUID deleteArmed;
    private long deleteArmedAt, clearArmedAt = Long.MIN_VALUE / 2;

    private boolean settingsPending;
    private long settingsAt, volumeAt;
    private final Map<UUID, Float> volumePending = new HashMap<>();

    private record Member(UUID id, String name) {}

    private record SheetRow(PanelKey key, Rect r, String label, boolean add) {}

    public RecordingDeskScreen(BlockPos pos) { this(pos, null); }

    public RecordingDeskScreen(BlockPos pos, Fixture fixture) {
        super(Component.translatable("block.riffcraft.recording_desk"));
        this.pos = pos.immutable();
        this.fixture = fixture;
        if (fixture != null && fixture.drawerOpen()) {
            drawerOpen = true;
            drawerOpenedAt = openedMs - DeskDrawer.SLIDE_MS;
        }
    }

    private static Component tr(String key, Object... args) { return Component.translatable("gui.riffcraft.desk." + key, args); }

    /** 本机的链终点是这台录音台。 */
    private boolean linkedHere() {
        return fixture != null ? fixture.linked() : dev.riffcraft.jam.record.ArmClient.linkedDesk().filter(pos::equals).isPresent();
    }

    /** 自己在这台录音台有预留位。 */
    private boolean reservedHere() {
        var a = dev.riffcraft.jam.record.ArmClient.arm();
        return a.reserved() && a.pos().equals(pos);
    }

    /** 打开面板以后收到的状态；之前留下的旧条目当作还没有（显示"正在连接"）。 */
    private SongState state() { return DeskStates.CLIENT.receivedSince(pos, openedMs) ? DeskStates.CLIENT.get(pos) : null; }

    private UUID me() { return minecraft.player == null ? new UUID(0, 0) : minecraft.player.getUUID(); }

    /** 输入状态：每帧从引擎取一次，设备在不在用缓存（截图夹具给固定值）。 */
    private InputStatus input() {
        if (fixture != null) return fixture.input();
        return InputStatus.of(ClientAudio.ENGINE.isRunning(), ClientAudio.ENGINE.status(), inputDeviceAvailable, ClientAudio.isPlaying());
    }

    /** 配置的输入设备在不在；打开时查一次，之后每 2 秒查一次（插拔后会跟着变）。 */
    private boolean inputDeviceAvailable = true;
    private long deviceCheckedAt = Long.MIN_VALUE;
    private static final long DEVICE_CHECK_MS = 2000;

    private void checkInputDevice(long now) {
        if (fixture != null || now - deviceCheckedAt < DEVICE_CHECK_MS) return;
        deviceCheckedAt = now;
        try {
            inputDeviceAvailable = InputStatus.deviceAvailable(ClientAudio.ENGINE.inputDevices(ClientConfig.BACKEND.get()),
                    ClientConfig.INPUT_DEVICE.get());
        } catch (Throwable t) {
            inputDeviceAvailable = true;   // 枚举出错：不拦录音，交给引擎报告
        }
    }

    // ───────────── 控件 ─────────────

    @Override
    protected void init() {
        dev.riffcraft.jam.client.LiveJam.setOutputWarm(true);   // 预热远程输出：开录时节拍器的预备拍第一下不被设备打开吞掉
        panel = PanelView.load("recording_desk");
        if (panel == null || !panel.rects().keySet().containsAll(RecordingDeskLayout.MAIN)) {   // 资源包坏了：第一个 tick 里关掉
            layout = null;
            return;
        }
        layout = RecordingDeskLayout.computeGui(panel, width, height);
        rew = key("rew", tr("rewind"), () -> send(Op.REWIND));
        play = key("play", tr("play"), this::pressPlay);
        rec = key("rec", tr("record"), this::pressRecord);
        metro = key("metro", tr("metronome"), this::toggleMetronome);
        tempo = addRenderableWidget(new StepKnob(null, layout.get("bpm"), 0, 0, 1, tr("tempo"), SongLimits.MIN_BPM, SongLimits.MAX_BPM,
                v -> settingsChanged()));
        bars = addRenderableWidget(new StepKnob(null, layout.get("bars"), 0, 0, 1, tr("bars"), SongLimits.MIN_BARS, SongLimits.MAX_BARS,
                v -> settingsChanged()));
        more = key("more", tr("more_hint"), this::toggleDrawer);
        done = key("done", tr("close"), this::onClose);
        prev = key("prev", tr("prev_page"), () -> page--);
        next = key("next", tr("next_page"), () -> page++);
        addTrack = key("add_track", tr("add_track"), () -> addMenuOpen = !addMenuOpen);
        for (int i = 0; i < RecordingDeskLayout.ROWS; i++) {
            final int row = i;
            mute[i] = key("mute" + i, tr("mute"), () -> toggle(row, Op.MUTE));
            solo[i] = key("solo" + i, tr("solo"), () -> toggle(row, Op.SOLO));
            delete[i] = key("delete" + i, tr("delete"), () -> pressDelete(row));
            faders[i] = addRenderableWidget(new PanelFader(layout.get("fader" + i), 1, tr("volume"), v -> volumeChanged(row, v)));
        }
        // 浮层在后面加：点击按添加顺序找，后加的不会被底下的控件抢走（底下的控件在浮层打开时也隐藏）
        addRec = addRenderableWidget(new PanelKey(layout.addMenu().get("add_rec"), tr("add_rec"), this::pressAddRec));
        moveKeys.clear();
        for (String k : RecordingDeskLayout.MOVE_KEYS) {
            int[] d = MOVES.get(k);
            moveKeys.put(k, addRenderableWidget(new PanelKey(layout.get(k), tr(k), () -> sendMove(d[0], d[1], d[2]))));
        }
        drawerKeys.clear();
        for (String item : DeskDrawer.ITEMS) {
            drawerKeys.put(item, addRenderableWidget(new PanelKey(layout.drawer().get(item), tr("drawer." + item), () -> pressDrawer(item))));
        }
        buildSheet();
        refresh(DeskClient.nowMs());
    }

    /** 站位键 → {dx, dz, dyaw}：玩家视角（站在台面正面看向录音台）的半格步数（→ = 玩家的右，↑ = 远离玩家）和 15° 步数（顺时针为正）。 */
    private static final Map<String, int[]> MOVES = Map.of(
            "move_left", new int[]{-1, 0, 0}, "move_right", new int[]{1, 0, 0},
            "move_up", new int[]{0, -1, 0}, "move_down", new int[]{0, 1, 0},
            "rot_ccw", new int[]{0, 0, -1}, "rot_cw", new int[]{0, 0, 1});

    private static final Map<String, String[]> MOVE_GLYPHS = Map.of(
            "move_left", new String[]{"00100", "01000", "11111", "01000", "00100"},
            "move_right", new String[]{"00100", "00010", "11111", "00010", "00100"},
            "move_up", new String[]{"00100", "01110", "10101", "00100", "00100"},
            "move_down", new String[]{"00100", "00100", "10101", "01110", "00100"},
            // 旋转键没有手画的点阵：直接印 ↺ ↻（原版字体里有），见 drawKeyText
            "rot_ccw", new String[]{}, "rot_cw", new String[]{});

    /** 发一步站位调整；越界、没权限由服务器静默拒绝。 */
    private void sendMove(int dx, int dz, int dyaw) {
        if (selected == null) return;
        var net = Platform.get().network();
        if (!net.serverAccepts(SongPayloads.MoveProjection.TYPE)) return;
        net.sendToServer(new SongPayloads.MoveProjection(pos, selected, dx, dz, dyaw, false));
    }

    private PanelKey key(String name, Component label, Runnable onPress) {
        return addRenderableWidget(new PanelKey(layout.get(name), label, onPress));
    }

    /** 抽屉页的控件：成员两列名单、歌名框、唱片信息三个框，底部"保存""返回"。 */
    private void buildSheet() {
        sheetRows.clear();
        nameBox = artistBox = producerBox = notesBox = null;
        sheetSave = sheetBack = null;
        if (sheet == Sheet.NONE) return;
        Rect s = layout.sheet();
        int keyW = 40, keyY = s.bottom() - 14;
        // 成员页只有"返回"（最右）；歌名、唱片信息页是"返回""保存"
        int backX = sheet == Sheet.MEMBERS ? s.right() - keyW - 4 : s.right() - 2 * keyW - 8;
        sheetBack = addRenderableWidget(new PanelKey(new Rect(backX, keyY, keyW, 12), tr("back"), this::closeSheet));
        SongState st = state();
        switch (sheet) {
            case MEMBERS -> buildMembers(s, st);
            case RENAME -> {
                nameBox = box(new Rect(s.x() + 4, s.y() + 16, s.w() - 8, 12), SongPayloads.MAX_NAME,
                        nameDraft != null ? nameDraft : st == null ? "" : st.song().name(), t -> nameDraft = t);
                sheetSave = addRenderableWidget(new PanelKey(new Rect(s.right() - keyW - 4, keyY, keyW, 12), tr("save"), this::saveName));
            }
            case CREDITS -> {
                Credits c = st == null ? Credits.EMPTY : st.song().credits();
                int lx = s.x() + 4 + 44, w = s.w() - 8 - 44;
                artistBox = box(new Rect(lx, s.y() + 14, w, 12), Credits.MAX_ARTIST, artistDraft != null ? artistDraft : c.artist(), t -> artistDraft = t);
                producerBox = box(new Rect(lx, s.y() + 29, w, 12), Credits.MAX_PRODUCER, producerDraft != null ? producerDraft : c.producer(),
                        t -> producerDraft = t);
                notesBox = box(new Rect(lx, s.y() + 44, w, 12), Credits.MAX_NOTES, notesDraft != null ? notesDraft : c.notes(), t -> notesDraft = t);
                sheetSave = addRenderableWidget(new PanelKey(new Rect(s.right() - keyW - 4, keyY, keyW, 12), tr("save"), this::saveCredits));
            }
            default -> { }
        }
    }

    /** 无边框输入框：画在像素液晶窗里（窗由 render 画），绿字。 */
    private EditBox box(Rect r, int max, String value, java.util.function.Consumer<String> onEdit) {
        EditBox b = new EditBox(font, r.x() + 3, r.y() + 2, r.w() - 6, r.h() - 3, Component.empty());
        b.setBordered(false);
        b.setMaxLength(max);
        b.setTextColor(LCD_INK);
        b.setValue(value);
        b.setResponder(onEdit);
        return addRenderableWidget(b);
    }

    private void buildMembers(Rect s, SongState st) {
        if (st == null) return;
        Song song = st.song();
        DeskControls c = new DeskControls(st, me());
        List<Member> band = new ArrayList<>(), near = new ArrayList<>();
        for (UUID m : song.members()) if (!m.equals(song.leader())) band.add(new Member(m, DeskStatus.nameOf(song, m, this::onlineName)));
        if (minecraft.level != null) {
            Vec3 center = Vec3.atCenterOf(pos);
            for (Player p : minecraft.level.players()) {
                if (p.distanceToSqr(center) <= ADD_RANGE * ADD_RANGE && !song.members().contains(p.getUUID())) {
                    near.add(new Member(p.getUUID(), p.getGameProfile().getName()));
                }
            }
        }
        band.sort(Comparator.comparing(Member::name, String.CASE_INSENSITIVE_ORDER));
        near.sort(Comparator.comparing(Member::name, String.CASE_INSENSITIVE_ORDER));
        int colW = (s.w() - 12) / 2, rowsMax = (s.h() - 14 - 16) / 12;
        for (int col = 0; col < 2; col++) {
            List<Member> list = col == 0 ? band : near;
            boolean add = col == 1;
            int x = s.x() + 4 + col * (colW + 4);
            for (int i = 0; i < Math.min(rowsMax, list.size()); i++) {
                Member m = list.get(i);
                Rect r = new Rect(x, s.y() + 14 + i * 12, colW, 11);
                PanelKey k = addRenderableWidget(new PanelKey(r, Component.literal(m.name()), () -> {
                    send(add ? Op.ADD_MEMBER : Op.REMOVE_MEMBER, m.id(), 0, 0, 0f, false, "");
                    rebuildWidgets();
                }));
                k.active = add ? c.addMember() : c.removeMember();
                sheetRows.add(new SheetRow(k, r, m.name(), add));
            }
        }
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
        checkInputDevice(System.currentTimeMillis());
        flush(now, false);
        refresh(now);
    }

    /** 按当前状态和自己的角色刷新每个控件：可用 / 压暗、点亮、推子和数码管的值、哪些控件被浮层盖住。 */
    private void refresh(long now) {
        SongState st = state();
        boolean overlay = drawerOpen || sheet != Sheet.NONE;
        if (st == null) {
            for (var w : List.of(rec, play, rew, metro, prev, next, addTrack, addRec)) w.active = false;
            tempo.active = bars.active = false;
            for (int i = 0; i < RecordingDeskLayout.ROWS; i++) showRow(i, false);
            for (PanelKey k : drawerKeys.values()) k.visible = k.active = false;
            addRec.visible = false;
            for (PanelKey k : moveKeys.values()) k.visible = k.active = false;
            return;
        }
        Song song = st.song();
        DeskControls c = new DeskControls(st, me());
        InputStatus in = input();
        DeskControls.RecAction ra = c.recAction(linkedHere(), reservedHere());
        rec.active = ra != DeskControls.RecAction.NONE;
        rec.setLabel(switch (ra) {
            case STOP -> tr("stop_record");
            case CANCEL -> tr("cancel_arm");
            case RESERVE -> tr("new_track");
            case NONE -> !linkedHere() && c.couldRecordButForInput() ? tr("connect_first") : tr("new_track");
        });
        boolean playing = song.startedAtServerMs() >= 0;
        play.active = c.transport(playing ? Op.STOP : Op.PLAY);
        play.setLabel(playing ? tr("stop") : tr("play"));
        rew.active = c.transport(Op.REWIND);
        metro.active = c.metronome();
        metro.setLit(song.metronome() ? LIT_METRO : 0);
        tempo.active = c.tempo();
        bars.active = c.bars();
        tempo.sync(song.bpm());
        bars.sync(song.bars());
        more.setLit(drawerOpen || sheet != Sheet.NONE ? 0x50FFFFFF : 0);

        int pages = Math.max(1, (song.tracks().size() + RecordingDeskLayout.ROWS - 1) / RecordingDeskLayout.ROWS);
        page = Math.max(0, Math.min(page, pages - 1));
        prev.visible = next.visible = pages > 1;
        prev.active = page > 0;
        next.active = page < pages - 1;
        addTrack.active = c.role() != dev.riffcraft.jam.song.SongPermissions.Role.OUTSIDER;
        addTrack.setLit(addMenuOpen ? 0x50FFFFFF : 0);
        addRec.visible = addMenuOpen && !overlay;
        addRec.active = ra == DeskControls.RecAction.RESERVE;
        if (deleteArmed != null && now - deleteArmedAt > CONFIRM_MS) deleteArmed = null;
        for (int i = 0; i < RecordingDeskLayout.ROWS; i++) {
            TrackMeta t = trackAt(song, i);
            showRow(i, t != null && !overlay && !(addMenuOpen && i == RecordingDeskLayout.ROWS - 1));
            if (t == null) continue;
            mute[i].active = c.mute(t);
            mute[i].setLit(t.muted() ? LIT_MUTE : 0);
            solo[i].active = c.solo(t);
            solo[i].setLit(t.solo() ? LIT_SOLO : 0);
            delete[i].active = c.delete(t);
            boolean armed = t.id().equals(deleteArmed);
            delete[i].setLit(armed ? LIT_ARMED : 0);
            delete[i].setLabel(armed ? tr("delete_again") : tr("delete"));
            faders[i].active = c.volume(t);
            faders[i].sync(t.volume());
        }

        if (fixture != null && fixture.selectedTrack() >= 0 && !selectedFromFixture && fixture.selectedTrack() < song.tracks().size()) {
            selected = song.tracks().get(fixture.selectedTrack()).id();   // 截图夹具：直接选中某条
            selectedFromFixture = true;
        }
        TrackMeta sel = selected == null ? null : song.tracks().stream().filter(t -> t.id().equals(selected)).findFirst().orElse(null);
        if (sel == null) selected = null;   // 选中的音轨被删了
        for (PanelKey k : moveKeys.values()) {
            k.visible = sel != null && !overlay;
            k.active = sel != null && c.volume(sel);   // 权限同音量：本人的音轨，队长全部
        }
        int blanks = blankDiscs();
        boolean exportReady = !WavExport.busy() && !song.tracks().isEmpty() && missingTracks(st) == 0;
        for (String item : DeskDrawer.ITEMS) {
            PanelKey k = drawerKeys.get(item);
            k.visible = drawerOpen && sheet == Sheet.NONE;
            k.active = DeskDrawer.enabled(item, c, blanks, exportReady);
            k.setLabel(drawerTip(item, st, c, blanks, now));
            k.setLit(item.equals("clear") && now - clearArmedAt <= CONFIRM_MS ? LIT_ARMED : 0);
        }
        if (sheetSave != null) {
            sheetSave.active = sheet == Sheet.RENAME ? c.rename() : c.credits();
        }
        for (EditBox b : new EditBox[]{nameBox, artistBox, producerBox, notesBox}) {
            if (b != null) b.setEditable(sheet == Sheet.RENAME ? c.rename() : c.credits());
        }
    }

    /** 抽屉项的悬停说明：能按时说做什么，不能按时说为什么。 */
    private Component drawerTip(String item, SongState st, DeskControls c, int blanks, long now) {
        boolean leaderOnly = switch (item) {
            case "members" -> !(c.addMember() || c.removeMember());
            case "rename" -> !c.rename();
            case "credits" -> !c.credits();
            case "clear" -> !c.clear();
            default -> false;
        };
        if (leaderOnly) return tr("leader_only");
        return switch (item) {
            case "clear" -> now - clearArmedAt <= CONFIRM_MS ? tr("clear_again") : tr("clear");
            case "export_wav" -> {
                if (WavExport.busy()) yield tr("export_busy");
                if (st.song().tracks().isEmpty()) yield tr("export_empty");
                int missing = missingTracks(st);
                yield missing == 0 ? tr("export_hint") : tr("export_downloading", missing);
            }
            case "burn" -> {
                if (c.burn(blanks)) yield tr("burn_hint");
                if (st.song().tracks().isEmpty()) yield tr("export_empty");
                if (st.phase() != RecPhase.IDLE) yield tr("burn_busy");
                if (blanks < 1) yield tr("burn_no_blank");
                yield tr("burn_hint");
            }
            default -> tr("drawer." + item);
        };
    }

    private void showRow(int i, boolean visible) {
        mute[i].visible = solo[i].visible = delete[i].visible = faders[i].visible = visible;
    }

    private TrackMeta trackAt(Song song, int row) {
        int idx = page * RecordingDeskLayout.ROWS + row;
        return idx < song.tracks().size() ? song.tracks().get(idx) : null;
    }

    /** 客户端背包里的空白唱片数（只用来压暗"刻录"；真正扣卡在服务器）。 */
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

    /** 本机还没解码好的音轨数（回放还没建时 = 全部；回放的音轨表和歌对不上 ID 也算没好）。 */
    private int missingTracks(SongState st) {
        SongPlayback pb = PlaybackClient.PLAYBACKS.get(pos);
        if (pb == null || !pb.songId().equals(st.song().id())) return st.song().tracks().size();
        List<WavExport.Input> in = pb.exportInputs();
        if (in == null) return Math.max(1, pb.missing().size());
        return WavExport.missingInputs(st.song().tracks(), in);   // 按 ID 比，不只比条数
    }

    // ───────────── 命令 ─────────────

    private void send(Op op) { send(op, null, 0, 0, 0f, false, ""); }

    private void send(Op op, UUID target, int a, int b, float value, boolean flag, String text) {
        var net = Platform.get().network();
        if (!net.serverAccepts(SongCommand.TYPE)) return;
        net.sendToServer(new SongCommand(pos, op, target, a, b, value, flag, text));
    }

    /** 播放 / 停止是同一个键：在放就停，停着就放（J2 已有的 PLAY / STOP）。 */
    private void pressPlay() {
        SongState st = state();
        if (st != null) send(st.song().startedAtServerMs() >= 0 ? Op.STOP : Op.PLAY);
    }

    private void pressRecord() {
        SongState st = state();
        if (st == null) return;
        DeskControls c = new DeskControls(st, me());
        switch (c.recAction(linkedHere(), reservedHere())) {
            case STOP -> send(Op.STOP_RECORD);
            case RESERVE -> dev.riffcraft.jam.record.ArmClient.sendLink(pos, dev.riffcraft.jam.net.SongPayloads.LinkOp.RESERVE);
            case CANCEL -> dev.riffcraft.jam.record.ArmClient.sendLink(pos, dev.riffcraft.jam.net.SongPayloads.LinkOp.CANCEL);
            case NONE -> { }
        }
    }

    /** "新建音轨"菜单的"录一条吉他"：等同按录音键。 */
    private void pressAddRec() {
        addMenuOpen = false;
        pressRecord();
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

    private void toggle(int row, Op op) {
        SongState st = state();
        TrackMeta t = st == null ? null : trackAt(st.song(), row);
        if (t == null) return;
        boolean on = op == Op.MUTE ? t.muted() : t.solo();
        send(op, t.id(), 0, 0, 0f, !on, "");
    }

    private void volumeChanged(int row, float v) {
        SongState st = state();
        TrackMeta t = st == null ? null : trackAt(st.song(), row);
        if (t == null) return;
        volumePending.put(t.id(), v);
        volumeAt = DeskClient.nowMs();
    }

    /** 删除：第一次点只"上膛"（键变红、提示再点一次），{@link #CONFIRM_MS} 内再点同一条才发 DELETE_TRACK。 */
    private void pressDelete(int row) {
        SongState st = state();
        TrackMeta t = st == null ? null : trackAt(st.song(), row);
        if (t == null) return;
        long now = DeskClient.nowMs();
        if (t.id().equals(deleteArmed) && now - deleteArmedAt <= CONFIRM_MS) {
            deleteArmed = null;
            send(Op.DELETE_TRACK, t.id(), 0, 0, 0f, false, "");
        } else {
            deleteArmed = t.id();
            deleteArmedAt = now;
        }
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

    // ───────────── "更多"抽屉 ─────────────

    private void toggleDrawer() {
        if (sheet != Sheet.NONE) {
            closeSheet();
            return;
        }
        drawerOpen = !drawerOpen;
        drawerOpenedAt = DeskClient.nowMs();
        addMenuOpen = false;
        refresh(DeskClient.nowMs());
    }

    private void closeDrawer() {
        drawerOpen = false;
        refresh(DeskClient.nowMs());
    }

    private void pressDrawer(String item) {
        SongState st = state();
        if (st == null) return;
        DeskControls c = new DeskControls(st, me());
        switch (item) {
            case "members" -> openSheet(Sheet.MEMBERS);
            case "rename" -> openSheet(Sheet.RENAME);
            case "credits" -> openSheet(Sheet.CREDITS);
            case "clear" -> {
                long now = DeskClient.nowMs();
                if (now - clearArmedAt <= CONFIRM_MS) {
                    clearArmedAt = Long.MIN_VALUE / 2;
                    if (c.clear()) send(Op.CLEAR);
                    closeDrawer();
                } else {
                    clearArmedAt = now;
                }
            }
            case "export_wav" -> {
                pressExport(st);
                closeDrawer();
            }
            case "burn" -> {
                if (c.burn(blankDiscs())) send(Op.BURN);   // 成功或失败的提示由服务器显示在动作栏
                closeDrawer();
            }
            default -> { }
        }
    }

    /** 导出 WAV（J2 的逻辑原样搬过来）：每条音轨本机都解码好了才导；文件存在自己电脑上，不查权限。 */
    private void pressExport(SongState st) {
        if (WavExport.busy() || missingTracks(st) != 0) return;
        SongPlayback pb = PlaybackClient.PLAYBACKS.get(pos);
        List<WavExport.Input> in = pb == null ? null : pb.exportInputs();
        if (in == null || in.isEmpty()) return;
        WavExport.start(st.song().name(), st.song().loopSamples(), in, deskFacing());
    }

    /** 录音台朝向（导出声像用）；方块不在（不该发生）时按朝北算。 */
    private Direction deskFacing() {
        BlockState bs = minecraft.level == null ? null : minecraft.level.getBlockState(pos);
        return bs != null && bs.hasProperty(HorizontalDirectionalBlock.FACING) ? bs.getValue(HorizontalDirectionalBlock.FACING) : Direction.NORTH;
    }

    private void openSheet(Sheet s) {
        sheet = s;
        drawerOpen = false;
        nameDraft = artistDraft = producerDraft = notesDraft = null;
        rebuildWidgets();
    }

    private void closeSheet() {
        sheet = Sheet.NONE;
        nameDraft = artistDraft = producerDraft = notesDraft = null;
        drawerOpen = true;
        drawerOpenedAt = DeskClient.nowMs() - DeskDrawer.SLIDE_MS;
        rebuildWidgets();
    }

    private void saveName() {
        SongState st = state();
        if (st != null && nameBox != null && new DeskControls(st, me()).rename() && !nameBox.getValue().equals(st.song().name())) {
            send(Op.RENAME, null, 0, 0, 0f, false, nameBox.getValue());
        }
        closeSheet();
    }

    private void saveCredits() {
        SongState st = state();
        if (st != null && artistBox != null && new DeskControls(st, me()).credits()) {
            Credits c = new Credits(artistBox.getValue(), producerBox.getValue(), notesBox.getValue()).sanitize();
            if (!c.equals(st.song().credits())) send(Op.SET_CREDITS, null, 0, 0, 0f, false, c.encode());
        }
        closeSheet();
    }

    // ───────────── 绘制 ─────────────

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        if (layout == null) return;
        SongState st = state();
        Component title = st != null && !st.song().name().isEmpty() ? Component.literal(st.song().name()) : this.title;
        g.drawCenteredString(font, fit(title.getString(), layout.frame().w()), width / 2, layout.titleY(), 0xE8C66A);
        PanelView.drawPanel(g, panel, layout.panelX(), layout.panelY(), 1);

        boolean synced = ClockClient.SYNC.synced();
        long serverNow = synced ? ClockClient.SYNC.serverNowMs(System.nanoTime()) : 0;
        PanelView.drawSevenSegSmall(g, layout.get("bpm"), 3, st != null ? tempo.value() : -1, SEG_ON, SEG_OFF);
        PanelView.drawSevenSegSmall(g, layout.get("bars"), 2, st != null ? bars.value() : -1, SEG_ON, SEG_OFF);
        drawLamps(g, st, synced, serverNow);
        drawInput(g, st, mouseX, mouseY);
        drawStatus(g, st, synced, serverNow);
        drawKeyText(g);
        if (st != null) drawRows(g, st, mouseX, mouseY);
        if (sheet != Sheet.NONE) drawSheet(g, st);
        else if (drawerOpen) drawDrawer(g);
        if (addMenuOpen && sheet == Sheet.NONE && !drawerOpen) drawAddMenu(g);
        for (Renderable w : renderables) w.render(g, mouseX, mouseY, pt);
        drawLampTips(g, mouseX, mouseY);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderTransparentBackground(g);       // 只压暗，不做模糊，面板像素清楚
    }

    /** PLAY / REC / 上传三颗灯：亮灭和闪烁规则与方块完全相同（{@link DeskVisuals}，按同步的服务器时钟）。 */
    private void drawLamps(GuiGraphics g, SongState st, boolean synced, long serverNow) {
        if (st == null) return;
        Song song = st.song();
        boolean playing = song.startedAtServerMs() >= 0;
        DeskVisuals v = DeskVisuals.of(st.phase(), st.phaseStartedAtServerMs(), playing, song.startedAtServerMs(), song.bpm(), null,
                synced ? serverNow : Long.MIN_VALUE / 4);
        PanelView.lamp(g, layout.get("led_play"), playing, LED_GREEN);
        PanelView.lamp(g, layout.get("led_rec"), st.phase() == RecPhase.RECORDING || v.recBlinkOn(), LED_RED);
        PanelView.lamp(g, layout.get("led_amber"), v.amberOn(), LED_AMBER);
        TransportLights t = TransportLights.of(st.phase(), v.recBlinkOn(), playing, synced, serverNow, st.phaseStartedAtServerMs());
        drawRecCap(g, layout.get("rec"), t);
        if (t.play() == TransportLights.Light.ON) drawCap(g, layout.get("play"), 0xFF2E9A4A, 0xFF7AE08E, 0xFF1A5A2A, PLAY_GLYPH, 3, 0xFFE4FFE8);
        if (song.metronome() && playing && synced) {           // 节拍器键在放的时候每拍闪一下
            long beat = 60_000L / song.bpm(), since = serverNow - song.startedAtServerMs();
            if (since >= 0 && Math.floorMod(since, beat) < beat / 4) {
                Rect m = layout.get("metro");
                g.fill(m.x() + 1, m.y() + 1, m.right() - 1, m.bottom() - 1, 0x50FFE060);
            }
        }
    }

    private static final String[] REC_GLYPH = {"01110", "11111", "11111", "11111", "01110"};
    private static final String[] PLAY_GLYPH = {"1000000", "1100111", "1110111", "1100111", "1000000"};

    /** REC 键帽：OFF 用贴图里的暗红键帽；DIM 半亮红；ON 亮红 + 白热的圆点 + 按呼吸强度的一圈红光晕。 */
    private static void drawRecCap(GuiGraphics g, Rect r, TransportLights t) {
        switch (t.rec()) {
            case OFF -> { }
            case DIM -> drawCap(g, r, 0xFFA62A24, 0xFFD0544A, 0xFF6A1814, REC_GLYPH, 4, 0xFFF0A090);
            case ON -> {
                int a = Math.round(t.recGlow() * 0xA0);
                if (a > 0) {
                    g.fill(r.x() - 2, r.y() - 2, r.right() + 2, r.bottom() + 2, (a / 3) << 24 | 0xFF3020);
                    g.fill(r.x() - 1, r.y() - 1, r.right() + 1, r.bottom() + 1, a << 24 | 0xFF3828);
                }
                drawCap(g, r, 0xFFEE3A2E, 0xFFFF8A78, 0xFFA41E18, REC_GLYPH, 4, 0xFFFFF0E8);
            }
        }
    }

    /** 盖一个亮的键帽（和 tools/models/guipanel.py 的 key 同样的形状：1 像素暗缝内是键帽，上亮下暗，中间印符号）。 */
    private static void drawCap(GuiGraphics g, Rect r, int face, int hi, int lo, String[] glyph, int gx, int ink) {
        int x0 = r.x() + 1, y0 = r.y() + 1, x1 = r.right() - 1, y1 = r.bottom() - 1;
        g.fill(x0, y0, x1, y1, face);
        g.fill(x0, y0, x1, y0 + 1, hi);
        g.fill(x0, y0, x0 + 1, y1, hi);
        g.fill(x0, y1 - 1, x1, y1, lo);
        g.fill(x1 - 1, y0, x1, y1, lo);
        for (int j = 0; j < glyph.length; j++) {
            for (int i = 0; i < glyph[j].length(); i++) {
                if (glyph[j].charAt(i) == '1') g.fill(r.x() + gx + i, r.y() + 3 + j, r.x() + gx + i + 1, r.y() + 4 + j, ink);
            }
        }
    }

    private void drawLampTips(GuiGraphics g, int mouseX, int mouseY) {
        for (String led : List.of("led_play", "led_rec", "led_amber")) {
            Rect r = layout.get(led);
            if (new Rect(r.x() - 2, r.y() - 2, r.w() + 4, r.h() + 4).contains(mouseX, mouseY)) g.renderTooltip(font, tr(led), mouseX, mouseY);
        }
        Rect lamp = layout.get("lamp_input");
        if (lamp.contains(mouseX, mouseY)) {
            InputStatus in = input();
            g.renderTooltip(font, in.device() ? tr("input_on_hint") : Component.translatable(InputStatus.HINT), mouseX, mouseY);
        }
    }

    /** 吉他输入状态窗：绿灯 + "吉他已连接"，或灰灯 + "吉他未连接"。只显示，不能在这里选设备（K 菜单）。 */
    private void drawInput(GuiGraphics g, SongState st, int mouseX, int mouseY) {
        Rect r = layout.get("lamp_input");
        InputStatus in = input();
        Rect led = new Rect(r.x() + 2, r.y() + 4, 4, 4);
        PanelView.lamp(g, led, in.device(), LED_GREEN);
        String text = fit((in.device() ? tr("input_on") : tr("input_off")).getString(), r.w() - 11);
        g.drawString(font, text, r.x() + 9, r.y() + 2, in.device() ? LCD_INK : INK_DIM, false);
    }

    private void drawStatus(GuiGraphics g, SongState st, boolean synced, long serverNow) {
        Rect w = layout.get("status");
        Component text;
        int ink = LCD_INK;
        float progress = -1f;
        if (st == null) {
            text = tr("waiting");
        } else {
            DeskStatus d = DeskStatus.of(st, synced, serverNow, this::onlineName,
                    dev.riffcraft.jam.record.RecordClient.uploadProgress(st.pos()));
            progress = d.progress();
            DeskControls c = new DeskControls(st, me());
            InputStatus in = input();
            if (d.phase() == RecPhase.IDLE && reservedHere() && !dev.riffcraft.jam.record.ArmClient.arm().busyByOther()) {
                text = tr("armed");
            } else if (d.phase() == RecPhase.IDLE && !in.connected() && c.couldRecordButForInput()) {
                text = Component.translatable(in.hintKey());
                ink = LCD_WARN;
            } else if (d.phase() == RecPhase.IDLE && !linkedHere() && !reservedHere() && c.couldRecordButForInput()) {
                text = tr("connect_first");
                ink = LCD_WARN;
            } else {
                text = switch (d.phase()) {
                    case IDLE -> tr(d.playing() ? "playing" : "stopped", st.song().tracks().size());
                    case COUNT_IN -> phaseLine("count_in", d);
                    case RECORDING -> phaseLine("recording", d);
                    case UPLOADING -> phaseLine("uploading", d);
                };
            }
        }
        g.drawString(font, fit(text.getString(), w.w() - 6), w.x() + 3, w.y() + 2, ink, false);
        if (progress >= 0) {
            int x0 = w.x() + 1, x1 = w.right() - 1, y1 = w.bottom() - 1;
            g.fill(x0, y1 - 1, x0 + Math.round((x1 - x0) * progress), y1, 0xFF000000 | LCD_INK);
        }
    }

    private static Component phaseLine(String key, DeskStatus d) {
        return d.secondsLeft() >= 0 ? tr(key, d.recorderName(), d.secondsLeft()) : tr(key + "_nosync", d.recorderName());
    }

    /** 印在键上的字（会随语言变，所以不烤进贴图）："更多""新建音轨"、翻页的页码。 */
    private void drawKeyText(GuiGraphics g) {
        Rect m = layout.get("more");
        g.drawString(font, fit(tr("more").getString(), m.w() - 12), m.x() + 10, m.y() + 2, INK, false);
        Rect a = layout.get("add_track");
        g.drawString(font, fit(tr("add_track").getString(), a.w() - 14), a.x() + 11, a.y() + 2, addTrack.active ? INK : INK_DIM, false);
        for (var e : moveKeys.entrySet()) {
            if (!e.getValue().visible) continue;
            Rect r = layout.get(e.getKey());
            String[] glyph = MOVE_GLYPHS.get(e.getKey());
            drawCap(g, r, 0xFF5A5C64, 0xFF7C7E86, 0xFF34363C, glyph, (r.w() - 5) / 2, 0xFFE2E2DC);
            if (glyph.length == 0) {
                String ch = e.getKey().equals("rot_cw") ? "\u21BB" : "\u21BA";
                g.drawString(font, ch, r.x() + (r.w() - font.width(ch)) / 2, r.y() + 1, 0xFFE2E2DC, false);
            }
        }
        SongState st = state();
        if (st != null) {
            int pages = Math.max(1, (st.song().tracks().size() + RecordingDeskLayout.ROWS - 1) / RecordingDeskLayout.ROWS);
            if (pages > 1) {
                String p = tr("page", page + 1, pages).getString();
                Rect pv = layout.get("prev");
                g.drawString(font, p, pv.x() - 4 - font.width(p), pv.y() + 2, INK_DIM, false);
            }
        }
    }

    /** 音轨列表：头像、名字、电平条；空行压暗、写行号；第一页没有音轨时提示怎么开始。 */
    private void drawRows(GuiGraphics g, SongState st, int mouseX, int mouseY) {
        Song song = st.song();
        DeskControls c = new DeskControls(st, me());
        SongPlayback pb = PlaybackClient.PLAYBACKS.get(pos);
        boolean pbOk = pb != null && pb.songId().equals(song.id());
        for (int i = 0; i < RecordingDeskLayout.ROWS; i++) {
            int idx = page * RecordingDeskLayout.ROWS + i;
            TrackMeta t = trackAt(song, i);
            Rect name = layout.row("name", i);
            if (t == null) {
                Rect row = new Rect(layout.get("rows").x(), name.y() - 2, layout.get("rows").w(), RecordingDeskLayout.ROW_H);
                g.fill(row.x() + 1, row.y() + 1, row.right() - 1, row.bottom() - 1, BAY_DIM);
                g.drawString(font, Integer.toString(idx + 1), name.x() + 3, name.y() + 1, 0x5A5C62, false);
                continue;
            }
            if (t.id().equals(selected)) {
                Rect row = new Rect(layout.get("rows").x(), name.y() - 2, layout.get("rows").w(), RecordingDeskLayout.ROW_H);
                g.renderOutline(row.x() + 1, row.y() + 1, row.w() - 2, row.h() - 2, 0xFFE8C66A);
            }
            Rect head = layout.row("head", i);
            PlayerFaceRenderer.draw(g, skin(t.recorder()), head.x() + 1, head.y() + 1, 8);
            String who = DeskStatus.nameOf(song, t.recorder(), this::onlineName);
            g.drawString(font, fit(who, name.w() - 5), name.x() + 3, name.y() + 1, c.own(t) ? TAPE_OWN : TAPE_INK, false);
            if (name.contains(mouseX, mouseY)) {
                g.renderTooltip(font, Component.literal(who).append(" · " + dev.riffcraft.ui.KnobMath.dial(t.volume())), mouseX, mouseY);
            }
            float level = fixture != null && fixture.meters() != null && idx < fixture.meters().length ? fixture.meters()[idx]
                    : pbOk ? pb.meter(idx) : 0f;
            drawMeter(g, layout.row("meter", i), DeskVisuals.leds(DeskVisuals.fill(level), RecordingDeskLayout.METER_SEGMENTS));
        }
        if (song.tracks().isEmpty() && !drawerOpen && sheet == Sheet.NONE) {
            Rect rows = layout.get("rows");
            String hint = fit(tr("no_tracks").getString(), rows.w() - 8);
            g.drawCenteredString(font, hint, rows.x() + rows.w() / 2, rows.y() + RecordingDeskLayout.ROW_H * 2 + 3, INK_DIM);
        }
    }

    /** 8 段电平条：前 5 段绿、2 段黄、最后 1 段红，点亮 lit 段（灭着的颜色在贴图里）。 */
    private static void drawMeter(GuiGraphics g, Rect m, int lit) {
        for (int k = 0; k < lit; k++) {
            int x = m.x() + 1 + 4 * k;
            g.fill(x, m.y() + 1, x + 3, m.bottom() - 1, k < 5 ? METER_G : k < 7 ? METER_Y : METER_R);
        }
    }

    private net.minecraft.client.resources.PlayerSkin skin(UUID player) {
        var conn = minecraft.getConnection();
        PlayerInfo info = conn == null ? null : conn.getPlayerInfo(player);
        return info != null ? info.getSkin() : DefaultPlayerSkin.get(player);
    }

    /** "更多"抽屉：从面板右侧滑出，盖在音轨列表的右半边；左边露出的音轨压暗。 */
    private void drawDrawer(GuiGraphics g) {
        Rect rows = layout.get("rows");
        Rect box = DeskDrawer.bounds(layout.drawer());
        int dx = DeskDrawer.slideOffset(DeskClient.nowMs() - drawerOpenedAt, box.w());
        g.fill(rows.x(), rows.y(), box.x() + dx, rows.bottom(), 0x70000000);
        g.enableScissor(rows.x(), rows.y(), rows.right(), rows.bottom());
        Rect sb = box.offset(dx, 0);
        g.fill(sb.x() - 1, sb.y(), sb.x(), sb.bottom(), 0xFF101012);          // 抽屉左沿的影子
        PanelView.bevel(g, sb, DRAWER);
        for (String item : DeskDrawer.ITEMS) {
            Rect r = layout.drawer().get(item).offset(dx, 0);
            Rect key = new Rect(r.x() + 2, r.y() + 1, r.w() - 4, r.h() - 2);
            PanelView.bevel(g, key, DRAWER_ITEM);
            drawIcon(g, item, key.x() + 3, key.y() + (key.h() - 7) / 2);
            PanelKey k = drawerKeys.get(item);
            g.drawString(font, fit(tr("drawer." + item).getString(), key.w() - 16), key.x() + 13, key.y() + (key.h() - 8) / 2 + 1,
                    k != null && k.active ? INK : INK_DIM, false);
        }
        g.disableScissor();
    }

    /** 抽屉项前面的 7 × 7 小图标（像素画）。 */
    private static void drawIcon(GuiGraphics g, String item, int x, int y) {
        String[] rows = switch (item) {
            case "members" -> new String[]{"0110110", "0110110", "0000000", "1111111", "1111111", "1101011", "0000000"};
            case "rename" -> new String[]{"0000011", "0000111", "0001110", "0011100", "0111000", "1110000", "1100000"};
            case "credits" -> new String[]{"0111110", "1000001", "1011101", "1010101", "1011101", "1000001", "0111110"};
            case "clear" -> new String[]{"0011100", "1111111", "0100010", "0101010", "0101010", "0100010", "0111110"};
            case "export_wav" -> new String[]{"0001000", "0011100", "0101010", "0001000", "0001000", "0000000", "1111111"};
            default -> new String[]{"0011100", "0111110", "1110111", "1101011", "1110111", "0111110", "0011100"};   // 唱片
        };
        int ink = item.equals("clear") ? 0xFFE07060 : item.equals("burn") ? 0xFFF0C050 : 0xFFD8D8D2;
        for (int j = 0; j < 7; j++) for (int i = 0; i < 7; i++) if (rows[j].charAt(i) == '1') g.fill(x + i, y + j, x + i + 1, y + j + 1, ink);
    }

    /** 抽屉页：盖住整个音轨列表的一块深色面板。 */
    private void drawSheet(GuiGraphics g, SongState st) {
        Rect s = layout.sheet();
        PanelView.bevel(g, s, SHEET);
        switch (sheet) {
            case MEMBERS -> {
                int colW = (s.w() - 12) / 2;
                g.drawString(font, fit(tr("members_title").getString(), colW), s.x() + 4, s.y() + 3, INK, false);
                g.drawString(font, fit(tr("nearby_title").getString(), colW), s.x() + 8 + colW, s.y() + 3, INK, false);
                boolean anyBand = false, anyNear = false;
                for (SheetRow r : sheetRows) {
                    PanelView.bevel(g, r.r(), DRAWER_ITEM);
                    g.drawString(font, (r.add() ? "+ " : "− ") + fit(r.label(), r.r().w() - 14), r.r().x() + 3, r.r().y() + 2,
                            r.key().active ? INK : INK_DIM, false);
                    if (r.add()) anyNear = true;
                    else anyBand = true;
                }
                if (!anyBand) g.drawString(font, fit(tr("no_members").getString(), colW), s.x() + 4, s.y() + 16, INK_DIM, false);
                if (!anyNear) g.drawString(font, fit(tr("nobody_nearby").getString(), colW), s.x() + 8 + colW, s.y() + 16, INK_DIM, false);
            }
            case RENAME -> {
                g.drawString(font, tr("rename_title"), s.x() + 4, s.y() + 4, INK, false);
                PanelView.well(g, new Rect(nameBox.getX() - 3, nameBox.getY() - 2, nameBox.getWidth() + 6, nameBox.getHeight() + 3), GLASS, FACE);
                if (!new DeskControls(st, me()).rename()) {
                    g.drawString(font, tr("leader_only"), s.x() + 4, s.y() + 32, INK_DIM, false);
                }
            }
            case CREDITS -> {
                g.drawString(font, fit(tr("credits_title").getString(), s.w() - 8), s.x() + 4, s.y() + 3, INK, false);
                EditBox[] boxes = {artistBox, producerBox, notesBox};
                String[] labels = {"artist", "producer", "notes"};
                for (int i = 0; i < 3; i++) {
                    EditBox b = boxes[i];
                    g.drawString(font, fit(tr("credits." + labels[i]).getString(), 42), s.x() + 4, b.getY(), INK_DIM, false);
                    PanelView.well(g, new Rect(b.getX() - 3, b.getY() - 2, b.getWidth() + 6, b.getHeight() + 3), GLASS, FACE);
                }
                if (!new DeskControls(st, me()).credits()) {
                    g.drawString(font, tr("leader_only"), s.x() + 4, s.bottom() - 12, INK_DIM, false);
                }
            }
            default -> { }
        }
        for (PanelKey k : new PanelKey[]{sheetSave, sheetBack}) {
            if (k == null) continue;
            Rect r = new Rect(k.getX(), k.getY(), k.getWidth(), k.getHeight());
            PanelView.bevel(g, r, k == sheetSave ? 0x2E6E3C : DRAWER_ITEM);
            String label = (k == sheetSave ? tr("save") : tr("back")).getString();
            g.drawCenteredString(font, fit(label, r.w() - 4), r.x() + r.w() / 2, r.y() + 2, INK);
        }
    }

    /** "+ 新建音轨"的小菜单：向上弹出一项"录一条吉他"。 */
    private void drawAddMenu(GuiGraphics g) {
        Rect r = layout.addMenu().get("add_rec");
        g.fill(r.x() - 1, r.y() - 1, r.right() + 1, r.bottom() + 1, 0xFF101012);
        PanelView.bevel(g, r, DRAWER_ITEM);
        int dot = 0xFFE03028;
        g.fill(r.x() + 4, r.y() + 5, r.x() + 8, r.y() + 9, dot);
        g.fill(r.x() + 5, r.y() + 4, r.x() + 7, r.y() + 10, dot);
        g.fill(r.x() + 3, r.y() + 6, r.x() + 9, r.y() + 8, dot);
        g.drawString(font, fit(tr("add_rec").getString(), r.w() - 16), r.x() + 13, r.y() + 3, addRec.active ? INK : INK_DIM, false);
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

    // ───────────── 鼠标 / 键盘 / 关闭 ─────────────

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (layout != null && sheet == Sheet.NONE) {
            // 点抽屉 / 小菜单外面就收起（这一下不再落到底下的控件上），"更多"键自己负责开关
            if (drawerOpen && !DeskDrawer.bounds(layout.drawer()).contains(mx, my) && !layout.get("more").contains(mx, my)) {
                closeDrawer();
                return true;
            }
            if (addMenuOpen && !layout.addMenu().get("add_rec").contains(mx, my) && !layout.get("add_track").contains(mx, my)) {
                addMenuOpen = false;
                refresh(DeskClient.nowMs());
                if (!layout.get("rows").contains(mx, my)) return super.mouseClicked(mx, my, button);
                return true;
            }
        }
        if (layout != null && button == 0 && sheet == Sheet.NONE && !drawerOpen && !addMenuOpen && selectTrackAt(mx, my)) return true;
        return super.mouseClicked(mx, my, button);
    }

    /** 点音轨行的名字区：选中这条（再点取消）。 */
    private boolean selectTrackAt(double mx, double my) {
        SongState st = state();
        if (st == null) return false;
        for (int i = 0; i < RecordingDeskLayout.ROWS; i++) {
            TrackMeta t = trackAt(st.song(), i);
            if (t == null || !layout.row("name", i).contains(mx, my)) continue;
            selected = t.id().equals(selected) ? null : t.id();
            refresh(DeskClient.nowMs());
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        boolean enter = key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER;
        if (enter && sheet == Sheet.RENAME) {
            saveName();
            return true;
        }
        if (enter && sheet == Sheet.CREDITS) {
            saveCredits();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (sheet != Sheet.NONE) {
                closeSheet();
                return true;
            }
            if (drawerOpen) {
                closeDrawer();
                return true;
            }
            if (addMenuOpen) {
                addMenuOpen = false;
                return true;
            }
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
        if (layout != null) flush(DeskClient.nowMs(), true);
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
