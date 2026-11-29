package dev.riffcraft.audio.io;

/**
 * 输出去爆音（单线程、零分配、无锁，可在实时回调里用）。数据流里出现断点时不让波形跳变：
 * <ul>
 *   <li>欠载 {@link #underrun}：把最后一个输出样本保持住，在 FADE 个样本内线性衰减到 0（不在波形中间直接归零），
 *       之后恢复的数据从 0 淡入。</li>
 *   <li>丢弃 {@link #drop}：丢掉的那段数据的开头（= 刚才播放内容的真正延续）先存起来，下一块正常数据和它交叉淡化，
 *       从旧内容平滑过渡到新内容（淡化中途又丢也接得上）。不增加延迟：丢掉的量不变。</li>
 *   <li>设备那边已经断流（输出变成了静音，比如 OpenAL 声源播完停了）{@link #gap}：下一块从 0 淡入。</li>
 * </ul>
 * 没有任何事件时 {@link #clean} 原样不动（干净的音频与以前逐位相同）。
 * FADE 约 4 ms：48 kHz 时 192 个样本，按采样率等比缩放。做法同 {@code jam.client.RemoteVoices.Voice.read}。
 */
public final class Declick {
    private final int fade;
    private final float[] xbuf;
    private int fadeIn;            // 还剩多少个样本的淡入
    private int tailLeft;          // "保持并衰减"的尾巴还剩多少样本
    private float tailHold, last;
    private boolean starved;       // 上次欠载之后还没有真实数据
    private int xN, xLeft;         // 待交叉淡化的旧内容长度、剩余

    public Declick(double sampleRate) {
        fade = fadeFor(sampleRate);
        xbuf = new float[fade];
    }

    /** 4 ms 对应的样本数（48 kHz → 192），至少 16。 */
    public static int fadeFor(double sampleRate) {
        return Math.max(16, (int) Math.round(192 * sampleRate / 48000.0));
    }

    public int fade() { return fade; }

    /** 最后一个输出的样本。 */
    public float last() { return last; }

    /** 正在过渡（淡入、衰减尾巴或交叉淡化还没走完）。 */
    public boolean transitioning() { return fadeIn > 0 || tailLeft > 0 || xLeft > 0; }

    /** 正常的一块：b[0..n) 是真实数据，就地加上还没走完的过渡。 */
    public void clean(float[] b, int n) {
        if (n <= 0) return;
        if (transitioning()) for (int i = 0; i < n; i++) b[i] = next(b[i]);
        last = b[n - 1];
        starved = false;
    }

    /**
     * 欠载：b[0..got) 是真实数据，[got, n) 没有数据。真实部分照常处理，其余从最后一个样本保持并衰减到 0；
     * 下一块恢复的数据从 0 淡入（与还没衰减完的尾巴相加，所以接缝连续）。
     */
    public void underrun(float[] b, int got, int n) {
        if (got > 0) clean(b, got);
        if (!starved) {   // 连着欠载时接着原来的尾巴衰减，不重新从头保持
            tailHold = last;
            tailLeft = fade;
        }
        starved = true;
        xLeft = 0;
        fadeIn = fade;
        for (int i = got; i < n; i++) b[i] = tailLeft > 0 ? tailHold * (--tailLeft) / fade : 0f;
        if (n > got) last = b[n - 1];
    }

    /**
     * 即将丢掉 skipped[off..off+n) 这一段（它紧接在刚输出的内容后面）：存下开头最多 FADE 个样本，
     * 下一块正常数据和它交叉淡化。上一次的交叉淡化还没走完时，存下的是"正在播放的混合"的延续
     * （被丢这段按当前进度和旧的延续混合），所以接着淡化也是连续的。
     */
    public void drop(float[] skipped, int off, int n) {
        int k = Math.min(fade, n);
        if (k <= 0) return;
        if (xLeft > 0) {
            int i0 = xN - xLeft, m = Math.min(xLeft, k);
            for (int j = 0; j < m; j++) {   // 往上走：读的位置 i0+j 不小于写的位置 j
                float g = (i0 + j + 1f) / (xN + 1f);
                xbuf[j] = skipped[off + j] * g + xbuf[i0 + j] * (1f - g);
            }
            if (k > m) System.arraycopy(skipped, off + m, xbuf, m, k - m);
        } else {
            System.arraycopy(skipped, off, xbuf, 0, k);
        }
        xN = xLeft = k;
    }

    /** 输出设备那边已经断流成静音：下一块从 0 淡入。 */
    public void gap() {
        xLeft = 0;
        tailLeft = 0;
        fadeIn = fade;
        last = 0f;
        starved = false;
    }

    private float next(float x) {
        if (xLeft > 0) {   // 新内容淡入、旧内容（被丢掉那段的开头）淡出
            int i = xN - xLeft;
            float g = (i + 1f) / (xN + 1f);
            x = x * g + xbuf[i] * (1f - g);
            xLeft--;
        }
        if (fadeIn > 0) { x *= (float) (fade - fadeIn) / fade; fadeIn--; }
        if (tailLeft > 0) x += tailHold * (--tailLeft) / fade;
        return x;
    }
}
