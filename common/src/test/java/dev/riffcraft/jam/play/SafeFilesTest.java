package dev.riffcraft.jam.play;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 写 .tmp 再原子改名、重名加 -n：导出的 WAV 和 .riffsong 共用。 */
class SafeFilesTest {
    @TempDir Path dir;

    List<String> names() throws IOException {
        try (Stream<Path> s = Files.list(dir)) { return s.map(p -> p.getFileName().toString()).sorted().toList(); }
    }

    @Test
    void failureLeavesNoTmp() throws IOException {
        assertThrows(IOException.class, () -> SafeFiles.writeUnique(dir, "a.bin", out -> {
            out.write(new byte[]{1, 2, 3});
            throw new IOException("disk full");
        }));
        assertEquals(List.of(), names());
        assertThrows(IllegalStateException.class, () -> SafeFiles.writeUnique(dir, "b.bin", out -> {
            throw new IllegalStateException("bug");
        }));
        assertEquals(List.of(), names());
    }

    @Test
    void uniqueNamesAndBytes() throws IOException {
        Path a = SafeFiles.writeUnique(dir, "song.riffsong", new byte[]{1});
        Path b = SafeFiles.writeUnique(dir, "song.riffsong", new byte[]{2});
        Path c = SafeFiles.writeUnique(dir, "song.riffsong", out -> out.write(3));
        assertEquals(List.of("song-2.riffsong", "song-3.riffsong", "song.riffsong"), names());
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(a));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(b));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(c));
    }

    @Test
    void createsTheDirectoryAndRejectsPathsInTheName() throws IOException {
        Path sub = dir.resolve("x").resolve("y");
        SafeFiles.writeUnique(sub, "f.txt", new byte[]{9});
        assertTrue(Files.isRegularFile(sub.resolve("f.txt")));
        assertThrows(IllegalArgumentException.class, () -> SafeFiles.writeUnique(dir, "../evil.txt", new byte[]{1}));
        assertThrows(IllegalArgumentException.class, () -> SafeFiles.writeUnique(dir, "a/b.txt", new byte[]{1}));
        assertThrows(IllegalArgumentException.class, () -> SafeFiles.writeUnique(dir, "", new byte[]{1}));
    }
}
