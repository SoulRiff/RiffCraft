package dev.riffcraft.audio;

import dev.riffcraft.audio.dsp.*;
import dev.riffcraft.audio.dsp.Biquad;
import dev.riffcraft.item.PedalType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * 试听渲染（不在普通测试里跑）：用拨弦合成一段吉他 riff，分别过各音箱/效果器，写成 WAV 在本机听。
 * 运行：RIFF_DEMO=1 ./gradlew test --tests '*DemoRenderTest' --rerun
 * 想用自己吉他的真实 DI：录一段干声存成 audio-demos/my_di.wav，结果在 audio-demos/my_di/。
 * 结尾 2 秒是余音衰减到底噪，听降噪对比。
 * 输出：audio-demos/*.wav，另有 audio-demos/stats.txt（响度、频谱重心、波峰因数）。
 */
@EnabledIfEnvironmentVariable(named = "RIFF_DEMO", matches = ".+")
class DemoRenderTest {
    static final int SR = 48000, LEN = SR * 10, BLOCK = 256;

    /**
     * 拨弦（Karplus–Strong 改进版），叠加到 out：
     * 激励 = 噪声经一阶低通（拨片不是理想脉冲）再减去延迟一截的自己（拨弦位置离琴桥约 1/7 弦长的梳状）；
     * 环路 = 两点平均 × 损耗（低音弦衰减慢、高音弦快）。
     */
    static void pluck(float[] out, double t, double hz, float amp, double dur, Random rnd) {
        int start = (int) (t * SR), n = (int) Math.round(SR / hz), len = (int) (dur * SR);
        float[] ring = new float[n];
        float lp = 0;
        float[] ex = new float[n];
        for (int i = 0; i < n; i++) {
            lp += 0.45f * ((rnd.nextFloat() * 2 - 1) - lp);
            ex[i] = lp;
        }
        int pos = Math.max(1, n / 7);
        for (int i = 0; i < n; i++) ring[i] = (ex[i] - (i >= pos ? ex[i - pos] : 0)) * amp * 1.6f;
        float loss = (float) Math.pow(0.5, 1.0 / (hz * (hz < 150 ? 3.0 : hz < 300 ? 1.8 : 1.1)));  // 每周期损耗：约 1–3 秒衰减一半
        for (int i = 0; i < len && start + i < out.length; i++) {
            int k = i % n;
            float y = ring[k];
            float fade = i > len - 480 ? (len - i) / 480f : 1f;      // 闷音：结尾 10 ms 收掉
            out[start + i] += y * fade;
            ring[k] = 0.5f * (y + ring[(k + 1) % n]) * loss;
        }
    }

    /** 拾音器：线圈电感 + 线缆电容形成的谐振低通（双线圈式约 3 kHz 峰），再切掉 60 Hz 以下。 */
    static void pickup(float[] g) {
        Biquad res = new Biquad(SR, Biquad.LP, 3200, 1.6, 0), hp = new Biquad(SR, Biquad.HP, 60, 0.707, 0);
        for (int i = 0; i < g.length; i++) g[i] = hp.process(res.process(g[i])) * 0.8f;
    }

    static void chord(float[] out, double t, double[] hz, float amp, double dur, Random rnd) {
        for (int i = 0; i < hz.length; i++) pluck(out, t + i * 0.012, hz[i], amp, dur - i * 0.012, rnd);
    }

    static float[] riff() {
        Random rnd = new Random(7);
        float[] g = new float[LEN];
        double E2 = 82.41, B2 = 123.47, E3 = 164.81, G2 = 98.0, D3 = 146.83, G3 = 196.0, A2 = 110.0, A3 = 220.0, B3 = 246.94, E4 = 329.63;
        chord(g, 0.0, new double[]{E2, B2, E3}, 0.12f, 1.0, rnd);
        for (int i = 0; i < 8; i++) pluck(g, 1.0 + i * 0.125, E2, 0.10f, 0.11, rnd);   // 闷音八分音符
        chord(g, 2.0, new double[]{G2, D3, G3}, 0.12f, 1.0, rnd);
        chord(g, 3.0, new double[]{A2, E3, A3}, 0.12f, 1.0, rnd);
        double[] lick = {E4, 392.0, 440.0, 493.88, 587.33, 493.88, 440.0, 392.0};
        for (int i = 0; i < lick.length; i++) pluck(g, 4.0 + i * 0.25, lick[i], 0.16f, 0.26, rnd);
        chord(g, 6.0, new double[]{E2, B2, E3, G3, B3, E4}, 0.09f, 2.0, rnd);
        pickup(g);
        return g;
    }

