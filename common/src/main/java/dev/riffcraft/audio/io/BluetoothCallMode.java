package dev.riffcraft.audio.io;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 这组输入/输出会不会让蓝牙耳机进通话（免提）模式。主线程调用（界面、提示）；结果按名字缓存，设备列表变了就 {@link #clearCache}。
 * <ul>
 *   <li>Windows：按端点名（{@link DeviceHints#isBluetoothHandsFree}），输入、输出任一是通话端点就算。</li>
 *   <li>macOS：名字就是耳机本身的名字，看不出模式；用了蓝牙设备的麦克风就会切到通话模式。所以看<b>输入</b>设备的
 *       CoreAudio 传输类型是不是蓝牙；查不到设备时才按名字猜（{@link DeviceHints#looksBluetooth}）。
 *       蓝牙耳机只当输出是高音质的，不提醒。</li>
 * </ul>
 * 名字为空 = 系统默认设备（Windows 上不知道默认设备叫什么，不提醒）。
 */
public final class BluetoothCallMode {
    private BluetoothCallMode() {}

    public static final boolean MAC = System.getProperty("os.name", "").toLowerCase().contains("mac");
    private static final Map<String, Boolean> MAC_INPUT = new ConcurrentHashMap<>();

    public static boolean active(String input, String output) {
        if (MAC) return macBluetoothInput(input == null ? "" : input);
        return DeviceHints.isBluetoothHandsFree(input) || DeviceHints.isBluetoothHandsFree(output);
    }

    public static void clearCache() { MAC_INPUT.clear(); }

    private static boolean macBluetoothInput(String name) {
        return MAC_INPUT.computeIfAbsent(name, n -> {
            int r;
            try {
                r = dev.riffcraft.audio.io.coreaudio.CoreAudioDevices.isBluetooth(n, true);
            } catch (Throwable t) {
                r = -1;   // CoreAudio 不可用（JNA 加载失败等）
            }
            return r < 0 ? DeviceHints.looksBluetooth(n) : r == 1;
        });
    }
}
