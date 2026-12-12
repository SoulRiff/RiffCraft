package dev.riffcraft.jam.record;

import dev.riffcraft.jam.song.SongService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.PlayerSkin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 录音者皮肤（投影用）：本机玩家皮肤 PNG 原始字节（只从 SkinManager 的本地缓存文件读，不联网）、
 * GameProfile 的 textures 属性值、是否纤细手臂。PNG 只收 64×64 / 64×32 且 ≤ 16 KB（与服务器同一个校验），否则发空。
 * <p>缓存位置与原版 SkinManager.TextureCache 一致：{@code <assetsDir>/skins/<sha1 前两位>/<sha1>}，
 * sha1 是对贴图哈希（URL 最后一段）按 UTF-16 字符算的。assetsDir 原版不公开：先从加载器给的启动参数（Fabric）找
 * {@code --assetsDir}，再看进程参数，找不到就试 {@code <游戏目录>/assets}；都读不到就只发 textures 属性。
 */
public final class RecorderSkin {
    private RecorderSkin() {}

    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");

    /** 皮肤：PNG（可为空数组）、textures 属性（可为 ""）、纤细手臂。 */
    public record Skin(byte[] png, String textures, boolean slim) {}

    /** 纯函数：合格（PNG 签名 + IHDR 64×64 / 64×32、≤ 16 KB）就原样返回，否则返回空数组。 */
    public static byte[] acceptPng(byte[] png) {
        if (png == null || png.length == 0) return new byte[0];
        return SongService.skinOk(png) ? png : new byte[0];
    }

    /** 纯函数：皮肤 URL 对应的本地缓存文件；URL 为空返回 null。 */
    public static Path cacheFile(Path skinsRoot, String textureUrl) {
        if (textureUrl == null || textureUrl.isEmpty()) return null;
        String hash = textureUrl.substring(textureUrl.lastIndexOf('/') + 1);
        int dot = hash.lastIndexOf('.');   // 与 MinecraftProfileTexture.getHash（去扩展名的文件名）一致
        if (dot >= 0) hash = hash.substring(0, dot);
        if (hash.isEmpty()) return null;
        String sha = com.google.common.hash.Hashing.sha1().hashUnencodedChars(hash).toString();
        return skinsRoot.resolve(sha.length() > 2 ? sha.substring(0, 2) : "xx").resolve(sha);
    }

    /** 纯函数：启动参数里 --assetsDir 的值；没有、或不是合法路径都返回 null（不抛异常）。 */
    public static Path assetsDir(List<String> args) {
        if (args == null) return null;
        for (int i = 0; i + 1 < args.size(); i++) {
            if (!"--assetsDir".equals(args.get(i))) continue;
            try {
                return Path.of(args.get(i + 1));
            } catch (RuntimeException e) {   // InvalidPathException 等
                return null;
            }
        }
        return null;
    }

    /** 主线程：读本机玩家的皮肤（读一个 ≤ 16 KB 的本地文件；任何失败都退化为空 PNG）。 */
    public static Skin capture(Minecraft mc) {
        if (mc.player == null) return new Skin(new byte[0], "", false);
        PlayerSkin skin = mc.player.getSkin();
        boolean slim = skin.model() == PlayerSkin.Model.SLIM;
        String textures = "";
        try {
            var props = mc.player.getGameProfile().getProperties().get("textures");
            if (!props.isEmpty()) textures = props.iterator().next().value();
        } catch (Throwable t) {
            LOG.debug("No textures property for recorder skin", t);
        }
        if (textures.length() > dev.riffcraft.jam.net.SongPayloads.MAX_SKIN_TEXTURES) textures = "";
        return new Skin(readPng(mc, skin.textureUrl()), textures, slim);
    }

    private static byte[] readPng(Minecraft mc, String url) {
        if (url == null) return new byte[0];
        try {
            // 先问加载器（Fabric 有 getLaunchArguments），再看进程参数（Windows 上常常拿不到），最后猜 <游戏目录>/assets
            Path assets = assetsDir(dev.riffcraft.platform.Platform.get().launchArguments());
            if (assets == null) {
                var args = ProcessHandle.current().info().arguments();
                if (args.isPresent()) assets = assetsDir(List.of(args.get()));
            }
            if (assets == null) assets = mc.gameDirectory.toPath().resolve("assets");
            Path f = cacheFile(assets.resolve("skins"), url);
            if (f == null || !Files.isRegularFile(f) || Files.size(f) > SongService.MAX_SKIN_BYTES) return new byte[0];
            return acceptPng(Files.readAllBytes(f));
        } catch (Throwable t) {
            LOG.debug("Cannot read cached skin for recording", t);
            return new byte[0];
        }
    }
}
