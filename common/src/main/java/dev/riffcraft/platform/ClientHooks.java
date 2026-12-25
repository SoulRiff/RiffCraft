package dev.riffcraft.platform;

import com.mojang.blaze3d.platform.InputConstants;
import dev.riffcraft.ClientConfig;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.block.PedalBlockEntity;
import dev.riffcraft.block.PedalboardBlockEntity;
import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.CreativeSections;
import dev.riffcraft.client.FootswitchKey;
import dev.riffcraft.client.play.FootswitchTarget;
import dev.riffcraft.client.play.RemoteStates;
import dev.riffcraft.client.render.CableRenderer;
import dev.riffcraft.client.render.GuitarDisplayRenderer;
import dev.riffcraft.client.render.PedalBlockRenderer;
import dev.riffcraft.client.render.PedalboardRenderer;
import dev.riffcraft.client.render.TunerHud;
import dev.riffcraft.client.screen.AudioSettingsScreen;
import dev.riffcraft.client.screen.PedalboardScreen;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.PedalItem;
import dev.riffcraft.item.PickItem;
import dev.riffcraft.item.StringRules;
import dev.riffcraft.jam.client.LiveJam;
import dev.riffcraft.net.ModNetwork;
import dev.riffcraft.net.PlayStateThrottle;
import dev.riffcraft.net.StompRules;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.client.player.Input;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.item.ClampedItemPropertyFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 加载器无关的客户端钩子：各加载器的事件订阅只负责把事件转发到这里
 * （注册类的钩子通过小接口把加载器自己的注册器传进来）。
 */
public final class ClientHooks {
    private ClientHooks() {}

