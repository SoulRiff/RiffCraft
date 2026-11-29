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
}
