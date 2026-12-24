package dev.riffcraft.jam.song;

import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/**
 * 一条音轨的元数据（音频和 20 Hz 时间线字节存在 SongStore 里，不在这里）。
 * offset 是投影相对录音台的位置（录音起点时录音者位置 − 录音台方块底面中心）；后几个字段是录音时的吉他外观与录音者皮肤，投影据此渲染：
 * <ul>
 * <li>guitarId：吉他物品的注册名（如 {@code riffcraft:...}），没拿吉他为 ""；</li>
 * <li>color：{@code GuitarEntry.colors()[0]} 的 RGB（0xRRGGBB），旧式吉他（没有 GuitarEntry）或没有颜色为 0；</li>
 * <li>strapColor：背带的 {@code DyeColor.getId()}（0～15），没背带为 −1；</li>
 * <li>strung：{@code GuitarItem.isLegacy() || stack.has(ModRegistry.STRINGS)}（装着弦，不管还剩多少寿命）；</li>
 * <li>skinPng：64×64 / 64×32 的皮肤 PNG，可为空数组；skinTextures：GameProfile 的 textures 属性值，可为 ""；slimArms：纤细手臂。</li>
 * </ul>
 */
public record TrackMeta(UUID id, UUID recorder, String recorderName, String sha256, int bytes, int samples,
                        float volume, boolean muted, boolean solo, Vec3 offset, float yaw,
                        String guitarId, int color, int strapColor, boolean strung,
                        byte[] skinPng, String skinTextures, boolean slimArms) {
    public TrackMeta {
        Objects.requireNonNull(id);
        Objects.requireNonNull(recorder);
        Objects.requireNonNull(offset);
        if (!Float.isFinite(volume) || !Float.isFinite(yaw) || !Double.isFinite(offset.x) || !Double.isFinite(offset.y)
                || !Double.isFinite(offset.z)) throw new IllegalArgumentException("non-finite track meta");
        recorderName = recorderName == null ? "" : recorderName;
        sha256 = sha256 == null ? "" : sha256;
        guitarId = guitarId == null ? "" : guitarId;
        skinTextures = skinTextures == null ? "" : skinTextures;
        skinPng = skinPng == null ? new byte[0] : skinPng.clone();   // 防御性拷贝：record 要保持不可变
    }

    @Override public byte[] skinPng() { return skinPng.clone(); }

    public TrackMeta withVolume(float v) {
        return new TrackMeta(id, recorder, recorderName, sha256, bytes, samples, v, muted, solo, offset, yaw,
                guitarId, color, strapColor, strung, skinPng, skinTextures, slimArms);
    }

    public TrackMeta withMuted(boolean m) {
        return new TrackMeta(id, recorder, recorderName, sha256, bytes, samples, volume, m, solo, offset, yaw,
                guitarId, color, strapColor, strung, skinPng, skinTextures, slimArms);
    }

    public TrackMeta withSolo(boolean s) {
        return new TrackMeta(id, recorder, recorderName, sha256, bytes, samples, volume, muted, s, offset, yaw,
                guitarId, color, strapColor, strung, skinPng, skinTextures, slimArms);
    }

    public TrackMeta withOffset(Vec3 o, float newYaw) {
        return new TrackMeta(id, recorder, recorderName, sha256, bytes, samples, volume, muted, solo, o, newYaw,
                guitarId, color, strapColor, strung, skinPng, skinTextures, slimArms);
    }

    // 数组字段：默认的 record equals 比引用，这里按内容比
    @Override public boolean equals(Object o) {
        return o instanceof TrackMeta t && id.equals(t.id) && recorder.equals(t.recorder)
                && recorderName.equals(t.recorderName) && sha256.equals(t.sha256) && bytes == t.bytes
                && samples == t.samples && Float.compare(volume, t.volume) == 0 && muted == t.muted && solo == t.solo
                && offset.equals(t.offset) && Float.compare(yaw, t.yaw) == 0 && guitarId.equals(t.guitarId)
                && color == t.color && strapColor == t.strapColor && strung == t.strung
                && Arrays.equals(skinPng, t.skinPng) && skinTextures.equals(t.skinTextures) && slimArms == t.slimArms;
    }

    @Override public int hashCode() {
        return Objects.hash(id, recorder, sha256, bytes, samples, offset, guitarId, color) * 31 + Arrays.hashCode(skinPng);
    }

    @Override public String toString() {
        return "TrackMeta[" + id + ", " + recorderName + ", " + bytes + "B, " + samples + " samples]";
    }
}
