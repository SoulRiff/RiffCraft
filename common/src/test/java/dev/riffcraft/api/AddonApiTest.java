package dev.riffcraft.api;

import dev.riffcraft.audio.ChainConfig;
import dev.riffcraft.audio.ChainRunner;
import dev.riffcraft.audio.dsp.Effect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 模拟一个附属模组：自定义效果器、自定义音箱、信号链插入点、输出监听，全部不改本模组代码就能接入。 */
class AddonApiTest {
    static final float SR = 48000;

    /** 附属模组的效果器：音量 × 旋钮 0 的两倍。 */
    static final PedalDefinition DOUBLER = new PedalDefinition() {
        public String itemId() { return "addon:doubler"; }
        public int knobCount() { return 1; }
        public String knobKey(int i) { return "knob.addon.amount"; }
        public float defaultValue(int i) { return 1f; }
        public Effect createEffect(float sampleRate) {
            return new Effect() {
                float k = 2;
                public void setParams(float[] p) { k = 2 * p[0]; }
                public void process(float[] b, int n) { for (int i = 0; i < n; i++) b[i] *= k; }
            };
        }
    };

    /** 附属模组的音箱：直通，记下箱体数。 */
    static int lastCabinets = -1;
    static final AmpModel CLEAN_DI = new AmpModel() {
        public String id() { return "addon:clean_di"; }
        public AmpProcessor create(float sampleRate) {
            return new AmpProcessor() {
                public void setCabinets(int c) { lastCabinets = c; }
                public void setParams(float[] p) {}
                public void process(float[] b, int n) {}
            };
        }
        public int[] knobOrder() { return new int[]{0, 1, 2, 3, 4, 5}; }
        public String[] knobNames() { return new String[]{"gain", "bass", "middle", "treble", "presence", "master"}; }
    };

    @AfterEach
    void cleanup() { RiffCraftApi.clearForTests(); }

    static ChainConfig config(PedalDefinition p, AmpModel amp) {
        return new ChainConfig(new PedalDefinition[]{p}, new boolean[]{true}, new float[][]{{1f}}, amp != null, new float[6], 2,
                1f, 1f, amp, null, null);
    }

    @Test
    void addonPedalAndAmpRunInChain() {
        ChainRunner r = new ChainRunner(SR, RiffCraftApi.chainStages());
        float[] b = {0.1f, 0.2f};
        r.process(config(DOUBLER, CLEAN_DI), b, 2);
        assertArrayEquals(new float[]{0.2f, 0.4f}, b, 1e-6f);
        assertEquals(2, lastCabinets);
    }

    @Test
    void stagesRunInOrderAroundAmp() {
        StringBuilder order = new StringBuilder();
        RiffCraftApi.registerChainStage(stage(ChainStage.Position.POST_AMP, order, 'C'));
        RiffCraftApi.registerChainStage(stage(ChainStage.Position.PRE_PEDALS, order, 'A'));
        RiffCraftApi.registerChainStage(stage(ChainStage.Position.POST_PEDALS, order, 'B'));
        ChainRunner r = new ChainRunner(SR, RiffCraftApi.chainStages());
        r.process(config(DOUBLER, CLEAN_DI), new float[4], 4);
        assertEquals("ABC", order.toString());
        assertEquals(3, RiffCraftApi.chainStages().size());
        assertThrows(UnsupportedOperationException.class, () -> RiffCraftApi.chainStages().add(null));
    }

    private static ChainStage stage(ChainStage.Position pos, StringBuilder log, char c) {
        return new ChainStage() {
            public Position position() { return pos; }
            public Effect createEffect(float sampleRate) {
                return new Effect() {
                    public void setParams(float[] p) {}
                    public void process(float[] b, int n) { log.append(c); }
                };
            }
        };
    }

    @Test
    void outputTapSeesProcessedBlockWithGains() {
        float[][] seen = new float[1][];
        float[] gains = new float[2];
        AudioTap tap = (mono, n, gl, gr, sr) -> { seen[0] = java.util.Arrays.copyOf(mono, n); gains[0] = gl; gains[1] = gr; };
        RiffCraftApi.addOutputTap(tap);
        float[] b = {0.5f, -0.5f, 0f};
        ChainRunner.tap(b, 3, 0.3f, 0.7f, 1f, SR);
        assertArrayEquals(b, seen[0]);
        assertEquals(0.3f, gains[0]);
        assertEquals(0.7f, gains[1]);
        RiffCraftApi.removeOutputTap(tap);
        seen[0] = null;
        ChainRunner.tap(b, 3, 1f, 1f, 1f, SR);
        assertNull(seen[0]);
    }

    @Test
    void faultyTapDoesNotBreakAudio() {
        RiffCraftApi.addOutputTap((mono, n, gl, gr, sr) -> { throw new RuntimeException("addon bug"); });
        assertDoesNotThrow(() -> ChainRunner.tap(new float[2], 2, 1f, 1f, 1f, SR));
    }

    @Test
    void builtInsImplementApi() {
        PedalDefinition od = dev.riffcraft.item.PedalType.OVERDRIVE;
        assertEquals(3, od.knobCount());
        assertTrue(dev.riffcraft.item.PedalType.DELAY.timeBased());
        assertFalse(od.timeBased());
        AmpModel brit = dev.riffcraft.audio.dsp.AmpVoicing.BRIT;
        assertEquals(6, brit.knobOrder().length);
        assertNotNull(brit.create(SR));
        assertEquals(List.of(), RiffCraftApi.chainStages());
    }

    @Test
    void addonListensViaRiffEventsOnAnyLoader() {
        var halve = (java.util.function.Consumer<dev.riffcraft.api.event.GuitarStringWearEvent>) e -> e.setAmount(e.getAmount() / 2);
        dev.riffcraft.api.event.RiffEvents.STRING_WEAR.register(halve);
        try {
            var ev = new dev.riffcraft.api.event.GuitarStringWearEvent(null, net.minecraft.world.item.ItemStack.EMPTY, 4);
            dev.riffcraft.api.event.RiffEvents.STRING_WEAR.post(ev);
            assertEquals(2, ev.getAmount());
        } finally {
            dev.riffcraft.api.event.RiffEvents.STRING_WEAR.unregister(halve);
        }
        assertEquals(2, RiffCraftApi.API_VERSION);
    }
}
