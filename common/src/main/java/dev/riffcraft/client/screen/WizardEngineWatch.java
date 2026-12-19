package dev.riffcraft.client.screen;

/**
 * 设置向导里自己开的音频引擎（纯逻辑）：拔掉声卡后要给提示，插回去要自己恢复。
 * 引擎断开后会停下（不会自己重开），向导每 2 秒看一眼：配置的输入设备又出现了就重开一次引擎。
 * 设备没回来时不重开——否则引擎会悄悄改用系统默认设备（可能是蓝牙耳机的麦克风）。
 */
public final class WizardEngineWatch {
    public static final long RETRY_MS = 2000;
    public static final String DISCONNECTED = "gui.riffcraft.device_disconnected";
    public static final String ALERT = "gui.riffcraft.wizard.disconnected";

    private long lastTry = Long.MIN_VALUE / 2, lastCheck = Long.MIN_VALUE / 2;

    /**
     * 这一刻要不要重开引擎。
     * @param ownEngine     引擎是向导自己开的（在弹奏时不碰别人的引擎）
     * @param running       引擎正在跑
     * @param devicePresent 配置的输入设备现在能找到
     */
    public boolean shouldRestart(boolean ownEngine, boolean running, boolean devicePresent, long now) {
        if (!ownEngine || running || !devicePresent || now - lastTry < RETRY_MS) return false;
        lastTry = now;
        return true;
    }

    /** 该不该再枚举一次设备（枚举不便宜，最多每 2 秒一次）；返回 true 时记下这一次。 */
    public boolean dueForCheck(long now) {
        if (now - lastCheck < RETRY_MS) return false;
        lastCheck = now;
        return true;
    }

    /**
     * 步骤行上要显示的提示键；null = 不提示（显示"第几步"）。
     * 断开 → "音频设备已断开，插回去会自动重新连接"；其他错误（没在跑且状态不是 OK）→ 引擎自己的状态文字。
     */
    public static String alert(boolean ownEngine, boolean running, String status) {
        if (!ownEngine || status == null || status.isEmpty() || "OK".equals(status)) return null;
        if (DISCONNECTED.equals(status)) return ALERT;
        return running ? null : status;
    }
}
