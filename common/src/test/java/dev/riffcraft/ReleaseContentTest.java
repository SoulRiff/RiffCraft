package dev.riffcraft;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 发布的 jar 不带 dev.riffcraft.test 和 WasapiProbe（见两个加载器的 build.gradle）：正式代码引用了它们，玩家那边就会 NoClassDefFoundError。 */
class ReleaseContentTest {
    @Test void shippedCodeNeverReferencesDevOnlyClasses() throws Exception {
        Path root = Path.of(ClientConfig.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> bad = new ArrayList<>();
        int seen = 0;
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (rel.startsWith("dev/riffcraft/test/") || rel.contains("/WasapiProbe")) continue;
                seen++;
                String s = new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.ISO_8859_1);   // 类引用在常量池里是 dev/riffcraft/… 形式
                if (s.contains("dev/riffcraft/test/") || s.contains("wasapi/WasapiProbe")) bad.add(rel);
            }
        }
        assertTrue(seen > 300, "only " + seen + " classes found in " + root);
        assertEquals(List.of(), bad);
    }
}
