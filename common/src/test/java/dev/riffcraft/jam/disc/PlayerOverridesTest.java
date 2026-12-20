package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerOverridesTest {
    static final UUID A = new UUID(0, 1), B = new UUID(0, 2);

    static TrackMeta track(Vec3 offset, float yaw) {
        return new TrackMeta(A, new UUID(0, 9), "Kai", "", 1000, 48000, 1f, false, false, offset, yaw, "", 0, -1, true, new byte[0], "", false);
    }

    @Test
    void roundTripsNbt() {
        PlayerOverrides o = new PlayerOverrides();
        o.put(A, new Vec3(1.5, 0, -2), 30f);
        o.put(B, new Vec3(-3, 0.5, 4), -45f);
        PlayerOverrides back = PlayerOverrides.load(o.save());
        assertEquals(o.asMap(), back.asMap());
        assertEquals(new Vec3(1.5, 0, -2), back.get(A).orElseThrow().offset());
        assertTrue(PlayerOverrides.load(new PlayerOverrides().save()).isEmpty());
    }

    @Test
    void loadSkipsBadEntries() {
        CompoundTag t = new PlayerOverrides().save();
        t.put("not-a-uuid", new CompoundTag());
        CompoundTag far = new CompoundTag();
        far.putDouble("x", 500);
        t.put(A.toString(), far);
        assertTrue(PlayerOverrides.load(t).isEmpty());
    }

    @Test
    void clearAndRemove() {
        PlayerOverrides o = new PlayerOverrides();
        o.put(A, Vec3.ZERO, 0);
        o.put(B, Vec3.ZERO, 0);
        o.remove(A);
        assertTrue(o.get(A).isEmpty());
        o.clear();
        assertTrue(o.isEmpty());
    }

    @Test
    void stepStartsFromRotatedOriginal() {
        PlayerOverrides o = new PlayerOverrides();
        // 原站位 (0,0,-2) 绕唱机转 90 度后是 (2,0,0)
        var e = o.effective(track(new Vec3(0, 0, -2), 0f), 90);
        assertEquals(2, e.offset().x, 1e-9);
        assertEquals(0, e.offset().z, 1e-9);
        assertEquals(90f, e.yaw(), 1e-6);
    }

    @Test
    void moveOnPlayerUsesSameLimit() {
        PlayerOverrides o = new PlayerOverrides();
        TrackMeta edge = track(new Vec3(SongService.MAX_OFFSET - 0.2, 0, 0), 0f);
        assertTrue(o.step(edge, 0, 0, 0, 1, Direction.NORTH).isPresent(), "turning does not move");
        assertTrue(o.step(edge, 0, -1, 0, 0, Direction.NORTH).isEmpty(), "outward (+x) step goes past 34");
        assertTrue(o.step(edge, 0, 1, 0, 0, Direction.NORTH).isPresent(), "inward step comes back");
        assertTrue(o.step(edge, 0, 2, 0, 0, Direction.NORTH).isEmpty(), "steps are -1..1");
    }
}
