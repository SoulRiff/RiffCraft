package dev.riffcraft.audio.io;

/** 往返延迟分项（毫秒）：输入缓冲、处理块、输出排队、设备自身。 */
public record LatencyEstimate(double inputMs, double blockMs, double outputQueueMs, double deviceMs) {
    public static final LatencyEstimate UNKNOWN = new LatencyEstimate(0, 0, 0, 0);

    public double totalMs() {
        return inputMs + blockMs + outputQueueMs + deviceMs;
    }

    public static double framesToMs(int frames, float sampleRate) {
        return frames * 1000.0 / sampleRate;
    }
}
