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
        assertTrue(RecordingDeskBlock.redstoneLatch(songs, DESK, false, true, 5000), "new POWERED value");
        assertEquals(5000, song().startedAtServerMs());
        // 信号保持不变：不是边沿，不重新开始
        assertTrue(RecordingDeskBlock.redstoneLatch(songs, DESK, true, true, 9000));
        assertEquals(5000, song().startedAtServerMs());
    }

    @Test
    void redstoneFallingEdgeStops() {
        RecordingDeskBlock.placed(songs, DESK, PLACER);
        RecordingDeskBlock.redstoneLatch(songs, DESK, false, true, 5000);
        assertFalse(RecordingDeskBlock.redstoneLatch(songs, DESK, true, false, 7000), "new POWERED value");
        assertTrue(song().startedAtServerMs() < 0);
        // 一直没信号：不是边沿，之后按按键播放的歌不会被它停掉
        songs.redstone(DESK, true, 7500);
        assertFalse(RecordingDeskBlock.redstoneLatch(songs, DESK, false, false, 8000));
        assertEquals(7500, song().startedAtServerMs());
    }

    @Test
    void latchWorksWithoutService() {
        assertTrue(RecordingDeskBlock.redstoneLatch(null, DESK, false, true, 0), "POWERED still follows the signal");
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
        assertTrue(songs.register(DESK, id, 0).ok(), "the song can be registered again when the chunk reloads");
        assertEquals(PLACER, song().leader());
    }

    /** 配对判定的纯逻辑：不潜行或点的不是录音台都不配对。（录音台实例要方块引导，这里只测否定分支。） */
    @Test
    void guitarPairingNeedsSneakAndDesk() {
        assertFalse(RecordingDeskBlock.pairsOnUse(true, null));
        assertFalse(RecordingDeskBlock.pairsOnUse(false, null));
    }

    /** 插口落在 4 轨机主机背板外侧、机身高度内，且避开灯箱杆（量模型 JSON，不手抄数字）。 */
    @Test
    void jacksSitOnTheBackOfTheBody() throws Exception {
        com.google.gson.JsonObject model;
        try (var in = RecordingDeskBlock.class.getResourceAsStream("/assets/riffcraft/models/block/recording_desk_cell0.json")) {
            model = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(in)).getAsJsonObject();
        }
        var sockets = new java.util.ArrayList<Double>();
        double backZ = 0, topY = 0, bottomY = 99, poleX0 = 0, poleX1 = 0;
        for (var el : model.getAsJsonArray("elements")) {
            var o = el.getAsJsonObject();
            var from = o.getAsJsonArray("from");
            var to = o.getAsJsonArray("to");
            String name = o.has("name") ? o.get("name").getAsString() : "";
            if (name.startsWith("tier")) {          // 机身由几层叠成，后背是同一个平面
                backZ = Math.max(backZ, to.get(2).getAsDouble());
                topY = Math.max(topY, to.get(1).getAsDouble());
                bottomY = Math.min(bottomY, from.get(1).getAsDouble());
            }
            if (name.equals("jack")) sockets.add((from.get(0).getAsDouble() + to.get(0).getAsDouble()) / 2);
            if (name.equals("sign_pole")) { poleX0 = from.get(0).getAsDouble(); poleX1 = to.get(0).getAsDouble(); }
        }
        assertTrue(backZ > 0 && poleX1 > poleX0, "模型里找不到 tier / sign_pole");
        for (double x : new double[]{RecordingDeskBlock.JACK_X_SPEAKER, RecordingDeskBlock.JACK_X_IN}) {
            assertTrue(RecordingDeskBlock.JACK_Z * 16 >= backZ && RecordingDeskBlock.JACK_Z * 16 < backZ + 0.5, "插口贴在背板外");
            assertTrue(RecordingDeskBlock.JACK_Y > bottomY && RecordingDeskBlock.JACK_Y < topY, "插口在机身高度内");
            assertTrue(x * 16 < poleX0 - 1 || x * 16 > poleX1 + 1, "插口避开灯箱杆");
            assertTrue(sockets.stream().anyMatch(s -> Math.abs(s - x * 16) < 0.05), "线插在模型画出来的插孔里");
        }
    }
}
