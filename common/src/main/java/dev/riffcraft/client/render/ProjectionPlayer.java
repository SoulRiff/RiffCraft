package dev.riffcraft.client.render;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.blaze3d.platform.NativeImage;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.song.GuitarLook;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一条音轨的投影乐手：客户端专用的假玩家（只在渲染线程用）。
 * <ul>
 * <li><b>不加进世界</b>：只由 {@link ProjectionRenderer} 用 EntityRenderDispatcher 直接画，所以准星拾取、碰撞、攻击、
 *     实体列表都碰不到它（这些都只看世界里的实体）；另外 isPickable / isAttackable / isPushable 也都关掉，双保险。</li>
 * <li><b>身份</b>：GameProfile 用每个实例新随机的 UUID（绝不用录音者的 UUID，免得和真人玩家撞），名字 = 录音者名字；
 *     实体 id 用负数递减（服务器分配的实体 id 都是正数，不会撞），演奏状态按这个 id 登记在 RemoteStates 里。</li>
 * <li><b>和真人玩家同一条渲染路径</b>：副手 = 按 TrackMeta 构造的吉他（{@link GuitarLook#toStack()}），主手 = 拨片，
 *     所以 GuitarBodyLayer（抱琴、背带、琴上弦状态）与手臂姿势 mixin / 扩展（按弦、随电平扫弦）照常起作用。</li>
 * <li><b>皮肤</b>：见 {@link ProjectionSkin}（录下的 PNG → textures 属性 → 按录音者 UUID 的默认皮肤）；手臂模型按录下的 slimArms。</li>
 * </ul>
 */
public final class ProjectionPlayer extends RemotePlayer implements ProjectionSet.Handle {
    /** 投影的实体 id：负数递减。 */
    private static final AtomicInteger NEXT_ID = new AtomicInteger(-1_000_000);
    /** 皮肤贴图名的序号：同一条音轨重建投影时贴图名也不重复。 */
    private static final AtomicInteger NEXT_SKIN = new AtomicInteger();
    /** 所有皮肤部件都显示（帽子层、外套、袖子、裤腿）；默认 0 会只画底层。 */
    private static final byte ALL_PARTS = 0x7F;

    private final ProjectionSkin skin;
    private final PlayerSkin.Model model;
    private final int ringColor;
    private PlayerSkin cachedSkin;
    private final ProjectionPose.Walk walk = new ProjectionPose.Walk();

    public ProjectionPlayer(ClientLevel level, TrackMeta meta) {
        super(level, new GameProfile(UUID.randomUUID(), meta.recorderName().isEmpty() ? "?" : meta.recorderName()));
        setId(NEXT_ID.getAndDecrement());
        this.model = meta.slimArms() ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE;
        this.ringColor = meta.color();
        ResourceLocation name = RiffCraft.id("projection_skin/" + meta.id() + "_" + NEXT_SKIN.getAndIncrement());
        this.skin = new ProjectionSkin(SKINS, name, meta.recorder(), meta.skinPng(), meta.skinTextures());
        try {
            getEntityData().set(DATA_PLAYER_MODE_CUSTOMISATION, ALL_PARTS);
            ItemStack guitar = GuitarLook.of(meta).toStack();
            if (!guitar.isEmpty()) {
                setItemSlot(EquipmentSlot.OFFHAND, guitar);
                setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(ModRegistry.PICK.get()));
            }
        } catch (RuntimeException e) {
            skin.close();   // 构造失败：已经注册的皮肤贴图不能漏
            throw e;
        }
    }

    /** 录音时吉他的配色（0xRRGGBB，没有为 0）：脚下光圈按它染色。 */
    public int ringColor() { return ringColor; }

    @Override public int entityId() { return getId(); }

    /** 姿势每帧按时间线精确取值，所以"上一帧"的值也设成同一个，插值不再起作用。 */
    @Override
    public void follow(ProjectionPose p) {
        setPos(p.x(), p.y(), p.z());
        xo = xOld = p.x();
        yo = yOld = p.y();
        zo = zOld = p.z();
        setYRot(p.headYaw());
        yRotO = p.headYaw();
        setXRot(p.pitch());
        xRotO = p.pitch();
        yHeadRot = yHeadRotO = p.headYaw();
        yBodyRot = yBodyRotO = p.bodyYaw();
        // 原版按 tickCount + partialTick 做手臂的轻微呼吸摆动；不 tick 的实体要自己推进
        long t = level().getGameTime();
        tickCount = (int) t;
        // 录音时走动了：腿照远程玩家的方式摆（每个游戏刻按水平位移推进一次），不会滑着走。
        // 下蹲没有录（TimelineFrame 没有这个字段），投影一直站着。
        walk.onFrame(t, p.x(), p.z(), walkAnimation);
    }

    @Override public void release() { skin.close(); }

    @Override
    public PlayerSkin getSkin() {
        ResourceLocation tex = skin.texture();
        PlayerSkin c = cachedSkin;
        if (c == null || !c.texture().equals(tex)) cachedSkin = c = new PlayerSkin(tex, null, null, null, model, false);
        return c;
    }

    // 不查连接里的玩家列表（随机 UUID 本来也查不到）：没有游戏模式、不是旁观者
    @Override protected PlayerInfo getPlayerInfo() { return null; }

    @Override public boolean isSpectator() { return false; }

    @Override public boolean isCreative() { return false; }

    @Override public boolean isPickable() { return false; }

    @Override public boolean isAttackable() { return false; }

    @Override public boolean isPushable() { return false; }

    @Override public boolean canBeCollidedWith() { return false; }

    @Override public boolean hurt(DamageSource source, float amount) { return false; }

    /** ProjectionSkin 的真实后端（渲染线程）。 */
    static final ProjectionSkin.Backend SKINS = new ProjectionSkin.Backend() {
        @Override
        public ResourceLocation upload(ResourceLocation name, byte[] png) {
            NativeImage img = null;
            DynamicTexture tex = null;
            try {
                int[] out;
                try (NativeImage raw = NativeImage.read(png)) {
                    int w = raw.getWidth(), h = raw.getHeight();
                    int[] px = new int[w * h];
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = raw.getPixelRGBA(x, y);
                    out = ProjectionSkin.toModern(px, w, h);
                }
                if (out == null) return null;
                img = new NativeImage(64, 64, true);
                for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) img.setPixelRGBA(x, y, out[y * 64 + x]);
                // 在渲染线程构造：DynamicTexture 立即上传；构造成功后图归它管（release 时关掉）
                tex = new DynamicTexture(img);
                img = null;
                Minecraft.getInstance().getTextureManager().register(name, tex);
                return name;
            } catch (Exception e) {
                if (img != null) img.close();   // 失败：还没交给 DynamicTexture 的图自己关掉
                if (tex != null) tex.close();   // 注册失败：贴图（连同它的图）也关掉
                RiffCraft.LOG.debug("Cannot decode recorded skin for projection", e);
                return null;
            }
        }

        @Override
        public void release(ResourceLocation loc) { Minecraft.getInstance().getTextureManager().release(loc); }

        @Override
        public CompletableFuture<ResourceLocation> load(UUID recorder, String name, String textures) {
            GameProfile gp = new GameProfile(recorder, "projection");
            gp.getProperties().put("textures", new Property("textures", textures));
            return Minecraft.getInstance().getSkinManager().getOrLoad(gp).thenApply(PlayerSkin::texture);
        }

        @Override
        public ResourceLocation fallback(UUID recorder) { return DefaultPlayerSkin.get(recorder).texture(); }
    };
}
