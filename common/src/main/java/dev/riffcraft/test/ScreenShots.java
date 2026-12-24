package dev.riffcraft.test;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.client.screen.DiscBurnerScreen;
import dev.riffcraft.client.screen.InputStatus;
import dev.riffcraft.client.screen.RecordingDeskScreen;
import dev.riffcraft.client.screen.SetupWizardScreen;
import dev.riffcraft.guide.SetupWizard;
import dev.riffcraft.guide.SetupWizard.Page;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.disc.DiscPayloads;
import dev.riffcraft.jam.disc.MasterDisc;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.record.ArmClient;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 界面截图冒烟（{@code -Driffcraft.test.shots=true}，配合 sender / loopback 角色；tools/ui_shots_run.sh 起服务器 + 一个客户端跑）。
 * 只有 {@link TestConfig#ACTIVE} 且 {@link TestConfig#shotsSmoke()} 时才会被加载和调用，平时完全不动。
 * <p>按 {@link #plan()} 逐张：设 GUI 缩放 → 打开界面（录音台的夹具状态每 tick 直接放进 {@link DeskStates#CLIENT}；
 * 输入状态、抽屉、电平表用 {@link RecordingDeskScreen.Fixture}；刻录机用夹具 BurnerState 和 riffcraft-test/ 里的两个 .riffsong）
 * → 等几 tick 画稳 → 截到游戏目录的 screenshots/ui-&lt;名字&gt;-gui&lt;k&gt;.png。每 tick 清掉原版的提示框（toast）；全部拍完打 {@code [rc-test] shots ok N} 并退出。
 * 不碰真实的音频引擎，也不发任何命令给服务器（夹具录音台在 1000 格外，回放不会去下载它的音轨）。
 */
public final class ScreenShots {
    private ScreenShots() {}

    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");

    /** 一张截图：名字、GUI 缩放、打开哪个界面。 */
    public record Shot(String name, int guiScale, Supplier<Screen> screen) {}

    /** 进世界后先等这么久（区块、皮肤、时钟同步）。 */
    static final int WARMUP_TICKS = 60;
    /** 打开界面后等这么久再截（抽屉动画、布局、字体都稳定）。 */
    static final int SETTLE_TICKS = 12;
    /** 拍完最后一张后等写盘。 */
    static final int FLUSH_TICKS = 40;
    static final int TIMEOUT_TICKS = 20 * 120;

    private static int ticks, index = -1, shotTick, taken, doneTick = -1;
    private static boolean failed;
    private static BlockPos deskPos, burnerPos;
    private static UUID me;
    private static long t0;
    private static Path songsDir;

    static final String[] DESK = {"desk-idle", "desk-recording", "desk-recording-other", "desk-no-input", "desk-drawer", "desk-connect-first", "desk-armed", "desk-move", "desk-empty", "hud-armed"};
    static final String[] PLAYER = {"player-panel"};
    static final String[] BURNER = {"burner-export", "burner-import-problems", "burner-uploading"};
    static final String[] WIZARD = {"wizard-consent", "wizard-input", "wizard-signal", "wizard-signal-silent", "wizard-listen", "wizard-latency", "wizard-done", "wizard-disconnected"};

    /** 设备面板：效果器（开 / 关 / 调音表）、三台箱头、两台一体音箱、大小两块效果器板。 */
    static final String[] GEAR = {"pedal-on", "pedal-off", "pedal-tuner", "amp-head-brit", "amp-head-recto", "amp-head-rockvault", "amp-combo-twin",
            "amp-combo-ac", "board-small", "board-large"};

    /** 32 个界面 × GUI 缩放 2、3 = 64 张。 */
    public static List<Shot> plan() {
        List<Shot> out = new ArrayList<>();
        for (int k : new int[]{2, 3}) {
            for (String n : DESK) out.add(new Shot(n, k, () -> deskScreen(n)));
            for (String n : PLAYER) out.add(new Shot(n, k, () -> playerScreen()));
            for (String n : BURNER) out.add(new Shot(n, k, () -> burnerScreen(n)));
            for (String n : GEAR) out.add(new Shot(n, k, () -> gearScreen(n)));
            for (String n : WIZARD) out.add(new Shot(n, k, () -> n.equals("wizard-consent")
                    ? new dev.riffcraft.client.screen.MicConsentScreen(null, () -> { }, () -> { }) : wizardScreen(n)));
        }
        return out;
    }

    /** 设置向导夹具：翻到对应页；"弹几下"页一张已检测到信号，一张是 10 秒没信号出提示；"听一听"页显示回声说明。 */
    static SetupWizardScreen wizardScreen(String name) {
        SetupWizard w = new SetupWizard();
        Page page = switch (name) {
            case "wizard-signal", "wizard-signal-silent" -> Page.SIGNAL;
            case "wizard-listen" -> Page.LISTEN;
            case "wizard-latency" -> Page.LATENCY;
            case "wizard-done" -> Page.DONE;
            default -> Page.INPUT;
        };
        while (w.page() != page) w.next();
        float peak = 0.25f;
        long now = 0;
        switch (name) {
            case "wizard-signal" -> {
                w.onLevel(0.4f, 0.01f, 0);
                w.onLevel(0.4f, 0.01f, 600);
                peak = 0.4f;
            }
            case "wizard-signal-silent" -> {
                w.showSilentHelp(0);   // 进页时刻 0，"现在" 10 秒后
                now = 10_000;
                peak = 0;
            }
            case "wizard-listen" -> w.answerEcho(true);
            default -> { }
        }
        String status = name.equals("wizard-disconnected") ? "gui.riffcraft.device_disconnected" : "OK";   // 拔掉声卡：步骤行变红色提示
        if (name.equals("wizard-disconnected")) peak = 0;
        return new SetupWizardScreen(null, new SetupWizardScreen.Fixture(w, peak, 11.3, now, status));
    }

    private static Screen deskScreen(String name) {
        int tracks = trackCount(name);
        InputStatus in = name.equals("desk-no-input") ? InputStatus.DISCONNECTED : InputStatus.CONNECTED;
        if (name.equals("hud-armed")) return new HudBackdrop();
        boolean linked = !name.equals("desk-connect-first");   // 其余截图都当作已接入
        return new RecordingDeskScreen(deskPos, new RecordingDeskScreen.Fixture(in, name.equals("desk-drawer"), ShotFixtures.meters(tracks), linked,
                name.equals("desk-move") ? 1 : -1));   // desk-move：选中第二条音轨，底栏出现站位键
    }

    /** hud-armed 的背景：什么都不画，让世界和左下角的 HUD 点露出来。 */
    private static final class HudBackdrop extends Screen {
        HudBackdrop() { super(net.minecraft.network.chat.Component.empty()); }

        @Override public void renderBackground(net.minecraft.client.gui.GuiGraphics g, int mx, int my, float pt) { }
    }

    /** 唱机面板：放着一张 3 轨的唱片，选中第二条（站位键和"恢复原样"出现）。 */
    private static Screen playerScreen() {
        var song = ShotFixtures.deskSong(me, "Midnight Loop", 3, false);
        var st = new SongPayloads.SongState(deskPos, song, null, RecPhase.IDLE, -1, dev.riffcraft.jam.song.SongLimits.DEFAULTS,
                dev.riffcraft.api.SongSource.PLAYER, 0);
        return new dev.riffcraft.client.screen.RecordPlayerScreen(deskPos, new dev.riffcraft.client.screen.RecordPlayerScreen.Fixture(st, 1));
    }

    /** 设备面板夹具：效果器拿在主手上；音箱、效果器板只在客户端世界里放一块（头顶 6 格），不发给服务器。 */
    private static Screen gearScreen(String name) {
        Minecraft mc = Minecraft.getInstance();
        var inv = mc.player.getInventory();
        BlockPos at = burnerPos.above(6);
        if (name.startsWith("pedal")) {
            ItemStack st = pedal(name.equals("pedal-tuner") ? "pedal_truenote_tu" : "pedal_halo_rv", !name.equals("pedal-off"));
            inv.setItem(inv.selected, st);
            return new dev.riffcraft.client.screen.PedalScreen(net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        if (name.startsWith("amp")) {
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(dev.riffcraft.RiffCraft.id(name.replace('-', '_')));
            mc.level.setBlock(at, block.defaultBlockState(), 0);
            return new dev.riffcraft.client.screen.AmpScreen(at);
        }
        mc.level.setBlock(at, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 0);
        boolean large = name.equals("board-large");
        var menu = new dev.riffcraft.menu.PedalboardMenu(0, inv, at, large ? dev.riffcraft.signal.BoardSize.LARGE.slotCount() : dev.riffcraft.signal.BoardSize.SMALL.slotCount());
        String[] ids = {"pedal_truenote_tu", "pedal_halo_rv"};
        for (int i = 0; i < menu.boardSlots() - 1; i++) menu.getSlot(i).set(pedal(ids[Math.min(i, 1)], i % 3 != 2));
        return new dev.riffcraft.client.screen.PedalboardScreen(menu, inv, (large ? ModRegistry.PEDALBOARD_LARGE : ModRegistry.PEDALBOARD_SMALL).get().getName());
    }

    private static ItemStack pedal(String id, boolean on) {
        ItemStack st = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(dev.riffcraft.RiffCraft.id(id)));
        st.set(ModRegistry.PEDAL_SETTINGS.get(), dev.riffcraft.item.PedalItem.settings(st).withOn(on));
        return st;
    }

    private static Screen burnerScreen(String name) {
        DiscPayloads.BurnerState st = new DiscPayloads.BurnerState(burnerPos, true, 0, 9, 8, 60, 4194304);
        int select = name.equals("burner-import-problems") ? 1 : 0;
        float upload = name.equals("burner-uploading") ? 0.45f : -1f;
        return new DiscBurnerScreen(burnerPos, new DiscBurnerScreen.Fixture(st, songsDir, select, upload));
    }

    static int trackCount(String name) {
        return switch (name) {
            case "desk-recording", "desk-recording-other" -> 5;
            case "desk-no-input" -> 2;
            case "desk-empty" -> 0;
            case "desk-move" -> 7;   // 两页：翻页数字也在底栏，看站位键有没有压到它
            default -> 3;
        };
    }

    /** 录音台夹具状态（按这张截图开始时的服务器时刻算阶段起点）。 */
    private static SongState deskState(String name) {
        int n = trackCount(name);
        Song s = ShotFixtures.deskSong(me, name.equals("desk-no-input") ? "" : "Midnight Loop", n, true);
        return switch (name) {
            case "desk-idle" -> ShotFixtures.state(deskPos, s.withStartedAt(t0 - 1500), null, RecPhase.IDLE, -1);
            // 自己在录（看到的是"停止录音"键和亮着的 REC）；desk-recording-other 是别人在录
            case "desk-recording" -> ShotFixtures.state(deskPos, s.withStartedAt(t0 - 3000), me, RecPhase.RECORDING, t0 - 3000);
            case "desk-recording-other" -> ShotFixtures.state(deskPos, s.withStartedAt(t0 - 3000), new UUID(0x5107, 1), RecPhase.RECORDING, t0 - 3000);
            default -> ShotFixtures.state(deskPos, s, null, RecPhase.IDLE, -1);
        };
    }

    /** 每个客户端 tick。返回 true = 拍完（或失败），该退出了。 */
    public static boolean tick(Minecraft mc) {
        if (mc.player == null || mc.level == null) return false;
        ticks++;
        if (doneTick >= 0) return ticks - doneTick >= FLUSH_TICKS;
        if (ticks > TIMEOUT_TICKS) return finish(mc, "FAILED timeout at shot " + index);
        if (ticks < WARMUP_TICKS) return false;
        if (index < 0 && !ConsentSmoke.tick(mc)) return false;
        List<Shot> plan = plan();
        if (index < 0) {
            if (!setUp(mc)) return finish(mc, "FAILED fixtures");
            next(mc, plan, 0);
            return false;
        }
        Shot shot = plan.get(index);
        mc.getToasts().clear();      // 只在截图冒烟里：不要原版的"无法验证聊天消息"、社交教程之类的提示挡住画面
        if (shot.name().startsWith("desk") || shot.name().startsWith("hud")) putDeskState(shot.name());
        if (ticks - shotTick < SETTLE_TICKS) return false;
        if (mc.screen == null || mc.screen.getClass() != shot.screen().get().getClass()) {
            failed = true;
            LOG.warn("[rc-test] shot {} gui{}: screen closed early ({})", shot.name(), shot.guiScale(), mc.screen);
        }
        String file = "ui-" + shot.name() + "-gui" + shot.guiScale() + ".png";
        Screenshot.grab(mc.gameDirectory, file, mc.getMainRenderTarget(), msg -> { });
        taken++;
        LOG.info("[rc-test] shot {} (window {}x{}, gui scale {})", file, mc.getWindow().getWidth(), mc.getWindow().getHeight(),
                mc.getWindow().getGuiScale());
        if (index + 1 < plan.size()) {
            next(mc, plan, index + 1);
            return false;
        }
        mc.setScreen(null);
        return finish(mc, failed ? "FAILED some screens closed early" : "ok " + taken);
    }

    /** 录音台状态 + 自己的预留位状态（只有 desk-armed / hud-armed 有预留位，HUD 点才会出现）。 */
    private static void putDeskState(String name) {
        DeskStates.CLIENT.put(deskState(name), DeskClient.nowMs());
        boolean armed = name.equals("desk-armed") || name.equals("hud-armed");
        ArmClient.onArmState(armed ? new SongPayloads.ArmState(deskPos, true, false) : SongPayloads.ArmState.NONE);
    }

    private static void next(Minecraft mc, List<Shot> plan, int i) {
        index = i;
        Shot shot = plan.get(i);
        mc.options.guiScale().set(shot.guiScale());
        mc.resizeDisplay();
        t0 = ClockClient.SYNC.synced() ? ClockClient.SYNC.serverNowMs(System.nanoTime()) : 100_000L;
        mc.setScreen(shot.screen().get());
        if (shot.name().startsWith("desk") || shot.name().startsWith("hud")) putDeskState(shot.name());
        shotTick = ticks;
    }

    /** 夹具：录音台放在 1000 格外（回放不会去下载），刻录机就在脚下；主手一张母带唱片，背包里一张空白唱片（只改客户端）。 */
    private static boolean setUp(Minecraft mc) {
        me = mc.player.getUUID();
        BlockPos here = mc.player.blockPosition();
        deskPos = here.offset(0, 0, 1000);
        burnerPos = here;
        songsDir = mc.gameDirectory.toPath().resolve("riffcraft-shots").resolve("songs");
        try {
            Files.createDirectories(songsDir);
            for (String f : new String[]{ShotFixtures.GOOD, ShotFixtures.NINE}) {
                try (InputStream in = ScreenShots.class.getResourceAsStream(ShotFixtures.RESOURCE_DIR + f)) {
                    if (in == null) throw new IOException("missing " + f);
                    Files.write(songsDir.resolve(f), in.readAllBytes());
                }
            }
        } catch (IOException e) {
            LOG.warn("[rc-test] shots: fixtures", e);
            return false;
        }
        ItemStack disc = new ItemStack(ModRegistry.MASTER_DISC.get());
        disc.set(ModRegistry.MASTER_DISC_DATA.get(), new MasterDisc(new UUID(0xD15C, 1), "Midnight Loop", 96, 4, 3, List.of("Kai", "Mika", "Ren")));
        var inv = mc.player.getInventory();
        inv.setItem(inv.selected, disc);
        inv.setItem(inv.selected == 8 ? 7 : 8, new ItemStack(ModRegistry.BLANK_DISC.get()));
        return true;
    }

    private static boolean finish(Minecraft mc, String result) {
        LOG.info("[rc-test] shots {}", result);
        doneTick = ticks;
        return false;
    }
}
