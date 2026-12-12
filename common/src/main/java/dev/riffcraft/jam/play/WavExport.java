package dev.riffcraft.jam.play;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 录音台"导出 WAV"（客户端）：把一首歌的一轮 loop 混成 48 kHz 立体声 16-bit PCM WAV，
 * 存到 {@code <游戏目录>/riffcraft/exports/<歌名>-<yyyyMMdd-HHmmss>.wav}，完成后在聊天栏给出可点开的文件链接。
 * <ul>
 * <li><b>范围</b>：正好一轮，从 loop 位置 0 到 {@link Song#loopSamples()}；音轨按和回放完全相同的方式定位
 *     （pcm[i] 在 loop 位置 startSample + i，超出这一轮的不要），所以两台机器导出的起点可以直接比（§10）。</li>
 * <li><b>增益</b>：{@link SongPlayback#gainOf}（音量、静音、独奏，和回放同一条规则）。没有距离衰减。</li>
 * <li><b>声像</b>：按投影相对录音台的左右偏移（{@link TrackMeta#offset()}，不含录音时的走动），
 *     听者站在录音台正面、面朝录音台（见 {@link #listenerYaw}）；左右偏移 {@value #PAN_FULL_BLOCKS} 格及以上就是全左 / 全右，
 *     中间线性。等功率声像，约定和游戏里的投影声音一样：居中时左右各 ×1，全偏时一侧 ×√2。</li>
 * <li><b>防削波</b>：混完后峰值超过 1.0（满刻度）就整体缩放到峰值 −1 dBFS（{@link #PEAK_TARGET}）；
 *     不超过就原样输出，不做放大（安静的歌导出来还是安静的，和在游戏里听到的相对音量一致）。不用软限幅：
 *     整体缩放不改变音色和各轨之间的平衡。</li>
 * <li><b>文件</b>：先写 {@code .tmp} 再原子改名，中途失败不留半个文件；同名已存在就加 -2、-3……不覆盖。</li>
 * <li><b>线程</b>：{@link #start} 在主线程取快照（解码数据不可变），混音和写盘在后台守护线程，不占渲染线程和音频线程；
 *     同一时间只跑一个导出（{@link #busy()}）。完成 / 失败回到主线程发聊天消息，发之前确认还在同一个连接里，不在就只记日志。</li>
 * </ul>
 */
public final class WavExport {
    private WavExport() {}

    public static final int SAMPLE_RATE = Song.SAMPLE_RATE;
    /** 左右偏移这么多格及以上就是全左 / 全右。 */
    public static final double PAN_FULL_BLOCKS = 3.0;
    /** 削波时把峰值缩放到的值：−1 dBFS。 */
    public static final float PEAK_TARGET = (float) Math.pow(10, -1 / 20.0);
    /** 文件名里歌名部分最多这么多个 char。 */
    public static final int MAX_NAME = 64;

    private static final String ILLEGAL = "\\/:*?\"<>|";
    private static final Set<String> RESERVED = Set.of("CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    /** 一条音轨：元数据（音量 / 静音 / 独奏 / 投影偏移）+ 解码好的数据。 */
    public record Input(TrackMeta meta, TrackCache.Decoded data) {}

    // ───────────── 混音（纯函数） ─────────────

    /**
     * 混一轮：返回交错立体声 float（长度 = loopSamples × 2），没做防削波。listenerYawDeg 见 {@link #listenerYaw}。
     */
    public static float[] mix(List<Input> tracks, long loopSamples, float listenerYawDeg) {
        if (loopSamples <= 0 || loopSamples > Integer.MAX_VALUE / 2) throw new IllegalArgumentException("loop " + loopSamples);
        int n = (int) loopSamples;
        float[] out = new float[n * 2];
        List<TrackMeta> metas = new ArrayList<>(tracks.size());
        for (Input in : tracks) metas.add(in.meta());
        boolean anySolo = SongPlayback.anySolo(metas);
        for (Input in : tracks) {
            float g = SongPlayback.gainOf(in.meta(), anySolo);
            if (g == 0f) continue;
            float[] pg = panGains(pan(in.meta().offset(), listenerYawDeg));
            float gl = g * pg[0], gr = g * pg[1];
            float[] pcm = in.data().pcm();
            long start = in.data().startSample();
            // loop 位置 p 的样本是 pcm[p − start]（和 SongPlayback 一样，不绕回）
            int from = (int) Math.max(0, start), to = (int) Math.min(n, start + pcm.length);
            for (int p = from; p < to; p++) {
                float v = pcm[(int) (p - start)];
                out[2 * p] += v * gl;
                out[2 * p + 1] += v * gr;
            }
        }
        return out;
    }

    /**
     * 导出前还差几条（纯函数）：歌里每条音轨按 ID 找解码好的输入，找不到的算缺；
     * 都找到了但输入里还有歌里没有的 ID（回放还停在旧音轨表），也没同步好，至少算 1。0 = 可以导出。
     */
    public static int missingInputs(List<TrackMeta> songTracks, List<Input> inputs) {
        Set<UUID> have = new HashSet<>();
        for (Input in : inputs) have.add(in.meta().id());
        int missing = 0;
        for (TrackMeta t : songTracks) if (!have.remove(t.id())) missing++;
        return missing == 0 && !have.isEmpty() ? 1 : missing;
    }

    /**
     * 声像 −1（全左）～ +1（全右）：offset 在听者右手方向上的分量 ÷ {@value #PAN_FULL_BLOCKS} 格，夹到 ±1。
     * MC 的 yaw：0 = 面朝 +Z；右手方向 = (−cos yaw, 0, −sin yaw)（和 RemoteMix.pan 同一约定）。
     */
    public static double pan(Vec3 offset, float listenerYawDeg) {
        double yaw = Math.toRadians(listenerYawDeg);
        double right = offset.x * -Math.cos(yaw) + offset.z * -Math.sin(yaw);
        return Math.max(-1.0, Math.min(1.0, right / PAN_FULL_BLOCKS));
    }

    /** 等功率声像的左右增益：{√(1 − pan), √(1 + pan)}，居中时各 1（和 RemoteMix 一样）。 */
    public static float[] panGains(double pan) {
        double p = Math.max(-1.0, Math.min(1.0, pan));
        return new float[]{(float) Math.sqrt(1.0 - p), (float) Math.sqrt(1.0 + p)};
    }

    /**
     * 导出时的听者朝向（定案）：听者站在录音台<b>正面</b>、<b>面朝录音台</b>，就像打开面板操作它的人。
     * 录音台的 FACING 朝着放置的人（正面朝外），所以听者面朝 FACING 的反方向；"左 / 右"是这个人看过去的左右。
     */
    public static float listenerYaw(Direction deskFacing) { return deskFacing.getOpposite().toYRot(); }

    /** 防削波的缩放系数：峰值 ≤ 1 为 1（不放大）；否则把峰值缩到 {@link #PEAK_TARGET}。 */
    public static float normalisation(float[] stereo) {
        float peak = 0f;
        for (float v : stereo) peak = Math.max(peak, Math.abs(v));
        return peak > 1f ? PEAK_TARGET / peak : 1f;
    }

    // ───────────── WAV ─────────────

    /** 写 WAV（44 字节头 + 16-bit 小端交错立体声），每个样本先乘 scale 再夹到 ±1。 */
    public static void writeWav(OutputStream out, float[] stereo, float scale) throws IOException {
        long dataBytes = (long) stereo.length * 2;
        if (dataBytes > Integer.MAX_VALUE - 36) throw new IOException("too long for a WAV file");
        byte[] h = new byte[44];
        ascii(h, 0, "RIFF");
        le32(h, 4, (int) (36 + dataBytes));
        ascii(h, 8, "WAVE");
        ascii(h, 12, "fmt ");
        le32(h, 16, 16);
        le16(h, 20, 1);                      // PCM
        le16(h, 22, 2);                      // 立体声
        le32(h, 24, SAMPLE_RATE);
        le32(h, 28, SAMPLE_RATE * 4);        // 字节率
        le16(h, 32, 4);                      // 块对齐
        le16(h, 34, 16);                     // 位深
        ascii(h, 36, "data");
        le32(h, 40, (int) dataBytes);
        out.write(h);
        byte[] buf = new byte[8192];
        int k = 0;
        for (float v : stereo) {
            float s = Math.max(-1f, Math.min(1f, v * scale));
            int q = Math.round(s * 32767f);
            buf[k++] = (byte) q;
            buf[k++] = (byte) (q >> 8);
            if (k == buf.length) {
                out.write(buf, 0, k);
                k = 0;
            }
        }
        out.write(buf, 0, k);
    }

    private static void ascii(byte[] b, int at, String s) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) s.charAt(i);
    }

    private static void le16(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
    }

    private static void le32(byte[] b, int at, int v) {
        le16(b, at, v);
        le16(b, at + 2, v >> 16);
    }

    // ───────────── 文件名 / 写盘 ─────────────

    /**
     * 歌名 → 文件名里的名字部分（纯函数）：去掉 {@code \ / : * ? " < > |} 和控制字符，去掉首尾的点和空格，
     * 截到 {@value #MAX_NAME} 个 char（不拆代理对）后再去一次首尾；空了用 "song"；Windows 保留名（CON、PRN、AUX、NUL、
     * COM1–9、LPT1–9，不分大小写，带扩展名也算）前面加 "_"。
     */
    public static String sanitizeName(String name) {
        StringBuilder b = new StringBuilder();
        if (name != null) {
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if (ILLEGAL.indexOf(c) >= 0 || Character.isISOControl(c)) continue;
                b.append(c);
            }
        }
        String s = trimDotsAndSpaces(b.toString());
        if (s.length() > MAX_NAME) {
            int cut = MAX_NAME;
            if (Character.isHighSurrogate(s.charAt(cut - 1))) cut--;
            s = trimDotsAndSpaces(s.substring(0, cut));
        }
        if (s.isEmpty()) return "song";
        int dot = s.indexOf('.');
        String stem = (dot < 0 ? s : s.substring(0, dot)).toUpperCase(Locale.ROOT);
        return RESERVED.contains(stem) ? "_" + s : s;
    }

    private static String trimDotsAndSpaces(String s) {
        int a = 0, z = s.length();
        while (a < z && (s.charAt(a) == '.' || s.charAt(a) == ' ')) a++;
        while (z > a && (s.charAt(z - 1) == '.' || s.charAt(z - 1) == ' ')) z--;
        return s.substring(a, z);
    }

    /** {@code <歌名>-<yyyyMMdd-HHmmss>.wav}。 */
    public static String fileName(String songName, LocalDateTime when) {
        return sanitizeName(songName) + "-" + STAMP.format(when) + ".wav";
    }

    /**
     * 写进 dir（不存在就建）：先写 {@code <名字>.tmp}，再原子改名成最终文件名；同名已存在就加 -2、-3……
     * 失败时删掉 tmp 再抛出。返回最终路径。
     */
    public static Path write(Path dir, String fileName, float[] stereo) throws IOException {
        Files.createDirectories(dir);
        float scale = normalisation(stereo);
        Path target = unique(dir, fileName);
        Path tmp = dir.resolve(target.getFileName() + ".tmp");
        try {
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16)) {
                writeWav(out, stereo, scale);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        return target;
    }

    private static Path unique(Path dir, String fileName) {
        Path p = dir.resolve(fileName);
        if (!Files.exists(p)) return p;
        int dot = fileName.lastIndexOf('.');
        String stem = dot < 0 ? fileName : fileName.substring(0, dot), ext = dot < 0 ? "" : fileName.substring(dot);
        for (int i = 2; ; i++) {
            p = dir.resolve(stem + "-" + i + ext);
            if (!Files.exists(p)) return p;
        }
    }

    // ───────────── 客户端接线 ─────────────

    /** 有导出在跑（按钮显示"正在导出"并压暗）。 */
    public static boolean busy() { return RUNNING.get(); }

    /**
     * 主线程：开始导出（已经有一个在跑就什么也不做，返回 false）。tracks 来自 {@link SongPlayback#exportInputs()}。
     * 混音和写盘在后台守护线程；完成 / 失败回到主线程发聊天消息。
     */
    public static boolean start(String songName, long loopSamples, List<Input> tracks, Direction deskFacing) {
        if (!RUNNING.compareAndSet(false, true)) return false;
        Minecraft mc = Minecraft.getInstance();
        Object session = mc.getConnection();
        Path dir = mc.gameDirectory.toPath().resolve("riffcraft").resolve("exports");
        String name = fileName(songName, LocalDateTime.now());
        List<Input> snapshot = List.copyOf(tracks);
        float yaw = listenerYaw(deskFacing);
        Thread t = new Thread(() -> {
            Path done = null;
            Throwable err = null;
            try {
                done = write(dir, name, mix(snapshot, loopSamples, yaw));
            } catch (Throwable e) {    // 含 OutOfMemoryError：导出失败不该拖垮客户端
                err = e;
            } finally {
                RUNNING.set(false);
            }
            Path file = done;
            Throwable failure = err;
            if (failure != null) RiffCraft.LOG.warn("WAV export failed", failure);
            else RiffCraft.LOG.info("Exported WAV to {}", file);
            mc.execute(() -> report(mc, session, file, failure));
        }, "RiffCraft-WavExport");
        t.setDaemon(true);
        try {
            t.start();
        } catch (RuntimeException | Error e) {
            RUNNING.set(false);
            throw e;
        }
        return true;
    }

    /** 主线程：还在同一个连接里才发聊天消息（换了世界 / 退出了就只记日志，见 start 里的日志）。 */
    private static void report(Minecraft mc, Object session, Path file, Throwable failure) {
        if (mc.player == null || mc.getConnection() == null || mc.getConnection() != session) return;
        Component msg;
        if (failure == null) {
            String abs = file.toAbsolutePath().toString();
            Component link = Component.literal(file.getFileName().toString()).withStyle(s -> s.withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, abs)));
            msg = Component.translatable("gui.riffcraft.desk.export_done", link);
        } else {
            String why = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            msg = Component.translatable("gui.riffcraft.desk.export_failed", why);
        }
        mc.gui.getChat().addMessage(msg);
    }
}
