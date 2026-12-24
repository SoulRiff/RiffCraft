package dev.riffcraft.audio;

import dev.riffcraft.api.AmpModel;
import dev.riffcraft.api.AmpProcessor;
import dev.riffcraft.api.AudioTap;
import dev.riffcraft.api.ChainStage;
import dev.riffcraft.api.PedalDefinition;
import dev.riffcraft.api.RiffCraftApi;
import dev.riffcraft.audio.dsp.AcousticBody;
import dev.riffcraft.audio.dsp.Effect;
import dev.riffcraft.audio.dsp.PickupVoicer;

import java.util.List;

/**
 * 一条信号链的实时处理（音频引擎每块调用一次；纯 Java，可单元测试）：
 * 拾音器换声 → 木吉他琴箱（bodyType 非 null 时）→ [PRE_PEDALS] → 效果器 1..N → [POST_PEDALS] → 音箱 → [POST_AMP]。
 * 效果器与音箱处理器按类型缓存，类型变了才重建；插入点在构造时（引擎启动时）创建。
 * 采样率固定在构造时：引擎换采样率（重开设备）时整个 ChainRunner 重建，拾音器换声与琴箱随之按新采样率重建。
 */
public final class ChainRunner {
    public static final int MAX_PEDALS = 16;

    private final float sampleRate;
    private final Effect[] pedalFx = new Effect[MAX_PEDALS];
    private final PedalDefinition[] pedalDef = new PedalDefinition[MAX_PEDALS];
    private final PickupVoicer pickup;
    private final AcousticBody body;
    private final Effect[] pre, post, postAmp;
    private AmpProcessor amp;
    private AmpModel ampModel;

    public ChainRunner(float sampleRate, List<ChainStage> stages) {
        this.sampleRate = sampleRate;
        this.pickup = new PickupVoicer(sampleRate);
        this.body = new AcousticBody(sampleRate);
        pre = create(stages, ChainStage.Position.PRE_PEDALS);
        post = create(stages, ChainStage.Position.POST_PEDALS);
        postAmp = create(stages, ChainStage.Position.POST_AMP);
    }

    private Effect[] create(List<ChainStage> stages, ChainStage.Position pos) {
        return stages.stream().filter(s -> s.position() == pos).map(s -> s.createEffect(sampleRate)).toArray(Effect[]::new);
    }

    public void process(ChainConfig c, float[] buf, int n) {
        // 最前面：把真实吉他的拾音器特征换成手上型号的（没设置或相同则直通）
        pickup.set(c.pickupReal(), c.pickupTarget());
        pickup.process(buf, n);
        // 木吉他琴箱：null 时逐位直通；换型在 AcousticBody 内部淡出→淡入
        body.setType(c.bodyType());
        body.process(buf, n);
        for (Effect e : pre) e.process(buf, n);
        int count = Math.min(c.pedalTypes().length, MAX_PEDALS);
        for (int i = 0; i < MAX_PEDALS; i++) {
            PedalDefinition t = i < count ? c.pedalTypes()[i] : null;
            if (t != pedalDef[i]) {
                pedalDef[i] = t;
                pedalFx[i] = t == null ? null : t.createEffect(sampleRate);
            }
            if (t != null && c.pedalOn()[i]) {
                pedalFx[i].setParams(c.pedalParams()[i]);
                pedalFx[i].process(buf, n);
            }
        }
        for (Effect e : post) e.process(buf, n);
        if (c.hasAmp() && c.ampModel() != null) {
            if (c.ampModel() != ampModel) {
                ampModel = c.ampModel();
                amp = ampModel.create(sampleRate);
            }
            amp.setCabinets(c.cabinets());
            amp.setParams(c.ampParams());
            amp.process(buf, n);
        }
        for (Effect e : postAmp) e.process(buf, n);
    }

    /** 按信号链快照交给所有输出监听：游戏音量和输出音量都算本地音量，{@link ChainTap} 拿不到。 */
    public static void tap(ChainConfig c, float[] buf, int n, float outputVolume, float sampleRate) {
        tap(buf, n, c.gainLeft(), c.gainRight(), c.listenVolume() * outputVolume, sampleRate);
    }

    /** 按信号链快照交给一个监听（同上）。 */
    public static void deliver(AudioTap t, ChainConfig c, float[] buf, int n, float outputVolume, float sampleRate) {
        deliver(t, buf, n, c.gainLeft(), c.gainRight(), c.listenVolume() * outputVolume, sampleRate);
    }

    /**
     * 把处理好的一块交给所有输出监听（附属模组的 bug 不能让音频线程停下）。
     * gainL/gainR 是信号链的增益（不含本地音量），outputVolume 是本地音量（输出音量 × 游戏音量）。
     */
    public static void tap(float[] buf, int n, float gainL, float gainR, float outputVolume, float sampleRate) {
        for (AudioTap t : RiffCraftApi.outputTaps()) {
            try {
                deliver(t, buf, n, gainL, gainR, outputVolume, sampleRate);
            } catch (Throwable ignored) {
                // 吞掉：录音/转发出错不影响演奏
            }
        }
    }

    /**
     * 交给一个监听：{@link ChainTap}（内部，如实时音频上传）拿不含输出音量的增益；
     * 附属模组的 {@link AudioTap} 照旧拿"增益 × 输出音量"（与 0.1.0 相同）。
     */
    public static void deliver(AudioTap t, float[] buf, int n, float gainL, float gainR, float outputVolume, float sampleRate) {
        if (t instanceof ChainTap c) c.onChainBlock(buf, n, gainL, gainR, sampleRate);
        else t.onBlock(buf, n, gainL * outputVolume, gainR * outputVolume, sampleRate);
    }
}
