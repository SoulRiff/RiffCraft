package dev.riffcraft.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PanelUiTest {
    static final String SAMPLE = """
            texture riffcraft:item/gear/gen/abc
            crop 0 0 120 56
            knob 28 44 4 4 presence ceac5a 1e1a12 1e1a12
            knob 40 44 4 1 bass ceac5a 1e1a12 1e1a12
            switch 0 56 64 104
            led 28 4 36 8
            screen 12 8 52 28
            rect play 92 4 100 16
            rect name0 5 37 18 45
            """;

    @Test
    void parses() {
        PanelLayout p = PanelLayout.parse(SAMPLE);
        assertEquals("riffcraft:item/gear/gen/abc", p.texture());
        assertEquals(120, p.cropW());
        assertEquals(56, p.cropH());
        assertEquals(2, p.knobs().size());
        PanelLayout.Knob k = p.knobs().get(0);
        assertEquals(28f, k.u());
        assertEquals(4, k.param());
        assertEquals("presence", k.name());
        assertEquals(0xceac5a, k.cap());
        assertNotNull(p.footswitch());
        assertEquals(64f, p.footswitch()[2]);
        assertNotNull(p.led());
        assertNotNull(p.screen());
        assertNull(PanelLayout.parse("texture a\ncrop 0 0 1 1\nknob 1 1 1 0 - 000000 ffffff ffffff\n").knobs().get(0).name());
        assertEquals(java.util.List.of("play", "name0"), java.util.List.copyOf(p.rects().keySet()), "file order kept");
        assertArrayEquals(new float[]{92, 4, 100, 16}, p.rects().get("play"));
        assertTrue(PanelLayout.parse("texture a\ncrop 0 0 1 1\n").rects().isEmpty());
    }

    @Test
    void guiArtIsOptional() {
        PanelLayout old = PanelLayout.parse(SAMPLE);
        assertNull(old.gui(), "addon panels without art keep the old look");
        assertEquals(120, old.viewW());
        assertEquals(0, old.viewX());
        PanelLayout p = PanelLayout.parse(SAMPLE + "gui riffcraft:gui/panels/x 392 200 132 76 6 12 -1\nframes 0 76 28 14 41 2\n");
        assertEquals("riffcraft:gui/panels/x", p.gui().texture());
        assertEquals(132, p.viewW());
        assertEquals(76, p.viewH());
        assertEquals(6, p.viewX());
        assertEquals(12, p.viewY());
        assertEquals(-1, p.gui().onX());
        assertEquals(28, p.gui().side());
        assertEquals(41, p.gui().count());
        assertEquals(2, p.gui().density());
        assertEquals(0, PanelLayout.parse(SAMPLE + "gui a:b 10 10 8 8 0 0 -1\n").gui().count(), "no knobs, no frames");
        assertNull(PanelLayout.parse(SAMPLE + "gui a:b 0 10 8 8 0 0 -1\n"));
        assertNull(PanelLayout.parse(SAMPLE + "gui a:b 10 10 8 8 0 0 -1\nframes 0 0 0 0 0 0\n"));
    }

    @Test
    void knobFrames() {
        assertEquals(0, KnobMath.frame(0f, 41));
        assertEquals(20, KnobMath.frame(0.5f, 41));
        assertEquals(40, KnobMath.frame(1f, 41));
        assertEquals(40, KnobMath.frame(9f, 41));
        assertEquals(0, KnobMath.frame(Float.NaN, 41));
    }

    @Test
    void badInputGivesNull() {
        assertNull(PanelLayout.parse(""));
        assertNull(PanelLayout.parse("crop 0 0 10 10\n"));           // 没有贴图
        assertNull(PanelLayout.parse("texture x\ncrop a b c\n"));      // 坏数字
    }

    @Test
    void knobMath() {
        assertEquals(0.6f, KnobMath.drag(0.5f, -20), 1e-6);           // 往上拖 20 像素 = +0.1
        assertEquals(1f, KnobMath.drag(0.95f, -100));                  // 夹在 0..1
        assertEquals(0f, KnobMath.drag(0.05f, 100));
        assertEquals(0.51f, KnobMath.scroll(0.5f, 1), 1e-6);
        assertEquals(0.49f, KnobMath.scroll(0.5f, -1), 1e-6);
        assertEquals(-135f, KnobMath.angleDeg(0f));
        assertEquals(135f, KnobMath.angleDeg(1f));
        assertEquals(0f, KnobMath.angleDeg(0.5f));
        assertEquals("5.0", KnobMath.dial(0.5f));
        assertEquals("10", KnobMath.dial(1f));
        assertEquals("0.0", KnobMath.dial(0f));
    }

    @Test
    void scaleFits() {
        assertEquals(6, KnobMath.scale(120, 56, 854, 480, 120));        // 宽 720 ≤ 854−40，高 336 ≤ 480−120
        assertEquals(2, KnobMath.scale(120, 56, 300, 200, 120));        // 最小 2 倍
        assertEquals(2, KnobMath.scale(64, 104, 427, 240, 30));
        assertEquals(6, KnobMath.scale(10, 10, 4000, 4000, 0));         // 最大 6 倍
    }
}
