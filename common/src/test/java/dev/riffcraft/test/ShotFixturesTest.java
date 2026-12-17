package dev.riffcraft.test;

import dev.riffcraft.jam.disc.RiffSongLibrary;
import dev.riffcraft.jam.song.SongLimits;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 截图冒烟用的两个 .riffsong：提交的文件就是 ShotFixtures 生成的那两份；一个能导入，一个 9 轨超过默认上限。 */
class ShotFixturesTest {
    static byte[] resource(String name) throws IOException {
        try (InputStream in = ShotFixturesTest.class.getResourceAsStream(ShotFixtures.RESOURCE_DIR + name)) {
            assertNotNull(in, "missing fixture " + name);
            return in.readAllBytes();
        }
    }

    @Test
    void fixtureFilesMatchTheBuilder() throws IOException {
        String out = System.getenv("RC_WRITE_SHOT_FIXTURES");     // 改了 ShotFixtures 时设这个变量跑一次，重写提交的文件
        if (out != null) {
            Files.write(Path.of(out, ShotFixtures.GOOD), ShotFixtures.goodFile());
            Files.write(Path.of(out, ShotFixtures.NINE), ShotFixtures.nineTrackFile());
        }
        assertArrayEquals(ShotFixtures.goodFile(), resource(ShotFixtures.GOOD));
        assertArrayEquals(ShotFixtures.nineTrackFile(), resource(ShotFixtures.NINE));
    }

    @Test
    void oneImportsAndOneHasProblems() throws IOException {
        assertTrue(RiffSongLibrary.inspect(resource(ShotFixtures.GOOD), SongLimits.DEFAULTS).ok());
        var nine = RiffSongLibrary.inspect(resource(ShotFixtures.NINE), SongLimits.DEFAULTS);
        assertNotNull(nine.song(), "parses");
        assertFalse(nine.ok(), "9 tracks > default 8");
    }
}
