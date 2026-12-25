package dev.riffcraft.client;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.audio.AudioEngine;
import dev.riffcraft.audio.ChainConfig;
import dev.riffcraft.audio.io.BluetoothCallMode;
import dev.riffcraft.audio.io.DeviceNames;
import dev.riffcraft.block.AmpHeadBlockEntity;
import dev.riffcraft.block.PedalboardBlockEntity;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.signal.SignalGraph;
import dev.riffcraft.block.PedalBlockEntity;
import java.util.ArrayList;
import java.util.List;
import dev.riffcraft.item.PedalItem;
import dev.riffcraft.item.PedalSettings;
import dev.riffcraft.api.PedalDefinition;
import dev.riffcraft.item.PickItem;
import dev.riffcraft.client.play.PlayRules;
import dev.riffcraft.client.play.ToggleGuard;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** 管理本地玩家的弹奏状态，每 tick 把世界里的效果器板/箱头状态整理成信号链快照。 */
public final class ClientAudio {
    public static final AudioEngine ENGINE = new AudioEngine();
    static {
        ENGINE.setWasapiExclusive(ClientConfig.WASAPI_EXCLUSIVE::get);
        // WASAPI 渲染不在 Minecraft 自己的输出设备上独占（否则游戏声音会被挤掉）
        ENGINE.setMinecraftOutputDevice(() -> net.minecraft.client.Minecraft.getInstance().options.soundDevice().get());
        // 默认播放设备挪到吉他独占的设备上时 Minecraft 的声音会启动失败且不再自己重试：引擎改成共享后替它重启一次
        ENGINE.setMinecraftSound(new AudioEngine.MinecraftSound() {
            @Override public boolean loaded() {
                var sm = (dev.riffcraft.mixin.SoundManagerAccessor) Minecraft.getInstance().getSoundManager();
                return ((dev.riffcraft.mixin.SoundEngineAccessor) sm.riffcraft$soundEngine()).riffcraft$loaded();
            }
            @Override public void reload() { Minecraft.getInstance().getSoundManager().reload(); }
            @Override public void onClientThread(Runnable r) { Minecraft.getInstance().execute(r); }
        });
    }
    private static boolean playing;
    private static ChainConfig lastConfig = ChainConfig.DRY;
    private static net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> playDimension;
    private static float smoothedLevel;

    private ClientAudio() {}

    public static boolean isPlaying() { return playing; }

    /** 引擎给出的状态/警告：以 gui.riffcraft. 开头的是翻译键，其他原样显示。 */
    public static Component text(String s) {
        if (!s.startsWith("gui.riffcraft.")) return Component.literal(s);
        String[] parts = s.split("\\|");
        Object[] args = new Object[parts.length - 1];
        for (int i = 1; i < parts.length; i++) {
            args[i - 1] = "default".equals(parts[i]) ? Component.translatable("gui.riffcraft.default_device") : parts[i];
        }
        return Component.translatable(parts[0], args);
    }

    public static final ToggleGuard GUARD = new ToggleGuard();

    public static void toggle() {
        Player p = Minecraft.getInstance().player;
        if (p == null) return;
        if (Minecraft.getInstance().screen instanceof dev.riffcraft.client.screen.MicConsentScreen) return;   // 正在问要不要启用音频输入
        if (!GUARD.accept(p.tickCount)) return;   // 按住右键的重复触发
        if (playing) {
            stop();
            p.displayClientMessage(Component.translatable("message.riffcraft.stop"), true);
            return;
        }
        PlayRules.Verdict v = verdict(p);
        if (v != PlayRules.Verdict.OK) {
            p.displayClientMessage(Component.translatable(switch (v) {
                case NEED_PICK_IN_MAIN_HAND -> "message.riffcraft.need_pick";
                case GUITAR_MUST_BE_OFFHAND -> "message.riffcraft.guitar_offhand";
                case NEED_STRINGS -> "message.riffcraft.need_strings";
                default -> "message.riffcraft.no_guitar";
            }), true);
            return;
        }
        // 第一次：先说明会读取声卡 / 麦克风，点了"启用"才开始
        dev.riffcraft.client.screen.MicConsentScreen.require(null, ClientAudio::beginPlaying);
    }

