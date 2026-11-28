package dev.riffcraft.client.play;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FootswitchTargetTest {
    @Test
    void parsesAndRoundTrips() {
        FootswitchTarget t = FootswitchTarget.parse("minecraft:overworld|10|64|-5|2").orElseThrow();
        assertEquals(new FootswitchTarget("minecraft:overworld", 10, 64, -5, 2), t);
        assertEquals("minecraft:overworld|10|64|-5|2", t.format());
    }

    @Test
    void rejectsInvalid() {
        assertTrue(FootswitchTarget.parse("").isEmpty());
        assertTrue(FootswitchTarget.parse("a|b|c").isEmpty());
        assertTrue(FootswitchTarget.parse("minecraft:overworld|1|2|3|-1").isEmpty());
        assertTrue(FootswitchTarget.parse("minecraft:overworld|x|2|3|0").isEmpty());
    }
}
