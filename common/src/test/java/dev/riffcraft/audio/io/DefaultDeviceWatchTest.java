package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DefaultDeviceWatchTest {
    @Test
    void followsDefaultOnlyWhenNoDeviceChosen() {
        assertTrue(DefaultDeviceWatch.shouldReopen("", 41, 57));
        assertFalse(DefaultDeviceWatch.shouldReopen("", 41, 41));
        assertFalse(DefaultDeviceWatch.shouldReopen("JAM BUDDY II", 41, 57));
        assertFalse(DefaultDeviceWatch.shouldReopen("", 41, 0));   // 查询失败时不乱重启
    }
}
