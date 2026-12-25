package dev.riffcraft.guide;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.riffcraft.catalog.GeneratedCatalog;
import dev.riffcraft.catalog.GuitarEntry;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 新手指南的数据文件：配方解锁、吉他标签、语言键、进度树。 */
class GuideDataTest {
    private static final String[] NAMES = {"root", "first_guitar", "first_note", "plugged_in", "pedal",
            "first_track", "first_disc", "on_air", "band"};
    private static final String[] PARENTS = {null, "root", "first_guitar", "first_note", "plugged_in",
            "plugged_in", "first_track", "first_disc", "first_track"};

    private static JsonObject res(String path) throws IOException {
        try (InputStream in = GuideDataTest.class.getResourceAsStream("/" + path)) {
            assertNotNull(in, "missing resource " + path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Set<String> strings(JsonArray a) {
        Set<String> out = new TreeSet<>();
        for (JsonElement e : a) out.add(e.getAsString());
        return out;
    }

    @Test
    void rootRewardsListEveryRecipe() throws IOException, URISyntaxException {
        Set<String> listed = strings(res("data/riffcraft/advancement/guide/root.json")
                .getAsJsonObject("rewards").getAsJsonArray("recipes"));
        Path dir = Paths.get(GuideDataTest.class.getResource("/data/riffcraft/recipe").toURI());
        Set<String> actual = new TreeSet<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".json"))
                    .forEach(n -> actual.add("riffcraft:" + n.substring(0, n.length() - 5)));
        }
        Set<String> missing = new TreeSet<>(actual);
        missing.removeAll(listed);
        Set<String> extra = new TreeSet<>(listed);
        extra.removeAll(actual);
        assertTrue(missing.isEmpty() && extra.isEmpty(),
                "root.json 配方列表与目录不一致，缺少: " + missing + "，多出: " + extra + "（重跑 tools/guide/advancements.py）");
    }

    @Test
    void guitarTagCoversEveryGuitarItem() throws IOException {
        Set<String> tag = strings(res("data/riffcraft/tags/item/guitars.json").getAsJsonArray("values"));
        Set<String> expected = new TreeSet<>(Set.of("riffcraft:guitar_st", "riffcraft:guitar_md28",
                "riffcraft:guitar_gj200", "riffcraft:guitar_t814ce"));
        for (GuitarEntry e : GeneratedCatalog.GUITARS) expected.add("riffcraft:" + e.itemId());
        expected.removeAll(tag);
        assertTrue(expected.isEmpty(), "标签缺少吉他: " + expected);
    }

    /** 提到按键的句子用 %s，由游戏填玩家实际绑定的键：改了键位之后提示不能还写着 K / L。 */
    @Test
    void keyHintsFollowTheBinding() throws IOException {
        for (String lang : new String[]{"zh_cn", "en_us"}) {
            JsonObject l = res("assets/riffcraft/lang/" + lang + ".json");
            for (String key : new String[]{"message.riffcraft.share_live_notice", "message.riffcraft.share_live_off_notice", "gui.riffcraft.desk.input_hint",
                    "advancements.riffcraft.guide.first_guitar.description", "riffcraft.guide.press_k",
                    "gui.riffcraft.wizard.done.row2", "message.riffcraft.audio_error"}) {
                String s = l.get(key).getAsString();
                assertTrue(s.contains(key.endsWith("audio_error") ? "%2$s" : "%s"), lang + " " + key + ": " + s);
                assertFalse(s.matches(".*(?<![A-Za-z])[KL](?![A-Za-z]).*"), lang + " " + key + ": " + s);
            }
        }
        assertEquals("key.riffcraft.audio_settings", res("data/riffcraft/advancement/guide/first_guitar.json")
                .getAsJsonObject("display").getAsJsonObject("description").getAsJsonArray("with")
                .get(0).getAsJsonObject().get("keybind").getAsString());
    }

    @Test
    void everyAdvancementHasLangKeys() throws IOException {
        for (String lang : new String[]{"zh_cn", "en_us"}) {
            JsonObject l = res("assets/riffcraft/lang/" + lang + ".json");
            int max = lang.equals("zh_cn") ? 40 : 80;
            for (String n : NAMES) {
                String base = "advancements.riffcraft.guide." + n;
                assertTrue(l.has(base + ".title"), lang + " " + base + ".title");
                assertTrue(l.has(base + ".description"), lang + " " + base + ".description");
                assertTrue(l.get(base + ".description").getAsString().length() <= max, lang + " " + n + " 说明过长");
            }
        }
    }

    @Test
    void parentsFormSpecTree() throws IOException {
        for (int i = 0; i < NAMES.length; i++) {
            JsonObject a = res("data/riffcraft/advancement/guide/" + NAMES[i] + ".json");
            String parent = a.has("parent") ? a.get("parent").getAsString() : null;
            assertEquals(PARENTS[i] == null ? null : "riffcraft:guide/" + PARENTS[i], parent, NAMES[i]);
        }
    }
}
