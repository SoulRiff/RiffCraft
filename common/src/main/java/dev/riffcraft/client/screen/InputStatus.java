package dev.riffcraft.client.screen;

/**
 * 录音台上的吉他输入状态灯（纯逻辑）：已连接 = 音频引擎正在演奏（真在采集输入）且状态是 "OK"。
 * 引擎预热（WARM）时 {@code isRunning()} 为 false（预热线程不算演奏线程），所以预热不算已连接。
 * 未连接时 hintKey 给出提示（按 K 选输入设备）：录音键变灰，状态行和录音键的悬停提示都用它。
 * 录音台只显示状态；选设备、增益、延迟都只在 K 菜单里（§18）。
 */
public record InputStatus(boolean connected, String hintKey) {
    public static final String HINT = "gui.riffcraft.desk.input_hint";
    public static final InputStatus CONNECTED = new InputStatus(true, null);
    public static final InputStatus DISCONNECTED = new InputStatus(false, HINT);

    public static InputStatus of(boolean engineRunning, String engineStatus) {
        return engineRunning && "OK".equals(engineStatus) ? CONNECTED : DISCONNECTED;
    }
}
