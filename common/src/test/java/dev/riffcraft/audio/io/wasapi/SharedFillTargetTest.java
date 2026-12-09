package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 共享渲染水位（WasapiDuplex 与远程混音输出共用）：起点、饿了抬高、60 秒衰减、下限锁。 */
class SharedFillTargetTest {
    private static final int RATE = 48000;
    private final long[] now = {1_000_000_000L};
    private final SharedFillTarget t = new SharedFillTarget(480, 1056, RATE, () -> now[0]);

    @Test void startsAtOnePeriodPlusMarginAndOnlyTopsUpToIt() {
        assertEquals(72, SharedFillTarget.margin(RATE));
        assertEquals(552, t.target());
        assertEquals(552, t.floor());
        assertEquals(552 - 480, t.framesToWrite(480), "write only up to the target, not the whole free space");
        assertEquals(0, t.starves());
        assertEquals(WasapiDuplex.sharedTarget(480, 1056, RATE), t.initial(), "WasapiDuplex delegates to the shared helper");
        assertEquals(WasapiDuplex.sharedMargin(RATE), t.margin());
    }

    @Test void marginHasAFloorAndTargetIsCappedByTheBuffer() {
        assertEquals(16, SharedFillTarget.margin(8000));
        assertEquals(500, SharedFillTarget.initial(480, 500, RATE));
    }

    @Test void starveRaisesByOneMarginUpToTheBuffer() {
        assertEquals(552 + 72, t.framesToWrite(0) + 0, "starved: write up to the raised target");
        assertEquals(624, t.target());
        assertEquals(1, t.starves());
        for (int i = 0; i < 20; i++) t.framesToWrite(0);
        assertEquals(1056, t.target(), "never above the buffer");
        assertTrue(t.atCap());
        assertEquals(1056, t.framesToWrite(0));
    }

    @Test void decaysOneMarginAfterACleanMinuteButNotBelowTheFloor() {
        t.framesToWrite(0);
        assertEquals(624, t.target());
        now[0] += SharedFillTarget.DECAY_NS - 1;
        t.framesToWrite(300);
        assertEquals(624, t.target(), "not yet 60 s");
        now[0] += 1;
        t.framesToWrite(300);
        assertEquals(552, t.target(), "decayed one margin");
        now[0] += 2 * SharedFillTarget.DECAY_NS;
        t.framesToWrite(300);
        assertEquals(552, t.target(), "never below the floor");
    }

    @Test void starvingSoonAfterADecayLatchesTheFloor() {
        t.framesToWrite(0);                       // 624
        t.framesToWrite(0);                       // 696
        now[0] += SharedFillTarget.DECAY_NS;
        t.framesToWrite(300);                     // decays to 624
        assertEquals(624, t.target());
        now[0] += 5_000_000_000L;
        t.framesToWrite(0);                       // starves within 60 s of the decay: 696 becomes the floor
        assertEquals(696, t.target());
        assertEquals(696, t.floor());
        now[0] += 10 * SharedFillTarget.DECAY_NS;
        t.framesToWrite(300);
        assertEquals(696, t.target(), "latched floor holds");
    }
}
