package dev.riffcraft.jam.song;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProjectionMoveTest {
    static TrackMeta track(Vec3 offset, float yaw) {
        return new TrackMeta(new UUID(0, 1), new UUID(0, 2), "Kai", "", 1000, 48000, 1f, false, false, offset, yaw,
                "", 0, -1, true, new byte[0], "", false);
    }

    static void assertVec(Vec3 want, Vec3 got) {
        assertEquals(want.x, got.x, 1e-9, "x");
        assertEquals(want.y, got.y, 1e-9, "y");
        assertEquals(want.z, got.z, 1e-9, "z");
    }

    // 约定：玩家站在台面正面（FACING 一侧）面朝录音台；dx = +1 是玩家的右，dz = −1（↑）是远离玩家、朝录音台

    @Test
    void stepIsHalfBlock() {
        TrackMeta t = track(new Vec3(1, 0, -2), 0f);
        // 朝北：玩家在北面看向南，右 = 西（−X），远离玩家 = +Z
        assertVec(new Vec3(0.5, 0, -2), ProjectionMove.apply(t, 1, 0, 0, Direction.NORTH).orElseThrow().offset());
        assertVec(new Vec3(1.5, 0, -2), ProjectionMove.apply(t, -1, 0, 0, Direction.NORTH).orElseThrow().offset());
        assertVec(new Vec3(1, 0, -1.5), ProjectionMove.apply(t, 0, -1, 0, Direction.NORTH).orElseThrow().offset());
        assertVec(new Vec3(1, 0, -2.5), ProjectionMove.apply(t, 0, 1, 0, Direction.NORTH).orElseThrow().offset());
    }

    @Test
    void stepFollowsDeskFacing() {
        TrackMeta t = track(Vec3.ZERO, 0f);
        // 朝东：玩家在东面看向西，右 = 北（−Z），远离 = −X
        assertVec(new Vec3(0, 0, -0.5), ProjectionMove.apply(t, 1, 0, 0, Direction.EAST).orElseThrow().offset());
        assertVec(new Vec3(-0.5, 0, 0), ProjectionMove.apply(t, 0, -1, 0, Direction.EAST).orElseThrow().offset());
        // 朝南：玩家在南面看向北，右 = 东（+X），远离 = −Z
        assertVec(new Vec3(0.5, 0, 0), ProjectionMove.apply(t, 1, 0, 0, Direction.SOUTH).orElseThrow().offset());
        assertVec(new Vec3(0, 0, -0.5), ProjectionMove.apply(t, 0, -1, 0, Direction.SOUTH).orElseThrow().offset());
        // 朝西：玩家在西面看向东，右 = 南（+Z），远离 = +X
        assertVec(new Vec3(0, 0, 0.5), ProjectionMove.apply(t, 1, 0, 0, Direction.WEST).orElseThrow().offset());
        assertVec(new Vec3(0.5, 0, 0), ProjectionMove.apply(t, 0, -1, 0, Direction.WEST).orElseThrow().offset());
    }

    @Test
    void yawStep15() {
        TrackMeta t = track(Vec3.ZERO, 30f);
        assertEquals(45f, ProjectionMove.apply(t, 0, 0, 1, Direction.NORTH).orElseThrow().yaw());
        assertEquals(15f, ProjectionMove.apply(t, 0, 0, -1, Direction.EAST).orElseThrow().yaw());
        assertEquals(-165f, ProjectionMove.apply(track(Vec3.ZERO, 180f), 0, 0, 1, Direction.NORTH).orElseThrow().yaw(), "折回 −180..180");
    }

    @Test
    void moveClampedAndPermissioned() {
        TrackMeta edge = track(new Vec3(33.8, 0, 0), 0f);
        assertTrue(ProjectionMove.apply(edge, -1, 0, 0, Direction.NORTH).isEmpty());
        assertTrue(ProjectionMove.apply(edge, 1, 0, 0, Direction.NORTH).isPresent(), "往里挪可以");
        assertTrue(ProjectionMove.apply(edge, 0, 0, 1, Direction.NORTH).isPresent(), "只转角度不受距离限制");
        // 朝东时玩家的左（dx = −1）= +Z：同样的边界
        TrackMeta edgeZ = track(new Vec3(0, 0, 33.8), 0f);
        assertTrue(ProjectionMove.apply(edgeZ, -1, 0, 0, Direction.EAST).isEmpty());
        // 步数越界的包（伪造）直接拒绝
        assertTrue(ProjectionMove.apply(track(Vec3.ZERO, 0f), 2, 0, 0, Direction.NORTH).isEmpty());
    }
}
