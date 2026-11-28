package dev.riffcraft.audio.io;

import java.util.List;

/**
 * OpenAL 采集格式的尝试顺序。OpenAL Soft 的 WASAPI 采集只在"设备 1/2 声道 ↔ 请求单/立体声"之间转换；
 * 多于 2 个输入的声卡（4/6/8 路）请求立体声会直接失败，请求单声道又会把所有输入混在一起（吉他被别的通道稀释）。
 * 所以先试立体声，再按 4/6/8 声道原样采集，最后才退到单声道。
 */
public final class CaptureFormats {
    public record Format(int alFormat, int channels, String label) {}

    public static final List<Format> ATTEMPTS = List.of(
            new Format(0x1103, 2, "stereo16"),   // AL_FORMAT_STEREO16
            new Format(0x1205, 4, "quad16"),     // AL_FORMAT_QUAD16（AL_EXT_MCFORMATS）
            new Format(0x120B, 6, "5.1-16"),     // AL_FORMAT_51CHN16
            new Format(0x1211, 8, "7.1-16"),     // AL_FORMAT_71CHN16
            new Format(0x1101, 1, "mono16"));    // AL_FORMAT_MONO16

    private CaptureFormats() {}
}
