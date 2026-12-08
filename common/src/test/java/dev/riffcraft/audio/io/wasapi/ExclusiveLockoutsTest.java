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
}
