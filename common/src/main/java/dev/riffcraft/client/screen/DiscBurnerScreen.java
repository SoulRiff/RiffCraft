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
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 刻录机界面（只在客户端；不用容器菜单），导出和导入在同一块面板上（排布见 {@link DiscBurnerLayout}）：
 * <ul>
 * <li>导出：主手拿着母带唱片时按"导出"，服务器把唱片分块发过来，存成 {@code riffcraft/songs/<歌名>.riffsong}；
 *     16 个色块换唱片的标签颜色（§19，服务器只改物品组件）。</li>
 * <li>导入：左边液晶窗列出 {@code riffcraft/songs/} 里的 .riffsong（过大的标红），选中一个就在后台线程读进来、严格解析、
 *     按服务器的上限预检，右边显示歌名 / BPM / 轨数和问题列表（服务器收齐后仍会自己再检查一遍）；没有问题、背包里有空白唱片、
 *     不在冷却、今天还有次数才能按"导入"。上传由客户端 tick 驱动（{@link DiscUploads#pump}），关掉界面也会继续，
 *     走远 8 格或下线服务器会作废；结果由服务器显示在动作栏。</li>
 * </ul>
 * 走远（{@link DiscService#RANGE} 格外）或刻录机被拆就自己关掉。面板底图来自 tools/gen_lathe.py 生成的 panels/disc_burner.txt。
 */
public class DiscBurnerScreen extends Screen {
    private static final int LCD_INK = 0x5AE678, LCD_DIM = 0x2E7A40, RED = 0xF06040, AMBER = 0xF0B030, WHITE = 0xE6E6E0, DIM = 0x8A8C92;
    private static final int LED_ON = 0xFFFFB830, SEG_ON = 0xFFFF3A28, SEG_OFF = PanelView.SEG_GHOST, SELECTED = 0x6046DC64;

    /** 截图夹具（{@code test/ScreenShots}）：固定的刻录机状态、文件夹、选中第几个、上传进度。平时为 null。 */
    public record Fixture(DiscPayloads.BurnerState state, Path songsDir, int select, float uploadProgress) {}

    private static final SongLimits HARD_LIMITS = new SongLimits(SongLimits.TRACKS_MAX, SongLimits.SECONDS_MAX, SongLimits.BYTES_MAX,
            SongLimits.DEFAULTS.orphanDays());

    private final BlockPos pos;
    private final Fixture fixture;
    private PanelLayout panel;
    private DiscBurnerLayout layout;
    private PanelKey export, importKey, done;
    private final PanelKey[] swatches = new PanelKey[DiscBurnerLayout.SWATCHES];

    private List<RiffSongLibrary.Entry> files = List.of();
    private boolean scanned;
    /** 列目录时最近一次导出的结果：变了就说明又存好一个文件，要重新列。 */
    private DiscDownloads.Result listedAfter;
    private int scroll;
    private int selected = -1;
    /** 选中文件的读取 + 解析在后台线程做（不卡界面）；generation 防止旧的结果盖掉新的选择。 */
    private int generation;
    private volatile Loaded loaded;

    private record Loaded(int generation, byte[] bytes, RiffSongLibrary.Inspection inspection) {}

    public DiscBurnerScreen(BlockPos main) { this(main, null); }

    public DiscBurnerScreen(BlockPos main, Fixture fixture) {
        super(Component.translatable("block.riffcraft.disc_burner"));
        this.pos = main.immutable();
        this.fixture = fixture;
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
        if (panel == null || !panel.rects().keySet().containsAll(DiscBurnerLayout.REQUIRED)) {
            layout = null;
            return;
        }
        layout = DiscBurnerLayout.computeGui(panel, width, height);
        export = addRenderableWidget(new PanelKey(layout.get("export"), tr("export_hint"), this::pressExport));
        importKey = addRenderableWidget(new PanelKey(layout.get("import"), tr("import_hint"), this::pressImport));
        done = addRenderableWidget(new PanelKey(layout.get("done"), tr("close"), this::onClose));
        for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) {
            DyeColor d = DyeColor.byId(i);
            swatches[i] = addRenderableWidget(new PanelKey(layout.get("swatch" + i),
                    tr("label_color", Component.translatable("color.minecraft." + d.getSerializedName())), () -> pressColor(d)));
        }
        if (!scanned) rescan();
        refresh();
    }

    private static void send(CustomPacketPayload msg) {
        var net = Platform.get().network();
        if (net.serverAccepts(msg.type())) net.sendToServer(msg);
    }

    private void pressExport() {
        if (!canExport()) return;
        DiscDownloads d = DiscDownloads.client();
        if (d != null) d.expect(maxFileBytes());   // 只接收这次请求换来的传输
        send(new DiscPayloads.DiscExportRequest(pos));
    }

    private void pressColor(DyeColor d) { send(new DiscPayloads.DiscLabelColor(d.getId())); }

    // ───────────── 导入 ─────────────

    /** 这台刻录机最近一次的服务器状态（还没收到为 null）。 */
    private DiscPayloads.BurnerState serverState() {
        if (fixture != null) return fixture.state();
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

    private void rescan() {
        if (minecraft == null) return;
        scanned = true;
        listedAfter = DiscDownloads.last();
        Path dir = fixture != null ? fixture.songsDir() : minecraft.gameDirectory.toPath().resolve("riffcraft").resolve("songs");
        files = RiffSongLibrary.list(dir, maxFileBytes());   // 只列目录、读文件大小，不读内容
        scroll = 0;
        selected = -1;
        loaded = null;
        if (fixture != null && fixture.select() >= 0 && fixture.select() < files.size()) select(fixture.select());
    }

    /** 界面开着时导出完成：重新列目录，保留滚动位置和正选中的文件（它的预检结果也不用重做）。 */
    private void rescanAfterExport() {
        DiscDownloads.Result last = DiscDownloads.last();
        if (fixture != null || last == listedAfter) return;
        Path keep = selected >= 0 && selected < files.size() ? files.get(selected).file() : null;
        Loaded was = loaded;
        int at = scroll;
        rescan();
        for (int i = 0; keep != null && i < files.size(); i++) {
            if (!files.get(i).file().equals(keep)) continue;
            if (was == null) select(i);          // 还在后台读：重新选一次，免得盖掉刚读完的结果
            else {
                selected = i;
                loaded = was;
            }
            break;
        }
        scroll = Math.max(0, Math.min(files.size() - layout.rows(), at));
    }

    /** 选中一个文件：在后台线程读进内存（不超过上限）、严格解析、按服务器上限预检（Task 12 的 M7：不在界面线程解析）。 */
    private void select(int index) {
        selected = index;
        int gen = ++generation;
        loaded = null;
        RiffSongLibrary.Entry e = files.get(index);
        int max = maxFileBytes();
        SongLimits lim = limits();
        if (e.tooLarge()) {
            loaded = new Loaded(gen, null, new RiffSongLibrary.Inspection(null,
                    List.of(new RiffSongFile.Problem("file_too_large", String.valueOf(max)))));
            return;
        }
        Runnable job = () -> {
            Loaded l;
            try {
                byte[] bytes = RiffSongLibrary.readBytes(e.file(), max);
                l = new Loaded(gen, bytes, RiffSongLibrary.inspect(bytes, lim));
            } catch (dev.riffcraft.jam.disc.RiffSongException ex) {
                l = new Loaded(gen, null, new RiffSongLibrary.Inspection(null, List.of(ex.problem())));
            }
            if (gen == generation) loaded = l;
        };
        if (fixture != null) job.run();             // 截图要确定的画面：同步读
        else CompletableFuture.runAsync(job, Util.backgroundExecutor());
    }

    /** 当前选中文件的读取结果（还在读为 null）。 */
    private Loaded current() {
        Loaded l = loaded;
        return l != null && l.generation() == generation ? l : null;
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

    private boolean uploading() {
        if (fixture != null) return fixture.uploadProgress() >= 0;
        DiscUploads u = DiscUploads.client();
        return u != null && u.active();
    }

    private float uploadProgress() {
        if (fixture != null) return fixture.uploadProgress();
        DiscUploads u = DiscUploads.client();
        return u != null && u.active() ? u.progress() : -1f;
    }

    /** 现在不能导入的原因（状态行和灰掉的"导入"键的提示）；null = 可以。 */
    private Component importBlock() {
        if (uploading()) return tr("importing_bg", Math.round(uploadProgress() * 100));
        DiscPayloads.BurnerState st = serverState();
        if (st == null) return tr("import_unavailable");
        if (!st.importEnabled()) return tr("import_disabled");
        if (st.importsLeftToday() <= 0) return tr("import_daily_cap");
        long left = fixture != null ? st.cooldownLeftMs() : st.cooldownLeftMs() - (System.currentTimeMillis() - DiscUploads.stateAtMs());
        if (left > 0) return tr("import_cooldown", (left + 999) / 1000);
        if (blanks() < 1) return tr("import_no_blank");
        if (selected < 0) return tr("import_pick");
        Loaded l = current();
        if (l == null) return tr("reading");
        if (!l.inspection().ok() || l.bytes() == null) return tr("import_problems");
        return null;
    }

    private void pressImport() {
        DiscUploads u = DiscUploads.client();
        Loaded l = current();
        if (fixture != null || u == null || l == null || l.bytes() == null || importBlock() != null) return;
        var begin = u.start(pos, l.bytes());
        if (begin != null) send(begin);
    }

    /** 能导出：主手是带组件的母带唱片、没有导出在进行。 */
    private boolean canExport() {
        DiscDownloads d = DiscDownloads.client();
        return held() != null && (d == null || d.progress() < 0);
    }

    private float exportProgress() {
        DiscDownloads d = DiscDownloads.client();
        return d == null ? -1f : d.progress();
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (layout != null && button == 0) {
            int row = layout.rowAt(mx, my);
            if (row >= 0 && scroll + row < files.size()) {
                select(scroll + row);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (layout != null && layout.get("list").contains(mx, my)) {
            scroll = Math.max(0, Math.min(Math.max(0, files.size() - layout.rows()), scroll - (int) Math.signum(sy)));
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public void tick() {
        if (layout == null || minecraft == null || minecraft.player == null || minecraft.level == null) {
            onClose();
            return;
        }
        if (fixture == null && (!(minecraft.level.getBlockState(pos).getBlock() instanceof DiscBurnerBlock)
                || minecraft.player.position().distanceToSqr(pos.getCenter()) > DiscService.RANGE * DiscService.RANGE)) {
            onClose();
            return;
        }
        rescanAfterExport();
        refresh();
    }

    private void refresh() {
        boolean disc = held() != null;
        export.active = canExport();
        export.setLabel(disc ? exportProgress() >= 0 ? tr("export_busy") : tr("export_hint")
                : tr(heldStack().is(ModRegistry.MASTER_DISC.get()) ? "disc_invalid" : "disc_none"));
        for (PanelKey k : swatches) k.active = disc;
        Component block = importBlock();
        importKey.active = block == null;   // 截图夹具里也照常显示（pressImport 在夹具下什么都不发）
        importKey.setLabel(block == null ? tr("import_hint") : block);
    }

    // ───────────── 绘制 ─────────────

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderBackground(g, mouseX, mouseY, pt);
        if (layout == null) return;
        PanelView.drawPanel(g, panel, layout.panelX(), layout.panelY(), 1);
        g.drawCenteredString(font, title, width / 2, layout.titleY(), 0xE8C66A);
        drawStatus(g);
        drawList(g);
        drawDisc(g);
        drawSelection(g);
        // 进度：导出或导入（同时只会有一个在进行）
        float p = uploading() ? uploadProgress() : exportProgress();
        Rect prog = layout.get("progress");
        int lit = DiscBurnerLayout.litLeds(p);
        for (int k = 0; k < lit; k++) PanelView.lamp(g, new Rect(prog.x() + 2 + 9 * k, prog.y() + 3, 6, 6), true, LED_ON);
        PanelView.drawSevenSegSmall(g, layout.get("percent"), 3, p >= 0 ? Math.round(p * 100) : -1, SEG_ON, SEG_OFF);
        for (Renderable r : renderables) r.render(g, mouseX, mouseY, pt);
    }

    private void drawStatus(GuiGraphics g) {
        float pe = exportProgress();
        DiscDownloads.Result last = DiscDownloads.last();
        DiscUploads u = DiscUploads.client();
        DiscUploads.Result lastImport = u == null || fixture != null ? null : u.lastResult();
        Component status;
        int ink = LCD_INK;
        if (uploading()) status = tr("importing_bg", Math.round(uploadProgress() * 100));
        else if (pe >= 0) status = tr("exporting", Math.round(pe * 100));
        else if (lastImport != null && lastImport.ok()) {
            String name = SongService.sanitize(lastImport.arg(), 48);
            status = tr("import_done", name.isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled") : name);
        }
        else if (lastImport != null) {
            status = tr("import_failed", Component.translatable(lastImport.key(), SongService.sanitize(lastImport.arg(), 48)));
            ink = RED;
        } else if (last != null && last.file() != null) status = tr("saved", last.file().getFileName().toString());
        else if (last != null) {
            status = tr("failed", Component.translatable(last.error(), last.errorArg()));
            ink = RED;
        } else if (held() != null) status = tr("ready");
        else {
            Component block = importBlock();
            status = block == null ? tr("import_ready") : block;
            if (block != null) ink = LCD_DIM;
        }
        lcd(g, layout.get("status"), status.getString(), ink, 3);
    }

    /** 文件列表：每行文件名 + 大小（KB），过大的标红；选中的那行底色亮一点。 */
    private void drawList(GuiGraphics g) {
        Rect list = layout.get("list");
        if (files.isEmpty()) {
            List<net.minecraft.util.FormattedCharSequence> lines = font.split(tr("no_files"), list.w() - 6);
            for (int i = 0; i < Math.min(lines.size(), layout.rows()); i++) {
                g.drawString(font, lines.get(i), list.x() + 3, layout.listTop() + 1 + i * DiscBurnerLayout.ROW_H, LCD_DIM, false);
            }
            return;
        }
        for (int r = 0; r < layout.rows() && scroll + r < files.size(); r++) {
            RiffSongLibrary.Entry e = files.get(scroll + r);
            int y = layout.listTop() + r * DiscBurnerLayout.ROW_H;
            if (scroll + r == selected) g.fill(list.x() + 1, y, list.right() - 1, y + DiscBurnerLayout.ROW_H, SELECTED);
            String size = (e.size() + 1023) / 1024 + "K";
            int sw = font.width(size);
            int ink = e.tooLarge() ? RED : scroll + r == selected ? 0xC8FFD0 : LCD_INK;
            // 文件名是玩家放进来的，可能带 § 之类：先去掉再画
            String name = e.fileName().endsWith(DiscDownloads.EXT) ? e.fileName().substring(0, e.fileName().length() - DiscDownloads.EXT.length())
                    : e.fileName();
            g.drawString(font, fit(SongService.sanitize(name, 96), list.w() - sw - 10), list.x() + 3, y + 1, ink, false);
            g.drawString(font, size, list.right() - sw - 3, y + 1, ink, false);
        }
        if (files.size() > layout.rows()) {          // 滚动条
            int h = list.h() - 4, bar = Math.max(4, h * layout.rows() / files.size());
            int top = list.y() + 2 + (h - bar) * scroll / Math.max(1, files.size() - layout.rows());
            g.fill(list.right() - 2, top, list.right() - 1, top + bar, 0xFF000000 | LCD_DIM);
        }
    }

    /** 主手唱片窗：标签色小方块 + 歌名；色块填染料色，当前标签色描白边。 */
    private void drawDisc(GuiGraphics g) {
        MasterDisc disc = held();
        Rect w = layout.get("disc");
        if (disc != null) {
            g.fill(w.x() + 3, w.y() + 3, w.x() + 9, w.y() + 9, 0xFF000000 | disc.labelRgb());
            String name = disc.name().isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled").getString() : disc.name();
            lcd(g, w, name, LCD_INK, 12);
        } else {
            lcd(g, w, tr(heldStack().is(ModRegistry.MASTER_DISC.get()) ? "disc_invalid" : "disc_none").getString(), LCD_DIM, 3);
        }
        for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) {
            Rect r = layout.get("swatch" + i);
            DyeColor dye = DyeColor.byId(i);
            g.fill(r.x() + 1, r.y() + 1, r.right() - 1, r.bottom() - 1, 0xFF000000 | LabelColors.rgb(dye));
            if (disc != null && disc.labelColor() == dye) g.renderOutline(r.x() - 1, r.y() - 1, r.w() + 2, r.h() + 2, 0xFFFFFFFF);
        }
    }

    /** 选中文件的信息（歌名、BPM · 小节 · 轨数）和问题列表（琥珀色）。 */
    private void drawSelection(GuiGraphics g) {
        Rect info = layout.get("info"), pr = layout.get("problems");
        if (selected < 0) {
            g.drawString(font, fit(tr("import_pick").getString(), info.w() - 6), info.x() + 3, info.y() + 2, DIM, false);
            return;
        }
        Loaded l = current();
        if (l == null) {
            g.drawString(font, tr("reading"), info.x() + 3, info.y() + 2, DIM, false);
            return;
        }
        var ins = l.inspection();
        if (ins.song() != null) {
            String name = ins.song().name().isEmpty() ? Component.translatable("tooltip.riffcraft.master_disc.untitled").getString() : ins.song().name();
            g.drawString(font, fit(name, info.w() - 6), info.x() + 3, info.y() + 2, WHITE, false);
            LcdScroll.draw(g, font, tr("info", ins.song().bpm(), ins.song().bars(), ins.song().tracks().size()).getString(),
                    info.x() + 3, info.y() + 12, info.w() - 6, DIM);
        } else {
            g.drawString(font, fit(files.get(selected).fileName(), info.w() - 6), info.x() + 3, info.y() + 2, DIM, false);
        }
        int lines = layout.problemLines();
        if (ins.ok()) {
            g.drawString(font, fit(tr("import_ready").getString(), pr.w() - 6), pr.x() + 3, pr.y() + 2, LCD_INK, false);
            return;
        }
        // 原因写不下就换行（不截断）；放不完的合成一行"还有 N 个问题"
        List<net.minecraft.util.FormattedCharSequence> out = new java.util.ArrayList<>();
        int total = ins.problems().size();
        for (int i = 0; i < total; i++) {
            RiffSongFile.Problem p = ins.problems().get(i);
            var wrapped = font.split(Component.translatable(p.langKey(), SongService.sanitize(p.arg(), 48)), pr.w() - 6);
            int room = Math.max(0, lines - (i < total - 1 ? 1 : 0));          // 后面还有问题：留一行
            if (i > 0 && out.size() + wrapped.size() > room) {
                out.add(tr("more_problems", total - i).getVisualOrderText());
                break;
            }
            out.addAll(wrapped.subList(0, Math.min(wrapped.size(), room)));
        }
        for (int i = 0; i < Math.min(lines, out.size()); i++) {
            g.drawString(font, out.get(i), pr.x() + 3, pr.y() + 2 + i * DiscBurnerLayout.LINE_H, AMBER, false);
        }
    }

    private void lcd(GuiGraphics g, Rect w, String text, int rgb, int left) {
        LcdScroll.draw(g, font, text, w.x() + left, w.y() + (w.h() - 8) / 2 + 1, w.w() - left - 3, rgb);
    }

    private String fit(String s, int maxW) {
        if (font.width(s) <= maxW) return s;
        String dots = "…";
        return font.plainSubstrByWidth(s, Math.max(0, maxW - font.width(dots))) + dots;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        renderTransparentBackground(g);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
