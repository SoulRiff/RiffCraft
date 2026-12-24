package dev.riffcraft.platform.neoforge.client;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.platform.ClientHooks;
import net.minecraft.client.renderer.item.ItemProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;

/** NeoForge 客户端事件订阅：只负责订阅并转发到 {@link ClientHooks}。 */
public final class NeoForgeClientEvents {
    private NeoForgeClientEvents() {}

    @EventBusSubscriber(modid = RiffCraft.MODID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModBus {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent e) {
            e.enqueueWork(() -> {
                ClientHooks.registerItemProperties(ItemProperties::register);
                // 模型 JSON 的 render_type cutout 在 NeoForge 上画成 layered cutout：投影的琴要换成半透明才能跟着淡
                var translucent = net.minecraft.client.renderer.Sheets.translucentItemSheet();
                ClientHooks.projectionTranslucentAlias(net.neoforged.neoforge.client.NeoForgeRenderTypes.ITEM_LAYERED_CUTOUT.get(), translucent);
                ClientHooks.projectionTranslucentAlias(net.neoforged.neoforge.client.NeoForgeRenderTypes.ITEM_LAYERED_CUTOUT_MIPPED.get(), translucent);
                ClientHooks.projectionTranslucentAlias(net.neoforged.neoforge.client.NeoForgeRenderTypes.ITEM_LAYERED_SOLID.get(), translucent);
            });
        }

        @SubscribeEvent
        public static void additionalModels(net.neoforged.neoforge.client.event.ModelEvent.RegisterAdditional e) {
            // 部件模型（BER 画的转盘、唱臂等）：独立加载，查找也用同一个 standalone id
            ClientHooks.registerPartModels(id -> e.register(net.minecraft.client.resources.model.ModelResourceLocation.standalone(id)));
            ClientHooks.setPartModelLookup(id -> net.minecraft.client.Minecraft.getInstance().getModelManager()
                    .getModel(net.minecraft.client.resources.model.ModelResourceLocation.standalone(id)));
        }

        @SubscribeEvent
        public static void screens(RegisterMenuScreensEvent e) {
            ClientHooks.registerScreens(e::register);
        }

        @SubscribeEvent
        public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
            ClientHooks.registerRenderers(new ClientHooks.RendererSink() {
                @Override public <T extends net.minecraft.world.level.block.entity.BlockEntity> void blockEntity(
                        net.minecraft.world.level.block.entity.BlockEntityType<? extends T> type,
                        net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider<T> provider) {
                    e.registerBlockEntityRenderer(type, provider);
                }

                @Override public <T extends net.minecraft.world.entity.Entity> void entity(
                        net.minecraft.world.entity.EntityType<? extends T> type,
                        net.minecraft.client.renderer.entity.EntityRendererProvider<T> provider) {
                    e.registerEntityRenderer(type, provider);
                }
            });
        }

        @SubscribeEvent
        public static void clientExtensions(RegisterClientExtensionsEvent e) {
            e.registerItem(NeoForgeArmPoses.GUITAR, ClientHooks.guitars());
            e.registerItem(NeoForgeArmPoses.PICK, ClientHooks.picks());
        }

        @SubscribeEvent
        public static void layers(EntityRenderersEvent.AddLayers e) {
            for (net.minecraft.client.resources.PlayerSkin.Model skin : e.getSkins()) {
                if (e.getSkin(skin) instanceof net.minecraft.client.renderer.entity.player.PlayerRenderer r) {
                    r.addLayer(new dev.riffcraft.client.render.GuitarBodyLayer(r));
                }
            }
        }

        @SubscribeEvent
        public static void itemColors(RegisterColorHandlersEvent.Item e) {
            e.register(ClientHooks::itemColor, ClientHooks.guitars());
            e.register(dev.riffcraft.item.MasterDiscItem::tint, dev.riffcraft.ModRegistry.MASTER_DISC.get());   // 唱片标签颜色
        }

        @SubscribeEvent
        public static void itemDecorations(net.neoforged.neoforge.client.event.RegisterItemDecorationsEvent e) {
            for (var g : ClientHooks.guitars()) e.register(g, ClientHooks::decorate);
        }

        @SubscribeEvent
        public static void guiLayers(RegisterGuiLayersEvent e) {
            e.registerAboveAll(RiffCraft.id("tuner"), ClientHooks::renderTunerHud);
            e.registerAboveAll(RiffCraft.id("record_hud"), ClientHooks::renderRecordHud);
            e.registerAboveAll(RiffCraft.id("mic_hud"), ClientHooks::renderMicHud);
        }

        @SubscribeEvent
        public static void keys(RegisterKeyMappingsEvent e) {
            // 踩钉：只在演奏时生效（NeoForge 允许同键多绑定），平时空格照常跳跃。
            ClientHooks.FOOTSWITCH.setKeyConflictContext(new IKeyConflictContext() {
                @Override public boolean isActive() { return ClientHooks.footswitchActive(); }
                @Override public boolean conflicts(IKeyConflictContext other) { return other == this; }
            });
            for (var k : ClientHooks.keyMappings()) e.register(k);
        }
    }

    @EventBusSubscriber(modid = RiffCraft.MODID, value = Dist.CLIENT)
    public static final class GameBus {
        @SubscribeEvent
        public static void emptyHand(net.neoforged.neoforge.client.event.RenderHandEvent e) {
            var player = net.minecraft.client.Minecraft.getInstance().player;
            if (player != null && dev.riffcraft.client.render.GuitarArmPoses.hidesEmptyHand(player, e.getHand(), e.getItemStack())) e.setCanceled(true);
        }

        @SubscribeEvent
        public static void tick(ClientTickEvent.Post e) {
            ClientHooks.onClientTick();
        }

        @SubscribeEvent
        public static void renderStage(net.neoforged.neoforge.client.event.RenderLevelStageEvent e) {
            if (e.getStage() == net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
                ClientHooks.renderAfterEntities(e.getPoseStack(), e.getCamera(), e.getPartialTick().getGameTimeDeltaPartialTick(false));
            }
        }

        @SubscribeEvent
        public static void lockMovement(MovementInputUpdateEvent e) {
            ClientHooks.onMovementInput(e.getInput(), e.getEntity());
        }

        @SubscribeEvent
        public static void login(ClientPlayerNetworkEvent.LoggingIn e) {
            ClientHooks.onLogin();
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
            ClientHooks.onLogout();
        }

        @SubscribeEvent
        public static void creativeBefore(ScreenEvent.Render.Pre e) {
            ClientHooks.creativeBeforeRender(e.getScreen());
        }

        @SubscribeEvent
        public static void creativeAfter(ScreenEvent.Render.Post e) {
            ClientHooks.creativeAfterRender(e.getScreen(), e.getGuiGraphics());
            ClientHooks.afterScreenRender(e.getScreen(), e.getGuiGraphics());
        }
    }
}
