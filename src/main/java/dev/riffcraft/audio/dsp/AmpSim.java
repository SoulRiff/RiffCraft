package dev.riffcraft.audio.dsp;

/**
 * 英式电子管箱头 + 4x12 箱体模拟。
 * 参数：增益、低音、中音、高音、临场感、总音量（0-1）。
 * 结构：输入高通 → [4 倍过采样：亮音电容 → 两级前级削波（中间有低频倾斜）→ 音色控制 → 功放饱和] → 临场感 → 箱体 EQ 模拟。
 * 过采样让削波产生的高次谐波不再折回可听频段（否则会有"数码毛刺"的味道）。
 * 以后可以把箱体部分换成真实脉冲响应（IR）卷积。
 */
public final class AmpSim implements dev.riffcraft.api.AmpProcessor {
    private static final int OS = 4;
    /** 8 阶巴特沃斯（4 个二阶节）的 Q。 */
    private static final double[] BW8_Q = {0.5098, 0.6013, 0.9000, 2.5629};
    private final Biquad inHp, couple, stageLp, bass, mid, treble, presence, bright, preTilt;
    private final Biquad[] upLp = new Biquad[4], downLp = new Biquad[4];
    private float bias2;
    private final Biquad cabHp, cabRes, cabMudCut, cabPresence, cabLp1, cabLp2;
    private float gain = 0.6f, master = 0.4f, reverbMix = 0f;
    private int cabinets = 1;
    private AmpVoicing voicing = AmpVoicing.BRIT;
    private final Reverb spring;
    private final float[] wetBuf = new float[8192];
    private final float[] p6 = {0.6f, 0.5f, 0.55f, 0.6f, 0.5f, 0.4f};

    public AmpSim(float sr) {
        float osr = sr * OS;                     // 过采样段里的滤波器用 4 倍采样率
        inHp = new Biquad(sr, Biquad.HP, 30, 0.707, 0);
        bright = new Biquad(osr, Biquad.HIGHSHELF, 3000, 0.707, 0);
        couple = new Biquad(osr, Biquad.HP, 140, 0.707, 0);
        stageLp = new Biquad(osr, Biquad.LP, 9000, 0.707, 0);
        preTilt = new Biquad(osr, Biquad.LOWSHELF, 500, 0.707, 0);
        bass = new Biquad(osr, Biquad.LOWSHELF, 120, 0.707, 0);
        mid = new Biquad(osr, Biquad.PEAK, 650, 0.8, 0);
        treble = new Biquad(osr, Biquad.HIGHSHELF, 3000, 0.707, 0);
        double lpHz = Math.min(18000, sr * 0.4);
        for (int k = 0; k < 4; k++) {
            upLp[k] = new Biquad(osr, Biquad.LP, lpHz, BW8_Q[k], 0);
            downLp[k] = new Biquad(osr, Biquad.LP, lpHz, BW8_Q[k], 0);
        }
        presence = new Biquad(sr, Biquad.HIGHSHELF, 4500, 0.707, 0);
        cabHp = new Biquad(sr, Biquad.HP, 80, 0.707, 0);
        cabRes = new Biquad(sr, Biquad.PEAK, 110, 1.2, 4);
        cabMudCut = new Biquad(sr, Biquad.PEAK, 400, 1.0, -3);
        cabPresence = new Biquad(sr, Biquad.PEAK, 2500, 1.5, 4);
        cabLp1 = new Biquad(sr, Biquad.LP, 5200, 0.707, 0);
        cabLp2 = new Biquad(sr, Biquad.LP, 6500, 0.707, 0);
        spring = new Reverb(sr);
        spring.setParams(new float[]{0.35f, 0.6f, 1f});
    }

    public AmpVoicing voicing() { return voicing; }

