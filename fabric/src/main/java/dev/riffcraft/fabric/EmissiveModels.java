package dev.riffcraft.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.riffcraft.RiffCraft;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelModifier;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial;
import net.fabricmc.fabric.api.renderer.v1.model.ForwardingBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * NeoForge 模型 JSON 的元素级发光（{@code "neoforge_data": {"block_light": 15}}，LED / 宝石灯）在 Fabric 上的对应：
 * 加载模型前扫一遍非原版命名空间的模型 JSON，记下"只被发光元素用到的贴图"；烘焙后把这些模型包一层，
 * 用 Fabric Rendering API 把落在这些贴图上的面换成 emissive 材质（Indigo 支持，满亮度、不受光照影响）。
 * 按贴图认面：生成器给 LED/宝石用单独的贴图，同一模型里发光元素和普通元素的贴图不重叠（共用的贴图保守地不发光）。
 */
final class EmissiveModels {
    private EmissiveModels() {}

    private static final java.util.concurrent.atomic.AtomicInteger WRAPPED = new java.util.concurrent.atomic.AtomicInteger();

    static void register() {
        PreparableModelLoadingPlugin.register(EmissiveModels::scan, (data, ctx) -> {
            if (data.isEmpty()) return;
            Renderer renderer = RendererAccess.INSTANCE.getRenderer();
            if (renderer == null) return;   // 没有 Rendering API 实现（Sodium 0.6+ 自带 Fabric Rendering API，Indigo 也有；两者都没有才会到这里）：退回不发光
            RenderMaterial emissive = renderer.materialFinder().emissive(true).find();
            ctx.modifyModelAfterBake().register(ModelModifier.WRAP_PHASE, (model, c) -> {
                ResourceLocation id = c.resourceId();
                Set<ResourceLocation> textures = id == null ? null : data.get(id);
                if (model == null || textures == null) return model;
                List<TextureAtlasSprite> sprites = new ArrayList<>();
                for (ResourceLocation t : textures) sprites.add(c.textureGetter().apply(new Material(InventoryMenu.BLOCK_ATLAS, t)));
                if (WRAPPED.getAndIncrement() == 0) RiffCraft.LOG.info("Emissive LED quads enabled on Fabric (first: {})", id);
                return new Wrapped(model, sprites.toArray(new TextureAtlasSprite[0]), emissive);
            });
        });
    }

    /** 模型 id（如 riffcraft:item/pedal_halo_rv_on）→ 只由发光元素使用的贴图。 */
    private static CompletableFuture<Map<ResourceLocation, Set<ResourceLocation>>> scan(ResourceManager rm, Executor ex) {
        return CompletableFuture.supplyAsync(() -> {
            // 先读入全部非原版模型（子模型可能只有 parent，发光元素在父模型里）；原版模型不会带 neoforge_data
            Map<ResourceLocation, JsonObject> models = new HashMap<>();
            Map<ResourceLocation, Resource> files = rm.listResources("models",
                    rl -> !rl.getNamespace().equals("minecraft") && rl.getPath().endsWith(".json"));
            for (var e : files.entrySet()) {
                try (Reader r = e.getValue().openAsReader()) {
                    String p = e.getKey().getPath();
                    models.put(ResourceLocation.fromNamespaceAndPath(e.getKey().getNamespace(),
                            p.substring("models/".length(), p.length() - ".json".length())),
                            JsonParser.parseReader(r).getAsJsonObject());
                } catch (Exception err) {
                    RiffCraft.LOG.warn("Emissive scan skipped {}: {}", e.getKey(), err.toString());
                }
            }
            Map<ResourceLocation, Set<ResourceLocation>> out = new HashMap<>();
            for (var id : models.keySet()) {
                try {
                    Set<ResourceLocation> tex = emissiveTextures(id, models);
                    if (!tex.isEmpty()) out.put(id, tex);
                } catch (Exception err) {
                    RiffCraft.LOG.warn("Emissive scan skipped {}: {}", id, err.toString());
                }
            }
            RiffCraft.LOG.info("Emissive model elements (neoforge_data) mapped for Fabric: {} models", out.size());
            RiffCraft.LOG.debug("Emissive models: {}", new java.util.TreeSet<>(out.keySet().stream().map(ResourceLocation::getPath).toList()));
            return out;
        }, ex);
    }

