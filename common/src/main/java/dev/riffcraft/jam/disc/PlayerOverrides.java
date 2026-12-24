package dev.riffcraft.jam.disc;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import dev.riffcraft.jam.song.ProjectionMove;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SourceRotation;
import dev.riffcraft.jam.song.TrackMeta;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 唱机上每条音轨的投影站位覆盖（纯逻辑）：trackId → (偏移, 朝向)。覆盖存的是唱机朝向下的最终值
 * （相对唱机底面中心的世界坐标偏移，已经转过 yawDelta），回放时直接替换这条音轨转之后的基点和朝向。
 * 存在唱机方块实体里（NBT），换 / 取唱片和拆除时清空；只在主线程用。
 */
public final class PlayerOverrides {
    /** 一条覆盖：偏移（格）和朝向（度）。 */
    public record Offset(Vec3 offset, float yaw) {
        public Offset {
            if (!Double.isFinite(offset.x) || !Double.isFinite(offset.y) || !Double.isFinite(offset.z) || !Float.isFinite(yaw)) {
                throw new IllegalArgumentException("non-finite override");
            }
        }
    }

    /** 一台唱机最多存多少条（音轨上限之外的脏数据不收）。 */
    public static final int MAX = 64;

    private final Map<UUID, Offset> map = new LinkedHashMap<>();

    public void put(UUID track, Vec3 offset, float yaw) {
        if (map.size() >= MAX && !map.containsKey(track)) return;
        map.put(track, new Offset(offset, yaw));
    }

    public Optional<Offset> get(UUID track) { return Optional.ofNullable(map.get(track)); }

    public void remove(UUID track) { map.remove(track); }

    public void clear() { map.clear(); }

    public boolean isEmpty() { return map.isEmpty(); }

    public int size() { return map.size(); }

    /** 当前内容的不可变拷贝（按放入顺序）。 */
    public Map<UUID, Offset> asMap() { return Collections.unmodifiableMap(new LinkedHashMap<>(map)); }

    public PlayerOverrides copy() {
        PlayerOverrides c = new PlayerOverrides();
        c.map.putAll(map);
        return c;
    }

    public static PlayerOverrides of(Map<UUID, Offset> m) {
        PlayerOverrides o = new PlayerOverrides();
        for (var e : m.entrySet()) o.put(e.getKey(), e.getValue().offset(), e.getValue().yaw());
        return o;
    }

    /**
     * 这条音轨此刻的站位：有覆盖用覆盖；否则是原站位绕唱机转过 yawDelta 之后的样子（回放不覆盖时的位置和朝向）。
     */
    public Offset effective(TrackMeta t, int yawDelta) {
        Offset o = map.get(t.id());
        if (o != null) return o;
        return new Offset(SourceRotation.rotate(t.offset(), yawDelta), Mth.wrapDegrees(SourceRotation.rotateYaw(t.yaw(), yawDelta)));
    }

    /**
     * 挪一步：从 {@link #effective} 出发，走和录音台面板同样的步长和上限（{@link ProjectionMove}，MAX_OFFSET）；
     * 覆盖存的已经是唱机朝向下的值，所以 facing 用唱机自己的朝向。越界返回 empty（不改）。
     */
    public Optional<Offset> step(TrackMeta t, int yawDelta, int dx, int dz, int dyaw, Direction facing) {
        Offset cur = effective(t, yawDelta);
        return ProjectionMove.apply(t.withOffset(cur.offset(), cur.yaw()), dx, dz, dyaw, facing)
                .map(m -> new Offset(m.offset(), m.yaw()));
    }

    // ───────────── NBT ─────────────

    /** 每条覆盖一个子标签：键 = 音轨 UUID 字符串，值 = {x, y, z, yaw}。 */
    public CompoundTag save() {
        CompoundTag out = new CompoundTag();
        for (var e : map.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putDouble("x", e.getValue().offset().x);
            c.putDouble("y", e.getValue().offset().y);
            c.putDouble("z", e.getValue().offset().z);
            c.putFloat("yaw", e.getValue().yaw());
            out.put(e.getKey().toString(), c);
        }
        return out;
    }

    /** 读回；坏条目（UUID 不对、数不是有限值、超出 MAX_OFFSET）跳过。 */
    public static PlayerOverrides load(CompoundTag tag) {
        PlayerOverrides o = new PlayerOverrides();
        for (String k : tag.getAllKeys()) {
            if (!tag.contains(k, Tag.TAG_COMPOUND)) continue;
            try {
                UUID id = UUID.fromString(k);
                CompoundTag c = tag.getCompound(k);
                Vec3 v = new Vec3(c.getDouble("x"), c.getDouble("y"), c.getDouble("z"));
                if (v.length() > SongService.MAX_OFFSET) continue;
                o.put(id, v, c.getFloat("yaw"));
            } catch (IllegalArgumentException ignored) {
                // 坏条目：跳过
            }
        }
        return o;
    }
}
