package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** "独占不稳定"锁定：每设备、每侧，存盘跨重启；retryWasapi() 用 clear() 清掉。 */
class ExclusiveLockoutsTest {
    @TempDir Path dir;

    @Test
    void roundTripThroughTheStore() {
        Path file = dir.resolve("config").resolve(ExclusiveLockouts.FILE_NAME);
        ExclusiveLockouts a = new ExclusiveLockouts(file);
        assertTrue(a.isEmpty());
        assertTrue(a.lock(true, "Microphone (iVCam)"));
        assertFalse(a.lock(true, "Microphone (iVCam)"), "already locked");
        assertTrue(Files.exists(file));
        // "重启"：新实例从文件读
        ExclusiveLockouts b = new ExclusiveLockouts(file);
        assertTrue(b.isLocked(true, "Microphone (iVCam)"));
        assertFalse(b.isLocked(false, "Microphone (iVCam)"), "per side");
        assertFalse(b.isLocked(true, "Microphone (JAM BUDDY II)"), "per device");
        assertTrue(b.keys().contains(ExclusiveLockouts.key(true, "Microphone (iVCam)")));
        assertTrue(b.lock(false, "Speakers (iVCam)"));
        assertEquals(2, new ExclusiveLockouts(file).keys().size());
        // 清除（K 菜单"重试 WASAPI"）：文件删掉，重启后也不再锁定
        int rev = b.revision();
        b.clear();
        assertTrue(b.isEmpty());
        assertNotEquals(rev, b.revision());
        assertFalse(Files.exists(file));
        assertTrue(new ExclusiveLockouts(file).isEmpty());
    }

    @Test
    void revisionChangesOnlyWhenTheSetChanges() {
        ExclusiveLockouts a = new ExclusiveLockouts(dir.resolve(ExclusiveLockouts.FILE_NAME));
        int r0 = a.revision();
        a.lock(true, "X");
        int r1 = a.revision();
        assertNotEquals(r0, r1);
        a.lock(true, "X");
        assertEquals(r1, a.revision());
    }

    @Test
    void noFileMeansInMemoryOnlyAndJunkLinesAreIgnored() throws Exception {
        ExclusiveLockouts mem = new ExclusiveLockouts(null);
        assertTrue(mem.lock(false, "Out"));
        assertTrue(mem.isLocked(false, "Out"));
        mem.clear();
        assertTrue(mem.isEmpty());

        Path file = dir.resolve(ExclusiveLockouts.FILE_NAME);
        Files.writeString(file, "# comment\ngarbage\nrender\tSpeakers (X)\n\ncapture\t\n");
        ExclusiveLockouts f = new ExclusiveLockouts(file);
        assertTrue(f.isLocked(false, "Speakers (X)"));
        assertEquals(1, f.keys().size());
    }

    @Test
    void lineBreaksInDeviceNamesCannotForgeEntries() {
        Path file = dir.resolve(ExclusiveLockouts.FILE_NAME);
        ExclusiveLockouts a = new ExclusiveLockouts(file);
        a.lock(true, "Mic\nrender\tOther");
        ExclusiveLockouts b = new ExclusiveLockouts(file);
        assertFalse(b.isLocked(false, "Other"));
        assertTrue(b.isLocked(true, "Mic\nrender\tOther"));
    }

    /**
     * 终审 M2：设备名为空 / null 的锁定以前会写进文件、读回时又被跳过，于是每次启动都重新触发、重新提示。
     * 现在不存盘，只在本次游戏的内存里生效（照样让这次的重开走共享）。
     */
    @Test
    void blankDeviceNamesAreSessionOnly() {
        Path file = dir.resolve(ExclusiveLockouts.FILE_NAME);
        ExclusiveLockouts a = new ExclusiveLockouts(file);
        assertTrue(a.lock(true, ""));
        assertTrue(a.lock(false, null));
        assertFalse(Files.exists(file), "nothing persisted for blank names");
        assertTrue(a.isLocked(true, ""), "still effective this session");
        assertTrue(a.keys().contains(ExclusiveLockouts.key(true, "")));
        assertFalse(a.isEmpty());
        assertTrue(new ExclusiveLockouts(file).isEmpty());
        // 有名字的照样存盘，空名字的不跟着写进去
        assertTrue(a.lock(true, "Microphone (iVCam)"));
        ExclusiveLockouts b = new ExclusiveLockouts(file);
        assertEquals(1, b.keys().size());
        a.clear();
        assertTrue(a.isEmpty());
        assertFalse(a.isLocked(true, ""));
    }

    /** 终审 M1：先写临时文件再原子改名（崩在写一半不会留下截断的文件）：只读的旧文件也能被整个换掉，不留临时文件。 */
    @Test
    void saveReplacesTheFileByRenameAndLeavesNoTemp() throws Exception {
        Path file = dir.resolve(ExclusiveLockouts.FILE_NAME);
        ExclusiveLockouts a = new ExclusiveLockouts(file);
        assertTrue(a.lock(true, "Microphone (iVCam)"));
        assertTrue(file.toFile().setWritable(false), "make the old file read-only");
        try {
            assertTrue(a.lock(false, "Speakers (iVCam)"));
            ExclusiveLockouts b = new ExclusiveLockouts(file);
            assertTrue(b.isLocked(false, "Speakers (iVCam)"), "written via a temp file + rename, not in place");
            assertTrue(b.isLocked(true, "Microphone (iVCam)"));
        } finally {
            file.toFile().setWritable(true);
        }
        try (var l = Files.list(dir)) {
            assertEquals(java.util.List.of(ExclusiveLockouts.FILE_NAME), l.map(p -> p.getFileName().toString()).toList());
        }
    }
}
