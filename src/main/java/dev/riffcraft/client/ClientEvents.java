package dev.riffcraft.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.client.render.PedalboardRenderer;
import dev.riffcraft.client.screen.AudioSettingsScreen;
import dev.riffcraft.client.screen.PedalboardScreen;
import dev.riffcraft.item.PedalItem;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import org.lwjgl.glfw.GLFW;

public final class ClientEvents {
    public static final KeyMapping OPEN_AUDIO_SETTINGS = new KeyMapping("key.riffcraft.audio_settings",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.riffcraft");

    /** 踩钉：只在演奏时生效（NeoForge 允许同键多绑定），平时空格照常跳跃。 */
    public static final KeyMapping FOOTSWITCH = new KeyMapping("key.riffcraft.footswitch",
            new net.neoforged.neoforge.client.settings.IKeyConflictContext() {
                @Override public boolean isActive() { return ClientAudio.isPlaying(); }
                @Override public boolean conflicts(net.neoforged.neoforge.client.settings.IKeyConflictContext other) { return other == this; }
            },
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_SPACE, "key.categories.riffcraft");

    private ClientEvents() {}

    /** 注册表里所有某类物品（包括附属模组注册的吉他、拨片、效果器），客户端钩子统一按类型挂，不只认本模组的列表。 */
    static <T extends net.minecraft.world.item.Item> java.util.List<T> allOf(Class<T> type) {
        java.util.List<T> out = new java.util.ArrayList<>();
        for (var item : net.minecraft.core.registries.BuiltInRegistries.ITEM) if (type.isInstance(item)) out.add(type.cast(item));
        return out;
    }

    static net.minecraft.world.item.Item[] guitars() {
        return allOf(dev.riffcraft.item.GuitarItem.class).toArray(new net.minecraft.world.item.Item[0]);
    }

    @EventBusSubscriber(modid = RiffCraft.MODID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModBus {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent e) {
            e.enqueueWork(() -> {
                // 吉他：上弦/背带两个开关切换模型（gen_guitars 生成 4 个变体）
                for (var g : guitars()) {
                    ItemProperties.register(g, RiffCraft.id("strung"), (stack, level, entity, seed) ->
                            dev.riffcraft.item.StringRules.playable(stack.get(ModRegistry.STRINGS.get())) ? 1f : 0f);
                    ItemProperties.register(g, RiffCraft.id("strap"), (stack, level, entity, seed) ->
                            stack.has(ModRegistry.STRAP.get()) ? 1f : 0f);
                }
                for (var pedal : allOf(PedalItem.class)) {
                    ItemProperties.register(pedal, RiffCraft.id("on"), (stack, level, entity, seed) -> {
                        var s = PedalItem.settings(stack);
                        return s != null && s.on() ? 1f : 0f;
                    });
                }
            });
        }

        @SubscribeEvent
        public static void screens(RegisterMenuScreensEvent e) {
            e.register(ModRegistry.PEDALBOARD_MENU.get(), PedalboardScreen::new);
        }

        @SubscribeEvent
        public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
            e.registerBlockEntityRenderer(ModRegistry.PEDALBOARD_BE.get(), PedalboardRenderer::new);
            e.registerEntityRenderer(ModRegistry.CABLE.get(), dev.riffcraft.client.render.CableRenderer::new);
            e.registerBlockEntityRenderer(ModRegistry.PEDAL_BE.get(), dev.riffcraft.client.render.PedalBlockRenderer::new);
            e.registerBlockEntityRenderer(ModRegistry.GUITAR_DISPLAY_BE.get(), dev.riffcraft.client.render.GuitarDisplayRenderer::new);
        }

        @SubscribeEvent
        public static void clientExtensions(net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent e) {
            e.registerItem(dev.riffcraft.client.render.GuitarArmPoses.GUITAR,
                    guitars());
            e.registerItem(dev.riffcraft.client.render.GuitarArmPoses.PICK,
                    allOf(dev.riffcraft.item.PickItem.class).toArray(new net.minecraft.world.item.Item[0]));
        }

        @SubscribeEvent
        public static void layers(EntityRenderersEvent.AddLayers e) {
            for (net.minecraft.client.resources.PlayerSkin.Model skin : e.getSkins()) {
                if (e.getSkin(skin) instanceof net.minecraft.client.renderer.entity.player.PlayerRenderer r) {
                    r.addLayer(new dev.riffcraft.client.render.GuitarBodyLayer(r));
                }
            }
        }

        /** 背带按装上的颜色染色（模型里背带面 tintindex 0，贴图是浅灰编织纹）。 */
        @SubscribeEvent
        public static void itemColors(net.neoforged.neoforge.client.event.RegisterColorHandlersEvent.Item e) {
            e.register((stack, tint) -> {
                if (tint != 0) return -1;
                var c = stack.get(ModRegistry.STRAP.get());
                return c == null ? -1 : 0xFF000000 | c.getTextureDiffuseColor();
            }, guitars());
        }

        /** 物品栏缩略图：没上弦的吉他左上角一个小标记（琴弦在 16 像素图标里太细看不见）。 */
        @SubscribeEvent
        public static void itemDecorations(net.neoforged.neoforge.client.event.RegisterItemDecorationsEvent e) {
            for (var g : guitars()) {
                e.register(g, (gfx, font, stack, x, y) -> {
                    if (dev.riffcraft.item.GuitarItem.strung(stack)) return false;
                    gfx.pose().pushPose();
                    gfx.pose().translate(0, 0, 200);
                    gfx.fill(x + 1, y + 1, x + 6, y + 6, 0xC0202020);
                    for (int i = 0; i < 4; i++) gfx.fill(x + 1 + i, y + 1 + i, x + 2 + i, y + 2 + i, 0xFFE05050);   // 斜线：断弦
                    gfx.pose().popPose();
                    return true;
                });
            }
        }

        @SubscribeEvent
        public static void guiLayers(net.neoforged.neoforge.client.event.RegisterGuiLayersEvent e) {
            e.registerAboveAll(RiffCraft.id("tuner"), dev.riffcraft.client.render.TunerHud::render);
        }

        @SubscribeEvent
        public static void keys(RegisterKeyMappingsEvent e) {
            e.register(OPEN_AUDIO_SETTINGS);
            e.register(FOOTSWITCH);
        }
    }

