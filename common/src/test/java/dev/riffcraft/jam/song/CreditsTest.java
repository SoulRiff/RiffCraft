package dev.riffcraft.jam.song;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CreditsTest {
    @Test
    void truncatesEachField() {
        Credits c = new Credits("a".repeat(40), "p".repeat(40), "n".repeat(80)).sanitize();
        assertEquals(Credits.MAX_ARTIST, c.artist().length());
        assertEquals(Credits.MAX_PRODUCER, c.producer().length());
        assertEquals(Credits.MAX_NOTES, c.notes().length());
        assertEquals(32, Credits.MAX_ARTIST);
        assertEquals(32, Credits.MAX_PRODUCER);
        assertEquals(64, Credits.MAX_NOTES);
    }

    @Test
    void stripsFormatCodes() {
        Credits c = new Credits("§cKessoku§r Band", "§lSeika", "live\u0007 take").sanitize();
        assertEquals("Kessoku Band", c.artist());
        assertEquals("Seika", c.producer());
        assertEquals("live take", c.notes());
    }

    @Test
    void codecsRoundTripAndStreamRejectsOversize() {
        Credits c = new Credits("Art", "Pro", "Notes");
        var nbt = Credits.CODEC.encodeStart(net.minecraft.nbt.NbtOps.INSTANCE, c).getOrThrow();
        assertEquals(c, Credits.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE, nbt).getOrThrow());
        io.netty.buffer.ByteBuf buf = io.netty.buffer.Unpooled.buffer();
        Credits.STREAM_CODEC.encode(buf, c);
        assertEquals(c, Credits.STREAM_CODEC.decode(buf));

        io.netty.buffer.ByteBuf bad = io.netty.buffer.Unpooled.buffer();
        net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.encode(bad, "a".repeat(33));
        net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.encode(bad, "");
        net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.encode(bad, "");
        assertThrows(RuntimeException.class, () -> Credits.STREAM_CODEC.decode(bad));
    }

    @Test
    void nullsBecomeEmpty() {
        Credits c = new Credits(null, null, null);
        assertEquals(Credits.EMPTY, c);
        assertTrue(c.isEmpty());
        assertEquals("", c.artist());
        assertFalse(new Credits("", "", "x").isEmpty());
        assertEquals(Credits.EMPTY, Credits.EMPTY.sanitize());
    }

    @Test
    void commandTextRoundTrips() {
        Credits c = new Credits("Kessoku Band", "Seika", "first take");
        assertEquals(c, Credits.decode(Credits.encode(c)));
        assertEquals(Credits.EMPTY, Credits.decode(""));
        assertEquals(Credits.EMPTY, Credits.decode(null));
        assertEquals(new Credits("a", "", ""), Credits.decode("a"));
        assertEquals(new Credits("a", "b", "cd"), Credits.decode("a\nb\nc\nd"), "extra separators fold into notes, then sanitize drops them");
    }
}
