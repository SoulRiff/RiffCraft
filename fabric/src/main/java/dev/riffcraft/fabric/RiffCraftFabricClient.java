package dev.riffcraft.fabric;

import dev.riffcraft.client.CreativeSections;
import dev.riffcraft.client.render.GuitarBodyLayer;
import dev.riffcraft.client.render.GuitarDisplayRenderer;
import dev.riffcraft.fabric.mixin.AbstractContainerScreenAccessor;
import dev.riffcraft.fabric.mixin.CreativeModeInventoryScreenAccessor;
import dev.riffcraft.platform.ClientHooks;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.CreativeModeTab;

/**
 * Fabric 客户端入口：把 Fabric API 的事件/注册接到 {@link ClientHooks}（与 NeoForgeClientEvents 一一对应）。
 * Fabric API 没有的钩子（手臂姿势、第一人称变换、物品栏标记、移动输入）在 mixin 包里。
 */
public final class RiffCraftFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        wireNetwork(FabricPlatform.get().fabricNetwork());

        // FMLClientSetupEvent → ItemProperties.register（谓词名 riffcraft:strung / riffcraft:strap / riffcraft:on）
        ClientHooks.registerItemProperties(ItemProperties::register);
        // RegisterMenuScreensEvent
        ClientHooks.registerScreens(MenuScreens::register);
        // EntityRenderersEvent.RegisterRenderers
        ClientHooks.registerRenderers(new ClientHooks.RendererSink() {
            @Override public <T extends net.minecraft.world.level.block.entity.BlockEntity> void blockEntity(
                    net.minecraft.world.level.block.entity.BlockEntityType<? extends T> type,
                    net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider<T> provider) {
                BlockEntityRenderers.register(type, provider);
            }

            @Override public <T extends net.minecraft.world.entity.Entity> void entity(
                    net.minecraft.world.entity.EntityType<? extends T> type,
                    net.minecraft.client.renderer.entity.EntityRendererProvider<T> provider) {
                EntityRendererRegistry.register(type, provider);
            }
        });
        // NeoForge 的 getRenderBoundingBox 在 Fabric 上不存在：两格高的展示琴改为不按区块段剔除
        GuitarDisplayRenderer.setRenderOffScreen(true);
        dev.riffcraft.client.render.RecordingDeskRenderer.setRenderOffScreen(true);   // 2 × 2 录音台的磁带轴、电平表在邻格上
        dev.riffcraft.client.render.RecordPlayerRenderer.setRenderOffScreen(true);    // 唱机的唱盘、唱臂在上面一格
        dev.riffcraft.client.render.DiscBurnerRenderer.setRenderOffScreen(true);      // 刻录机的唱盘、刻纹头在右上那格
        // EntityRenderersEvent.AddLayers（玩家两种皮肤模型）
        LivingEntityFeatureRendererRegistrationCallback.EVENT.register((type, renderer, helper, ctx) -> {
            if (renderer instanceof PlayerRenderer r) helper.register(new GuitarBodyLayer(r));
        });
        // RenderLevelStageEvent.Stage.AFTER_ENTITIES → WorldRenderEvents.AFTER_ENTITIES（投影乐手）
        net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents.AFTER_ENTITIES.register(ctx -> ClientHooks.renderAfterEntities(
                ctx.matrixStack(), ctx.camera(), ctx.tickCounter().getGameTimeDeltaPartialTick(false)));
        // RegisterColorHandlersEvent.Item
        ColorProviderRegistry.ITEM.register(ClientHooks::itemColor, ClientHooks.guitars());
        ColorProviderRegistry.ITEM.register(dev.riffcraft.item.MasterDiscItem::tint, dev.riffcraft.ModRegistry.MASTER_DISC.get());   // 唱片标签颜色
        // RegisterGuiLayersEvent.registerAboveAll → HudRenderCallback（在原版 HUD 之后画）
        HudRenderCallback.EVENT.register(ClientHooks::renderTunerHud);
        HudRenderCallback.EVENT.register(ClientHooks::renderRecordHud);
        // RegisterKeyMappingsEvent（Fabric 没有按键冲突上下文：踩钉默认键是 G）
        for (var k : ClientHooks.keyMappings()) KeyBindingHelper.registerKeyBinding(k);

        // ClientTickEvent.Post
        ClientTickEvents.END_CLIENT_TICK.register(mc -> ClientHooks.onClientTick());
        // ClientPlayerNetworkEvent.LoggingIn / LoggingOut
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> ClientHooks.onLogin());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> ClientHooks.onLogout());

        // ScreenEvent.Render.Pre / Post（只有创造模式界面需要）
        CreativeSections.setAccess(new CreativeSections.Access() {
            @Override public CreativeModeTab selectedTab() { return CreativeModeInventoryScreenAccessor.riffcraft$getSelectedTab(); }

            @Override public float scrollOffs(CreativeModeInventoryScreen s) {
                return ((CreativeModeInventoryScreenAccessor) s).riffcraft$getScrollOffs();
            }

            @Override public int leftPos(CreativeModeInventoryScreen s) { return ((AbstractContainerScreenAccessor) s).riffcraft$getLeftPos(); }

            @Override public int topPos(CreativeModeInventoryScreen s) { return ((AbstractContainerScreenAccessor) s).riffcraft$getTopPos(); }
        });
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (!(screen instanceof CreativeModeInventoryScreen)) return;
            ScreenEvents.beforeRender(screen).register((s, g, mx, my, dt) -> ClientHooks.creativeBeforeRender(s));
            ScreenEvents.afterRender(screen).register((s, g, mx, my, dt) -> ClientHooks.creativeAfterRender(s, g));
        });
        // ModelEvent.RegisterAdditional → ModelLoadingPlugin.addModels（部件模型 models/part/*.json，资源管理器由插件给）
        net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin.register(
                (rm, ex) -> java.util.concurrent.CompletableFuture.supplyAsync(() -> ClientHooks.partModelIds(rm), ex),
                (ids, ctx) -> ctx.addModels(ids));
        ClientHooks.setPartModelLookup(id -> ((net.fabricmc.fabric.api.client.model.loading.v1.FabricBakedModelManager)
                net.minecraft.client.Minecraft.getInstance().getModelManager()).getModel(id));
        // 模型 JSON 的 neoforge_data 元素发光（LED / 宝石灯）→ Fabric Rendering API emissive 材质
        EmissiveModels.register();
        // MovementInputUpdateEvent / RegisterItemDecorationsEvent / 手臂姿势 / 第一人称变换：见 mixin 包
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void wireNetwork(FabricNetwork net) {
        for (FabricNetwork.ClientReceiver r : net.clientReceivers) {
            ClientPlayNetworking.registerGlobalReceiver(r.type(), (msg, ctx) -> r.handler().accept(msg));
        }
        net.clientSender = (CustomPacketPayload p) -> ClientPlayNetworking.send(p);
        net.clientCanSend = ClientPlayNetworking::canSend;
    }
}
