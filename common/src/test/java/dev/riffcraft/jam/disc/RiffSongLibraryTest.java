package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.SongLimits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 客户端列出 riffcraft/songs/ 里的 .riffsong：只列直接放在里面的普通文件，不跟符号链接，超限的不读入内存。 */
class RiffSongLibraryTest {
    static final long MAX = RiffSongFile.maxFileBytes(SongLimits.DEFAULTS);

    @TempDir Path dir;

    Path put(String name, byte[] data) throws IOException {
        Path p = dir.resolve(name);
        Files.createDirectories(p.getParent());
        Files.write(p, data);
        return p;
    }

    @Test
    void listsOnlyRegularRiffsongFiles() throws IOException {
        byte[] good = RiffSongFile.write(RiffSongFixtures.small());
        put("b-song.riffsong", good);
        put("a-song.RIFFSONG", good);
        put("notes.txt", new byte[]{1});
        put("song.riffsong.bak", good);
        put("nested/inner.riffsong", good);                     // 子目录里的不列
        Files.createDirectories(dir.resolve("folder.riffsong"));    // 名字像但是目录
        Path target = put("elsewhere/real.riffsong", good);
        boolean linked = true;
        try {
            Files.createSymbolicLink(dir.resolve("link.riffsong"), target);
        } catch (IOException | UnsupportedOperationException e) {
            linked = false;   // 这个系统不让建符号链接：只少一个断言
        }
        List<RiffSongLibrary.Entry> out = RiffSongLibrary.list(dir, MAX);
        assertEquals(List.of("a-song.RIFFSONG", "b-song.riffsong"), out.stream().map(RiffSongLibrary.Entry::fileName).toList());
        assertEquals(good.length, out.get(0).size());
        assertFalse(out.get(0).tooLarge());
        assertEquals(dir.resolve("b-song.riffsong"), out.get(1).file());
        if (linked) assertTrue(out.stream().noneMatch(e -> e.fileName().equals("link.riffsong")));
    }

    @Test
    void missingOrEmptyDirectoryListsNothing() {
        assertTrue(RiffSongLibrary.list(dir.resolve("nope"), MAX).isEmpty());
        assertTrue(RiffSongLibrary.list(dir, MAX).isEmpty());
    }

    @Test
    void oversizedFileIsMarkedAndNeverRead() throws IOException {
        Path big = put("big.riffsong", new byte[(int) MAX + 1]);
        put("ok.riffsong", RiffSongFile.write(RiffSongFixtures.small()));
        List<RiffSongLibrary.Entry> out = RiffSongLibrary.list(dir, MAX);
        assertEquals(2, out.size());
        RiffSongLibrary.Entry e = out.get(0);
        assertEquals("big.riffsong", e.fileName());
        assertTrue(e.tooLarge());
        assertEquals(MAX + 1, e.size());
        // inspect 对超限的文件不读内容，直接报 file_too_large
        RiffSongLibrary.Inspection in = RiffSongLibrary.inspect(big, SongLimits.DEFAULTS);
        assertNull(in.song());
        assertEquals(1, in.problems().size());
        assertEquals("file_too_large", in.problems().get(0).key());
    }

    @Test
    void inspectGoodFileHasNoProblems() throws IOException {
        Path p = put("ok.riffsong", RiffSongFile.write(RiffSongFixtures.small()));
        RiffSongLibrary.Inspection in = RiffSongLibrary.inspect(p, SongLimits.DEFAULTS);
        assertEquals("Fixture Song", in.song().name());
        assertTrue(in.problems().isEmpty());
    }

    @Test
    void inspectReportsProblems() throws IOException {
        Path p = put("ok.riffsong", RiffSongFile.write(RiffSongFixtures.small()));
        // 服务器只允许 1 条音轨：解析成功，但有上限问题
        RiffSongLibrary.Inspection tight = RiffSongLibrary.inspect(p, new SongLimits(1, 60, 4194304, 7));
        assertNotNull(tight.song());
        assertEquals(List.of("track_limit"), tight.problems().stream().map(RiffSongFile.Problem::key).toList());
        // 解析失败：只有那一个问题，没有歌
        Path bad = put("bad.riffsong", new byte[]{'R', 'S', 'N', 'G', 0, 2});
        RiffSongLibrary.Inspection in = RiffSongLibrary.inspect(bad, SongLimits.DEFAULTS);
        assertNull(in.song());
        assertEquals(List.of("unsupported_version"), in.problems().stream().map(RiffSongFile.Problem::key).toList());
        // 读不到的文件：同样只有一个问题
        RiffSongLibrary.Inspection gone = RiffSongLibrary.inspect(dir.resolve("gone.riffsong"), SongLimits.DEFAULTS);
        assertNull(gone.song());
        assertEquals(List.of("unreadable"), gone.problems().stream().map(RiffSongFile.Problem::key).toList());
    }

    @Test
    void inspectDoesNotFollowSymlinks() throws IOException {
        Path target = put("elsewhere/real.riffsong", RiffSongFile.write(RiffSongFixtures.small()));
        Path link = dir.resolve("link.riffsong");
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            return;
        }
        assertEquals(List.of("unreadable"), RiffSongLibrary.inspect(link, SongLimits.DEFAULTS).problems().stream()
                .map(RiffSongFile.Problem::key).toList());
    }

    @Test
    void readBytesRefusesGrowthPastTheCap() throws IOException {
        Path p = put("x.riffsong", new byte[100]);
        assertEquals(100, RiffSongLibrary.readBytes(p, 100).length);
        assertThrows(RiffSongException.class, () -> RiffSongLibrary.readBytes(p, 99));
    }
}
