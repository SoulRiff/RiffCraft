package dev.riffcraft.client.render;

import dev.riffcraft.client.play.RemotePlayStates;
import dev.riffcraft.jam.play.SongPlayback.ProjectionState;
import dev.riffcraft.jam.song.GuitarLook;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** 投影的纯逻辑：时间线 → 姿势、皮肤回退顺序与校验、外观 ↔ 手持琴的映射、投影的生命周期（不渲染）。 */
class ProjectionStateTest {

    static byte[] png(int w, int h, int size) {
        ByteBuffer b = ByteBuffer.allocate(Math.max(size, 33));
        b.put(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        b.putInt(13).put(new byte[]{'I', 'H', 'D', 'R'}).putInt(w).putInt(h);
        return b.array();
    }

    static TrackMeta meta(UUID id, byte[] skin, String textures, String guitar, int strap) {
        return new TrackMeta(id, UUID.randomUUID(), "Kai", "sha", 100, 96_000, 1f, false, false, new Vec3(1, 0, -2), 25f,
                guitar, 0xAA3322, strap, true, skin, textures, true);
    }

    static ProjectionState state(TrackMeta m, boolean playing, int level, float yaw, float body, float pitch, Vec3 pos) {
        return new ProjectionState(m, new TimelineFrame(0, playing, (byte) level, 0f, yaw, pitch, body, Vec3.ZERO), pos);
    }

    // ---------------- 姿势

    @Test void poseFollowsTimeline() {
        TrackMeta m = meta(UUID.randomUUID(), new byte[0], "", "", -1);
        ProjectionPose p = ProjectionPose.of(state(m, true, 12, 91f, 80f, -15f, new Vec3(10.5, 64, -3.25)));
        assertEquals(10.5, p.x());
        assertEquals(64, p.y());
        assertEquals(-3.25, p.z());
        assertEquals(91f, p.headYaw(), "头跟录下的视角");
        assertEquals(80f, p.bodyYaw(), "身体跟录下的身体朝向");
        assertEquals(-15f, p.pitch());
        assertTrue(p.playing());
        assertEquals(12, p.level(), "电平原样交给扫弦动画（0～15）");

        ProjectionPose idle = ProjectionPose.of(state(m, false, 0, 0f, 0f, 0f, Vec3.ZERO));
        assertFalse(idle.playing());
        assertEquals(0, idle.level());
        // 电平钳到 0～15（字节可能是负数）
        assertEquals(15, ProjectionPose.of(state(m, true, 99, 0, 0, 0, Vec3.ZERO)).level());
        assertEquals(0, ProjectionPose.of(state(m, true, -3, 0, 0, 0, Vec3.ZERO)).level());
    }

    // ---------------- 皮肤

    /** 假后端：记录注册 / 释放，textures 属性的加载由测试手动完成。 */
    static final class FakeBackend implements ProjectionSkin.Backend {
        final List<ResourceLocation> uploaded = new ArrayList<>();
        final List<ResourceLocation> released = new ArrayList<>();
        final CompletableFuture<ResourceLocation> loading = new CompletableFuture<>();
        int loads;
        boolean failDecode;
        static final ResourceLocation DEFAULT = ResourceLocation.fromNamespaceAndPath("minecraft", "default");
        static final ResourceLocation FROM_PROPERTY = ResourceLocation.fromNamespaceAndPath("minecraft", "skins/abc");

        @Override public ResourceLocation upload(ResourceLocation name, byte[] png) {
            if (failDecode) return null;
            uploaded.add(name);
            return name;
        }

        @Override public void release(ResourceLocation loc) { released.add(loc); }

        @Override public CompletableFuture<ResourceLocation> load(UUID recorder, String name, String textures) {
            loads++;
            return loading;
        }

        @Override public ResourceLocation fallback(UUID recorder) { return DEFAULT; }
    }

    static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath("riffcraft", "projection_skin/t0");

    @Test void skinFallbackOrder() {
        // 1) 录下的 PNG 优先（有属性也不用）
        FakeBackend b = new FakeBackend();
        ProjectionSkin s = new ProjectionSkin(b, NAME, UUID.randomUUID(), png(64, 64, 200), "prop");
        assertEquals(ProjectionSkin.Source.PNG, s.source());
        assertEquals(NAME, s.texture());
        assertEquals(0, b.loads);

        // 2) 没有 PNG → textures 属性（异步：完成前先用默认皮肤）
        b = new FakeBackend();
        s = new ProjectionSkin(b, NAME, UUID.randomUUID(), new byte[0], "prop");
        assertEquals(ProjectionSkin.Source.TEXTURES, s.source());
        assertEquals(FakeBackend.DEFAULT, s.texture(), "加载完之前是默认皮肤");
        b.loading.complete(FakeBackend.FROM_PROPERTY);
        assertEquals(FakeBackend.FROM_PROPERTY, s.texture());
        assertTrue(b.uploaded.isEmpty());

        // 属性加载失败：一直是默认皮肤
        b = new FakeBackend();
        s = new ProjectionSkin(b, NAME, UUID.randomUUID(), new byte[0], "prop");
        b.loading.completeExceptionally(new RuntimeException("offline"));
        assertEquals(FakeBackend.DEFAULT, s.texture());

        // 3) 都没有 → 默认皮肤
        b = new FakeBackend();
        s = new ProjectionSkin(b, NAME, UUID.randomUUID(), new byte[0], "");
        assertEquals(ProjectionSkin.Source.DEFAULT, s.source());
        assertEquals(FakeBackend.DEFAULT, s.texture());

        // PNG 解码失败 → 退到属性
        b = new FakeBackend();
        b.failDecode = true;
        s = new ProjectionSkin(b, NAME, UUID.randomUUID(), png(64, 64, 200), "prop");
        assertEquals(ProjectionSkin.Source.TEXTURES, s.source());
    }

    @Test void rejectsNon64Skin() {
        assertEquals(ProjectionSkin.Source.DEFAULT, ProjectionSkin.choose(png(128, 128, 200), ""), "HD 皮肤不收");
        assertEquals(ProjectionSkin.Source.TEXTURES, ProjectionSkin.choose(png(64, 16, 200), "prop"));
        assertEquals(ProjectionSkin.Source.DEFAULT, ProjectionSkin.choose(png(64, 64, 16385), ""), "超过 16 KB 不收");
        byte[] notPng = png(64, 64, 100);
        notPng[1] = 'X';
        assertEquals(ProjectionSkin.Source.DEFAULT, ProjectionSkin.choose(notPng, ""));
        assertEquals(ProjectionSkin.Source.PNG, ProjectionSkin.choose(png(64, 32, 100), ""), "旧式 64×32 收（渲染前转换）");
        assertEquals(ProjectionSkin.Source.PNG, ProjectionSkin.choose(png(64, 64, 16384), ""));
        // 不合格的 PNG 不会被上传
        FakeBackend b = new FakeBackend();
        new ProjectionSkin(b, NAME, UUID.randomUUID(), png(128, 128, 200), "");
        assertTrue(b.uploaded.isEmpty());
        // 解码后的像素尺寸再查一次（IHDR 之外的保险）
        assertNull(ProjectionSkin.toModern(new int[128 * 128], 128, 128));
        assertNull(ProjectionSkin.toModern(new int[64 * 16], 64, 16));
    }

    /** 64×32 旧皮肤：与原版 HttpTexture.processLegacySkin 相同——补出下半张（腿、左臂镜像），底层不透明。 */
    @Test void legacySkinConvertedLikeVanilla() {
        int[] px = new int[64 * 32];
        for (int y = 0; y < 32; y++) for (int x = 0; x < 64; x++) px[y * 64 + x] = (x << 8) | y;   // alpha 0，带坐标
        int[] out = ProjectionSkin.toModern(px, 64, 32);
        assertEquals(64 * 64, out.length);
        // 右腿顶面 (4,16) 4×4 → 左腿顶面 (20,48)，水平镜像：目标 (20,48) 来自源 (7,16)
        assertEquals((7 << 8) | 16, out[48 * 64 + 20] & 0xFFFFFF);
        // 头部底层（0,0）～（32,16）不透明
        assertEquals(0xFF, out[0] >>> 24);
        // 帽子层（32,0）～（64,32）整块全不透明时才做 Notch 透明修正；这里原本全透明，保持
        assertEquals(0, out[40] >>> 24);
        // 下半张身体底层不透明
        assertEquals(0xFF, out[50 * 64 + 20] >>> 24);
        // 64×64 原样（只修底层 alpha）
        int[] full = new int[64 * 64];
        int[] same = ProjectionSkin.toModern(full, 64, 64);
        assertEquals(64 * 64, same.length);
        assertEquals(0xFF, same[20 * 64 + 20] >>> 24, "身体底层");
        assertEquals(0, same[40 * 64 + 20] >>> 24, "外套层保持透明");
    }

    // ---------------- 外观 ↔ 手持琴

    /** 假"注册表"：物品 id → 是否旧式、配色。 */
    record FakeItem(boolean legacy, int[] colors) {}

    static final Map<String, FakeItem> ITEMS = Map.of(
            "riffcraft:guitar_strat_red", new FakeItem(false, new int[]{0xCC2222, 0x111111}),
            "riffcraft:guitar_plain", new FakeItem(false, new int[0]),
            "riffcraft:electric_guitar", new FakeItem(true, null));

    /** 模拟在物品上落实 StackSpec 后再用 RecordClient 的正向映射读回来。 */
    static GuitarLook roundTrip(GuitarLook look) {
        if (look.guitarId().isEmpty()) return GuitarLook.forward("", false, null, -1, false);
        FakeItem it = ITEMS.get(look.guitarId());
        GuitarLook.StackSpec spec = look.stackSpec(it.legacy());
        assertEquals(look.guitarId(), spec.itemId());
        return GuitarLook.forward(spec.itemId(), it.legacy(), it.colors(), spec.strapId(), spec.setStrings());
    }

    @Test void lookRoundTripsThroughHeldStack() {
        for (String id : ITEMS.keySet()) {
            FakeItem it = ITEMS.get(id);
            for (int strap = -1; strap < 16; strap++) {
                for (boolean strings : new boolean[]{false, true}) {
                    GuitarLook recorded = GuitarLook.forward(id, it.legacy(), it.colors(), strap, strings);
                    assertEquals(recorded, roundTrip(recorded), id + " strap " + strap + " strings " + strings);
                }
            }
        }
        assertEquals(GuitarLook.NONE, GuitarLook.forward("", false, null, -1, false));
        assertEquals(GuitarLook.NONE, roundTrip(GuitarLook.NONE));
        // 正向映射的细节（与 TrackMeta 的 javadoc 一致）
        GuitarLook red = GuitarLook.forward("riffcraft:guitar_strat_red", false, new int[]{0xCC2222}, 4, false);
        assertEquals(0xCC2222, red.color());
        assertEquals(4, red.strapColor());
        assertFalse(red.strung());
        assertTrue(GuitarLook.forward("riffcraft:electric_guitar", true, null, -1, false).strung(), "旧式吉他天生有弦");
        assertEquals(0, GuitarLook.forward("riffcraft:electric_guitar", true, null, -1, false).color());
        assertFalse(new GuitarLook("riffcraft:electric_guitar", 0, -1, true).stackSpec(true).setStrings(),
                "旧式吉他不设琴弦组件");
        assertEquals(-1, new GuitarLook("x:y", 0, 99, false).stackSpec(false).strapId(), "非法背带颜色不设");
        // TrackMeta 上取外观
        TrackMeta m = meta(UUID.randomUUID(), new byte[0], "", "riffcraft:guitar_plain", 3);
        assertEquals(new GuitarLook("riffcraft:guitar_plain", 0xAA3322, 3, true), GuitarLook.of(m));
    }

    // ---------------- 生命周期

    /** 假投影：像 ProjectionPlayer 一样持有一份皮肤，释放时关掉它。 */
    static final class FakeProjection implements ProjectionSet.Handle {
        static int nextId = -100;
        final int id = nextId--;
        final ProjectionSkin skin;
        ProjectionPose last;
        boolean released;

        FakeProjection(FakeBackend b, TrackMeta m) {
            skin = new ProjectionSkin(b, ResourceLocation.fromNamespaceAndPath("riffcraft", "projection_skin/" + id * -1),
                    m.recorder(), m.skinPng(), m.skinTextures());
        }

        @Override public int entityId() { return id; }
        @Override public void follow(ProjectionPose p) { last = p; }
        @Override public void release() {
            released = true;
            skin.close();
        }
    }

    @Test void lifecycleRegistersAndReleases() {
        FakeBackend backend = new FakeBackend();
        RemotePlayStates states = new RemotePlayStates();
        List<FakeProjection> made = new ArrayList<>();
        ProjectionSet<FakeProjection> set = new ProjectionSet<>(m -> {
            FakeProjection p = new FakeProjection(backend, m);
            made.add(p);
            return p;
        }, new ProjectionSet.PlayStates() {
            @Override public void put(int id, boolean playing, int level) { states.put(id, playing, level, 0); }
            @Override public void remove(int id) { states.remove(id); }
        });

        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        TrackMeta ma = meta(a, png(64, 64, 100), "", "", -1);
        TrackMeta mb = meta(b, new byte[0], "", "", -1);
        set.sync(List.of(state(ma, true, 15, 10f, 5f, 0f, Vec3.ZERO), state(mb, false, 0, 0f, 0f, 0f, Vec3.ZERO)));
        assertEquals(2, set.size());
        FakeProjection pa = made.get(0), pb = made.get(1);
        assertTrue(states.playing(pa.id, 0), "按投影自己的实体 id 登记演奏状态");
        assertEquals(1f, states.level(pa.id, 0));
        assertFalse(states.playing(pb.id, 0));
        assertEquals(10f, pa.last.headYaw());
        assertEquals(List.of(pa.skin.texture()), backend.uploaded, "只有带 PNG 的那条注册了贴图");

        // 同一条音轨（只改音量）不重建
        set.sync(List.of(state(ma.withVolume(0.5f), true, 8, 20f, 5f, 0f, Vec3.ZERO), state(mb, false, 0, 0f, 0f, 0f, Vec3.ZERO)));
        assertEquals(2, made.size());
        assertEquals(8 / 15f, states.level(pa.id, 0), 1e-6);

        // 音轨没了：注销演奏状态、释放贴图
        set.sync(List.of(state(mb, false, 0, 0f, 0f, 0f, Vec3.ZERO)));
        assertEquals(1, set.size());
        assertTrue(pa.released);
        assertFalse(states.playing(pa.id, 0));
        assertEquals(0f, states.level(pa.id, 0));
        assertEquals(backend.uploaded, backend.released, "注册过的贴图都释放了");

        // 外观变了（皮肤后到）：旧的释放，新建一个
        TrackMeta mb2 = meta(b, png(64, 32, 100), "", "", -1);
        set.sync(List.of(state(mb2, false, 0, 0f, 0f, 0f, Vec3.ZERO)));
        assertEquals(3, made.size());
        assertTrue(pb.released);
        FakeProjection pb2 = made.get(2);

        // 回放没了 / 换世界：全部清掉
        set.clear();
        assertEquals(0, set.size());
        assertTrue(pb2.released);
        assertEquals(backend.uploaded, backend.released);
        // 关两次不重复释放
        pb2.skin.close();
        assertEquals(backend.uploaded.size(), backend.released.size());
    }

    @Test void asyncSkinAfterCloseIsIgnored() {
        FakeBackend b = new FakeBackend();
        ProjectionSkin s = new ProjectionSkin(b, NAME, UUID.randomUUID(), new byte[0], "prop");
        s.close();
        b.loading.complete(FakeBackend.FROM_PROPERTY);
        assertTrue(b.released.isEmpty(), "SkinManager 的贴图归它自己管，不释放");
    }
}
