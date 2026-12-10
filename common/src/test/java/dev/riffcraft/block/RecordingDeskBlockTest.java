package dev.riffcraft.block;

import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongStore;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 录音台与歌服务的约定：放置者当队长、拆掉转孤立、红石边沿播放 / 停止（不看权限）。 */
class RecordingDeskBlockTest {
    static final DeskKey DESK = new DeskKey("minecraft:overworld", new BlockPos(5, 64, -3));
    static final UUID PLACER = new UUID(0, 7);

    @TempDir Path dir;
    SongService songs;

    @BeforeEach
    void setUp() {
        songs = new SongService(new SongStore(dir), () -> new SongLimits(8, 60, 4194304, 7), new SongService.Broadcaster() {
            @Override public Collection<UUID> nearby(DeskKey desk) { return List.of(); }
            @Override public void send(UUID player, CustomPacketPayload msg) {}
        });
    }

    Song song() { return songs.songAt(DESK).orElseThrow(); }

    @Test
    void placerBecomesLeader() {
        UUID id = RecordingDeskBlock.placed(songs, DESK, PLACER);
        assertEquals(id, song().id());
        assertEquals(PLACER, song().leader());
        assertTrue(song().members().contains(PLACER));
    }

    @Test
    void redstoneRisingEdgePlays() {
        RecordingDeskBlock.placed(songs, DESK, PLACER);
        assertTrue(song().startedAtServerMs() < 0, "a new song is stopped");
        assertTrue(RecordingDeskBlock.signal(songs, DESK, false, true, 5000));
        assertEquals(5000, song().startedAtServerMs());
        // 信号保持不变：不是边沿，不重新开始
        assertFalse(RecordingDeskBlock.signal(songs, DESK, true, true, 9000));
        assertEquals(5000, song().startedAtServerMs());
    }

    @Test
    void redstoneFallingEdgeStops() {
        RecordingDeskBlock.placed(songs, DESK, PLACER);
        RecordingDeskBlock.signal(songs, DESK, false, true, 5000);
        assertTrue(RecordingDeskBlock.signal(songs, DESK, true, false, 7000));
        assertTrue(song().startedAtServerMs() < 0);
        assertFalse(RecordingDeskBlock.signal(songs, DESK, false, false, 8000));
    }

    @Test
    void breakingOrphansSong() {
        UUID id = RecordingDeskBlock.placed(songs, DESK, PLACER);
        RecordingDeskBlock.broken(songs, DESK);
        assertTrue(songs.songAt(DESK).isEmpty());
        assertTrue(Files.isDirectory(dir.resolve("orphaned").resolve(id.toString())));
        assertFalse(Files.exists(dir.resolve(id.toString())));
    }

    @Test
    void chunkUnloadKeepsSongForReload() {
        UUID id = RecordingDeskBlock.placed(songs, DESK, PLACER);
        songs.unregister(DESK, id);
        assertTrue(songs.songAt(DESK).isEmpty());
        assertFalse(Files.exists(dir.resolve("orphaned").resolve(id.toString())));
        assertTrue(songs.register(DESK, id, 0), "the song can be registered again when the chunk reloads");
        assertEquals(PLACER, song().leader());
    }
}
