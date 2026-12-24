package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.client.play.RemoteStates;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.play.PlaybackClient;
import dev.riffcraft.jam.play.SongPlayback;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 投影乐手的渲染（世界渲染的 AFTER_ENTITIES 阶段，两个加载器经 ClientHooks 转发到 {@link #render}；只在渲染线程）。
 * <ul>
 * <li><b>更新</b>：每帧从所有回放取 {@link SongPlayback#projections}（已按"听到的时刻"取帧，姿势和声音对上），
 *     交给 {@link ProjectionSet}：建 / 拆 {@link ProjectionPlayer}、跟姿势、在 {@link RemoteStates} 里登记演奏状态和电平。</li>
 * <li><b>画</b>：EntityRenderDispatcher 照画真人玩家一样画（PlayerRenderer + GuitarBodyLayer + 手臂姿势），不画影子；
 *     只画渲染距离内的、不在镜头正后方的投影。</li>
 * <li><b>半透明</b>：原版玩家渲染不收透明度，这里用最不侵入的办法——包一层 {@link MultiBufferSource}（{@link Fade}）：
 *     顶点 alpha × {@value #ALPHA}；本来不混合的渲染类型（吉他物品的 cutout / solid、背带的 entityCutoutNoCull）
 *     换成同一张图集的半透明类型，于是琴和背带也一起淡。皮肤本来就是 entityTranslucent（PlayerModel 的默认），不用换。
 *     认不出的不混合类型保持原样（只会不透明，不会出错）；加载器特有的类型由加载器用 {@link #translucentAlias} 登记。</li>
 * <li><b>两遍</b>：先用同一个姿势只写深度（模型几何：皮肤、吉他、背带；颜色不写），再画半透明颜色——
 *     这样只有最近的那层表面参与混合，模型内部（另一侧的手臂、身体背面、外套层下的底层）不会透出来，皮肤和动作看得清（§14）。
 *     两遍之间扫弦动画的时刻冻结（{@link GuitarArmPoses#freezeTime}），手臂两遍完全重合。</li>
 * <li><b>靠近淡出</b>：每个投影的不透明度按镜头到它包围盒的距离算（{@link #alphaAt}：0.3 格内为 0，0.9 格外为 ALPHA）；
 *     为 0 时两遍都不画，没到 0.95 × ALPHA 时不写深度（淡出的身体写深度会挖洞）。刚录完投影就站在录音者身上，不淡掉就糊满屏幕。</li>
 * <li><b>脚下光圈</b>：一张生成的柔和圆环贴图（tools/gen_projection.py），直径 {@value #RING_SIZE} 格、
 *     不透明度 {@value #RING_ALPHA}，按录音时吉他的颜色淡淡染色。用自己的渲染类型（position_tex_color：只丢弃 alpha = 0，
 *     柔和的衰减和环内底光都留得住；半透明混合、不写深度、做深度测试、不剔背面），所以不挡后画的水和半透明方块。</li>
 * <li><b>可以接受的原版行为</b>：F3+B 时投影也画碰撞箱（调试用，无害）；名字牌和真人玩家一样会带队伍颜色 / 计分板分数
 *     （名字是录音者的，按录音者当前的队伍显示也说得通）。</li>
 * </ul>
 */
public final class ProjectionRenderer {
    private ProjectionRenderer() {}

    /** 投影的不透明度。 */
    public static final float ALPHA = 0.7f;
    /** 光圈直径（格）与不透明度。 */
    public static final float RING_SIZE = 0.9f;
    public static final float RING_ALPHA = 0.25f;
    /** 没有颜色（旧式吉他 / 没拿琴）时光圈的颜色：偏冷的淡白。 */
    static final int RING_DEFAULT = 0xD8E4FF;
    private static final ResourceLocation RING = RiffCraft.id("textures/misc/projection_ring.png");

    private static final ProjectionSet<ProjectionPlayer> SET = new ProjectionSet<>(ProjectionRenderer::create,
            new ProjectionSet.PlayStates() {
                @Override public void put(int entityId, boolean playing, int level) { RemoteStates.update(entityId, playing, level); }

                @Override public void remove(int entityId) { RemoteStates.remove(entityId); }
            });
    private static ClientLevel level;
    /** 每帧复用的状态列表。 */
    private static final List<SongPlayback.ProjectionState> FRAME = new ArrayList<>();

    /** 不混合的渲染类型 → 同一贴图的半透明类型。 */
    private static final Map<RenderType, RenderType> TRANSLUCENT = new HashMap<>();
    private static boolean defaultsAdded;

    private static ProjectionPlayer create(dev.riffcraft.jam.song.TrackMeta meta) {
        return new ProjectionPlayer(level, meta);
    }

    /** 加载器登记它自己的物品渲染类型（如 NeoForge 按模型 render_type 用的 layered cutout）对应的半透明类型。 */
    public static void translucentAlias(RenderType from, RenderType to) { TRANSLUCENT.put(from, to); }

    private static void addDefaults() {
        if (defaultsAdded) return;
        defaultsAdded = true;
        ResourceLocation blocks = TextureAtlas.LOCATION_BLOCKS;
        RenderType itemTranslucent = Sheets.translucentItemSheet();
        TRANSLUCENT.putIfAbsent(Sheets.cutoutBlockSheet(), itemTranslucent);
        TRANSLUCENT.putIfAbsent(Sheets.solidBlockSheet(), itemTranslucent);
        TRANSLUCENT.putIfAbsent(RenderType.entityCutout(blocks), itemTranslucent);
        TRANSLUCENT.putIfAbsent(RenderType.entitySolid(blocks), itemTranslucent);
        TRANSLUCENT.putIfAbsent(RenderType.entitySmoothCutout(blocks), itemTranslucent);
        TRANSLUCENT.putIfAbsent(RenderType.entityCutoutNoCull(blocks), RenderType.entityTranslucent(blocks));   // 背带
    }

    /** 换世界 / 退出：拿掉全部投影（注销演奏状态、释放皮肤贴图）。 */
    /** 当前渲染着的投影数（端到端冒烟测试 DeskSmoke 用）。 */
    public static int liveCount() { return SET.size(); }

    public static void clear() {
        SET.clear();
        level = null;
    }

    /** AFTER_ENTITIES：poseStack 是阶段给的（以镜头为原点），buffers 是世界渲染的主缓冲。 */
    public static void render(PoseStack poseStack, Camera camera, float partialTick, MultiBufferSource.BufferSource buffers) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        if (lv != level) {
            SET.clear();
            level = lv;
        }
        if (lv == null) return;
        var playbacks = PlaybackClient.PLAYBACKS.all();
        if (playbacks.isEmpty() && SET.size() == 0) return;   // 附近没有录音台：什么都不做
        long nanos = System.nanoTime();
        // 没对上时钟时按"还没开始"取（空闲姿势）；这时也不会出声
        long serverNow = ClockClient.SYNC.synced() ? ClockClient.SYNC.serverNowMs(nanos) : Long.MIN_VALUE / 4;
        List<SongPlayback.ProjectionState> all = FRAME;
        all.clear();
        for (SongPlayback pb : playbacks) all.addAll(pb.projections(serverNow));
        SET.sync(all);
        all.clear();
        if (SET.size() == 0) return;

        addDefaults();
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        Vec3 cam = camera.getPosition();
        Vec3 look = new Vec3(camera.getLookVector());
        double maxDist = mc.options.getEffectiveRenderDistance() * 16.0;
        Fade fade = new Fade(buffers);
        DepthOnly depth = new DepthOnly(buffers);
        dispatcher.setRenderShadow(false);   // 投影不投影子，脚下是光圈
        GuitarArmPoses.freezeTime(nanos);    // 两遍的扫弦姿势完全一样
        try {
            SET.forEach(p -> {
                double dx = p.getX() - cam.x, dy = p.getY() - cam.y, dz = p.getZ() - cam.z;
                if (dx * dx + dy * dy + dz * dz > maxDist * maxDist) return;
                // 便宜的剔除：在镜头所在平面后面 2 格以外的看不见（近处不剔，免得转头时身体边缘闪）
                if (dx * look.x + (dy + 1) * look.y + dz * look.z < -2) return;
                // 镜头靠近 / 在投影里面时淡掉（刚录完投影就站在录音者身上）
                float alpha = alphaAt(distanceToBox(cam, p.getBoundingBox()));
                if (drawsColor(alpha)) {
                    int light = dispatcher.getPackedLightCoords(p, partialTick);
                    if (drawsDepth(alpha)) {
                        // 第一遍只写深度，并且马上画掉（深度要在颜色那遍之前就位）
                        dispatcher.render(p, dx, dy, dz, p.getYRot(), partialTick, poseStack, depth, light);
                        depth.flush();
                    }
                    fade.alpha = alpha;
                    dispatcher.render(p, dx, dy, dz, p.getYRot(), partialTick, poseStack, fade, light);
                }
                ring(poseStack, buffers, dx, dy, dz, p.ringColor());
            });
        } finally {
            GuitarArmPoses.unfreezeTime();
            dispatcher.setRenderShadow(true);
        }
        buffers.endLastBatch();   // 共享缓冲里的（皮肤、光圈）现在就画；固定缓冲（物品图集）跟原版一起画
    }

    /** 镜头离投影包围盒这么近（格）以内完全看不见；再往外 {@link #FADE_SPAN} 格内淡入到 {@link #ALPHA}。 */
    static final double FADE_NEAR = 0.3, FADE_SPAN = 0.6;

    /**
     * 纯函数：镜头离投影包围盒 d 格时的不透明度 = ALPHA × clamp((d − 0.3) / 0.6, 0, 1)。
     * 刚录完时投影就站在录音者身上（镜头在它肚子里），不淡掉的话半透明的头会糊满屏幕。
     */
    static float alphaAt(double d) {
        double k = (d - FADE_NEAR) / FADE_SPAN;
        return k >= 1 ? ALPHA : k <= 0 ? 0f : (float) (ALPHA * k);
    }

    /** 纯函数：点到轴对齐包围盒的距离（在盒子里为 0）。 */
    static double distanceToBox(Vec3 p, net.minecraft.world.phys.AABB b) {
        double dx = Math.max(Math.max(b.minX - p.x, 0), p.x - b.maxX);
        double dy = Math.max(Math.max(b.minY - p.y, 0), p.y - b.maxY);
        double dz = Math.max(Math.max(b.minZ - p.z, 0), p.z - b.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 纯函数：要不要画颜色那遍（完全透明就两遍都不画）。 */
    static boolean drawsColor(float alpha) { return alpha > 0f; }

    /**
     * 纯函数：要不要画只写深度的第一遍——只有差不多不透明（≥ 0.95 × ALPHA）时才画；
     * 淡出中的身体写了深度却画得很淡，会在后面的东西上挖出一个洞。
     */
    static boolean drawsDepth(float alpha) { return alpha >= 0.95f * ALPHA; }

    /** 纯函数：哪些几何参与只写深度的第一遍——模型的四边形（皮肤、吉他、背带都是 NEW_ENTITY 格式）；名字牌文字、碰撞箱线不参与。 */
    static boolean wantsDepthPrepass(VertexFormat format, VertexFormat.Mode mode) {
        return format == DefaultVertexFormat.NEW_ENTITY && mode == VertexFormat.Mode.QUADS;
    }

    /** 第一遍：模型几何换成"同样的状态、只写深度"的渲染类型；其余几何丢掉。 */
    private static final class DepthOnly implements MultiBufferSource {
        private static final VertexConsumer DISCARD = new Discard();
        private final MultiBufferSource.BufferSource inner;
        private final java.util.LinkedHashSet<RenderType> used = new java.util.LinkedHashSet<>();

        DepthOnly(MultiBufferSource.BufferSource inner) { this.inner = inner; }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            RenderType t = type.sortOnUpload() ? type : TRANSLUCENT.getOrDefault(type, type);
            if (!wantsDepthPrepass(t.format(), t.mode())) return DISCARD;
            RenderType d = Types.depthOnly(t);
            used.add(d);
            return inner.getBuffer(d);
        }

        void flush() {
            for (RenderType t : used) inner.endBatch(t);
            used.clear();
        }
    }

    /** 丢掉所有顶点。 */
    private static final class Discard implements VertexConsumer {
        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    /**
     * 自己的渲染类型。原版的 RenderType.create 在 Fabric（原版访问权限）上不可见，所以直接用 RenderType 的公开构造函数，
     * 状态由原版的状态片段组合（这些片段是 protected，子类里能用）。不需要访问加宽。
     */
    private abstract static class Types extends RenderType {
        private Types() { super("riffcraft_types", DefaultVertexFormat.POSITION, VertexFormat.Mode.QUADS, 0, false, false, () -> {}, () -> {}); }

        /** 光圈：position_tex_color（只丢弃 alpha = 0）、半透明混合、只写颜色（不写深度）、深度测试 ≤、不剔背面。 */
        static final RenderType RING_TYPE = composite("riffcraft_projection_ring", DefaultVertexFormat.POSITION_TEX_COLOR, 256,
                new TextureStateShard(RING, false, false), new ShaderStateShard(GameRenderer::getPositionTexColorShader),
                TRANSLUCENT_TRANSPARENCY, LEQUAL_DEPTH_TEST, NO_CULL, COLOR_WRITE);

        private static final Map<RenderType, RenderType> DEPTH = new HashMap<>();

        /** 与 base 同样的状态（贴图、着色器的 alpha 丢弃、剔除、深度测试），但不写颜色、写深度。 */
        static RenderType depthOnly(RenderType base) {
            return DEPTH.computeIfAbsent(base, b -> new RenderType("riffcraft_projection_depth", b.format(), b.mode(),
                    b.bufferSize(), false, false, () -> {
                        b.setupRenderState();
                        DEPTH_WRITE.setupRenderState();
                    }, () -> {
                        DEPTH_WRITE.clearRenderState();
                        b.clearRenderState();
                    }) {});
        }

        private static RenderType composite(String name, VertexFormat format, int size, RenderStateShard... shards) {
            return new RenderType(name, format, VertexFormat.Mode.QUADS, size, false, true, () -> {
                for (RenderStateShard s : shards) s.setupRenderState();
            }, () -> {
                for (int i = shards.length - 1; i >= 0; i--) shards[i].clearRenderState();
            }) {};
        }
    }

    /** 脚下的光圈：水平的一块贴图，略高于地面免得 z-fighting。 */
    private static void ring(PoseStack poseStack, MultiBufferSource buffers, double x, double y, double z, int color) {
        int c = color == 0 ? RING_DEFAULT : color;
        // 克制：吉他颜色和白色各一半，别太艳
        int r = (((c >> 16) & 0xFF) + 255) / 2, g = (((c >> 8) & 0xFF) + 255) / 2, b = ((c & 0xFF) + 255) / 2;
        int a = Math.round(255 * RING_ALPHA);
        float h = RING_SIZE / 2;
        poseStack.pushPose();
        poseStack.translate(x, y + 0.02, z);
        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vc = buffers.getBuffer(Types.RING_TYPE);
        vertex(vc, pose, -h, -h, 0, 0, r, g, b, a);
        vertex(vc, pose, -h, h, 0, 1, r, g, b, a);
        vertex(vc, pose, h, h, 1, 1, r, g, b, a);
        vertex(vc, pose, h, -h, 1, 0, r, g, b, a);
        poseStack.popPose();
    }

    private static void vertex(VertexConsumer vc, PoseStack.Pose pose, float x, float z, float u, float v,
                               int r, int g, int b, int a) {
        vc.addVertex(pose, x, 0, z).setUv(u, v).setColor(r, g, b, a);   // POSITION_TEX_COLOR：满亮度，不受光照
    }

    /** 半透明包装：换渲染类型 + 顶点 alpha × 这个投影的不透明度（{@link #alphaAt}，最多 ALPHA）。 */
    private static final class Fade implements MultiBufferSource {
        private final MultiBufferSource inner;
        float alpha = ALPHA;

        Fade(MultiBufferSource inner) { this.inner = inner; }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            RenderType t = type.sortOnUpload() ? type : TRANSLUCENT.getOrDefault(type, type);
            return new AlphaConsumer(inner.getBuffer(t), alpha);
        }
    }

    /** 只改颜色的 alpha，其余原样转发。 */
    private record AlphaConsumer(VertexConsumer out, float alpha) implements VertexConsumer {
        @Override public VertexConsumer addVertex(float x, float y, float z) { out.addVertex(x, y, z); return this; }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            out.setColor(r, g, b, Math.round(a * alpha));
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) { out.setUv(u, v); return this; }

        @Override public VertexConsumer setUv1(int u, int v) { out.setUv1(u, v); return this; }

        @Override public VertexConsumer setUv2(int u, int v) { out.setUv2(u, v); return this; }

        @Override public VertexConsumer setNormal(float x, float y, float z) { out.setNormal(x, y, z); return this; }
    }
}
