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
 *
 * <p>木吉他琴箱 A/B（{@link #renderAcoustic}）：同一段扫弦 + 分解和弦 DI，分别过"现在的木吉他（仅压电换声）"
 * 与新琴箱三型的默认 / HOT 调音，响度统一对齐 a0，写到 &lt;根&gt;/acoustic/（另有 stats.txt）。
 * 根目录默认是 audio-demos/，可用<b>环境变量</b> RIFF_DEMO_DIR 指到别处（比如主仓库的 audio-demos）。只有环境变量有效：
 * Gradle 不会把命令行的 -D 系统属性传给测试 JVM，所以这里不读系统属性；
 * 根目录里有 my_di.wav 时再渲染一组 my_*。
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

    /** 木吉他试听 DI：G–C–D–Em 扫弦（下、下、上）→ C、G 分解和弦 → G 和弦余音；再过同一个"双线圈"拾音器。 */
    static float[] acousticRiff() {
        Random rnd = new Random(11);
        float[] g = new float[LEN];
        double[][] chords = {
                {98.0, 123.47, 146.83, 196.0, 246.94, 392.0},          // G
                {130.81, 164.81, 196.0, 261.63, 329.63},               // C
                {146.83, 220.0, 293.66, 369.99},                       // D
                {82.41, 123.47, 164.81, 196.0, 246.94, 329.63}};       // Em
        for (int c = 0; c < 4; c++) {
            strum(g, c, chords[c], false, 0.11f, 0.55, rnd);
            strum(g, c + 0.5, chords[c], false, 0.09f, 0.3, rnd);
            strum(g, c + 0.75, chords[c], true, 0.07f, 0.3, rnd);
        }
        int[][] arp = {{0, 2, 3, 4, 3, 2, 4, 3}, {0, 2, 3, 5, 4, 3, 5, 4}};   // 和弦内音序号
        double[][] arpCh = {chords[1], chords[0]};
        for (int a = 0; a < 2; a++)
            for (int i = 0; i < 8; i++)
                pluck(g, 4.0 + a * 2 + i * 0.25, arpCh[a][Math.min(arp[a][i], arpCh[a].length - 1)], 0.13f, 1.4, rnd);
        strum(g, 8.0, chords[0], false, 0.1f, 1.9, rnd);
        pickup(g);
        return g;
    }

    /** 扫弦：每根弦间隔 18 ms；上扫从高音弦开始、只扫前 4 根。 */
    static void strum(float[] out, double t, double[] hz, boolean up, float amp, double dur, Random rnd) {
        int n = up ? Math.min(4, hz.length) : hz.length;
        for (int i = 0; i < n; i++) {
            double f = up ? hz[hz.length - 1 - i] : hz[i];
            pluck(out, t + i * 0.018, f, amp, dur - i * 0.018, rnd);
        }
    }

    record AcDemo(String name, AcousticBody.Type type, boolean hot) {}

    static final List<AcDemo> AC_DEMOS = List.of(
            new AcDemo("a0_current_piezo_only", null, false),
            new AcDemo("a1_d_type", AcousticBody.Type.D_TYPE, false),
            new AcDemo("a2_jumbo", AcousticBody.Type.JUMBO, false),
            new AcDemo("a3_ga_cut", AcousticBody.Type.GA_CUT, false),
            new AcDemo("h1_d_type_hot", AcousticBody.Type.D_TYPE, true),
            new AcDemo("h2_jumbo_hot", AcousticBody.Type.JUMBO, true),
            new AcDemo("h3_ga_cut_hot", AcousticBody.Type.GA_CUT, true));

    static final double[] BANDS = {100, 200, 400, 1000, 6000};

    @Test
    void renderAcoustic() throws IOException {
        String o = System.getenv("RIFF_DEMO_DIR");   // 只认环境变量（见类注释）
        Path root = o != null && !o.isBlank() ? Paths.get(o) : Paths.get(System.getProperty("user.dir"), "audio-demos");
        Path dir = root.resolve("acoustic");
        Files.createDirectories(dir);
        StringBuilder st = new StringBuilder();
        st.append("# 木吉他琴箱 A/B。输入：真实拾音器 = HUMBUCKER，目标 = PIEZO（与游戏里木吉他相同）。\n")
          .append("# raw_dB = 归一化前 RMS 相对 a0；out_dB = 写出文件 RMS 相对 a0（应在 ±0.5 内）；\n")
          .append("# K_dB = K 加权（近似 LUFS）RMS 相对 a0；centroid = 频谱重心 Hz；\n")
          .append("# band_X = 1/3 倍频程频带能量相对 a0 同频带（dB，响度对齐后）。\n\n");
        renderAcousticSet(dir, "", acousticRiff(), st);
        Path my = root.resolve("my_di.wav");
        if (Files.exists(my)) renderAcousticSet(dir, "my_", readWav(my), st);
        Files.writeString(dir.resolve("stats.txt"), st.toString());
        System.out.println(st);
    }

    static void renderAcousticSet(Path dir, String prefix, float[] dry, StringBuilder st) throws IOException {
        int len = dry.length / BLOCK * BLOCK;
        List<float[]> outs = new ArrayList<>();
        for (AcDemo d : AC_DEMOS) {
            float[] buf = Arrays.copyOf(dry, len);
            PickupVoicer pv = new PickupVoicer(SR);
            pv.set(PickupVoice.HUMBUCKER, PickupVoice.PIEZO);
            AcousticBody body = new AcousticBody(SR);
            if (d.hot()) dev.riffcraft.audio.dsp.AcousticBodyDemoAccess.hot(body);
            else dev.riffcraft.audio.dsp.AcousticBodyDemoAccess.subtle(body);
            body.setType(d.type());
            float[] blk = new float[BLOCK];
            for (int i = 0; i < SR / 10 / BLOCK; i++) {              // 先空跑 0.1 s，让换型淡入走完，不吃掉第一下扫弦
                Arrays.fill(blk, 0f);
                body.process(blk, BLOCK);
            }
            for (int off = 0; off < len; off += BLOCK) {              // 顺序同 ChainRunner：拾音器换声 → 琴箱
                System.arraycopy(buf, off, blk, 0, BLOCK);
                pv.process(blk, BLOCK);
                body.process(blk, BLOCK);
                System.arraycopy(blk, 0, buf, off, BLOCK);
            }
            outs.add(buf);
        }
        // 统一响度：所有文件同一个 RMS 目标（≈ −18 dBFS，若有文件峰值会超 −1 dBFS 则整体再降）
        double target = 0.125;
        double[] raw = new double[outs.size()];
        for (int i = 0; i < outs.size(); i++) {
            raw[i] = rmsOf(outs.get(i));
            target = Math.min(target, 0.89 * raw[i] / (peakOf(outs.get(i)) + 1e-12));
        }
        double[][] band = new double[outs.size()][BANDS.length];
        double[] outDb = new double[outs.size()], kDb = new double[outs.size()], cen = new double[outs.size()];
        for (int i = 0; i < outs.size(); i++) {
            float k = (float) (target / (raw[i] + 1e-12));
            float[] w = outs.get(i).clone();
            for (int j = 0; j < w.length; j++) w[j] = Math.round(Math.max(-1, Math.min(1, w[j] * k)) * 32767) / 32767f;  // 与写出的 16 位一致
            outDb[i] = 20 * Math.log10(rmsOf(w));
            kDb[i] = 20 * Math.log10(rmsOf(kWeight(w)));
            cen[i] = centroid(w);
            for (int b = 0; b < BANDS.length; b++) band[i][b] = 20 * Math.log10(rmsOf(thirdOctave(w, BANDS[b])) + 1e-12);
            writeWav(dir.resolve(prefix + AC_DEMOS.get(i).name() + ".wav"), outs.get(i), k);
        }
        st.append(String.format("%-22s %7s %7s %7s %9s", "name", "raw_dB", "out_dB", "K_dB", "centroid"));
        for (double f : BANDS) st.append(String.format(" %8s", "band_" + (f >= 1000 ? (int) (f / 1000) + "k" : (int) f)));
        st.append(String.format("   (a0 out = %.2f dBFS, K = %.2f dBFS)%n", outDb[0], kDb[0]));
        for (int i = 0; i < outs.size(); i++) {
            double rawRel = 20 * Math.log10(raw[i] / raw[0]), outRel = outDb[i] - outDb[0];
            if (Math.abs(outRel) > 0.5) throw new AssertionError(prefix + AC_DEMOS.get(i).name() + " not RMS-matched: " + outRel);
            st.append(String.format("%-22s %+7.2f %+7.2f %+7.2f %9.0f", prefix + AC_DEMOS.get(i).name(), rawRel, outRel, kDb[i] - kDb[0], cen[i]));
            for (int b = 0; b < BANDS.length; b++) st.append(String.format(" %+8.2f", band[i][b] - band[0][b]));
            st.append('\n');
        }
        st.append('\n');
    }

    static double rmsOf(float[] x) {
        double s = 0;
        for (float v : x) s += (double) v * v;
        return Math.sqrt(s / x.length);
    }

    static double peakOf(float[] x) {
        double p = 0;
        for (float v : x) p = Math.max(p, Math.abs(v));
        return p;
    }

    /** 一阶差分估计的频谱重心（与 renderAll 同法）。 */
    static double centroid(float[] x) {
        double num = 0, den = 0;
        for (int i = 1; i < x.length; i++) { double d = x[i] - x[i - 1]; num += d * d; den += (double) x[i] * x[i]; }
        return SR / (2 * Math.PI) * Math.sqrt(num / Math.max(den, 1e-12));
    }

    /** 近似 BS.1770 K 加权：≈ 1.68 kHz 起 +4 dB 高搁架 + 38 Hz 高通（不做门限，所以只是"LUFS 近似"）。 */
    static float[] kWeight(float[] x) {
        Biquad sh = new Biquad(SR, Biquad.HIGHSHELF, 1681, 0.707, 4.0), hp = new Biquad(SR, Biquad.HP, 38, 0.5, 0);
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) y[i] = hp.process(sh.process(x[i]));
        return y;
    }

    /** 1/3 倍频程带通近似：边界 f·2^(±1/6)，各用两级二阶巴特沃斯高通 / 低通（每边 24 dB/oct）。 */
    static float[] thirdOctave(float[] x, double f) {
        double lo = f / Math.pow(2, 1 / 6.0), hi = f * Math.pow(2, 1 / 6.0);
        Biquad h1 = new Biquad(SR, Biquad.HP, lo, 0.707, 0), h2 = new Biquad(SR, Biquad.HP, lo, 0.707, 0);
        Biquad l1 = new Biquad(SR, Biquad.LP, hi, 0.707, 0), l2 = new Biquad(SR, Biquad.LP, hi, 0.707, 0);
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) y[i] = l2.process(l1.process(h2.process(h1.process(x[i]))));
        return y;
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