    @EventBusSubscriber(modid = RiffCraft.MODID, value = Dist.CLIENT)
    public static final class GameBus {
        @SubscribeEvent
        public static void tick(ClientTickEvent.Post e) {
            while (OPEN_AUDIO_SETTINGS.consumeClick()) {
                Minecraft.getInstance().setScreen(new AudioSettingsScreen(null));
            }
            ClientAudio.tick();
            while (FOOTSWITCH.consumeClick()) {
                if (ClientAudio.isPlaying()) stomp();
            }
            dev.riffcraft.client.play.RemoteStates.tick();
            sendPlayState();
        }

        /** 按下踩钉：把绑定的效果器开关切换请求发给服务器。 */
        private static void stomp() {
            Minecraft mc = Minecraft.getInstance();
            var player = mc.player;
            if (player == null) return;
            var target = dev.riffcraft.client.play.FootswitchTarget.parse(dev.riffcraft.ClientConfig.FOOTSWITCH_TARGET.get());
            if (target.isEmpty()) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.riffcraft.footswitch_unbound"), true);
                return;
            }
            var t = target.get();
            var pos = new net.minecraft.core.BlockPos(t.x(), t.y(), t.z());
            boolean sameDim = player.level().dimension().location().toString().equals(t.dimension());
            if (!sameDim || player.distanceToSqr(pos.getCenter()) > dev.riffcraft.net.StompRules.MAX_DISTANCE * dev.riffcraft.net.StompRules.MAX_DISTANCE) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.riffcraft.footswitch_far"), true);
                return;
            }
            // 效果器板被拆了，或那个槽位已经没有效果器
            var targetBe = player.level().getBlockEntity(pos);
            boolean ok = targetBe instanceof dev.riffcraft.block.PedalBlockEntity
                    || (targetBe instanceof dev.riffcraft.block.PedalboardBlockEntity be && t.slot() < be.inventory().getSlots()
                        && be.inventory().getStackInSlot(t.slot()).getItem() instanceof dev.riffcraft.item.PedalItem);
            if (!ok) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.riffcraft.footswitch_missing"), true);
                return;
            }
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new dev.riffcraft.net.ModNetwork.Stomp(pos, t.slot()));
        }

        private static final dev.riffcraft.net.PlayStateThrottle THROTTLE = new dev.riffcraft.net.PlayStateThrottle();
        private static long ticks;

        /** 把自己的演奏状态（节流后）上报服务器，由服务器转发给附近玩家。 */
        private static void sendPlayState() {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getConnection() == null) return;
            boolean playing = ClientAudio.isPlaying();
            int level = Math.round(ClientAudio.localLevel() * 15f);
            if (THROTTLE.shouldSend(playing, level, ticks++)) {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(new dev.riffcraft.net.ModNetwork.PlayState(playing, (byte) level));
            }
        }

        /** 演奏中锁定移动：WASD、跳跃无效（可以转头）；按潜行停止演奏。 */
        @SubscribeEvent
        public static void lockMovement(net.neoforged.neoforge.client.event.MovementInputUpdateEvent e) {
            if (!ClientAudio.isPlaying()) return;
            var in = e.getInput();
            if (ClientAudio.GUARD.sneakPressed(in.shiftKeyDown)) {
                ClientAudio.stop();
                e.getEntity().displayClientMessage(net.minecraft.network.chat.Component.translatable("message.riffcraft.stop"), true);
                return;
            }
            in.forwardImpulse = 0f;
            in.leftImpulse = 0f;
            in.up = in.down = in.left = in.right = false;
            in.jumping = false;
            in.shiftKeyDown = false;
        }

        /** 进世界时（加载画面期间）预热音频设备，避免第一次右键演奏时卡画面。 */
        @SubscribeEvent
        public static void login(ClientPlayerNetworkEvent.LoggingIn e) {
            ClientAudio.prewarm();
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
            ClientAudio.shutdown();
            dev.riffcraft.client.play.RemoteStates.clear();
        }
    }
}
