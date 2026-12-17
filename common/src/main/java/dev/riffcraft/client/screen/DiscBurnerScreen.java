package dev.riffcraft.client.screen;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.DiscBurnerBlock;
import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.jam.disc.DiscDownloads;
import dev.riffcraft.jam.disc.DiscPayloads;
import dev.riffcraft.jam.disc.DiscService;
import dev.riffcraft.jam.disc.DiscUploads;
import dev.riffcraft.jam.disc.LabelColors;
import dev.riffcraft.jam.disc.MasterDisc;
import dev.riffcraft.jam.disc.RiffSongFile;
import dev.riffcraft.jam.disc.RiffSongLibrary;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.platform.Platform;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 刻录机界面（只在客户端；不用容器菜单）：主手拿着母带唱片时，按"导出"让服务器把唱片分块发过来，存成
 * {@code riffcraft/songs/<歌名>.riffsong}；16 个色块换唱片的标签颜色（§19，服务器只改物品组件）。
 * 唱片窗显示主手那张唱片，状态窗显示导出进度和上一次的结果。走远（{@link DiscService#RANGE} 格外）或刻录机被拆就自己关掉。
 * "导入…"键换到导入页（Task 12）：列出 {@code riffcraft/songs/} 里的 .riffsong，选中一个就在本地解析并按服务器的上限预检、
 * 列出问题（服务器收齐后仍会自己再检查一遍）；没有问题、背包里有空白唱片、不在冷却、今天还有次数才能按"导入"，
 * 之后每 tick 上传 1 块，界面显示进度和服务器给的结果。关掉界面就不再上传（服务器 60 秒没进展会作废）。
 * 面板底图和控件位置来自 tools/gen_lathe.py 生成的 panels/disc_burner.txt，排布见 {@link DiscBurnerLayout}。
 */
public class DiscBurnerScreen extends Screen {
    private static final int LCD_INK = 0x5AE678, LCD_DIM = 0x2E7A40, BAR = 0xFFF0B030;

    private final BlockPos pos;
    private PanelLayout panel;
    private DiscBurnerLayout layout;
    private PanelKey export;
    private final PanelKey[] swatches = new PanelKey[DiscBurnerLayout.SWATCHES];
    private Button importPage, done, startImport, back;

    // ───── 导入页 ─────
    private boolean importMode;
    private DiscImportLayout page;
    private List<RiffSongLibrary.Entry> files = List.of();
    private int scroll;
    private int selected = -1;
    private byte[] selectedBytes;
    private RiffSongLibrary.Inspection inspection;

    public DiscBurnerScreen(BlockPos main) {
        super(Component.translatable("block.riffcraft.disc_burner"));
        this.pos = main.immutable();
    }

    private static Component tr(String key, Object... args) { return Component.translatable("gui.riffcraft.burner." + key, args); }

    /** 主手的物品；{@link #held} 是它上面的母带唱片组件（不是母带唱片或没有组件为 null）。 */
    private ItemStack heldStack() { return minecraft == null || minecraft.player == null ? ItemStack.EMPTY : minecraft.player.getMainHandItem(); }

    private MasterDisc held() {
        ItemStack s = heldStack();
        return s.is(ModRegistry.MASTER_DISC.get()) ? s.get(ModRegistry.MASTER_DISC_DATA.get()) : null;
    }

    @Override
    protected void init() {
        panel = PanelView.load("disc_burner");
        if (panel == null) {
            layout = null;
            return;
        }
        layout = DiscBurnerLayout.compute(panel, width, height);
        export = addRenderableWidget(new PanelKey(layout.get("export"), tr("export"), this::pressExport));
        for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) {
            DyeColor d = DyeColor.byId(i);
            swatches[i] = addRenderableWidget(new PanelKey(layout.get("swatch" + i),
                    tr("label_color", Component.translatable("color.minecraft." + d.getSerializedName())), () -> pressColor(d)));
        }
        Rect dn = layout.get("done");
        done = addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(dn.x(), dn.y(), dn.w(), dn.h()).build());
        Rect im = layout.get("import");
        importPage = addRenderableWidget(Button.builder(tr("import"), b -> setImportMode(true)).bounds(im.x(), im.y(), im.w(), im.h()).build());
        page = DiscImportLayout.compute(width, height);
        Rect st = page.start(), bk = page.back();
        startImport = addRenderableWidget(Button.builder(tr("import_start"), b -> pressImport()).bounds(st.x(), st.y(), st.w(), st.h()).build());
        back = addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> setImportMode(false)).bounds(bk.x(), bk.y(), bk.w(), bk.h()).build());
        setImportMode(importMode);   // 窗口大小变了会重新 init：留在原来那一页
        refresh();
    }

    private static void send(CustomPacketPayload msg) {
        var net = Platform.get().network();
        if (net.serverAccepts(msg.type())) net.sendToServer(msg);
    }

    private void pressExport() {
        DiscDownloads d = DiscDownloads.client();
        if (d != null) d.expect();   // 只接收这次请求换来的传输
        send(new DiscPayloads.DiscExportRequest(pos));
    }

    private void pressColor(DyeColor d) { send(new DiscPayloads.DiscLabelColor(d.getId())); }

    // ───────────── 导入页 ─────────────

    private static final SongLimits HARD_LIMITS = new SongLimits(SongLimits.TRACKS_MAX, SongLimits.SECONDS_MAX, SongLimits.BYTES_MAX,
            SongLimits.DEFAULTS.orphanDays());

    /** 这台刻录机最近一次的服务器状态（还没收到为 null）。 */
    private DiscPayloads.BurnerState serverState() {
        DiscPayloads.BurnerState st = DiscUploads.state();
        return st != null && st.burner().equals(pos) ? st : null;
    }

    /** 预检用的上限：服务器告诉的，还没收到就用硬上限（只是列出和解析，不能导入）。 */
    private SongLimits limits() {
        DiscPayloads.BurnerState st = serverState();
        return st == null ? HARD_LIMITS : st.limits();
    }

    private int maxFileBytes() {
        DiscPayloads.BurnerState st = serverState();
        return st == null ? RiffSongFile.HARD_MAX_FILE : RiffSongFile.maxFileBytes(st.limits());
    }

    private void setImportMode(boolean on) {
        importMode = on;
        if (layout == null) return;
        export.visible = export.active = !on && held() != null;
        for (PanelKey k : swatches) k.visible = !on;
        done.visible = importPage.visible = !on;
        startImport.visible = back.visible = on;
        if (on && files.isEmpty()) rescan();
        refresh();
    }

    private void rescan() {
        if (minecraft == null) return;
        files = RiffSongLibrary.list(minecraft.gameDirectory.toPath().resolve("riffcraft").resolve("songs"), maxFileBytes());
        scroll = 0;
        selected = -1;
        selectedBytes = null;
        inspection = null;
    }

    /** 选中一个文件：读进内存（不超过上限）、严格解析、按服务器上限预检。 */
    private void select(int index) {
        selected = index;
        selectedBytes = null;
        RiffSongLibrary.Entry e = files.get(index);
        if (e.tooLarge()) {
            inspection = new RiffSongLibrary.Inspection(null, List.of(new RiffSongFile.Problem("file_too_large", String.valueOf(maxFileBytes()))));
            return;
        }
        try {
            selectedBytes = RiffSongLibrary.readBytes(e.file(), maxFileBytes());
            inspection = RiffSongLibrary.inspect(selectedBytes, limits());
        } catch (dev.riffcraft.jam.disc.RiffSongException ex) {
            inspection = new RiffSongLibrary.Inspection(null, List.of(ex.problem()));
        }
    }

    private int blanks() {
        if (minecraft == null || minecraft.player == null) return 0;
        int n = 0;
        var inv = minecraft.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(ModRegistry.BLANK_DISC.get())) n += s.getCount();
        }
        return n;
    }

    /** 现在不能导入的原因（界面状态行和灰掉的"导入"键）；null = 可以。 */
    private Component importBlock() {
        DiscUploads u = DiscUploads.client();
        if (u != null && u.active()) return tr("importing", Math.round(u.progress() * 100));
        DiscPayloads.BurnerState st = serverState();
        if (st == null) return tr("import_unavailable");
        if (!st.importEnabled()) return tr("import_disabled");
        if (st.importsLeftToday() <= 0) return tr("import_daily_cap");
        long left = st.cooldownLeftMs() - (System.currentTimeMillis() - DiscUploads.stateAtMs());
        if (left > 0) return tr("import_cooldown", (left + 999) / 1000);
        if (blanks() < 1) return tr("import_no_blank");
        if (selected < 0) return tr("import_pick");
        if (inspection == null || !inspection.ok() || selectedBytes == null) return tr("import_problems");
        return null;
    }

    private void pressImport() {
        DiscUploads u = DiscUploads.client();
        if (u == null || selectedBytes == null || importBlock() != null) return;
        var begin = u.start(pos, selectedBytes);
        if (begin != null) send(begin);
    }

    @Override
    public void removed() {
        DiscUploads u = DiscUploads.client();
        if (u != null) u.cancel();
        super.removed();
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (importMode && layout != null && button == 0) {
            int row = page.rowAt(mx, my);
            if (row >= 0 && scroll + row < files.size()) {
                select(scroll + row);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (importMode && layout != null && page.list().contains(mx, my)) {
            scroll = Math.max(0, Math.min(Math.max(0, files.size() - page.rows()), scroll - (int) Math.signum(sy)));
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public void tick() {
        if (layout == null || minecraft == null || minecraft.player == null || minecraft.level == null
                || !(minecraft.level.getBlockState(pos).getBlock() instanceof DiscBurnerBlock)
                || minecraft.player.position().distanceToSqr(pos.getCenter()) > DiscService.RANGE * DiscService.RANGE) {
            onClose();
            return;
        }
        DiscUploads u = DiscUploads.client();
        if (u != null) {
            u.tick();
            var chunk = u.nextChunk();   // 每 tick 1 块
            if (chunk != null) send(chunk);
        }
        refresh();
    }

    /** 能导出 / 能换色：主手是带组件的母带唱片；导出还要求没有导出在进行。 */
    private void refresh() {
        boolean ok = held() != null;
        DiscDownloads d = DiscDownloads.client();
        export.active = ok && (d == null || d.progress() < 0);
        for (PanelKey k : swatches) k.active = ok;
        if (startImport != null) startImport.active = importMode && importBlock() == null;
        if (importPage != null) importPage.active = true;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        if (layout == null) return;
        if (importMode) {
            renderImportPage(g);
            for (Renderable r : renderables) r.render(g, mouseX, mouseY, pt);
            return;
        }
        int s = layout.scale();
        g.drawCenteredString(font, title, width / 2, layout.titleY(), 0xE8C66A);
        PanelView.drawPanel(g, panel, layout.panelX(), layout.panelY(), s);
        MasterDisc disc = held();
        // 唱片窗：歌名（左边一个标签色小方块）
        Rect w = layout.get("disc");
        Component name;
        int ink = LCD_INK;
        if (disc != null) {
            int chip = w.h() - 6 * s;
            g.fill(w.x() + 2 * s, w.y() + 3 * s, w.x() + 2 * s + chip, w.y() + 3 * s + chip, 0xFF000000 | disc.labelRgb());
            name = disc.name().isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled") : Component.literal(disc.name());
            lcd(g, w, name, LCD_INK, 4 * s + chip);
        } else {
            lcd(g, w, tr(heldStack().is(ModRegistry.MASTER_DISC.get()) ? "disc_invalid" : "disc_none"), LCD_DIM, 2 * s);
        }
        // 状态窗 + 进度条
        DiscDownloads d = DiscDownloads.client();
        float p = d == null ? -1f : d.progress();
        DiscDownloads.Result last = DiscDownloads.last();
        Component status;
        if (p >= 0) status = tr("exporting", Math.round(p * 100));
        else if (last != null && last.file() != null) status = tr("saved", last.file().getFileName().toString());
        else if (last != null) status = tr("failed", Component.translatable(last.error(), last.errorArg()));
        else status = disc != null ? tr("ready") : tr("idle");
        lcd(g, layout.get("status"), status, last != null && last.file() == null && p < 0 ? 0xF06040 : ink, 2 * s);
        Rect bar = layout.get("progress");
        if (p >= 0) g.fill(bar.x() + s, bar.y() + s, bar.x() + s + Math.round((bar.w() - 2 * s) * p), bar.bottom() - s, BAR);
        // 色块：染料色填满，选中的那个描白边
        for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) {
            Rect r = layout.get("swatch" + i);
            DyeColor dye = DyeColor.byId(i);
            g.fill(r.x() + s, r.y() + s, r.right() - s, r.bottom() - s, 0xFF000000 | LabelColors.rgb(dye));
            if (disc != null && disc.labelColor() == dye) g.renderOutline(r.x(), r.y(), r.w(), r.h(), 0xFFFFFFFF);
        }
        for (Renderable r : renderables) r.render(g, mouseX, mouseY, pt);
    }

    private void renderImportPage(GuiGraphics g) {
        g.drawCenteredString(font, tr("import_title"), width / 2, page.titleY(), 0xE8C66A);
        // 文件列表
        Rect list = page.list();
        g.fill(list.x(), list.y(), list.right(), list.bottom(), 0xA0101010);
        g.renderOutline(list.x() - 1, list.y() - 1, list.w() + 2, list.h() + 2, 0xFF555555);
        if (files.isEmpty()) g.drawString(font, tr("no_files"), list.x() + 3, list.y() + 2, LCD_DIM, false);
        for (int r = 0; r < page.rows() && scroll + r < files.size(); r++) {
            RiffSongLibrary.Entry e = files.get(scroll + r);
            int y = list.y() + r * DiscImportLayout.ROW_H;
            if (scroll + r == selected) g.fill(list.x(), y, list.right(), y + DiscImportLayout.ROW_H, 0x60E8C66A);
            String size = (e.size() + 1023) / 1024 + " KB";
            int sw = font.width(size);
            int ink = e.tooLarge() ? 0xF06040 : 0xFFFFFF;
            // 文件名是玩家放进来的，可能带 § 之类：先去掉再画
            g.drawString(font, font.plainSubstrByWidth(SongService.sanitize(e.fileName(), 96), list.w() - sw - 10), list.x() + 3, y + 2, ink, false);
            g.drawString(font, size, list.right() - sw - 3, y + 2, ink, false);
        }
        // 问题列表（解析失败时只有那一个）
        Rect pr = page.problems();
        if (inspection != null) {
            int shown = Math.min(page.problemLines(), inspection.problems().size());
            for (int i = 0; i < shown; i++) {
                RiffSongFile.Problem p = inspection.problems().get(i);
                Component text = i == page.problemLines() - 1 && inspection.problems().size() > shown
                        ? tr("more_problems", inspection.problems().size() - shown + 1)
                        : Component.translatable(p.langKey(), SongService.sanitize(p.arg(), 48));
                g.drawString(font, font.plainSubstrByWidth(text.getString(), pr.w()), pr.x(), pr.y() + i * DiscImportLayout.LINE_H, 0xF06040, false);
            }
            if (inspection.ok()) {
                g.drawString(font, tr("import_ok", inspection.song().name().isEmpty()
                        ? Component.translatable("tooltip.riffcraft.master_disc.untitled").getString() : inspection.song().name(),
                        inspection.song().tracks().size()), pr.x(), pr.y(), LCD_INK, false);
            }
        }
        // 状态行和进度条
        DiscUploads u = DiscUploads.client();
        DiscUploads.Result last = u == null ? null : u.lastResult();
        Component block = importBlock();
        Component status;
        int ink = LCD_INK;
        if (u != null && u.active()) status = block;
        else if (last != null && last.ok()) status = tr("import_done", last.arg());
        else if (last != null) {
            status = tr("import_failed", Component.translatable(last.key(), SongService.sanitize(last.arg(), 48)));
            ink = 0xF06040;
        } else if (block != null) {
            status = block;
            ink = LCD_DIM;
        } else status = tr("import_ready");
        Rect sr = page.status();
        g.drawString(font, font.plainSubstrByWidth(status.getString(), sr.w()), sr.x(), sr.y() + 2, ink, false);
        Rect bar = page.progress();
        g.fill(bar.x(), bar.y(), bar.right(), bar.bottom(), 0xA0101010);
        if (u != null && u.active()) g.fill(bar.x(), bar.y(), bar.x() + Math.round(bar.w() * u.progress()), bar.bottom(), BAR);
    }

    private void lcd(GuiGraphics g, Rect w, Component text, int rgb, int left) {
        String line = font.plainSubstrByWidth(text.getString(), w.w() - left - 2 * layout.scale());
        g.drawString(font, line, w.x() + left, w.y() + (w.h() - 8) / 2, rgb, false);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderTransparentBackground(g);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