    public static final KeyMapping OPEN_AUDIO_SETTINGS = new KeyMapping("key.riffcraft.audio_settings",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.riffcraft");

    /**
     * 踩钉：只在演奏时生效，平时空格照常跳跃。"仅演奏时生效、允许同键多绑定"需要加载器的按键冲突上下文，
     * 由加载器在注册按键时用 {@link #footswitchActive()} 设置（NeoForge：IKeyConflictContext）。
     * 没有冲突上下文的加载器（Fabric）默认键改为 G，见 {@link FootswitchKey}。
     */
    public static final KeyMapping FOOTSWITCH = new KeyMapping("key.riffcraft.footswitch",
            InputConstants.Type.KEYSYM,
            FootswitchKey.defaultKey(Platform.get().keyConflictContextSupported()),
            "key.categories.riffcraft");

    /** 踩钉键当前是否生效（正在演奏）。 */
    public static boolean footswitchActive() { return ClientAudio.isPlaying(); }

    public static List<KeyMapping> keyMappings() { return List.of(OPEN_AUDIO_SETTINGS, FOOTSWITCH); }

    // ---------------- 加载器传入的注册器

    public interface RendererSink {
        <T extends BlockEntity> void blockEntity(BlockEntityType<? extends T> type, BlockEntityRendererProvider<T> provider);

        <T extends Entity> void entity(EntityType<? extends T> type, EntityRendererProvider<T> provider);
    }

    public interface PropertySink {
        void register(Item item, ResourceLocation name, ClampedItemPropertyFunction fn);
    }

    public interface ScreenSink {
        <M extends AbstractContainerMenu, U extends Screen & MenuAccess<M>> void register(MenuType<? extends M> type, MenuScreens.ScreenConstructor<M, U> ctor);
    }

    // ---------------- 物品

    /** 注册表里所有某类物品（包括附属模组注册的吉他、拨片、效果器），客户端钩子统一按类型挂，不只认本模组的列表。 */
    public static <T extends Item> List<T> allOf(Class<T> type) {
        List<T> out = new ArrayList<>();
        for (var item : BuiltInRegistries.ITEM) if (type.isInstance(item)) out.add(type.cast(item));
        return out;
    }

    public static Item[] guitars() {
        return allOf(GuitarItem.class).toArray(new Item[0]);
    }

    public static Item[] picks() {
        return allOf(PickItem.class).toArray(new Item[0]);
    }

    public static void registerRenderers(RendererSink s) {
        s.blockEntity(ModRegistry.PEDALBOARD_BE.get(), PedalboardRenderer::new);
        s.entity(ModRegistry.CABLE.get(), CableRenderer::new);
        s.blockEntity(ModRegistry.PEDAL_BE.get(), PedalBlockRenderer::new);
        s.blockEntity(ModRegistry.GUITAR_DISPLAY_BE.get(), GuitarDisplayRenderer::new);
        s.blockEntity(ModRegistry.RECORDING_DESK_BE.get(), dev.riffcraft.client.render.RecordingDeskRenderer::new);   // 磁带轴、电平表、闪灯
        s.blockEntity(ModRegistry.RECORD_PLAYER_BE.get(), dev.riffcraft.client.render.RecordPlayerRenderer::new);   // 唱盘、唱片、唱臂
        s.blockEntity(ModRegistry.DISC_BURNER_BE.get(), dev.riffcraft.client.render.DiscBurnerRenderer::new);   // 刻录机唱盘、刻纹头
    }

    // ---------------- 部件模型（BER 画的转盘、唱臂等，models/part/*.json）

    /** 模型重载时列出所有部件模型 id（NeoForge：ModelEvent.RegisterAdditional）。列表为空也没关系。 */
    public static void registerPartModels(java.util.function.Consumer<ResourceLocation> sink) {
        dev.riffcraft.client.render.PartLayout.invalidate();   // 部件位置（riffcraft_parts/*.json）随资源一起重读
        dev.riffcraft.client.render.PartModels.register(sink);
    }

    /** 同上，资源管理器由加载器给（Fabric：PreparableModelLoadingPlugin）。 */
    public static java.util.List<ResourceLocation> partModelIds(net.minecraft.server.packs.resources.ResourceManager rm) {
        dev.riffcraft.client.render.PartLayout.invalidate();
        return dev.riffcraft.client.render.PartModels.ids(rm);
    }

    /** 加载器的部件模型查找（id → 烘焙好的模型，没有时返回 null）。 */
    public static void setPartModelLookup(java.util.function.Function<ResourceLocation, net.minecraft.client.resources.model.BakedModel> fn) {
        dev.riffcraft.client.render.PartModels.setLookup(fn);
    }

    public static void registerScreens(ScreenSink s) {
        s.register(ModRegistry.PEDALBOARD_MENU.get(), PedalboardScreen::new);
    }

    public static void registerItemProperties(PropertySink s) {
        // 吉他：上弦/背带两个开关切换模型（gen_guitars 生成 4 个变体）
        for (var g : guitars()) {
            s.register(g, RiffCraft.id("strung"), (stack, level, entity, seed) ->
                    StringRules.playable(stack.get(ModRegistry.STRINGS.get())) ? 1f : 0f);
            s.register(g, RiffCraft.id("strap"), (stack, level, entity, seed) ->
                    stack.has(ModRegistry.STRAP.get()) ? 1f : 0f);
        }
        for (var pedal : allOf(PedalItem.class)) {
            s.register(pedal, RiffCraft.id("on"), (stack, level, entity, seed) -> {
                var st = PedalItem.settings(stack);
                return st != null && st.on() ? 1f : 0f;
            });
        }
    }

    /** 背带按装上的颜色染色（模型里背带面 tintindex 0，贴图是浅灰编织纹）。 */
    public static int itemColor(ItemStack stack, int tint) {
        if (tint != 0) return -1;
        var c = stack.get(ModRegistry.STRAP.get());
        return c == null ? -1 : 0xFF000000 | c.getTextureDiffuseColor();
    }

    /** 没有专门图标的吉他（附属模组）没上弦时，左上角画一个小标记；自带的吉他看图标里的断弦。返回是否画了。 */
    public static boolean decorate(GuiGraphics gfx, Font font, ItemStack stack, int x, int y) {
        if (GuitarItem.strung(stack) || dev.riffcraft.client.render.ItemIcons.has(stack)) return false;
        gfx.pose().pushPose();
        gfx.pose().translate(0, 0, 200);
        gfx.fill(x + 1, y + 1, x + 6, y + 6, 0xC0202020);
        for (int i = 0; i < 4; i++) gfx.fill(x + 1 + i, y + 1 + i, x + 2 + i, y + 2 + i, 0xFFE05050);   // 斜线：断弦
        gfx.pose().popPose();
        return true;
    }

    public static void renderTunerHud(GuiGraphics g, DeltaTracker dt) {
        TunerHud.render(g, dt);
    }

    public static void renderRecordHud(GuiGraphics g, DeltaTracker dt) {
        dev.riffcraft.client.render.RecordHud.render(g, dt);
    }

    /** 采集设备开着时的小麦克风。 */
    public static void renderMicHud(GuiGraphics g, DeltaTracker dt) {
        dev.riffcraft.client.render.MicHud.render(g);
    }

    /** RiffCraft 自己的界面（设置向导、K 菜单……）会把 HUD 盖住：在界面上面再画一次。 */
    public static void afterScreenRender(Screen screen, GuiGraphics g) {
        if (screen.getClass().getName().startsWith("dev.riffcraft.")) dev.riffcraft.client.render.MicHud.render(g);
    }

    // ---------------- 创造模式标签页分段

    public static void creativeBeforeRender(Screen screen) {
        CreativeSections.beforeRender(screen);
    }

    public static void creativeAfterRender(Screen screen, GuiGraphics g) {
        CreativeSections.afterRender(screen, g);
    }

    // ---------------- 世界渲染

    /** 世界渲染的 AFTER_ENTITIES 阶段（NeoForge RenderLevelStageEvent / Fabric WorldRenderEvents）：画投影乐手。 */
    public static void renderAfterEntities(com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.client.Camera camera,
                                           float partialTick) {
        if (pose == null) pose = new com.mojang.blaze3d.vertex.PoseStack();   // 阶段给的是以镜头为原点的单位矩阵
        dev.riffcraft.client.render.ProjectionRenderer.render(pose, camera, partialTick,
                Minecraft.getInstance().renderBuffers().bufferSource());
    }

    /** 加载器特有的不混合物品渲染类型 → 半透明类型（投影的琴跟着淡）。 */
    public static void projectionTranslucentAlias(net.minecraft.client.renderer.RenderType from,
                                                  net.minecraft.client.renderer.RenderType to) {
        dev.riffcraft.client.render.ProjectionRenderer.translucentAlias(from, to);
    }

    // ---------------- 生命周期

    public static void onClientTick() {
        while (OPEN_AUDIO_SETTINGS.consumeClick()) {
            // 还没做过首次设置：按 K 先进向导（向导里随时可以跳过，进入完整设置）
            if (ClientConfig.wizardDone()) Minecraft.getInstance().setScreen(new AudioSettingsScreen(null));
            else dev.riffcraft.client.screen.SetupWizardScreen.open(null);
        }
        ClientAudio.tick();
        while (FOOTSWITCH.consumeClick()) {
            if (ClientAudio.isPlaying()) stomp();
        }
        RemoteStates.tick();
        sendPlayState();
        dev.riffcraft.jam.client.DeskClient.onTick();
        // 回放在 DeskClient 之后（过期状态已清）、LiveJam 之前（刚挂上总线的音轨马上就能开输出设备）
        dev.riffcraft.jam.play.PlaybackClient.onTick();
        // 录音在 LiveJam 之前：同一 tick 里刚加进总线的节拍器，LiveJam 马上就会为它开输出设备
        dev.riffcraft.jam.record.RecordClient.onTick();
        dev.riffcraft.jam.record.ArmClient.onTick();
        LiveJam.onTick();
        dev.riffcraft.jam.clock.ClockClient.onTick();
        // .riffsong 上传每 tick 1 块：放在这里而不是刻录机界面里，关掉界面也会继续
        dev.riffcraft.jam.disc.DiscUploads.pump(c -> {
            var net = dev.riffcraft.platform.Platform.get().network();
            if (net.serverAccepts(c.type())) net.sendToServer(c);
        });
        if (DevHooks.ACTIVE) DevHooks.INSTANCE.onClientTick();
    }

    /** 按下踩钉：把绑定的效果器开关切换请求发给服务器。 */
    private static void stomp() {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null) return;
        var target = FootswitchTarget.parse(ClientConfig.FOOTSWITCH_TARGET.get());
        if (target.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.riffcraft.footswitch_unbound"), true);
            return;
        }
        var t = target.get();
        var pos = new BlockPos(t.x(), t.y(), t.z());
        boolean sameDim = player.level().dimension().location().toString().equals(t.dimension());
        if (!sameDim || player.distanceToSqr(pos.getCenter()) > StompRules.MAX_DISTANCE * StompRules.MAX_DISTANCE) {
            player.displayClientMessage(Component.translatable("message.riffcraft.footswitch_far"), true);
            return;
        }
        // 效果器板被拆了，或那个槽位已经没有效果器
        var targetBe = player.level().getBlockEntity(pos);
        boolean ok = targetBe instanceof PedalBlockEntity
                || (targetBe instanceof PedalboardBlockEntity be && t.slot() < be.inventory().getContainerSize()
                    && be.inventory().getItem(t.slot()).getItem() instanceof PedalItem);
        if (!ok) {
            player.displayClientMessage(Component.translatable("message.riffcraft.footswitch_missing"), true);
            return;
        }
        Platform.get().network().sendToServer(new ModNetwork.Stomp(pos, t.slot()));
    }

