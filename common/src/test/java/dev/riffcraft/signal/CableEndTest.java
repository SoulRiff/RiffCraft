package dev.riffcraft.signal;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CableEndTest {
    @Test void blockEndsCompareByPosAndJack() {
        assertEquals(CableEnd.block(42, Jack.IN), CableEnd.block(42, Jack.IN));
        assertNotEquals(CableEnd.block(42, Jack.IN), CableEnd.block(42, Jack.OUT));
        assertFalse(CableEnd.block(42, Jack.IN).isPlayer());
    }

    @Test void guitarEndRemembersWhichGuitar() {
        UUID player = UUID.randomUUID(), guitarA = UUID.randomUUID(), guitarB = UUID.randomUUID();
        CableEnd e = CableEnd.guitar(player, guitarA);
        assertTrue(e.isPlayer());
        assertEquals(Jack.OUT, e.jack());
        assertEquals(player, e.player().orElseThrow());
        assertTrue(e.pluggedInto(guitarA));
        assertFalse(e.pluggedInto(guitarB));   // 换了一把吉他：线不在这把上
        assertFalse(e.pluggedInto(null));
        assertNotEquals(e, CableEnd.guitar(player, guitarB));
    }
}
