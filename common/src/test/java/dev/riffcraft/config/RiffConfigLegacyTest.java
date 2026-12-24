package dev.riffcraft.config;

import dev.riffcraft.ClientConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RiffConfigLegacyTest {
    @Test
    void legacyConfigCountsAsDone(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("riffcraft-client.json"), "{\"audio\":{\"bufferFrames\":256}}");
        ClientConfig.reloadFrom(dir);
        assertTrue(ClientConfig.wizardDone());
        // 老玩家之后再存盘，下次启动仍然算已完成
        ClientConfig.save();
        ClientConfig.reloadFrom(dir);
        assertTrue(ClientConfig.wizardDone());
    }

    @Test
    void freshConfigNotDone(@TempDir Path dir) throws Exception {
        ClientConfig.reloadFrom(dir);
        assertFalse(ClientConfig.wizardDone());
        assertTrue(Files.readString(dir.resolve("riffcraft-client.json")).replaceAll("\\s", "").contains("\"setupWizardDone\":false"));
        ClientConfig.reloadFrom(dir);   // 第二次启动：文件已有这个键
        assertFalse(ClientConfig.wizardDone());
    }
}
