package dev.riffcraft.jam.record;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecorderSkinTest {

    /** 只有 PNG 签名 + IHDR 头的"PNG"（服务器也只看文件头）。 */
    static byte[] png(int w, int h, int size) {
        ByteBuffer b = ByteBuffer.allocate(Math.max(size, 33));
        b.put(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        b.putInt(13).put(new byte[]{'I', 'H', 'D', 'R'}).putInt(w).putInt(h);
        return b.array();
    }

    @Test void acceptsOnly64x64Or64x32UpTo16k() {
        assertEquals(100, RecorderSkin.acceptPng(png(64, 64, 100)).length);
        assertEquals(100, RecorderSkin.acceptPng(png(64, 32, 100)).length);
        assertEquals(16384, RecorderSkin.acceptPng(png(64, 64, 16384)).length);
        assertEquals(0, RecorderSkin.acceptPng(png(64, 64, 16385)).length, "too big");
        assertEquals(0, RecorderSkin.acceptPng(png(128, 128, 100)).length, "HD skin");
        assertEquals(0, RecorderSkin.acceptPng(png(64, 16, 100)).length);
        byte[] notPng = png(64, 64, 100);
        notPng[1] = 'X';
        assertEquals(0, RecorderSkin.acceptPng(notPng).length);
        assertEquals(0, RecorderSkin.acceptPng(null).length);
        assertEquals(0, RecorderSkin.acceptPng(new byte[0]).length);
    }

    /** 与 SkinManager.TextureCache 的路径一致：sha1(哈希的 UTF-16 字符) 的前两位做子目录。 */
    @Test void cacheFileMatchesVanillaLayout() {
        Path root = Path.of("/assets/skins");
        String url = "http://textures.minecraft.net/texture/abc123";
        String sha = com.google.common.hash.Hashing.sha1().hashUnencodedChars("abc123").toString();
        assertEquals(root.resolve(sha.substring(0, 2)).resolve(sha), RecorderSkin.cacheFile(root, url));
        assertNull(RecorderSkin.cacheFile(root, null));
        assertNull(RecorderSkin.cacheFile(root, ""));
    }

    @Test void findsAssetsDirInLaunchArgs() {
        assertEquals(Path.of("/x/assets"), RecorderSkin.assetsDir(List.of("--username", "Kai", "--assetsDir", "/x/assets", "--foo")));
        assertNull(RecorderSkin.assetsDir(List.of("--username", "Kai")));
        assertNull(RecorderSkin.assetsDir(List.of("--assetsDir")));
        assertNull(RecorderSkin.assetsDir(List.of("--assetsDir", "bad\0path")), "invalid path: null, not an exception");
        assertNull(RecorderSkin.assetsDir(null));
    }
}