    private static void beginPlaying() {
        Player p = Minecraft.getInstance().player;
        if (p == null || playing || verdict(p) != PlayRules.Verdict.OK) return;   // 说明界面开着的时候手上的东西可能变了
        boolean warm = ENGINE.devicesKept();
        startEngine();
        playing = true;
        if (!warm) p.displayClientMessage(Component.translatable("message.riffcraft.opening"), true);   // 设备要现开：先告诉玩家在做什么
        GUARD.startSession();
        playDimension = p.level().dimension();
        announced = false;   // 等引擎真正打开设备后，再提示实际用的是哪个输入
    }

    private static boolean announced;
    private static String btWarned = "";

    /** 引擎正在用的输入/输出会让蓝牙耳机进通话模式。实际设备名为空（系统默认、后端没报名字）时才看设定里的名字。 */
    public static boolean usingBluetoothHandsFree() {
        String in = ENGINE.actualInput(), out = ENGINE.actualOutput();
        return BluetoothCallMode.active(in == null || in.isEmpty() ? ClientConfig.INPUT_DEVICE.get() : in,
                out == null || out.isEmpty() ? ClientConfig.OUTPUT_DEVICE.get() : out);
    }

    /** 蓝牙通话模式的完整建议（按平台：Windows 改用 Stereo 那一项或有线；macOS 换一个输入）。 */
    public static String bluetoothAdviceKey() {
        return BluetoothCallMode.MAC ? "gui.riffcraft.bt_handsfree.mac" : "gui.riffcraft.bt_handsfree";
    }

    private static PlayRules.Verdict verdict(Player p) {
        return PlayRules.check(p.getMainHandItem().getItem() instanceof PickItem,
                p.getMainHandItem().getItem() instanceof GuitarItem,
                p.getOffhandItem().getItem() instanceof GuitarItem,
                GuitarItem.strung(p.getOffhandItem()));
    }

    /** 本地玩家当前输入电平（0～1，供拨弦动画用；平滑过，静音时回落）。 */
    public static float localLevel() {
        return playing ? smoothedLevel : 0f;
    }

    /** 打开声卡开始采集。没同意过读取声卡 / 麦克风时什么都不做（要问的地方先走 MicConsentScreen.require）。 */
    public static void startEngine() {
        if (!ClientConfig.MIC_CONSENT.get()) return;
        ENGINE.start(ClientConfig.INPUT_DEVICE.get(), ClientConfig.OUTPUT_DEVICE.get(), ClientConfig.BACKEND.get(), ClientConfig.INPUT_CHANNEL.get(), ClientConfig.BUFFER_FRAMES.get(),
                ClientConfig.INPUT_GAIN.get(), ClientConfig.OUTPUT_VOLUME.get(), ClientConfig.GATE_THRESHOLD_DB.get());
    }

    /** 进世界 / 关掉 K 菜单时调用：在后台把设备打开并暂存，右键开始演奏时不用再开设备（不会卡画面）。没同意过读取声卡就不预热。 */
    public static void prewarm() {
        if (!ClientConfig.MIC_CONSENT.get()) return;
        if (playing || ENGINE.isRunning()) return;
        ENGINE.prewarm(ClientConfig.INPUT_DEVICE.get(), ClientConfig.OUTPUT_DEVICE.get(), ClientConfig.BACKEND.get(), ClientConfig.INPUT_CHANNEL.get(), ClientConfig.BUFFER_FRAMES.get(),
                ClientConfig.INPUT_GAIN.get(), ClientConfig.OUTPUT_VOLUME.get(), ClientConfig.GATE_THRESHOLD_DB.get());
    }

    /** 退出世界：停止并关闭暂存的设备。 */
    public static void shutdown() {
        stop();
        ENGINE.shutdown();
    }