    record Demo(String name, AmpVoicing voicing, float[] amp, Object[] pedals) {}

    static Effect pedal(PedalType t, float... p) {
        Effect e = t.createEffect(SR);
        e.setParams(p);
        return e;
    }

    @Test
    void render() throws IOException {
        Path dir = Paths.get(System.getProperty("user.dir"), "audio-demos");
        Files.createDirectories(dir);
        float[] dry = riff();
        float[] noisy = dry.clone();
        Random r = new Random(3);
        for (int i = 0; i < noisy.length; i++) noisy[i] += (r.nextFloat() * 2 - 1) * 0.003f;   // 单线圈底噪 + 电源嗡声
        for (int i = 0; i < noisy.length; i++) noisy[i] += 0.002f * (float) Math.sin(2 * Math.PI * 60 * i / SR);

        float[] brit = {0.6f, 0.5f, 0.55f, 0.6f, 0.5f, 0.45f};
        float[] clean = {0.3f, 0.5f, 0.6f, 0.55f, 0.35f, 0.45f};
        float[] chime = {0.55f, 0.6f, 0.5f, 0.5f, 0.3f, 0.45f};
        float[] hg = {0.7f, 0.55f, 0.45f, 0.55f, 0.5f, 0.45f};
        List<Demo> demos = List.of(
                new Demo("00_dry_DI", null, null, new Object[0]),
                new Demo("01_amp_brit_Crownwell", AmpVoicing.BRIT, brit, new Object[0]),
                new Demo("02_amp_cleanUS_Twinline", AmpVoicing.CLEAN_US, clean, new Object[0]),
                new Demo("03_amp_chime_Voxley", AmpVoicing.CHIME, chime, new Object[0]),
                new Demo("04_amp_highgain_Mesquite", AmpVoicing.HIGH_GAIN, hg, new Object[0]),
                new Demo("05_amp_thick_Rockvault", AmpVoicing.THICK, new float[]{0.6f, 0.5f, 0.5f, 0.5f, 0.35f, 0.45f}, new Object[0]),
                new Demo("20_pickup_humbucker_real_crownwell", AmpVoicing.BRIT, brit, new Object[0]),
                new Demo("21_pickup_humbucker_as_single_crownwell", AmpVoicing.BRIT, brit, new Object[]{"pickup", PickupVoice.HUMBUCKER, PickupVoice.SINGLE}),
                new Demo("22_pickup_humbucker_as_p90_crownwell", AmpVoicing.BRIT, brit, new Object[]{"pickup", PickupVoice.HUMBUCKER, PickupVoice.P90}),
                new Demo("23_pickup_humbucker_as_active_crownwell", AmpVoicing.BRIT, brit, new Object[]{"pickup", PickupVoice.HUMBUCKER, PickupVoice.ACTIVE}),
                new Demo("10_compressor_into_Twinline", AmpVoicing.CLEAN_US, clean, new Object[]{PedalType.COMPRESSOR, new float[]{0.7f, 0.3f, 0.5f}}),
                new Demo("11_chorus_into_Twinline", AmpVoicing.CLEAN_US, clean, new Object[]{PedalType.CHORUS, new float[]{0.35f, 0.6f, 0.5f}}),
                new Demo("12_phaser_into_Voxley", AmpVoicing.CHIME, chime, new Object[]{PedalType.PHASER, new float[]{0.4f, 0.7f, 0.3f}}),
                new Demo("13_autowah_into_Twinline", AmpVoicing.CLEAN_US, clean, new Object[]{PedalType.AUTO_WAH, new float[]{0.6f, 0.6f, 0.9f}}),
                new Demo("14_rat_into_Crownwell", AmpVoicing.BRIT, new float[]{0.3f, 0.5f, 0.55f, 0.55f, 0.5f, 0.45f}, new Object[]{PedalType.RAT, new float[]{0.6f, 0.35f, 0.5f}}),
                new Demo("15_muff_into_Crownwell", AmpVoicing.BRIT, new float[]{0.3f, 0.5f, 0.55f, 0.55f, 0.5f, 0.45f}, new Object[]{PedalType.MUFF, new float[]{0.8f, 0.5f, 0.5f}}),
                new Demo("16_highgain_noisy_gate_OFF", AmpVoicing.HIGH_GAIN, hg, new Object[]{"noisy"}),
                new Demo("17_highgain_noisy_gate_ON", AmpVoicing.HIGH_GAIN, hg, new Object[]{"noisy", PedalType.GATE, new float[]{0.6f, 0.25f, 1f}}));

        renderAll(dir, demos, dry, noisy);
        // 有真实 DI 录音（audio-demos/my_di.wav）时，再用它渲染一遍到 audio-demos/my_di/
        Path my = dir.resolve("my_di.wav");
        if (Files.exists(my)) {
            float[] di = readWav(my);
            float[] diNoisy = di.clone();                    // 真录音本身就带底噪
            Path out = dir.resolve("my_di");
            Files.createDirectories(out);
            renderAll(out, demos, di, diNoisy);
        }
    }

