package dev.riffcraft.audio;

import dev.riffcraft.api.AmpModel;
import dev.riffcraft.api.PedalDefinition;

/**
 * 主线程每 tick 生成一份不可变的信号链快照，交给音频线程使用。
 * pedalTypes[i] == null 表示该槽位为空。
 * bodyType：木吉他琴箱型（拾音器换声之后、效果器之前）；null 表示不处理（电吉他 / 旧调用处）。
 */
public record ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams,
                          boolean hasAmp, float[] ampParams, int cabinets,
                          float gainLeft, float gainRight, AmpModel ampModel,
                          dev.riffcraft.audio.dsp.PickupVoice pickupReal, dev.riffcraft.audio.dsp.PickupVoice pickupTarget,
                          dev.riffcraft.audio.dsp.AcousticBody.Type bodyType) {
    public static final ChainConfig DRY = new ChainConfig(new PedalDefinition[0], new boolean[0], new float[0][],
            false, new float[6], 0, 1f, 1f, dev.riffcraft.audio.dsp.AmpVoicing.BRIT, null, null, null);

    /** 不加琴箱（bodyType 为 null）。 */
    public ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams, boolean hasAmp, float[] ampParams,
                       int cabinets, float gainLeft, float gainRight, AmpModel ampModel,
                       dev.riffcraft.audio.dsp.PickupVoice pickupReal, dev.riffcraft.audio.dsp.PickupVoice pickupTarget) {
        this(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, pickupReal, pickupTarget, null);
    }

    /** 不换拾音器音色（pickupReal/pickupTarget 为 null）。 */
    public ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams, boolean hasAmp, float[] ampParams,
                       int cabinets, float gainLeft, float gainRight, AmpModel ampModel) {
        this(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, null, null);
    }

    /** 同一份信号链，换上拾音器设置（保留琴箱型）。 */
    public ChainConfig withPickups(dev.riffcraft.audio.dsp.PickupVoice real, dev.riffcraft.audio.dsp.PickupVoice target) {
        return new ChainConfig(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, real, target, bodyType);
    }

    /** 同一份信号链，换上琴箱型（null = 不加琴箱）。 */
    public ChainConfig withBody(dev.riffcraft.audio.dsp.AcousticBody.Type body) {
        return new ChainConfig(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, ampModel, pickupReal, pickupTarget, body);
    }

    /** 旧调用处（没有音箱或英式箱头）：缺省 BRIT。 */
    public ChainConfig(PedalDefinition[] pedalTypes, boolean[] pedalOn, float[][] pedalParams, boolean hasAmp, float[] ampParams,
                       int cabinets, float gainLeft, float gainRight) {
        this(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainLeft, gainRight, dev.riffcraft.audio.dsp.AmpVoicing.BRIT, null, null);
    }
}
