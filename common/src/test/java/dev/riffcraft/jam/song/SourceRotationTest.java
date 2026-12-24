package dev.riffcraft.jam.song;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SourceRotationTest {
    static void near(Vec3 want, Vec3 got) {
        assertEquals(want.x, got.x, 1e-9, "x");
        assertEquals(want.y, got.y, 1e-9, "y");
        assertEquals(want.z, got.z, 1e-9, "z");
    }

    @Test
    void northDeskEastPlayerTurnsRight() {
        // 朝北录音台前（−Z）的乐手、面朝南；放进朝东的唱机后站在东侧（+X）、面朝西（yaw 90）
        assertEquals(90, SourceRotation.yawDelta(Direction.NORTH, Direction.EAST));
        near(new Vec3(2, 0, 0), SourceRotation.rotate(new Vec3(0, 0, -2), 90));
        assertEquals(90f, SourceRotation.rotateYaw(0f, 90), 1e-6);
    }

    @Test
    void sameFacingIsIdentity() {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            assertEquals(0, SourceRotation.yawDelta(d, d));
        }
        near(new Vec3(1.5, 0.25, -2), SourceRotation.rotate(new Vec3(1.5, 0.25, -2), 0));
        assertEquals(37f, SourceRotation.rotateYaw(37f, 0), 1e-6);
    }

    @Test
    void oppositeIs180() {
        assertEquals(180, SourceRotation.yawDelta(Direction.NORTH, Direction.SOUTH));
        assertEquals(180, SourceRotation.yawDelta(Direction.EAST, Direction.WEST));
        near(new Vec3(-1, 0, 2), SourceRotation.rotate(new Vec3(1, 0, -2), 180));
    }

    @Test
    void allSixteenCombosInvert() {
        Vec3 v = new Vec3(1.25, 0.5, -2.75);
        TimelineFrame f = new TimelineFrame(960, true, (byte) 7, 0.3f, 12.5f, -8f, 20f, v);
        for (Direction desk : Direction.Plane.HORIZONTAL) {
            for (Direction player : Direction.Plane.HORIZONTAL) {
                int d = SourceRotation.yawDelta(desk, player);
                assertTrue(d == 0 || d == 90 || d == 180 || d == 270, desk + "→" + player);
                near(v, SourceRotation.rotate(SourceRotation.rotate(v, d), -d));
                assertEquals(33f, SourceRotation.rotateYaw(SourceRotation.rotateYaw(33f, d), -d), 1e-9);
                TimelineFrame back = SourceRotation.rotate(SourceRotation.rotate(f, d), -d);
                near(v, back.offset());
                assertEquals(f.yaw(), back.yaw(), 1e-9);
                assertEquals(f.bodyYaw(), back.bodyYaw(), 1e-9);
                assertEquals(f.pitch(), back.pitch());
                TimelineFrame turned = SourceRotation.rotate(f, d);
                assertEquals(f.pitch(), turned.pitch(), "pitch unchanged");
                assertEquals(f.samplePos(), turned.samplePos());
                assertEquals(f.strumPhase(), turned.strumPhase());
            }
        }
    }
}
