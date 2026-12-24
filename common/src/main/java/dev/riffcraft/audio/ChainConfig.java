package dev.riffcraft.audio;

import dev.riffcraft.api.AmpModel;
import dev.riffcraft.api.PedalDefinition;

/**
 * 主线程每 tick 生成一份不可变的信号链快照，交给音频线程使用。
 * pedalTypes[i] == null 表示该槽位为空。
 * bodyType：木吉他琴箱型（拾音器换声之后、效果器之前）；null 表示不处理（电吉他 / 旧调用处）。
 * gainLeft/gainRight 是信号链自己的增益（接没接通、音箱方位与距离），都为 0 = 没有声音出来；
 * listenVolume 是游戏音量（主音量 × 唱片机），只影响自己听到的，录音和实时上传不看它。
 */
public record ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams,
                          boolean hasAmp, float[] ampParams, int cabinets,
                          float gainLeft, float gainRight, AmpModel ampModel,
                          dev.riffcraft.audio.dsp.PickupVoice pickupReal, dev.riffcraft.audio.dsp.PickupVoice pickupTarget,
                          dev.riffcraft.audio.dsp.AcousticBody.Type bodyType, float listenVolume) {
    public static final ChainConfig DRY = new ChainConfig(new PedalDefinition[0], new boolean[0], new float[0][],
            false, new float[6], 0, 1f, 1f, dev.riffcraft.audio.dsp.AmpVoicing.BRIT, null, null, null, 1f);

    /** 不加琴箱（bodyType 为 null）。 */
    public ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams, boolean hasAmp, float[] ampParams,
                       int cabinets, float gainLeft, float gainRight, AmpModel ampModel,
                       dev.riffcraft.audio.dsp.PickupVoice pickupReal, dev.riffcraft.audio.dsp.PickupVoice pickupTarget) {
        this(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, pickupReal, pickupTarget, null, 1f);
    }

    /** 不换拾音器音色（pickupReal/pickupTarget 为 null）。 */
    public ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams, boolean hasAmp, float[] ampParams,
                       int cabinets, float gainLeft, float gainRight, AmpModel ampModel) {
        this(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, null, null);
    }

    /** 同一份信号链，换上拾音器设置（保留琴箱型）。 */
    public ChainConfig withPickups(dev.riffcraft.audio.dsp.PickupVoice real, dev.riffcraft.audio.dsp.PickupVoice target) {
        return new ChainConfig(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, real, target, bodyType, listenVolume);
    }

    /** 同一份信号链，换上琴箱型（null = 不加琴箱）。 */
    public ChainConfig withBody(dev.riffcraft.audio.dsp.AcousticBody.Type body) {
        return new ChainConfig(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, pickupReal, pickupTarget, body, listenVolume);
    }

    /** 同一份信号链，换上游戏音量（主音量 × 唱片机）。 */
    public ChainConfig withListenVolume(float v) {
        return new ChainConfig(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, pickupReal, pickupTarget, bodyType, v);
    }

    /** 自己听到的左增益 = 信号链增益 × 游戏音量 × 本地输出音量。 */
    public float monitorLeft(float outputVolume) { return gainLeft * listenVolume * outputVolume; }

    /** 自己听到的右增益，同 {@link #monitorLeft}。 */
    public float monitorRight(float outputVolume) { return gainRight * listenVolume * outputVolume; }

    /** 旧调用处（没有音箱或英式箱头）：缺省 BRIT。 */
    public ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams, boolean hasAmp, float[] ampParams,
                       int cabinets, float gainLeft, float gainRight) {
        this(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, dev.riffcraft.audio.dsp.AmpVoicing.BRIT, null, null);
    }
}
