package dev.riffcraft.audio.io;

/** 16 位 PCM 与内部 float 单声道之间的转换。纯计算，不依赖 Minecraft。 */
public final class PcmCodec {
    private PcmCodec() {}

    /** 从小端 16 位交错数据里取出一个声道，乘以增益写入 out。 */
    public static void extractChannel(byte[] interleaved16le, int channels, int channel, float gain, float[] out, int frames) {
        for (int i = 0; i < frames; i++) {
            int o = (i * channels + channel) * 2;
            short s = (short) ((interleaved16le[o] & 0xff) | (interleaved16le[o + 1] << 8));
            out[i] = s / 32768f * gain;
        }
    }

    /** 从 16 位交错 short 数据里取出一个声道，乘以增益写入 out。 */
    public static void extractChannel(short[] interleaved, int channels, int channel, float gain, float[] out, int frames) {
        for (int i = 0; i < frames; i++) {
            out[i] = interleaved[i * channels + channel] / 32768f * gain;
        }
    }

    /** 0.9 以下原样通过，以上用 tanh 柔和压到 1 以内。 */
    public static float softLimit(float x) {
        if (x > 0.9f) return 0.9f + 0.1f * (float) Math.tanh((x - 0.9f) * 10f);
        if (x < -0.9f) return -0.9f + 0.1f * (float) Math.tanh((x + 0.9f) * 10f);
        return x;
    }

    /** 单声道 → 立体声 16 位交错（左右各自增益，软限幅）。 */
    public static void toStereo16(float[] mono, float gainL, float gainR, short[] outInterleaved, int frames) {
        for (int i = 0; i < frames; i++) {
            outInterleaved[i * 2] = (short) (softLimit(mono[i] * gainL) * 32767f);
            outInterleaved[i * 2 + 1] = (short) (softLimit(mono[i] * gainR) * 32767f);
        }
    }

    public static float peak(float[] buf, int frames) {
        float p = 0;
        for (int i = 0; i < frames; i++) p = Math.max(p, Math.abs(buf[i]));
        return p;
    }
}
