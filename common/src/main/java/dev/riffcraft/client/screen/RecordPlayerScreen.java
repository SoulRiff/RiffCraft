package dev.riffcraft.client.screen;

import dev.riffcraft.api.SongSource;
import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.client.PlayerOffsetsClient;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.TrackMeta;
import dev.riffcraft.platform.Platform;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 唱机面板（空手右键）：曲名和轨数、音轨列表（点一条选中）、选中后的站位键（和录音台面板共用 {@link MoveKeys}）、
 * "恢复原样"（删掉这条的覆盖）和"取出唱片"。没有唱片时照样能打开，写"没有唱片"，取出键不可用。
 * 站位覆盖是方块上的，谁都能调（没有权限检查）；状态从 {@link DeskStates#CLIENT}、覆盖从 {@link PlayerOffsetsClient} 实时读。
 */
public class RecordPlayerScreen extends Screen {
    /** 截图夹具（{@code test/ScreenShots}）：固定的唱片状态和选中的音轨。平时为 null。 */
    public record Fixture(SongState state, int selectedTrack) {}

    static final int W = 200, H = 128, ROWS = 6, ROW_H = 14, HEAD_H = 19, BAR_H = 12;   // 和 tools/gen_gui_devices.py 的 player() 一致
    private static final int INK = 0xE2E2DC, INK_DIM = 0x8A8C92, GOLD = 0xE8C66A, GLASS = 0x0C1014, FACE = 0x2A2B30;

    private final BlockPos pos;
    private final Fixture fixture;
    private final long openedMs = DeskClient.nowMs();
    private int page;
    private UUID selected;
    private boolean selectedFromFixture;
    private Rect panel, list;
    private dev.riffcraft.ui.PanelLayout art;
    private final Map<String, PanelKey> moveKeys = new LinkedHashMap<>();
    private PanelKey reset, eject;

    public RecordPlayerScreen(BlockPos pos) { this(pos, null); }

    public RecordPlayerScreen(BlockPos pos, Fixture fixture) {
        super(Component.translatable("block.riffcraft.record_player"));
        this.pos = pos.immutable();
        this.fixture = fixture;
    }

    private static Component tr(String key, Object... args) { return Component.translatable("gui.riffcraft.player." + key, args); }

    /** 唱片的状态；没有唱片（或这个位置不是唱机）为 null。 */
    private SongState state() {
        if (fixture != null) return fixture.state();
        SongState st = DeskStates.CLIENT.get(pos);
        return st != null && st.source() == SongSource.PLAYER ? st : null;
    }

    /** 唱机里是不是有唱片：看方块实体（唱片随更新包同步），不依赖歌的状态——歌没读出来时也要能取出再放入。 */
    private boolean holdsDisc() {
        if (fixture != null) return fixture.state() != null;
        return minecraft != null && minecraft.level != null
                && minecraft.level.getBlockEntity(pos) instanceof dev.riffcraft.block.RecordPlayerBlockEntity be && !be.disc().isEmpty();
    }

    @Override
    protected void init() {
        int x0 = (width - W) / 2, y0 = (height - H + RecordingDeskLayout.TITLE_H) / 2;
        art = PanelView.load("record_player");
        panel = new Rect(x0, y0, W, H);
        list = new Rect(x0 + 6, y0 + HEAD_H, W - 12, ROWS * ROW_H + 2);
        int barY = list.bottom() + 5;
        moveKeys.clear();
        for (var e : MoveKeys.row(x0 + 6, barY, BAR_H).entrySet()) {
            int[] d = MoveKeys.MOVES.get(e.getKey());
            Component label = Component.translatable("gui.riffcraft.desk." + e.getKey());
            moveKeys.put(e.getKey(), addRenderableWidget(new PanelKey(e.getValue(), label, () -> send(d[0], d[1], d[2], false))));
        }
        int rx = x0 + 6 + 6 * (MoveKeys.KEY_W + MoveKeys.KEY_GAP) + 3;
        reset = addRenderableWidget(new PanelKey(new Rect(rx, barY, 44, BAR_H), tr("reset"), () -> send(0, 0, 0, true)));
        eject = addRenderableWidget(new PanelKey(new Rect(rx + 46, barY, W - 6 - (rx + 46 - x0), BAR_H), tr("eject"), this::pressEject));
        refresh();
    }

    private void refresh() {
        SongState st = state();
        if (fixture != null && fixture.selectedTrack() >= 0 && !selectedFromFixture && st != null && fixture.selectedTrack() < st.song().tracks().size()) {
            selected = st.song().tracks().get(fixture.selectedTrack()).id();
            selectedFromFixture = true;
        }
        TrackMeta sel = selectedTrack(st);
        if (sel == null) selected = null;   // 选中的音轨没了（换了唱片）
        for (PanelKey k : moveKeys.values()) {
            k.visible = sel != null;
            k.active = sel != null;
        }
        reset.visible = sel != null;
        reset.active = sel != null && (fixture != null || PlayerOffsetsClient.get(pos).containsKey(selected));
        eject.active = holdsDisc();
    }

    private TrackMeta selectedTrack(SongState st) {
        if (st == null || selected == null) return null;
        for (TrackMeta t : st.song().tracks()) if (t.id().equals(selected)) return t;
        return null;
    }

    private void send(int dx, int dz, int dyaw, boolean reset) {
        if (selected == null) return;
        var net = Platform.get().network();
        if (!net.serverAccepts(SongPayloads.MoveProjection.TYPE)) return;
        net.sendToServer(new SongPayloads.MoveProjection(pos, selected, dx, dz, dyaw, reset));
    }

    private void pressEject() {
        var net = Platform.get().network();
        if (holdsDisc() && net.serverAccepts(SongPayloads.EjectDisc.TYPE)) net.sendToServer(new SongPayloads.EjectDisc(pos));
        onClose();
    }

    @Override
    public void tick() {
        if (fixture != null || minecraft == null || minecraft.level == null || minecraft.player == null) return;
        if (!(minecraft.level.getBlockState(pos).getBlock() instanceof dev.riffcraft.block.RecordPlayerBlock)
                || minecraft.player.position().distanceToSqr(pos.getCenter()) > SongService.RECORD_RANGE * SongService.RECORD_RANGE) {
            onClose();
            return;
        }
        refresh();
    }

    // ───────────── 绘制 ─────────────

    /** 面板整个画在背景层：Screen.render 先画背景再画控件，控件的悬停 / 压暗叠在键帽上面。 */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderTransparentBackground(g);
        if (panel == null) return;
        if (art != null) PanelView.drawPanel(g, art, panel.x(), panel.y(), 1);
        else {
            g.fill(panel.x(), panel.y(), panel.right(), panel.bottom(), 0xFF000000 | FACE);      // 底图缺了也能用
            PanelView.well(g, list, GLASS, FACE);
        }
        g.drawCenteredString(font, title, width / 2, panel.y() - RecordingDeskLayout.TITLE_H - 1, GOLD);
        SongState st = state();
        drawHead(g, st);
        if (st == null) {
            g.drawCenteredString(font, tr(holdsDisc() ? "disc_unreadable" : "no_disc"), list.x() + list.w() / 2, list.y() + list.h() / 2 - 4, INK_DIM);
        } else {
            drawRows(g, st, mouseX, mouseY);
        }
        for (var e : moveKeys.entrySet()) if (e.getValue().visible) MoveKeys.drawKey(g, font, e.getKey(), new Rect(e.getValue().getX(), e.getValue().getY(), e.getValue().getWidth(), e.getValue().getHeight()));
        drawTextKey(g, reset);
        drawTextKey(g, eject);
    }

    private void drawHead(GuiGraphics g, SongState st) {
        if (st == null) return;
        Song song = st.song();
        int pages = Math.max(1, (song.tracks().size() + ROWS - 1) / ROWS);
        String tracks = tr("tracks", song.tracks().size()).getString() + (pages > 1 ? "  " + (page + 1) + "/" + pages : "");
        String name = song.name().isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled").getString() : song.name();
        g.drawString(font, fit(name, W - 22 - font.width(tracks) - 6), panel.x() + 11, panel.y() + 6, GOLD, false);
        g.drawString(font, tracks, panel.right() - 11 - font.width(tracks), panel.y() + 6, INK_DIM, false);
    }

    private void drawRows(GuiGraphics g, SongState st, int mouseX, int mouseY) {
        Song song = st.song();
        for (int i = 0; i < ROWS; i++) {
            int idx = page * ROWS + i;
            Rect row = rowRect(i);
            if (idx >= song.tracks().size()) {
                g.drawString(font, Integer.toString(idx + 1), row.x() + 6, row.y() + 3, 0x44464C, false);
                continue;
            }
            TrackMeta t = song.tracks().get(idx);
            if (i % 2 == 1) g.fill(row.x(), row.y(), row.right(), row.bottom(), 0x10FFFFFF);
            if (t.id().equals(selected)) {
                g.fill(row.x(), row.y(), row.right(), row.bottom(), 0x30E8C66A);
                g.fill(row.x(), row.y(), row.x() + 2, row.bottom(), 0xFF000000 | GOLD);
            } else if (row.contains(mouseX, mouseY)) g.fill(row.x(), row.y(), row.right(), row.bottom(), 0x18FFFFFF);
            PlayerFaceRenderer.draw(g, skin(t.recorder()), row.x() + 5, row.y() + 3, 8);
            String who = DeskStatus.nameOf(song, t.recorder(), this::onlineName);
            boolean moved = PlayerOffsetsClient.get(pos).containsKey(t.id());
            g.drawString(font, fit(who, row.w() - 30), row.x() + 17, row.y() + 3, INK, false);
            if (moved) g.drawString(font, "*", row.right() - 8, row.y() + 3, GOLD, false);
        }
    }

    private Rect rowRect(int i) { return new Rect(list.x() + 1, list.y() + 1 + i * ROW_H, list.w() - 2, ROW_H - 1); }

    private void drawTextKey(GuiGraphics g, PanelKey k) {
        if (!k.visible) return;
        Rect r = new Rect(k.getX(), k.getY(), k.getWidth(), k.getHeight());
        PanelView.keyCap(g, r, k == eject ? 0x8A3A34 : 0x565962);
        String text = fit(k.getMessage().getString(), r.w() - 4);
        g.drawString(font, text, r.x() + (r.w() - font.width(text)) / 2, r.y() + 2, INK, false);
    }

    private net.minecraft.client.resources.PlayerSkin skin(UUID player) {
        var conn = minecraft.getConnection();
        PlayerInfo info = conn == null ? null : conn.getPlayerInfo(player);
        return info != null ? info.getSkin() : DefaultPlayerSkin.get(player);
    }

    private String onlineName(UUID id) {
        var conn = minecraft.getConnection();
        PlayerInfo info = conn == null ? null : conn.getPlayerInfo(id);
        return info == null ? null : info.getProfile().getName();
    }

    private String fit(String s, int maxW) {
        if (font.width(s) <= maxW) return s;
        String dots = "…";
        return font.plainSubstrByWidth(s, Math.max(0, maxW - font.width(dots))) + dots;
    }

    // ───────────── 输入 ─────────────

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        SongState st = state();
        if (button != 0 || st == null) return false;
        for (int i = 0; i < ROWS; i++) {
            int idx = page * ROWS + i;
            if (idx < st.song().tracks().size() && rowRect(i).contains(mx, my)) {
                UUID id = st.song().tracks().get(idx).id();
                selected = id.equals(selected) ? null : id;
                refresh();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        SongState st = state();
        int pages = st == null ? 1 : Math.max(1, (st.song().tracks().size() + ROWS - 1) / ROWS);
        page = Math.max(0, Math.min(pages - 1, page + (dy < 0 ? 1 : -1)));
        return true;
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
