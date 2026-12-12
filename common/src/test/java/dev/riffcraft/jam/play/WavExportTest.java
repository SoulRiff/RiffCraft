package dev.riffcraft.jam.play;

import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WavExportTest {
    static final float YAW_SOUTH = 0f;   // 听者面朝 +Z：右手 = −X

    static TrackMeta meta(float volume, boolean muted, boolean solo, Vec3 offset) {
        return new TrackMeta(UUID.randomUUID(), new UUID(0, 1), "p", "ab", 10, 10, volume, muted, solo, offset, 0f,
                "", 0, -1, true, null, "", false);
    }

    static WavExport.Input input(TrackMeta m, int start, float... pcm) {
        return new WavExport.Input(m, new TrackCache.Decoded("ab", start, pcm, List.of(), null, ""));
    }

    static float[] constant(int n, float v) {
        float[] a = new float[n];
        java.util.Arrays.fill(a, v);
        return a;
    }

    static byte[] wav(float[] stereo) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        WavExport.writeWav(out, stereo, 1f);
        return out.toByteArray();
    }

    static short frameSample(byte[] wav, int frame, int channel) {
        return ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).getShort(44 + frame * 4 + channel * 2);
    }

    @Test
    void wavHeaderAndLength() throws IOException {
        int frames = 1000;
        byte[] w = wav(new float[frames * 2]);
        ByteBuffer b = ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(44 + frames * 4, w.length);
        assertEquals("RIFF", new String(w, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals(36 + frames * 4, b.getInt(4));
        assertEquals("WAVE", new String(w, 8, 4, java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals("fmt ", new String(w, 12, 4, java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals(16, b.getInt(16));
        assertEquals(1, b.getShort(20));          // PCM
        assertEquals(2, b.getShort(22));          // 立体声
        assertEquals(48000, b.getInt(24));
        assertEquals(48000 * 4, b.getInt(28));    // 字节率
        assertEquals(4, b.getShort(32));          // 块对齐
        assertEquals(16, b.getShort(34));         // 16 bit
        assertEquals("data", new String(w, 36, 4, java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals(frames * 4, b.getInt(40));
    }

    @Test
    void mixLengthIsExactlyOneLoop() {
        long loop = 96_000;   // 120 BPM、1 小节
        float[] mix = WavExport.mix(List.of(input(meta(1f, false, false, Vec3.ZERO), 0, constant(200_000, 0.1f))), loop, YAW_SOUTH);
        assertEquals(loop * 2, mix.length);   // 超出 loop 的部分不导出
    }

    @Test
    void sanitizesFileName() {
        assertEquals("song", WavExport.sanitizeName(""));
        assertEquals("song", WavExport.sanitizeName(null));
        assertEquals("song", WavExport.sanitizeName(" .. . "));
        assertEquals("evil", WavExport.sanitizeName("../../evil"));
        assertEquals("abcdefghi", WavExport.sanitizeName("a\\b/c:d*e?f\"g<h>i|"));
        assertEquals("ab", WavExport.sanitizeName("a\u0000\u001F\u007Fb"));
        assertEquals("My Song", WavExport.sanitizeName("  My Song.  "));
        assertEquals("我的歌", WavExport.sanitizeName("我的歌"));
        String longName = "x".repeat(100);
        assertEquals(64, WavExport.sanitizeName(longName).length());
        // 截断后的结尾空格 / 点也去掉
        assertEquals("y".repeat(60), WavExport.sanitizeName("y".repeat(60) + "    z"));
        // 截断不拆代理对
        String emoji = "a".repeat(63) + "🎸";
        String cut = WavExport.sanitizeName(emoji);
        assertFalse(Character.isHighSurrogate(cut.charAt(cut.length() - 1)));
        // Windows 保留名（不分大小写，带扩展名也算）
        for (String r : List.of("CON", "prn", "Aux", "NUL", "COM1", "com9", "LPT1", "lpt9", "con.txt")) {
            assertEquals("_" + r, WavExport.sanitizeName(r), r);
        }
        assertEquals("CONSOLE", WavExport.sanitizeName("CONSOLE"));
        assertEquals("COM10", WavExport.sanitizeName("COM10"));
        assertEquals("Riff-20261212-093005.wav", WavExport.fileName("Riff", LocalDateTime.of(2026, 12, 12, 9, 30, 5)));
        assertEquals("song-20260102-030405.wav", WavExport.fileName("///", LocalDateTime.of(2026, 1, 2, 3, 4, 5)));
    }

    @Test
    void exportStartsAtLoopZero() throws IOException {
        // 音轨从 loop 位置 0 开始：第一个样本就是 WAV 第 0 帧（§10 两台机器比对导出起点）
        float[] pcm = new float[1000];
        pcm[0] = 0.5f;
        float[] mix = WavExport.mix(List.of(input(meta(1f, false, false, Vec3.ZERO), 0, pcm)), 4800, YAW_SOUTH);
        byte[] w = wav(mix);
        assertEquals(Math.round(0.5f * 32767), frameSample(w, 0, 0));
        assertEquals(Math.round(0.5f * 32767), frameSample(w, 0, 1));
        assertEquals(0, frameSample(w, 1, 0));
        // 音轨从 loop 位置 100 开始（录音补偿后的起点）：落在第 100 帧，和回放同一套定位
        float[] mix2 = WavExport.mix(List.of(input(meta(1f, false, false, Vec3.ZERO), 100, pcm)), 4800, YAW_SOUTH);
        assertEquals(0f, mix2[0]);
        assertEquals(0.5f, mix2[200], 1e-6);
        assertEquals(0.5f, mix2[201], 1e-6);
    }

    @Test
    void muteAndSoloFollowPlayback() {
        Vec3 c = Vec3.ZERO;
        var loud = input(meta(1f, false, false, c), 0, constant(10, 0.25f));
        var muted = input(meta(1f, true, false, c), 0, constant(10, 0.5f));
        var half = input(meta(0.5f, false, false, c), 0, constant(10, 0.25f));
        float[] mix = WavExport.mix(List.of(loud, muted, half), 10, YAW_SOUTH);
        assertEquals(0.25f + 0.125f, mix[0], 1e-6);   // 静音的不进；音量照乘

        var soloed = input(meta(0.8f, false, true, c), 0, constant(10, 0.5f));
        float[] solo = WavExport.mix(List.of(loud, soloed, half), 10, YAW_SOUTH);
        assertEquals(0.4f, solo[0], 1e-6);            // 有人独奏：只剩独奏的
        assertEquals(0.4f, solo[1], 1e-6);
    }

    @Test
    void panLawIsConstantPowerAndClampsAtThreeBlocks() {
        assertEquals(0.0, WavExport.pan(Vec3.ZERO, YAW_SOUTH), 1e-9);
        // 面朝 +Z 时右手是 −X
        assertEquals(1.0, WavExport.pan(new Vec3(-3, 0, 0), YAW_SOUTH), 1e-9);
        assertEquals(1.0, WavExport.pan(new Vec3(-10, 0, 0), YAW_SOUTH), 1e-9);
        assertEquals(-1.0, WavExport.pan(new Vec3(5, 0, 0), YAW_SOUTH), 1e-9);
        assertEquals(0.5, WavExport.pan(new Vec3(-1.5, 0, 7), YAW_SOUTH), 1e-9);   // 前后不影响左右
        // 等功率：左² + 右² 恒为 2（居中时左右各 ×1，和游戏里的声像同一约定）
        for (double p = -1; p <= 1.0001; p += 0.25) {
            float[] g = WavExport.panGains(p);
            assertEquals(2.0, g[0] * g[0] + g[1] * g[1], 1e-5, "pan " + p);
        }
        float[] right = WavExport.panGains(1.0);
        assertEquals(0f, right[0], 1e-6);
        // 混音里：全右的音轨只出右声道
        float[] mix = WavExport.mix(List.of(input(meta(1f, false, false, new Vec3(-4, 0, 0)), 0, constant(4, 0.25f))), 4, YAW_SOUTH);
        assertEquals(0f, mix[0], 1e-6);
        assertEquals(0.25f * (float) Math.sqrt(2), mix[1], 1e-6);
    }

    @Test
    void listenerFacesTheDeskFront() {
        // 录音台 FACING 朝向放置者；操作的人站在正面看向录音台，所以听者朝 FACING 的反方向
        assertEquals(Direction.SOUTH.toYRot(), WavExport.listenerYaw(Direction.NORTH), 1e-6);
        assertEquals(Direction.WEST.toYRot(), WavExport.listenerYaw(Direction.EAST), 1e-6);
    }

    @Test
    void normalisesOnlyWhenClipping() {
        float[] quiet = {0.5f, -0.25f};
        assertEquals(1f, WavExport.normalisation(quiet));            // 不削波：原样，不放大
        float[] loud = {2f, -4f, 1f, 0f};
        float s = WavExport.normalisation(loud);
        assertEquals(WavExport.PEAK_TARGET / 4f, s, 1e-7);           // 峰值压到 −1 dBFS
        assertEquals(Math.pow(10, -1 / 20.0), 4f * s, 1e-6);
        assertEquals(1f, WavExport.normalisation(new float[]{1f, -1f}));   // 正好满刻度不算削波
    }

    @Test
    void writesAtomicallyWithoutLeavingTmp(@TempDir Path dir) throws IOException {
        Path exports = dir.resolve("riffcraft/exports");   // 目录不存在：自己建
        float[] mix = {0.1f, 0.1f, 0.2f, 0.2f};
        Path a = WavExport.write(exports, "x-20261212-000000.wav", mix);
        assertTrue(Files.isRegularFile(a));
        assertEquals(44 + 8, Files.size(a));
        // 同名已存在：不覆盖，换一个名字
        Path b = WavExport.write(exports, "x-20261212-000000.wav", mix);
        assertNotEquals(a, b);
        assertEquals("x-20261212-000000-2.wav", b.getFileName().toString());
        try (var s = Files.list(exports)) {
            assertTrue(s.noneMatch(p -> p.toString().endsWith(".tmp")));
        }
    }

    /** 导出按钮：按音轨 ID 比对，不是只比条数（回放里换了一条、条数相同也不算好）。 */
    @Test
    void missingInputsComparesTrackIds() {
        TrackMeta a = meta(1f, false, false, Vec3.ZERO), b = meta(1f, false, false, Vec3.ZERO),
                c = meta(1f, false, false, Vec3.ZERO);
        assertEquals(0, WavExport.missingInputs(List.of(a, b), List.of(input(b, 0, 0f), input(a, 0, 0f))));
        assertEquals(1, WavExport.missingInputs(List.of(a, b), List.of(input(a, 0, 0f))));
        assertEquals(2, WavExport.missingInputs(List.of(a, b), List.of()));
        // 条数相同但 ID 不同（回放还停在旧的音轨表）：缺 b
        assertEquals(1, WavExport.missingInputs(List.of(a, b), List.of(input(a, 0, 0f), input(c, 0, 0f))));
        // 歌里的都有，但回放多一条已删的：还没同步好，至少算 1
        assertEquals(1, WavExport.missingInputs(List.of(a), List.of(input(a, 0, 0f), input(c, 0, 0f))));
    }
}
