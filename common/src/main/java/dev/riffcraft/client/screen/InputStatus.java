package dev.riffcraft.client.screen;

import java.util.List;

/**
 * 录音台上的输入状态（纯逻辑）。
 * <ul>
 *   <li>{@code device}：有可用的输入设备就算有输入，不管接的是吉他还是别的（用户要求，不检测乐器信号）。
 *       引擎正在跑时以引擎为准：状态不是 "OK"（比如设备断开）就算没有。</li>
 *   <li>{@code connected}：此刻能按录音 = 有输入设备并且在弹奏状态（服务器只给弹奏中的玩家开录）。</li>
 *   <li>{@code hintKey}：不能录时的提示：没设备 → 按 K 选输入设备；有设备但没在弹 → 先右键开始弹。</li>
 * </ul>
 * 录音台只显示状态；选设备、增益、延迟都只在 K 菜单里（§18）。
 */
public record InputStatus(boolean device, boolean connected, String hintKey) {
    public static final String HINT = "gui.riffcraft.desk.input_hint";
    public static final String PLAY_HINT = "gui.riffcraft.desk.play_hint";
    public static final InputStatus CONNECTED = new InputStatus(true, true, null);
    public static final InputStatus DISCONNECTED = new InputStatus(false, false, HINT);
    public static final InputStatus NOT_PLAYING = new InputStatus(true, false, PLAY_HINT);

    /**
     * @param engineRunning   音频引擎正在演奏线程里跑（预热不算）
     * @param engineStatus    引擎状态（"OK" = 正常）
     * @param deviceAvailable 配置里的输入设备现在能找到（见 {@link #deviceAvailable}）
     * @param playing         本地玩家在弹奏状态
     */
    public static InputStatus of(boolean engineRunning, String engineStatus, boolean deviceAvailable, boolean playing) {
        boolean device = engineRunning ? "OK".equals(engineStatus) : deviceAvailable;
        if (!device) return DISCONNECTED;
        return playing ? CONNECTED : NOT_PLAYING;
    }

    /** 配置的输入设备在不在：选的是系统默认（""）时有任何一个输入设备就算；选了具体设备时按名字宽松匹配。 */
    public static boolean deviceAvailable(List<String> found, String wanted) {
        if (found == null || found.isEmpty()) return false;
        if (wanted == null || wanted.isEmpty()) return true;
        return dev.riffcraft.audio.io.DeviceNames.resolve(wanted, found) != null;
    }
}
