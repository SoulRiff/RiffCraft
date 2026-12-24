package dev.riffcraft.jam.song;

import dev.riffcraft.jam.net.SongPayloads.Op;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static dev.riffcraft.jam.song.SongPermissions.Role;
import static org.junit.jupiter.api.Assertions.*;

class SongPermissionsTest {
    static final UUID LEADER = new UUID(0, 1), MEMBER = new UUID(0, 2), OTHER_MEMBER = new UUID(0, 3), OUTSIDER = new UUID(0, 4);
    static final UUID MY_TRACK = new UUID(1, 1), THEIR_TRACK = new UUID(1, 2);

    static TrackMeta track(UUID id, UUID recorder) {
        return new TrackMeta(id, recorder, "p", "ab".repeat(32), 100, 48000, 1f, false, false, Vec3.ZERO, 0f,
                "", 0, 0, true, new byte[0], "", false);
    }

    static Song song() {
        return new Song(new UUID(9, 9), "", 120, 4, true, LEADER, Set.of(LEADER, MEMBER, OTHER_MEMBER),
                List.of(track(MY_TRACK, MEMBER), track(THEIR_TRACK, OTHER_MEMBER)), -1);
    }

    @Test
    void roles() {
        assertEquals(Role.LEADER, SongPermissions.role(song(), LEADER, false));
        assertEquals(Role.MEMBER, SongPermissions.role(song(), MEMBER, false));
        assertEquals(Role.OUTSIDER, SongPermissions.role(song(), OUTSIDER, false));
    }

    @Test
    void memberCanDeleteOwnNotOthers() {
        assertTrue(SongPermissions.allowed(song(), MEMBER, false, Op.DELETE_TRACK, MY_TRACK));
        assertFalse(SongPermissions.allowed(song(), MEMBER, false, Op.DELETE_TRACK, THEIR_TRACK));
        assertTrue(SongPermissions.allowed(song(), MEMBER, false, Op.VOLUME, MY_TRACK));
        assertFalse(SongPermissions.allowed(song(), MEMBER, false, Op.VOLUME, THEIR_TRACK));
        assertFalse(SongPermissions.allowed(song(), MEMBER, false, Op.DELETE_TRACK, new UUID(7, 7)), "unknown track");
        for (Op op : List.of(Op.RECORD, Op.STOP_RECORD, Op.PLAY, Op.STOP, Op.REWIND, Op.MUTE, Op.SOLO, Op.BURN)) {
            assertTrue(SongPermissions.allowed(song(), MEMBER, false, op, THEIR_TRACK), op.name());
        }
        for (Op op : List.of(Op.CLEAR, Op.SET_SETTINGS, Op.RENAME, Op.ADD_MEMBER, Op.REMOVE_MEMBER, Op.SET_CREDITS)) {
            assertFalse(SongPermissions.allowed(song(), MEMBER, false, op, null), op.name());
        }
    }

    @Test
    void leaderCanDeleteAny() {
        assertTrue(SongPermissions.allowed(song(), LEADER, false, Op.DELETE_TRACK, MY_TRACK));
        assertTrue(SongPermissions.allowed(song(), LEADER, false, Op.DELETE_TRACK, THEIR_TRACK));
        for (Op op : Op.values()) assertTrue(SongPermissions.allowed(song(), LEADER, false, op, THEIR_TRACK), op.name());
    }

    @Test
    void opLevel2IsLeader() {
        assertEquals(Role.LEADER, SongPermissions.role(song(), OUTSIDER, true));
        for (Op op : Op.values()) assertTrue(SongPermissions.allowed(song(), OUTSIDER, true, op, THEIR_TRACK), op.name());
    }

    @Test
    void outsiderCanOnlyListen() {
        for (Op op : Op.values()) assertFalse(SongPermissions.allowed(song(), OUTSIDER, false, op, THEIR_TRACK), op.name());
    }

    @Test
    void membersMayBurn() {
        // §16：乐队成员也可以刻录唱片（覆盖 §12 里只属于队长的写法）
        assertTrue(SongPermissions.allowed(song(), MEMBER, false, Op.BURN, null));
        assertTrue(SongPermissions.allowed(song(), LEADER, false, Op.BURN, null));
        assertFalse(SongPermissions.allowed(song(), OUTSIDER, false, Op.BURN, null));
    }
}
