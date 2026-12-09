package dev.riffcraft.config;

import dev.riffcraft.ClientConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigMigrationTest {
    private static final String OLD_TOML = """
            [audio]
            \t#Input device (mixer) name. Empty = system default.
            \tinputDevice = "JAM BUDDY II"
            \t#Input channel: 0 = left/input 1, 1 = right/input 2
            \t# Default: 0
            \t# Range: 0 ~ 1
            \tinputChannel = 1
            \tbufferFrames = 256
            \tinputGain = 3.9312727451324463
            \toutputVolume = 0.9939174056053162
            \tgateThresholdDb = -48.0
            \toutputDevice = "MacBook Pro扬声器"
            \tbackend = "openal"
            \trealPickup = "p90"

            [play]
            \tfootswitchTarget = "minecraft:overworld|-12|70|14|0"
            """;

    @Test
    void defaultsWhenNothingExists(@TempDir Path dir) throws Exception {
        ClientConfig.reloadFrom(dir);
        assertEquals("", ClientConfig.INPUT_DEVICE.get());
        assertEquals("auto", ClientConfig.BACKEND.get());
        assertTrue(ClientConfig.WASAPI_EXCLUSIVE.get());
        assertEquals(0, ClientConfig.INPUT_CHANNEL.get());
        assertEquals(128, ClientConfig.BUFFER_FRAMES.get());
        assertEquals(1.0, ClientConfig.INPUT_GAIN.get());
        assertEquals(1.0, ClientConfig.OUTPUT_VOLUME.get());
        assertEquals(-62.0, ClientConfig.GATE_THRESHOLD_DB.get());
        assertEquals("off", ClientConfig.REAL_PICKUP.get());
        assertEquals("", ClientConfig.FOOTSWITCH_TARGET.get());
        assertEquals(1.0, ClientConfig.OTHER_PLAYERS_VOLUME.get());
        assertTrue(ClientConfig.HEAR_OTHERS.get());
        assertTrue(ClientConfig.MUTED_PLAYERS.get().isEmpty());
        assertTrue(Files.exists(dir.resolve("riffcraft-client.json")));
    }

    @Test
    void migratesTomlWhenJsonIsMissingAndLeavesTomlAlone(@TempDir Path dir) throws Exception {
        Path toml = dir.resolve("riffcraft-client.toml");
        Files.writeString(toml, OLD_TOML);
        ClientConfig.reloadFrom(dir);

        assertEquals("JAM BUDDY II", ClientConfig.INPUT_DEVICE.get());
        assertEquals("MacBook Pro扬声器", ClientConfig.OUTPUT_DEVICE.get());
        assertEquals("openal", ClientConfig.BACKEND.get());
        assertEquals(1, ClientConfig.INPUT_CHANNEL.get());
        assertEquals(256, ClientConfig.BUFFER_FRAMES.get());
        assertEquals(3.9312727451324463, ClientConfig.INPUT_GAIN.get());
        assertEquals(0.9939174056053162, ClientConfig.OUTPUT_VOLUME.get());
        assertEquals(-48.0, ClientConfig.GATE_THRESHOLD_DB.get());
        assertEquals("p90", ClientConfig.REAL_PICKUP.get());
        assertEquals("minecraft:overworld|-12|70|14|0", ClientConfig.FOOTSWITCH_TARGET.get());

        assertTrue(Files.exists(dir.resolve("riffcraft-client.json")), "migration must write the json");
        assertEquals(OLD_TOML, Files.readString(toml), "old toml is left untouched");

        // 重新从 json 读：值一样（json 优先于 toml）
        Files.writeString(toml, "[audio]\ninputDevice = \"other\"\n");
        ClientConfig.reloadFrom(dir);
        assertEquals("JAM BUDDY II", ClientConfig.INPUT_DEVICE.get());
        assertEquals(-48.0, ClientConfig.GATE_THRESHOLD_DB.get());
    }

    @Test
    void setSavesAndSurvivesReload(@TempDir Path dir) {
        ClientConfig.reloadFrom(dir);
        ClientConfig.INPUT_GAIN.set(2.5);
        ClientConfig.FOOTSWITCH_TARGET.set("minecraft:the_nether|1|2|3|4");
        ClientConfig.reloadFrom(dir);
        assertEquals(2.5, ClientConfig.INPUT_GAIN.get());
        assertEquals("minecraft:the_nether|1|2|3|4", ClientConfig.FOOTSWITCH_TARGET.get());
    }

    @Test
    void outOfRangeIsClampedAndBadValuesRejected(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("riffcraft-client.json"), """
                {"audio": {"bufferFrames": 99999, "inputGain": -3, "inputChannel": 7, "gateThresholdDb": -500,
                           "backend": "asio", "realPickup": "banjo", "outputVolume": "loud"}}
                """);
        ClientConfig.reloadFrom(dir);
        assertEquals(1024, ClientConfig.BUFFER_FRAMES.get());
        assertEquals(0.0, ClientConfig.INPUT_GAIN.get());
        assertEquals(1, ClientConfig.INPUT_CHANNEL.get());
        assertEquals(-100.0, ClientConfig.GATE_THRESHOLD_DB.get());
        assertEquals("auto", ClientConfig.BACKEND.get());
        assertEquals("off", ClientConfig.REAL_PICKUP.get());
        assertEquals(1.0, ClientConfig.OUTPUT_VOLUME.get());

        ClientConfig.BUFFER_FRAMES.set(10);
        assertEquals(64, ClientConfig.BUFFER_FRAMES.get());
        ClientConfig.BACKEND.set("asio");
        assertEquals("auto", ClientConfig.BACKEND.get());
        ClientConfig.BACKEND.set("wasapi");
        assertEquals("wasapi", ClientConfig.BACKEND.get());
        assertTrue(ClientConfig.WASAPI_EXCLUSIVE.get(), "WASAPI exclusive defaults to on");
        ClientConfig.BACKEND.set("javasound");
        assertEquals("javasound", ClientConfig.BACKEND.get());
    }

    @Test
    void corruptJsonFallsBackToDefaults(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("riffcraft-client.json"), "{ not json");
        ClientConfig.reloadFrom(dir);
        assertEquals(128, ClientConfig.BUFFER_FRAMES.get());
    }

    @Test
    void corruptAndLongUnicodeEscapesDoNotKillMigration(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("riffcraft-client.toml"), """
                [audio]
                \tinputDevice = "bad\\uZZ12x"
                \toutputDevice = "emoji\\U0001F3B8!"
                \tbufferFrames = 256
                """);
        ClientConfig.reloadFrom(dir);
        assertEquals("bad\\uZZ12x", ClientConfig.INPUT_DEVICE.get());
        assertEquals("emoji" + new String(Character.toChars(0x1F3B8)) + "!", ClientConfig.OUTPUT_DEVICE.get());
        assertEquals(256, ClientConfig.BUFFER_FRAMES.get());
    }

    @Test
    void signedHexInUnicodeEscapesIsKeptLiterally(@TempDir Path dir) throws Exception {
        // Integer.parseInt 接受前导 +/-："\\u+041" 会被误读成 'A'，"\\u-000" 会变成 NUL
        Files.writeString(dir.resolve("riffcraft-client.toml"), """
                [audio]
                \tinputDevice = "a\\u+041b"
                \toutputDevice = "c\\u-000d"
                """);
        ClientConfig.reloadFrom(dir);
        assertEquals("a\\u+041b", ClientConfig.INPUT_DEVICE.get());
        assertEquals("c\\u-000d", ClientConfig.OUTPUT_DEVICE.get());
    }

    @Test
    void saveLeavesNoTmpAndStrayTmpDoesNotBreakLoad(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("riffcraft-client.json.tmp"), "{garbage");
        ClientConfig.reloadFrom(dir);
        ClientConfig.BUFFER_FRAMES.set(512);
        ClientConfig.reloadFrom(dir);
        assertEquals(512, ClientConfig.BUFFER_FRAMES.get());
        ClientConfig.BUFFER_FRAMES.set(256);
        assertFalse(Files.exists(dir.resolve("riffcraft-client.json.tmp")));
        ClientConfig.reloadFrom(dir);
        assertEquals(256, ClientConfig.BUFFER_FRAMES.get());
    }

    @Test
    void mutedPlayersDropInvalidUuidsAndRoundTrip(@TempDir Path dir) throws Exception {
        String a = "123e4567-e89b-12d3-a456-426614174000", b = "00000000-0000-0000-0000-000000000001";
        Files.writeString(dir.resolve("riffcraft-client.json"),
                "{\"play\":{\"mutedPlayers\":[\"" + a + "\",\"not-a-uuid\",5,\"" + a + "\",\"\"],"
                        + "\"otherPlayersVolume\":9,\"hearOthers\":false}}");
        ClientConfig.reloadFrom(dir);
        assertEquals(java.util.List.of(a), ClientConfig.MUTED_PLAYERS.get());
        assertEquals(2.0, ClientConfig.OTHER_PLAYERS_VOLUME.get());
        assertFalse(ClientConfig.HEAR_OTHERS.get());

        ClientConfig.MUTED_PLAYERS.set(java.util.List.of(a, b, "junk"));
        assertEquals(java.util.List.of(a, b), ClientConfig.MUTED_PLAYERS.get());
        ClientConfig.reloadFrom(dir);
        assertEquals(java.util.List.of(a, b), ClientConfig.MUTED_PLAYERS.get());
    }
}