    static void renderAll(Path dir, List<Demo> demos, float[] dry, float[] noisy) throws IOException {
        int len = dry.length / BLOCK * BLOCK;
        StringBuilder stats = new StringBuilder("name\trms_dBFS(before norm)\tcentroid_Hz\tcrest\n");
        for (Demo d : demos) {
            float[] buf = Arrays.copyOf(Arrays.asList(d.pedals()).contains("noisy") ? noisy : dry, len);
            List<Effect> chain = new ArrayList<>();
            for (int i = 0; i < d.pedals().length; i++) {
                if (d.pedals()[i] instanceof PedalType t) chain.add(pedal(t, (float[]) d.pedals()[++i]));
                else if ("pickup".equals(d.pedals()[i])) i += 2;
            }
            PickupVoicer pv = new PickupVoicer(SR);
            int pi = Arrays.asList(d.pedals()).indexOf("pickup");
            if (pi >= 0) pv.set((PickupVoice) d.pedals()[pi + 1], (PickupVoice) d.pedals()[pi + 2]);
            AmpSim amp = null;
            if (d.voicing() != null) {
                amp = new AmpSim(SR);
                amp.setVoicing(d.voicing());
                amp.setCabinets(1);
                amp.setParams(d.amp());
            }
            float[] blk = new float[BLOCK];
            for (int off = 0; off < len; off += BLOCK) {
                System.arraycopy(buf, off, blk, 0, BLOCK);
                pv.process(blk, BLOCK);
                for (Effect e : chain) e.process(blk, BLOCK);
                if (amp != null) amp.process(blk, BLOCK);
                System.arraycopy(blk, 0, buf, off, BLOCK);
            }
            double rms = 0, peak = 0, num = 0, den = 0;
            for (int i = 0; i < len; i++) { rms += buf[i] * buf[i]; peak = Math.max(peak, Math.abs(buf[i])); }
            rms = Math.sqrt(rms / len);
            for (int i = 1; i < len; i++) { double dlt = buf[i] - buf[i - 1]; num += dlt * dlt; den += buf[i] * buf[i]; }
            double centroid = SR / (2 * Math.PI) * Math.sqrt(num / Math.max(den, 1e-12));   // 一阶差分估计的频谱重心
            stats.append(String.format("%s\t%.1f\t%.0f\t%.2f%n", d.name(), 20 * Math.log10(rms + 1e-12), centroid, peak / (rms + 1e-12)));
            // 统一响度到约 −18 dBFS RMS，峰值不超过 −1 dBFS
            double k = Math.min(0.125 / (rms + 1e-12), 0.89 / (peak + 1e-12));
            writeWav(dir.resolve(d.name() + ".wav"), buf, (float) k);
        }
        Files.writeString(dir.resolve("stats.txt"), stats.toString());
        System.out.println(stats);
    }