    private static final PlayStateThrottle THROTTLE = new PlayStateThrottle();
    private static long ticks;

    /** 把自己的演奏状态（节流后）上报服务器，由服务器转发给附近玩家。 */
    private static void sendPlayState() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return;
        boolean playing = ClientAudio.isPlaying();
        int level = Math.round(ClientAudio.localLevel() * 15f);
        if (THROTTLE.shouldSend(playing, level, ticks++)) {
            LiveJam.beforePlayStateSent(playing);
            Platform.get().network().sendToServer(new ModNetwork.PlayState(playing, (byte) level));
            LiveJam.afterPlayStateSent(playing);   // 服务器先看到"在弹"，再收到这个流的第一个音频包
        }
    }

    /** 演奏中锁定移动：WASD、跳跃无效（可以转头）；按潜行停止演奏。 */
    public static void onMovementInput(Input in, Player player) {
        if (!ClientAudio.isPlaying()) return;
        if (ClientAudio.GUARD.sneakPressed(in.shiftKeyDown)) {
            ClientAudio.stop();
            player.displayClientMessage(Component.translatable("message.riffcraft.stop"), true);
            return;
        }
        in.forwardImpulse = 0f;
        in.leftImpulse = 0f;
        in.up = in.down = in.left = in.right = false;
        in.jumping = false;
        in.shiftKeyDown = false;
    }

    /** 进世界时（加载画面期间）预热音频设备，避免第一次右键演奏时卡画面。 */
    public static void onLogin() {
        if (DevHooks.ACTIVE) DevHooks.INSTANCE.onLogin();
        ClientAudio.prewarm();
        LiveJam.onLogin();
        dev.riffcraft.jam.clock.ClockClient.onLogin();
        // 混音总线的共享时钟：输出线程每次 mix 读一次服务器时刻，节拍器和录音台音轨都按它定位
        dev.riffcraft.jam.client.RemoteMix.global().setServerClock(
                () -> dev.riffcraft.jam.clock.ClockClient.SYNC.serverNowNanos(System.nanoTime()));
        dev.riffcraft.jam.client.DeskClient.onLogin();
        dev.riffcraft.jam.play.PlaybackClient.onLogin();
        dev.riffcraft.jam.record.RecordClient.onLogin();
        dev.riffcraft.jam.record.ArmClient.onLogin();
        dev.riffcraft.jam.disc.DiscDownloads.onLogin();
    }

    public static void onLogout() {
        ClientAudio.shutdown();
        ClientAudio.onWorldLeave();
        dev.riffcraft.client.render.ProjectionRenderer.clear();   // 先拿掉投影（释放皮肤贴图），再清演奏状态
        RemoteStates.clear();
        LiveJam.onLogout();
        dev.riffcraft.jam.clock.ClockClient.onLogout();
        dev.riffcraft.jam.client.DeskClient.onLogout();
        dev.riffcraft.jam.play.PlaybackClient.onLogout();
        dev.riffcraft.jam.record.RecordClient.onLogout();
        dev.riffcraft.jam.record.ArmClient.onLogout();
        dev.riffcraft.jam.disc.DiscDownloads.onLogout();
    }
}
