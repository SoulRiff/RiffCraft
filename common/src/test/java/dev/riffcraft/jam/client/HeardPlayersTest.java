package dev.riffcraft.jam.client;

import dev.riffcraft.ClientConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class HeardPlayersTest {
    private static final long SEC = 1_000_000_000L;
    private final UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private final UUID b = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private Path dir;

    @BeforeEach
    void setUp(@TempDir Path dir) {
        this.dir = dir;
        ClientConfig.reloadFrom(dir);
        HeardPlayers.clear();
    }

    @Test
    void windowExpiry() {
        HeardPlayers.noteActive(a, "Ann", 10 * SEC);
        assertEquals(1, HeardPlayers.activeWithin(11 * SEC, 2 * SEC).size());
        assertTrue(HeardPlayers.activeWithin(13 * SEC, 2 * SEC).isEmpty());
    }

    @Test
    void mostRecentFirstAndRenamesUpdate() {
        HeardPlayers.noteActive(a, "Ann", 10 * SEC);
        HeardPlayers.noteActive(b, "Bob", 11 * SEC);
        List<HeardPlayers.Heard> l = HeardPlayers.activeWithin(12 * SEC, 5 * SEC);
        assertEquals(List.of(b, a), l.stream().map(HeardPlayers.Heard::id).toList());
        HeardPlayers.noteActive(a, "Ann2", 12 * SEC);
        l = HeardPlayers.activeWithin(12 * SEC, 5 * SEC);
        assertEquals("Ann2", l.get(0).name());
        assertEquals(a, l.get(0).id());
    }

    @Test
    void muteTogglePersistsViaConfig() {
        assertFalse(HeardPlayers.isMuted(a));
        HeardPlayers.setMuted(a, true);
        assertTrue(HeardPlayers.isMuted(a));
        assertFalse(HeardPlayers.isMuted(b));
        ClientConfig.reloadFrom(dir);
        assertTrue(HeardPlayers.isMuted(a));
        HeardPlayers.setMuted(a, false);
        ClientConfig.reloadFrom(dir);
        assertFalse(HeardPlayers.isMuted(a));
    }

    @Test
    void rowOrderIsStableUnderAlternatingActivity() {
        HeardPlayers.noteActive(a, "Ann", 10 * SEC);
        HeardPlayers.noteActive(b, "Bob", 10 * SEC + 1);
        for (int i = 0; i < 6; i++) {
            HeardPlayers.noteActive(i % 2 == 0 ? a : b, i % 2 == 0 ? "Ann" : "Bob", 11 * SEC + i);
            assertEquals(List.of(a, b), HeardPlayers.rows(12 * SEC, 5 * SEC).stream().map(HeardPlayers.Row::id).toList());
        }
    }

    @Test
    void mutedSilentPlayerIsListedWithLastNameAndCanBeUnmuted() {
        HeardPlayers.noteActive(a, "Ann", 10 * SEC);
        HeardPlayers.toggleMuted(a, "Ann");
        HeardPlayers.noteActive(b, "Bob", 11 * SEC);
        var rows = HeardPlayers.rows(100 * SEC, 3 * SEC);   // nobody active any more
        assertEquals(1, rows.size());
        assertEquals("Ann", rows.get(0).name());
        assertFalse(rows.get(0).active());
        assertTrue(rows.get(0).muted());
        ClientConfig.reloadFrom(dir);
        assertTrue(HeardPlayers.isMuted(a));
        HeardPlayers.toggleMuted(a, "Ann");
        assertFalse(HeardPlayers.isMuted(a));
        assertTrue(HeardPlayers.rows(100 * SEC, 3 * SEC).isEmpty());
    }

    @Test
    void activeRowsComeBeforeSilentMutedAndNameRefreshes() {
        HeardPlayers.setMuted(a, "OldName", true);
        HeardPlayers.noteActive(b, "Bob", 10 * SEC);
        assertEquals(List.of(b, a), HeardPlayers.rows(10 * SEC, 3 * SEC).stream().map(HeardPlayers.Row::id).toList());
        HeardPlayers.noteActive(a, "NewName", 10 * SEC);
        var r = HeardPlayers.rows(10 * SEC, 3 * SEC);
        assertEquals(2, r.size());
        ClientConfig.reloadFrom(dir);
        assertEquals("NewName", HeardPlayers.rows(100 * SEC, 3 * SEC).get(0).name());
    }

    @Test
    void mutedSetIsCachedAndInvalidatedOnSetAndReload() {
        java.util.Set<UUID> s1 = HeardPlayers.mutedSet();
        assertSame(s1, HeardPlayers.mutedSet(), "cached until config changes");
        assertFalse(s1.contains(a));
        HeardPlayers.setMuted(a, "Ann", true);
        assertTrue(HeardPlayers.mutedSet().contains(a));
        ClientConfig.MUTED_PLAYERS.set(List.of(b + "|Bob"));   // 直接改配置（如 K 菜单外部改动）
        assertEquals(java.util.Set.of(b), HeardPlayers.mutedSet());
        ClientConfig.reloadFrom(dir);
        assertEquals(java.util.Set.of(b), HeardPlayers.mutedSet());
        assertThrows(UnsupportedOperationException.class, () -> HeardPlayers.mutedSet().add(a));
    }
}