    /** 切换音色类型（箱体共鸣、开背/闭背），随后按当前旋钮重算音色控制。 */
    public void setVoicing(AmpVoicing v) {
        voicing = v;
        inHp.set(Biquad.HP, v == AmpVoicing.HIGH_GAIN ? 100 : 30, 0.707, 0);   // 高增益先切低频，破音才紧
        if (v == AmpVoicing.CLEAN_US) {          // 开背 2×12：低频共鸣弱、高频更开
            cabRes.set(Biquad.PEAK, 95, 1.0, 2);
            cabMudCut.set(Biquad.PEAK, 450, 1.0, -2);
            cabPresence.set(Biquad.PEAK, 3000, 1.2, 3);
            cabLp1.set(Biquad.LP, 7000, 0.707, 0);
            cabLp2.set(Biquad.LP, 9000, 0.707, 0);
        } else if (v == AmpVoicing.HIGH_GAIN) {  // 闭背大 4×12：低频共鸣强，高频收得早
            cabRes.set(Biquad.PEAK, 90, 1.0, 5);
            cabMudCut.set(Biquad.PEAK, 400, 1.0, -3);
            cabPresence.set(Biquad.PEAK, 3000, 1.4, 3);
            cabLp1.set(Biquad.LP, 5000, 0.707, 0);
            cabLp2.set(Biquad.LP, 6000, 0.707, 0);
        } else if (v == AmpVoicing.THICK) {      // 闭背 4×12（V30 式）：低中频饱满
            cabRes.set(Biquad.PEAK, 100, 1.1, 4);
            cabMudCut.set(Biquad.PEAK, 400, 1.0, -1);
            cabPresence.set(Biquad.PEAK, 2500, 1.4, 3);
            cabLp1.set(Biquad.LP, 5500, 0.707, 0);
            cabLp2.set(Biquad.LP, 6500, 0.707, 0);
        } else if (v == AmpVoicing.CHIME) {      // 开背 2×12 Alnico：高频"铃声"峰，低频偏紧
            cabRes.set(Biquad.PEAK, 100, 1.0, 1.5);
            cabMudCut.set(Biquad.PEAK, 500, 1.0, -2);
            cabPresence.set(Biquad.PEAK, 2600, 1.3, 5);
            cabLp1.set(Biquad.LP, 6500, 0.707, 0);
            cabLp2.set(Biquad.LP, 8500, 0.707, 0);
        } else {                                 // 1960 式 4×12（G12T-75 式）：低频共鸣、400 Hz 凹、3 kHz 左右的"咬"
            cabRes.set(Biquad.PEAK, 110, 1.2, 4);
            cabMudCut.set(Biquad.PEAK, 400, 1.0, -3);
            cabPresence.set(Biquad.PEAK, 2800, 1.2, 5);
            cabLp1.set(Biquad.LP, 5200, 0.707, 0);
            cabLp2.set(Biquad.LP, 6500, 0.707, 0);
        }
        // 英式（JCM800 式）：两级削波之间切掉 500 Hz 以下（"冷削波"级），破音集中在中高频，低频不糊；
        // 第二级带偏置 → 不对称削波（偶次谐波，"嘎吱"的颗粒感）。其他音色不做这两步。
        boolean brit = v == AmpVoicing.BRIT;
        preTilt.set(Biquad.LOWSHELF, 500, 0.707, brit ? -7 : 0);
        bias2 = brit ? 0.3f : 0f;
        setParams(p6);
    }

    @Override
    public void setCabinets(int n) { cabinets = n; }

    @Override
    public void setParams(float[] p) {
        System.arraycopy(p, 0, p6, 0, Math.min(p.length, 6));
        gain = p[0];
        master = p[5];
        if (voicing == AmpVoicing.CLEAN_US) {
            // 美式干净：中频天然凹陷（中音旋钮 0.7 才是平），更亮；第 5 个旋钮是弹簧混响
            bass.set(Biquad.LOWSHELF, 100, 0.707, (p[1] - 0.5) * 20);
            mid.set(Biquad.PEAK, 450, 0.7, (p[2] - 0.7) * 18);
            treble.set(Biquad.HIGHSHELF, 2500, 0.707, (p[3] - 0.4) * 22);
            presence.set(Biquad.HIGHSHELF, 6000, 0.707, 2);
            reverbMix = p[4] * 0.45f;
        } else if (voicing == AmpVoicing.HIGH_GAIN) {
            bass.set(Biquad.LOWSHELF, 100, 0.707, (p[1] - 0.5) * 20);
            mid.set(Biquad.PEAK, 750, 0.9, (p[2] - 0.5) * 20 - 6);       // 天然中频凹陷
            treble.set(Biquad.HIGHSHELF, 2800, 0.707, (p[3] - 0.5) * 22);
            presence.set(Biquad.HIGHSHELF, 4500, 0.707, (p[4] - 0.5) * 16);
            reverbMix = 0f;
        } else if (voicing == AmpVoicing.THICK) {
            // 厚重英式：低频搁架在 250 Hz 附近（更厚），中音 500 Hz，第 5 个旋钮是弹簧混响，临场感固定偏少
            bass.set(Biquad.LOWSHELF, 250, 0.707, (p[1] - 0.5) * 20 + 2);
            mid.set(Biquad.PEAK, 500, 0.8, (p[2] - 0.5) * 18);
            treble.set(Biquad.HIGHSHELF, 3000, 0.707, (p[3] - 0.5) * 20);
            presence.set(Biquad.HIGHSHELF, 4500, 0.707, -2);
            reverbMix = p[4] * 0.4f;
        } else if (voicing == AmpVoicing.CHIME) {
            // A 类：第 5 个旋钮是 Cut（功放后削高频，越大越暗）
            bass.set(Biquad.LOWSHELF, 110, 0.707, (p[1] - 0.5) * 18 - 2);
            mid.set(Biquad.PEAK, 800, 0.7, (p[2] - 0.5) * 12);
            treble.set(Biquad.HIGHSHELF, 2200, 0.707, (p[3] - 0.5) * 24 + 2);
            presence.set(Biquad.HIGHSHELF, 3500, 0.707, -p[4] * 18);
            reverbMix = 0f;
        } else {
            // 英式音色控制（无源 TMB 式）：中音旋钮在中间时本身有约 4 dB 的凹陷
            bass.set(Biquad.LOWSHELF, 110, 0.707, (p[1] - 0.5) * 16);
            mid.set(Biquad.PEAK, 650, 0.7, (p[2] - 0.5) * 14 - 4);
            treble.set(Biquad.HIGHSHELF, 2500, 0.707, (p[3] - 0.5) * 18 + 1);
            presence.set(Biquad.HIGHSHELF, 4000, 0.707, (p[4] - 0.5) * 14);
            reverbMix = 0f;
        }
        // 亮音电容：增益（音量）开得小时高频多，开大后被"旁路"掉（只英式有）
        bright.set(Biquad.HIGHSHELF, 3000, 0.707, voicing == AmpVoicing.BRIT ? (1 - gain) * 6 : 0);
    }