    /** 当前信号链里是否有开着的延迟/混响（它们本身就会带来"回声感"）。 */
    public static boolean timeBasedEffectsActive() {
        ChainConfig c = lastConfig;
        for (int i = 0; i < c.pedalTypes().length; i++) {
            PedalDefinition t = c.pedalTypes()[i];
            if (t != null && t.timeBased() && c.pedalOn()[i]) return true;
        }
        return false;
    }

    public static void stop() {
        playing = false;
        smoothedLevel = 0f;
        lastConfig = ChainConfig.DRY;
        ENGINE.setConfig(ChainConfig.DRY);   // 之后"测试输入"用干净信号，不会沿用上次的延迟/混响
        ENGINE.stop();
    }

    private static int errorShownTicks;
    private static boolean crashNoticeShown;

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player != null && !crashNoticeShown && ENGINE.wasapiCrashNotice()) {   // 上次在 WASAPI 里崩溃：本次游戏只提醒一次
            crashNoticeShown = true;
            player.displayClientMessage(Component.translatable("message.riffcraft.wasapi_crash").withStyle(ChatFormatting.YELLOW), false);
        }
        var unstable = player != null ? ENGINE.takeWasapiUnstableNotice() : null;
        if (unstable != null)   // 看门狗：某设备独占一直爆音，重开成功后按实际结果提示（共享低延迟 / 共享 / OpenAL；K 菜单"重试 WASAPI"解除）
            player.displayClientMessage(Component.translatable(unstable.messageKey(), unstable.device()).withStyle(ChatFormatting.YELLOW), false);
        if (player != null && GUIDE.shouldHint(player.getOffhandItem().getItem() instanceof GuitarItem, ClientConfig.wizardDone()))
            player.displayClientMessage(Component.translatable("riffcraft.guide.press_k", KeyHints.audioSettings()), true);   // 新手：提示按 K 做首次设置
        if (!playing) return;
        if (player == null || mc.level == null) { stop(); return; }
        // 暂停菜单（ESC）或打开了其他游戏界面：停止演奏。RiffCraft 自己的界面（调旋钮、声卡设置）里继续发声，方便边弹边调
        if (mc.isPaused() || (mc.screen != null && !mc.screen.getClass().getName().startsWith("dev.riffcraft."))) {
            stop();
            player.displayClientMessage(Component.translatable("message.riffcraft.stop"), true);
            return;
        }

        PlayRules.Verdict v = verdict(player);
        if (PlayRules.mustStop(playing, v, player.isDeadOrDying(), player.level().dimension() != playDimension)) {
            stop();
            player.displayClientMessage(Component.translatable("message.riffcraft.stop"), true);
            return;
        }
        ItemStack guitar = player.getOffhandItem();
        // 电平：快速上升、缓慢回落，让拨弦动画不抖
        float peak = Math.min(1f, ENGINE.inputPeak());
        smoothedLevel = peak > smoothedLevel ? peak : smoothedLevel * 0.8f;

        if (!ENGINE.isRunning()) {
            if (errorShownTicks++ % 100 == 0) {
                player.displayClientMessage(Component.translatable("message.riffcraft.audio_error", text(ENGINE.status()), KeyHints.audioSettings())
                        .withStyle(ChatFormatting.RED), false);
            }
            stop();
            return;
        }
        errorShownTicks = 0;
        if (!announced && "OK".equals(ENGINE.status())) {
            announced = true;
            String in = ENGINE.actualInput();
            Component dev = in.isEmpty() ? Component.translatable("gui.riffcraft.default_device") : Component.literal(DeviceNames.display(in));
            String w = ENGINE.warning();
            player.displayClientMessage(w.startsWith("gui.riffcraft.input_fallback") ? text(w).copy().withStyle(ChatFormatting.YELLOW)
                    : Component.translatable("message.riffcraft.start", dev), true);
            // 蓝牙耳机通话模式：在聊天栏提醒一次（同一组设备本次游戏只提醒一次）
            String pair = in + "|" + ENGINE.actualOutput();
            BluetoothCallMode.clearCache();   // 刚打开设备：重新查（默认设备可能变了）
            if (usingBluetoothHandsFree() && !pair.equals(btWarned)) {
                btWarned = pair;
                player.displayClientMessage(Component.translatable(bluetoothAdviceKey()).withStyle(ChatFormatting.YELLOW), false);
            }
        }
        // 拾音器换声与琴箱对所有路径都套上，包括"木吉他没接线 → 出干声"（那就是木吉他的原声，理应有琴箱）
        lastConfig = build(mc, player, guitar).withPickups(
                dev.riffcraft.audio.dsp.PickupVoice.byId(dev.riffcraft.ClientConfig.REAL_PICKUP.get()), pickupOf(guitar))
                .withBody(bodyOf(guitar))
                // 游戏音量只影响自己听到的：单独传，不混进信号链增益，否则主音量为 0 时录音和别人听到的也会变成静音
                .withListenVolume(mc.options.getSoundSourceVolume(SoundSource.MASTER) * mc.options.getSoundSourceVolume(SoundSource.RECORDS));
        ENGINE.setConfig(lastConfig);
        reportMilestones(lastConfig);
    }

    /** 本世界的客户端里程碑状态；退出世界时清空。 */
    private static final dev.riffcraft.guide.ClientGuideState GUIDE = new dev.riffcraft.guide.ClientGuideState();

    public static void onWorldLeave() { GUIDE.resetWorld(); }

    /** 用已解析的信号链上报：接上音箱且在出声 = amp_connected；链里有效果器 = pedal_in_chain。服务端没有这个频道（旧服）就不发。 */
    private static void reportMilestones(ChainConfig c) {
        if (!c.hasAmp() || localLevel() <= 0f) return;
        sendMilestone(dev.riffcraft.guide.Milestones.AMP_CONNECTED);
        for (PedalDefinition t : c.pedalTypes()) {
            if (t != null) { sendMilestone(dev.riffcraft.guide.Milestones.PEDAL_IN_CHAIN); break; }
        }
    }

    private static void sendMilestone(String id) {
        var net = dev.riffcraft.platform.Platform.get().network();
        if (!net.serverAccepts(dev.riffcraft.net.ModNetwork.Milestone.TYPE)) return;   // 先问再记：旧服上不占用名额
        if (GUIDE.shouldReport(id)) net.sendToServer(new dev.riffcraft.net.ModNetwork.Milestone(id));
    }

    private static int signalHintTicks;

    /** 手上那把琴的琴桥拾音器类型：目录型号按目录；旧版吉他按电/木。 */
    static dev.riffcraft.audio.dsp.PickupVoice pickupOf(ItemStack guitar) {
        if (!(guitar.getItem() instanceof GuitarItem g)) return null;
        if (g.entry() != null) return dev.riffcraft.audio.dsp.PickupVoice.byId(g.entry().pickup());
        return g.isAcoustic() ? dev.riffcraft.audio.dsp.PickupVoice.PIEZO : dev.riffcraft.audio.dsp.PickupVoice.SINGLE;
    }

    /** 手上那把琴的琴箱型：电吉他 null；木吉他按目录 body，旧版木吉他（无条目）按 D 型。映射见 {@link dev.riffcraft.audio.dsp.AcousticBody.Type#forGuitar}。 */
    static dev.riffcraft.audio.dsp.AcousticBody.Type bodyOf(ItemStack guitar) {
        if (!(guitar.getItem() instanceof GuitarItem g)) return null;
        return dev.riffcraft.audio.dsp.AcousticBody.Type.forGuitar(g.isAcoustic(), g.entry() == null ? null : g.entry().body());
    }

    /** 按实际接线（SignalGraph）生成信号链；断线时按原因提示：电吉他静音、木吉他出干声。 */
    private static ChainConfig build(Minecraft mc, Player player, ItemStack guitar) {
        SignalGraph.Result r = SignalScan.scan(player, guitar);
        if (r instanceof SignalGraph.Broken b) {
            if (signalHintTicks++ % 40 == 0) {
                player.displayClientMessage(SignalScan.describe(player.level(), b).copy().withStyle(ChatFormatting.YELLOW), true);
            }
            boolean acoustic = guitar.getItem() instanceof GuitarItem g && g.isAcoustic();
            float g = acoustic ? 1f : 0f;   // 木吉他没接线也能听到原声；电吉他没接音箱就没声音
            return new ChainConfig(new PedalDefinition[0], new boolean[0], new float[0][], false, new float[6], 0, g, g);
        }
        signalHintTicks = 0;
        SignalGraph.Ok ok = (SignalGraph.Ok) r;

        // 按路径展开效果器：地上的效果器一台，效果器板按槽位顺序
        List<ItemStack> pedals = new ArrayList<>();
        for (SignalGraph.Node n : ok.path()) {
            var be = mc.level.getBlockEntity(BlockPos.of(n.id()));
            if (be instanceof dev.riffcraft.api.PedalHost host) pedals.addAll(host.chainPedals());   // 地上的效果器、效果器板、附属模组的设备
        }
        int n = pedals.size();
        PedalDefinition[] types = new PedalDefinition[n];
        boolean[] on = new boolean[n];
        float[][] params = new float[n][];
        for (int i = 0; i < n; i++) {
            ItemStack s = pedals.get(i);
            if (s.getItem() instanceof PedalItem pi) {
                PedalSettings ps = PedalItem.settings(s);
                types[i] = pi.type();
                on[i] = ps.on();
                float[] k = new float[pi.type().knobCount()];
                for (int j = 0; j < k.length; j++) k[j] = ps.knob(j, pi.type().defaultValue(j));
                params[i] = k;
            }
        }

        // 链终点：录音台（声音从录音台出来）或箱头；吉他直连录音台是干声
        BlockPos ampPos = ok.amp().map(an -> BlockPos.of(an.id())).orElse(null);
        AmpHeadBlockEntity amp = null;
        if (ampPos != null) {
            if (!(mc.level.getBlockEntity(ampPos) instanceof AmpHeadBlockEntity a)) {
                // 箱头所在区块没加载：沿用原来的兜底
                return new ChainConfig(types, on, params, false, new float[6], 0, 1f, 1f);
            }
            amp = a;
        }
        ChainEnd end = ChainEnd.of(ok, amp == null ? 0 : amp.effectiveCabinets());
        // 声音从终点位置发出：按距离衰减，按左右方向声像（箱头单独出声时声源在箱体中部）
        Vec3 src = Vec3.atCenterOf(end.soundAt());
        if (end.desk().isEmpty()) src = src.subtract(0, end.cabinets() * 0.5, 0);
        Vec3 d = src.subtract(player.getEyePosition());
        double dist = d.length();
        float att = (float) (1.0 / (1.0 + Math.max(0, dist - 1.5) * 0.25));
        double yaw = Math.toRadians(player.getYRot());
        double rx = -Math.cos(yaw), rz = -Math.sin(yaw);
        float pan = dist < 1e-3 ? 0f : (float) ((d.x * rx + d.z * rz) / dist);
        float gl = (float) Math.sqrt((1 - pan) / 2 * 2) * att;
        float gr = (float) Math.sqrt((1 + pan) / 2 * 2) * att;
        if (!end.ampSim()) return new ChainConfig(types, on, params, false, new float[6], 0, 1f, 1f);   // 干声：没有箱头，增益为 1
        return new ChainConfig(types, on, params, true, amp.params(), end.cabinets(), gl, gr, amp.model());
    }

    private static boolean inRange(Player p, BlockPos pos, double r) {
        return p.distanceToSqr(Vec3.atCenterOf(pos)) <= r * r;
    }
}
