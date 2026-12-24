package dev.riffcraft.client;

import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/**
 * "同意读取声卡 / 麦克风"的唯一入口（纯逻辑，界面由调用方给）。右键开弹、K 菜单的"测试输入"、设置向导都走这里；
 * {@link ClientAudio#startEngine} 和 {@link ClientAudio#prewarm} 自己也会查，没同意就不打开设备。
 */
public final class MicConsent {
    private MicConsent() {}

    /**
     * 同意过：直接做 action。没同意过：把"点了同意之后要做的事"交给 ask 去问（弹出说明界面），现在什么也不做。
     * @return 是否已经做了 action
     */
    public static boolean run(BooleanSupplier granted, Consumer<Runnable> ask, Runnable grant, Runnable action) {
        if (granted.getAsBoolean()) {
            action.run();
            return true;
        }
        ask.accept(() -> {
            grant.run();
            action.run();
        });
        return false;
    }
}
