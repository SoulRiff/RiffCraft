package dev.riffcraft.guide;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class MilestoneTriggerTest {
    private static JsonElement json(String s) { return JsonParser.parseString(s); }

    @Test
    void instanceCodecRoundTrip() {
        var decoded = MilestoneTrigger.Instance.CODEC.parse(JsonOps.INSTANCE, json("{\"id\":\"first_note\"}"))
                .getOrThrow();
        assertEquals("first_note", decoded.id());
        JsonElement encoded = MilestoneTrigger.Instance.CODEC.encodeStart(JsonOps.INSTANCE, decoded).getOrThrow();
        var again = MilestoneTrigger.Instance.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        assertEquals(decoded, again);
    }

    @Test
    void instanceMatchesOnlySameId() {
        var inst = new MilestoneTrigger.Instance(Optional.empty(), "a");
        assertTrue(inst.matches("a"));
        assertFalse(inst.matches("b"));
    }

    @Test
    void missingIdRejected() {
        assertTrue(MilestoneTrigger.Instance.CODEC.parse(JsonOps.INSTANCE, json("{}")).error().isPresent());
    }
}
