package dev.riffcraft.client.render;

import dev.riffcraft.jam.record.RecorderSkin;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 一个投影的皮肤贴图（只在渲染线程用）。回退顺序：
 * <ol>
 * <li>录下的 PNG（只收 64×64 / 64×32 且 ≤ 16 KB，与录音端、服务器同一个校验）：解码、旧式 64×32 按原版规则转成 64×64，
 *     注册成本投影独占的 DynamicTexture（名字每个实例唯一）；{@link #close} 时释放；</li>
 * <li>GameProfile 的 textures 属性：交给 SkinManager 异步加载（贴图归 SkinManager 管，不释放），加载完之前先用默认皮肤；</li>
 * <li>按录音者 UUID 选的默认皮肤。</li>
 * </ol>
 * 和 Minecraft 打交道的部分（解码上传、释放、SkinManager、默认皮肤）都在 {@link Backend} 后面，这样生命周期能脱离客户端测试。
 */
public final class ProjectionSkin implements AutoCloseable {
    public enum Source { PNG, TEXTURES, DEFAULT }

    /** 与 Minecraft 的接缝（真实实现见 ProjectionPlayer）。 */
    public interface Backend {
        /** 渲染线程：解码已校验过的 PNG、转换旧式皮肤、注册为名为 name 的贴图；失败返回 null（不留下贴图）。 */
        ResourceLocation upload(ResourceLocation name, byte[] png);

        /** 渲染线程：释放 {@link #upload} 注册的贴图。 */
        void release(ResourceLocation loc);

        /** 按 textures 属性异步加载皮肤（SkinManager.getOrLoad），完成时给出贴图位置。 */
        CompletableFuture<ResourceLocation> load(UUID recorder, String name, String textures);

        /** 按 UUID 的默认皮肤。 */
        ResourceLocation fallback(UUID recorder);
    }

    private final Backend backend;
    private final UUID recorder;
    private final Source source;
    private ResourceLocation owned;                       // 自己注册的贴图（PNG 路径），close 时释放
    private CompletableFuture<ResourceLocation> loading;  // textures 属性路径
    private boolean closed;

    /** 渲染线程构造（PNG 路径会在这里解码上传）。 */
    public ProjectionSkin(Backend backend, ResourceLocation name, UUID recorder, byte[] png, String textures) {
        this.backend = backend;
        this.recorder = recorder;
        Source s = choose(png, textures);
        if (s == Source.PNG) {
            owned = backend.upload(name, png);
            if (owned == null) s = choose(new byte[0], textures);   // 解码失败：退到下一级
        }
        if (s == Source.TEXTURES) loading = backend.load(recorder, name.getPath(), textures);
        this.source = s;
    }

    /** 纯函数：按回退顺序该用哪一种来源（PNG 不合格就当没有）。 */
    public static Source choose(byte[] png, String textures) {
        if (RecorderSkin.acceptPng(png).length > 0) return Source.PNG;
        if (textures != null && !textures.isEmpty()) return Source.TEXTURES;
        return Source.DEFAULT;
    }

    public Source source() { return source; }

    /** 当前该画的贴图：属性路径在加载完之前（或失败时）是默认皮肤。 */
    public ResourceLocation texture() {
        if (owned != null) return owned;
        if (loading != null && loading.isDone() && !loading.isCompletedExceptionally()) {
            ResourceLocation r = loading.getNow(null);
            if (r != null) return r;
        }
        return backend.fallback(recorder);
    }

    /** 渲染线程：释放自己注册的贴图（只释放一次）。异步加载的结果归 SkinManager，不管。 */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (owned != null) backend.release(owned);
        owned = null;
        loading = null;
    }

    /**
     * 纯函数：与原版 HttpTexture.processLegacySkin 相同的处理。px 为按行排列的像素（alpha 在最高 8 位，其余通道原样搬运），
     * 只收宽 64、高 32 或 64；返回新的 64×64 数组，尺寸不对返回 null。
     * 64×32：补出下半张（左腿、左臂由右侧镜像）、帽子层整块不透明时清成透明（Notch 透明修正）；
     * 两种尺寸都把底层（头、身体、四肢）设为不透明——玩家模型用半透明渲染类型，底层残留的 alpha 会让皮肤透洞。
     */
    public static int[] toModern(int[] px, int w, int h) {
        if (w != 64 || (h != 32 && h != 64) || px == null || px.length != w * h) return null;
        int[] o = new int[64 * 64];
        System.arraycopy(px, 0, o, 0, px.length);
        boolean legacy = h == 32;
        if (legacy) {
            copyRect(o, 4, 16, 16, 32, 4, 4);
            copyRect(o, 8, 16, 16, 32, 4, 4);
            copyRect(o, 0, 20, 24, 32, 4, 12);
            copyRect(o, 4, 20, 16, 32, 4, 12);
            copyRect(o, 8, 20, 8, 32, 4, 12);
            copyRect(o, 12, 20, 16, 32, 4, 12);
            copyRect(o, 44, 16, -8, 32, 4, 4);
            copyRect(o, 48, 16, -8, 32, 4, 4);
            copyRect(o, 40, 20, 0, 32, 4, 12);
            copyRect(o, 44, 20, -8, 32, 4, 12);
            copyRect(o, 48, 20, -16, 32, 4, 12);
            copyRect(o, 52, 20, -8, 32, 4, 12);
        }
        setNoAlpha(o, 0, 0, 32, 16);
        if (legacy) notchTransparencyHack(o, 32, 0, 64, 32);
        setNoAlpha(o, 0, 16, 64, 32);
        setNoAlpha(o, 16, 48, 48, 64);
        return o;
    }

    /** NativeImage.copyRect(xFrom, yFrom, dx, dy, w, h, mirrorX = true, mirrorY = false)。 */
    private static void copyRect(int[] o, int xFrom, int yFrom, int dx, int dy, int w, int h) {
        for (int i = 0; i < h; i++) {
            for (int j = 0; j < w; j++) {
                int k = w - 1 - j;
                o[(yFrom + dy + i) * 64 + xFrom + dx + k] = o[(yFrom + i) * 64 + xFrom + j];
            }
        }
    }

    /** 区域 [x0, x1) × [y0, y1) 的 alpha 设为 255。 */
    private static void setNoAlpha(int[] o, int x0, int y0, int x1, int y1) {
        for (int x = x0; x < x1; x++) for (int y = y0; y < y1; y++) o[y * 64 + x] |= 0xFF000000;
    }

    /** 区域里有任何像素 alpha &lt; 128 就不动；否则整块清成透明。 */
    private static void notchTransparencyHack(int[] o, int x0, int y0, int x1, int y1) {
        for (int x = x0; x < x1; x++) for (int y = y0; y < y1; y++) if ((o[y * 64 + x] >>> 24) < 128) return;
        for (int x = x0; x < x1; x++) for (int y = y0; y < y1; y++) o[y * 64 + x] &= 0xFFFFFF;
    }
}