    /**
     * 沿 parent 链（最多 8 层）解析：元素取最近一个带 elements 的祖先，贴图变量子覆盖父合并；
     * 返回只被发光元素（neoforge_data.block_light > 0）用到的贴图。
     */
    static Set<ResourceLocation> emissiveTextures(ResourceLocation id, Map<ResourceLocation, JsonObject> models) {
        JsonArray elements = null;
        JsonObject vars = new JsonObject();
        JsonObject m = models.get(id);
        for (int hop = 0; m != null && hop < 8; hop++) {
            // "elements": [] 等于没写：和原版一样继续沿 parent 找
            if (elements == null && m.has("elements") && !m.getAsJsonArray("elements").isEmpty()) elements = m.getAsJsonArray("elements");
            if (m.has("textures")) {
                for (var t : m.getAsJsonObject("textures").entrySet()) if (!vars.has(t.getKey())) vars.add(t.getKey(), t.getValue());
            }
            if (!m.has("parent")) break;
            m = models.get(ResourceLocation.parse(m.get("parent").getAsString()));
        }
        if (elements == null) return Set.of();
        Set<String> lit = new HashSet<>(), unlit = new HashSet<>();
        for (JsonElement el : elements) {
            JsonObject o = el.getAsJsonObject();
            boolean glows = o.has("neoforge_data") && o.getAsJsonObject("neoforge_data").has("block_light")
                    && o.getAsJsonObject("neoforge_data").get("block_light").getAsInt() > 0;
            if (!o.has("faces")) continue;
            for (var f : o.getAsJsonObject("faces").entrySet()) {
                String t = f.getValue().getAsJsonObject().get("texture").getAsString();
                (glows ? lit : unlit).add(t);
            }
        }
        lit.removeAll(unlit);
        Set<ResourceLocation> out = new HashSet<>();
        for (String t : lit) {
            String v = t;
            for (int i = 0; i < 8 && v != null && v.startsWith("#"); i++) {
                String key = v.substring(1);
                v = vars.has(key) ? vars.get(key).getAsString() : null;
            }
            if (v != null && !v.startsWith("#")) out.add(ResourceLocation.parse(v));
        }
        return out;
    }

    /** 包一层：本模型的面照常输出，只把落在发光贴图上的面改成 emissive 材质。 */
    private static final class Wrapped extends ForwardingBakedModel {
        private final TextureAtlasSprite[] sprites;
        private final RenderMaterial emissive;
        private final RenderContext.QuadTransform transform;

        Wrapped(BakedModel model, TextureAtlasSprite[] sprites, RenderMaterial emissive) {
            this.wrapped = model;
            this.sprites = sprites;
            this.emissive = emissive;
            this.transform = q -> {
                float u = (q.u(0) + q.u(1) + q.u(2) + q.u(3)) * 0.25f, v = (q.v(0) + q.v(1) + q.v(2) + q.v(3)) * 0.25f;
                for (TextureAtlasSprite s : this.sprites) {
                    if (u >= s.getU0() && u <= s.getU1() && v >= s.getV0() && v <= s.getV1()) {
                        q.material(this.emissive);
                        break;
                    }
                }
                return true;
            };
        }

        @Override public boolean isVanillaAdapter() { return false; }

        @Override
        public void emitBlockQuads(BlockAndTintGetter level, BlockState state, BlockPos pos, Supplier<RandomSource> rnd, RenderContext ctx) {
            ctx.pushTransform(transform);
            try {
                super.emitBlockQuads(level, state, pos, rnd, ctx);
            } finally {
                ctx.popTransform();
            }
        }

        @Override
        public void emitItemQuads(ItemStack stack, Supplier<RandomSource> rnd, RenderContext ctx) {
            ctx.pushTransform(transform);
            try {
                super.emitItemQuads(stack, rnd, ctx);
            } finally {
                ctx.popTransform();
            }
        }
    }
}