    @Override
    public void process(float[] buf, int n) {
        boolean clean = voicing == AmpVoicing.CLEAN_US, chime = voicing == AmpVoicing.CHIME, hg = voicing == AmpVoicing.HIGH_GAIN,
                thick = voicing == AmpVoicing.THICK;
        float pre1 = clean ? 1f + gain * gain * 7f : chime ? 1.5f + gain * gain * 22f : hg ? 4f + gain * gain * 150f : thick ? 3f + gain * gain * 80f : 2f + gain * gain * 45f;   // 美式干净余量大，很晚才破
        float power = clean ? 0.4f + master * 2f : chime ? 0.8f + master * 4f : hg ? 0.8f + master * 3f : thick ? 1f + master * 2.5f : 0.6f + master * 3.5f;
        float stage2 = clean ? 1f + gain * 1.5f : chime ? 1.2f + gain * 3f : hg ? 2f + gain * 8f : thick ? 1.8f + gain * 5f : 1.5f + gain * 4f;
        float bias = chime ? 0.25f : 0f;            // A 类功放：不对称饱和
        float biasOff = (float) Math.tanh(bias), norm = (float) Math.tanh(power);
        float b1Off = (float) Math.tanh(0.12), b2 = bias2, b2Off = (float) Math.tanh(b2);
        float out = 0.35f * (cabinets >= 2 ? 1.25f : 1f) * (clean ? 3f : 1f);   // 美式干净几乎不削波，补回约 10 dB，换音箱时响度别差太多
        boolean cab = cabinets > 0;
        for (int i = 0; i < n; i++) {
            float x = inHp.process(buf[i]);
            float v = 0;
            for (int k = 0; k < OS; k++) {                                        // 4 倍过采样：补零 → 低通插值
                float u = k == 0 ? x * OS : 0f;
                for (Biquad f : upLp) u = f.process(u);
                u = bright.process(u);
                float w = (float) (Math.tanh(u * pre1 + 0.12) - b1Off);           // 第一级，带偏置的不对称削波
                w = preTilt.process(stageLp.process(couple.process(w)));
                w = (float) Math.tanh(w * stage2 + b2) - b2Off;                    // 第二级（英式带偏置）
                w = treble.process(mid.process(bass.process(w)));
                w = ((float) Math.tanh(w * power + bias) - biasOff) / norm;      // 功放
                for (Biquad f : downLp) w = f.process(w);                         // 抗混叠低通后抽取
                v = w;
            }
            v = presence.process(v);
            if (cab) {
                v = cabLp2.process(cabLp1.process(cabPresence.process(cabMudCut.process(cabRes.process(cabHp.process(v))))));
            }
            buf[i] = v * out;
        }
        if (reverbMix > 0) {                       // 弹簧混响（美式干净）：湿声按混响旋钮叠加
            for (int off = 0; off < n; off += wetBuf.length) {     // 分块，任意块长都安全
                int m = Math.min(wetBuf.length, n - off);
                System.arraycopy(buf, off, wetBuf, 0, m);
                spring.process(wetBuf, m);
                for (int i = 0; i < m; i++) buf[off + i] = buf[off + i] * (1 - 0.3f * reverbMix) + wetBuf[i] * reverbMix;
            }
        }
    }
}
