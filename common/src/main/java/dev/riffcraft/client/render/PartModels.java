package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.riffcraft.RiffCraft;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 方块实体渲染器画的"部件模型"（转盘、唱臂、磁带轴、刻纹头……）：生成器写在 models/part/*.json，
 * 作为独立模型额外加载（NeoForge：ModelEvent.RegisterAdditional；Fabric：ModelLoadingPlugin），
 * 所以离线预览和游戏里是同一份几何。部件坐标以自己的转轴为原点，BER 只做平移 + 旋转。
 * 会发光的部件调用 {@link #render} 时传 {@code LightTexture.FULL_BRIGHT}。BER 每帧先用 {@link #get} 取好要用的模型
 * （重载资源后模型会换，所以不跨帧缓存），再用 {@link #render} 画。
 */
public final class PartModels {
    private PartModels() {}

    /** part：方块实体画的部件；icon：物品栏图标（{@link ItemIcons}）。 */
    private static final List<String> DIRS = List.of("models/part", "models/icon");
    private static volatile Function<ResourceLocation, BakedModel> lookup = id -> null;

    /** 资源文件 &lt;ns&gt;:models/part/x.json → 模型 id &lt;ns&gt;:part/x。 */
    static ResourceLocation modelId(ResourceLocation file) {
        String p = file.getPath();
        return ResourceLocation.fromNamespaceAndPath(file.getNamespace(), p.substring("models/".length(), p.length() - ".json".length()));
    }

    /**
     * 一组资源文件对应的部件模型 id（按 id 排序，列表为空也没关系）。只收本模组命名空间：
     * 整合包里别的模组（例如 AE2）也有 models/part/，不能把它们当独立模型再加载、烘焙一遍。
     */
    static List<ResourceLocation> ids(Collection<ResourceLocation> files) {
        List<ResourceLocation> out = new ArrayList<>(files.size());
        for (ResourceLocation f : files) if (f.getNamespace().equals(RiffCraft.MODID)) out.add(modelId(f));
        out.sort(Comparator.comparing(ResourceLocation::toString));
        return out;
    }

    /** 本模组的 models/part/**.json 和 models/icon/**.json。模型重载时由加载器调用（资源管理器已经是新的那份）。 */
    public static List<ResourceLocation> ids(ResourceManager rm) {
        List<ResourceLocation> files = new ArrayList<>();
        for (String dir : DIRS)
            files.addAll(rm.listResources(dir, f -> f.getNamespace().equals(RiffCraft.MODID) && f.getPath().endsWith(".json")).keySet());
        List<ResourceLocation> ids = ids(files);
        ItemIcons.setKnown(ids);
        return ids;
    }

    /** 列出所有部件模型 id 交给加载器的注册器。 */
    public static void register(Consumer<ResourceLocation> sink) {
        ids(Minecraft.getInstance().getResourceManager()).forEach(sink);
    }

    /** 加载器设置查找方式（NeoForge 用 standalone 的 ModelResourceLocation，Fabric 用 FabricBakedModelManager）。 */
    public static void setLookup(Function<ResourceLocation, BakedModel> fn) { lookup = fn; }

    /** 烘焙好的部件模型；没有这个部件时给缺失模型（紫黑块），不抛异常。 */
    public static BakedModel get(ResourceLocation id) {
        BakedModel m = lookup.apply(id);
        return m != null ? m : Minecraft.getInstance().getModelManager().getMissingModel();
    }

    /** 画部件用的随机源：只在渲染线程用，复用一个（原版 renderModel 每次调用都新建一个）。 */
    private static final RandomSource RANDOM = RandomSource.create();
    private static final Direction[] SIDES = Direction.values();

    /** 部件画到的层（cutout）。一帧里先取一次，再画很多个部件。 */
    public static VertexConsumer buffer(MultiBufferSource buf) { return buf.getBuffer(RenderType.cutout()); }

    /**
     * 按当前 pose 画一个已经取好的部件模型（不着色）。和原版 ModelBlockRenderer.renderModel 一样按面取四边形（种子 42），
     * 但复用随机源、不再每次查模型：电平表一帧要画上百颗灯。只在渲染线程调用。
     */
    public static void render(PoseStack pose, VertexConsumer vc, BakedModel model, int light, int overlay) {
        PoseStack.Pose last = pose.last();
        for (Direction d : SIDES) {
            RANDOM.setSeed(42L);
            for (BakedQuad q : model.getQuads(null, d, RANDOM)) vc.putBulkData(last, q, 1f, 1f, 1f, 1f, light, overlay);
        }
        RANDOM.setSeed(42L);
        for (BakedQuad q : model.getQuads(null, null, RANDOM)) vc.putBulkData(last, q, 1f, 1f, 1f, 1f, light, overlay);
    }
}
