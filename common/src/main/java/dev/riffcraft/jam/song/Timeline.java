package dev.riffcraft.jam.song;

import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 状态时间线（.timeline）：版本 u8(=1) + 帧数 i32，之后每帧定长 {@link #FRAME_BYTES} 字节。全部大端。
 * 帧：samplePos i32、标志 u8（bit0=playing）、level i8、strumPhase f32、
 * yaw/pitch/bodyYaw 各 i16（1/100 度，编码时归一到 [-180,180)）、offset xyz 各 i16（1/256 格，超出范围会被钳制）。
 * 编码对递减 samplePos / null offset 抛 IllegalArgumentException。
 * 解码严格校验：版本、帧数与剩余字节数必须刚好吻合、samplePos 不得递减、strumPhase 必须有限、角度在 [-180,180]。
 */
public final class Timeline {
    public static final int VERSION = 1;
    /** 每帧字节数：4 + 1 + 1 + 4 + 3*2 + 3*2 */
    public static final int FRAME_BYTES = 22;
    private static final int HEADER_BYTES = 5;
    private static final float ANGLE_SCALE = 100f;
    private static final double POS_SCALE = 256.0;

    private Timeline() {
    }

    /**
     * 音轨的"录音时朝向"：第一帧的 yaw，没有帧为 0。录音（{@code TrackRecorder} 写进 TrackMeta.yaw）和回放（算站位调整转了多少）
     * 共用这一条规则；TrackMeta.yaw 被改过（录音台的转向键）时，它和这个值的差就是要补转的角度。
     */
    public static float baseYaw(List<TimelineFrame> frames) {
        return frames.isEmpty() ? 0f : frames.get(0).yaw();
    }

    public static byte[] encode(List<TimelineFrame> frames) {
        ByteBuffer buf = ByteBuffer.allocate(HEADER_BYTES + frames.size() * FRAME_BYTES);
        buf.put((byte) VERSION);
        buf.putInt(frames.size());
        int prev = Integer.MIN_VALUE;
        for (TimelineFrame f : frames) {
            if (f.offset() == null) throw new IllegalArgumentException("offset is null");
            if (f.samplePos() < prev) throw new IllegalArgumentException("samplePos goes backwards: " + f.samplePos());
            prev = f.samplePos();
            buf.putInt(f.samplePos());
            buf.put((byte) (f.playing() ? 1 : 0));
            buf.put(f.level());
            buf.putFloat(f.strumPhase());
            buf.putShort(quantAngle(f.yaw()));
            buf.putShort(quantAngle(f.pitch()));
            buf.putShort(quantAngle(f.bodyYaw()));
            buf.putShort(quantPos(f.offset().x));
            buf.putShort(quantPos(f.offset().y));
            buf.putShort(quantPos(f.offset().z));
        }
        return buf.array();
    }

    public static List<TimelineFrame> decode(byte[] b) throws IOException {
        if (b.length < HEADER_BYTES) throw new IOException("timeline truncated header");
        ByteBuffer buf = ByteBuffer.wrap(b);
        int version = buf.get() & 0xFF;
        if (version != VERSION) throw new IOException("unsupported version " + version);
        int count = buf.getInt();
        // 定长帧：用剩余字节数精确卡住帧数，防止恶意大数导致巨大分配，也拒绝多余尾巴
        if (count < 0 || (long) count * FRAME_BYTES != b.length - HEADER_BYTES) {
            throw new IOException("bad frame count " + count);
        }
        List<TimelineFrame> out = new ArrayList<>(count);
        int prev = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            int pos = buf.getInt();
            if (pos < prev) throw new IOException("samplePos goes backwards at frame " + i);
            prev = pos;
            int flags = buf.get() & 0xFF;
            if ((flags & ~1) != 0) throw new IOException("bad flags at frame " + i);
            byte level = buf.get();
            float strum = buf.getFloat();
            if (!Float.isFinite(strum)) throw new IOException("non-finite strumPhase at frame " + i);
            float yaw = buf.getShort() / ANGLE_SCALE;
            float pitch = buf.getShort() / ANGLE_SCALE;
            float bodyYaw = buf.getShort() / ANGLE_SCALE;
            if (Math.abs(yaw) > 180f || Math.abs(pitch) > 180f || Math.abs(bodyYaw) > 180f) {
                throw new IOException("angle out of range at frame " + i);
            }
            Vec3 off = new Vec3(buf.getShort() / POS_SCALE, buf.getShort() / POS_SCALE, buf.getShort() / POS_SCALE);
            out.add(new TimelineFrame(pos, (flags & 1) != 0, level, strum, yaw, pitch, bodyYaw, off));
        }
        return List.copyOf(out);
    }

    /**
     * 取 samplePos 处的状态：两帧之间线性插值（角度走最短路径），playing/level 取前一帧；
     * 首帧之前、末帧之后钳制到端点帧。frames 须按 samplePos 升序，空列表返回 null。
     */
    public static TimelineFrame sample(List<TimelineFrame> frames, int samplePos) {
        if (frames.isEmpty()) return null;
        TimelineFrame first = frames.get(0);
        if (samplePos <= first.samplePos()) return first;
        TimelineFrame last = frames.get(frames.size() - 1);
        if (samplePos >= last.samplePos()) return last;
        // 二分：找最后一个 samplePos <= 目标 的帧
        int lo = 0, hi = frames.size() - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (frames.get(mid).samplePos() <= samplePos) lo = mid; else hi = mid;
        }
        TimelineFrame a = frames.get(lo);
        TimelineFrame c = frames.get(hi);
        int span = c.samplePos() - a.samplePos();
        if (span <= 0) return a;
        float t = (float) ((double) (samplePos - a.samplePos()) / span);
        return new TimelineFrame(samplePos, a.playing(), a.level(),
                lerp(a.strumPhase(), c.strumPhase(), t),
                lerpAngle(a.yaw(), c.yaw(), t),
                lerp(a.pitch(), c.pitch(), t),
                lerpAngle(a.bodyYaw(), c.bodyYaw(), t),
                new Vec3(lerp(a.offset().x, c.offset().x, t),
                        lerp(a.offset().y, c.offset().y, t),
                        lerp(a.offset().z, c.offset().z, t)));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static double lerp(double a, double b, float t) {
        return a + (b - a) * t;
    }

    private static float lerpAngle(float a, float b, float t) {
        return a + wrap(b - a) * t;
    }

    /** 归一到 [-180,180) */
    private static float wrap(float deg) {
        float r = deg % 360f;
        if (r >= 180f) r -= 360f;
        if (r < -180f) r += 360f;
        return r;
    }

    private static short quantAngle(float deg) {
        // 归一后 [-180,180) * 100 在 short 范围内
        return (short) Math.round(wrap(deg) * ANGLE_SCALE);
    }

    private static short quantPos(double v) {
        long q = Math.round(v * POS_SCALE);
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, q));
    }
}