    /** 读 PCM（16/24/32 位整数或 32 位浮点）WAV 的第一声道，必要时线性重采样到 48 kHz，最长 30 秒。 */
    static float[] readWav(Path p) throws IOException {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(Files.readAllBytes(p)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.position(12);
        int fmt = 1, ch = 1, sr = SR, bits = 16;
        float[] mono = null;
        while (b.remaining() >= 8) {
            byte[] id = new byte[4];
            b.get(id);
            int size = b.getInt(), next = b.position() + size + (size & 1);
            String tag = new String(id);
            if (tag.equals("fmt ")) {
                fmt = b.getShort() & 0xffff; ch = b.getShort(); sr = b.getInt(); b.getInt(); b.getShort(); bits = b.getShort();
                if (fmt == 0xFFFE) fmt = bits == 32 && size >= 26 ? peekSubFormat(b, next) : 1;
            } else if (tag.equals("data")) {
                int bps = bits / 8, frames = size / (bps * ch);
                mono = new float[frames];
                for (int i = 0; i < frames; i++) {
                    int at = b.position() + i * bps * ch;
                    mono[i] = switch (bits) {
                        case 16 -> b.getShort(at) / 32768f;
                        case 24 -> ((b.get(at) & 0xff) | (b.get(at + 1) & 0xff) << 8 | b.get(at + 2) << 16) / 8388608f;
                        default -> fmt == 3 ? b.getFloat(at) : b.getInt(at) / 2147483648f;
                    };
                }
            }
            if (next > b.limit()) break;
            b.position(next);
        }
        if (mono == null) throw new IOException("no data chunk in " + p);
        if (sr != SR) {                                        // 线性重采样
            int outN = (int) ((long) mono.length * SR / sr);
            float[] r = new float[outN];
            for (int i = 0; i < outN; i++) {
                double src = (double) i * sr / SR;
                int i0 = (int) src;
                double f = src - i0;
                r[i] = (float) (mono[Math.min(i0, mono.length - 1)] * (1 - f) + mono[Math.min(i0 + 1, mono.length - 1)] * f);
            }
            mono = r;
        }
        return Arrays.copyOf(mono, Math.min(mono.length, SR * 30));
    }

    private static int peekSubFormat(java.nio.ByteBuffer b, int end) {
        // WAVE_FORMAT_EXTENSIBLE：cbSize(2) validBits(2) mask(4) 之后是子格式 GUID，前 2 字节就是格式号
        int at = b.position() + 8;
        return at + 2 <= end ? b.getShort(at) & 0xffff : 1;
    }

    static void writeWav(Path p, float[] buf, float k) throws IOException {
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(p)))) {
            int data = buf.length * 2;
            o.writeBytes("RIFF"); o.writeInt(Integer.reverseBytes(36 + data)); o.writeBytes("WAVEfmt ");
            o.writeInt(Integer.reverseBytes(16)); o.writeShort(Short.reverseBytes((short) 1)); o.writeShort(Short.reverseBytes((short) 1));
            o.writeInt(Integer.reverseBytes(SR)); o.writeInt(Integer.reverseBytes(SR * 2));
            o.writeShort(Short.reverseBytes((short) 2)); o.writeShort(Short.reverseBytes((short) 16));
            o.writeBytes("data"); o.writeInt(Integer.reverseBytes(data));
            for (float v : buf) o.writeShort(Short.reverseBytes((short) Math.round(Math.max(-1, Math.min(1, v * k)) * 32767)));
        }
    }
}
