package dev.riffcraft.audio.io.coreaudio;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

import java.util.ArrayList;
import java.util.List;

import static dev.riffcraft.audio.io.coreaudio.CoreAudioLib.*;

/** CoreAudio 设备枚举与属性查询。 */
public final class CoreAudioDevices {
    private CoreAudioDevices() {}

    public record Device(int id, String name, int inputChannels, int outputChannels) {}

    public static List<Device> all() {
        Memory addr = address(PROP_DEVICES, SCOPE_GLOBAL);
        IntByReference size = new IntByReference();
        check(CoreAudio.I.AudioObjectGetPropertyDataSize(SYSTEM_OBJECT, addr, 0, null, size), "list devices");
        int n = size.getValue() / 4;
        List<Device> out = new ArrayList<>();
        if (n == 0) return out;
        Memory ids = new Memory(size.getValue());
        check(CoreAudio.I.AudioObjectGetPropertyData(SYSTEM_OBJECT, addr, 0, null, size, ids), "list devices");
        for (int i = 0; i < n; i++) {
            int id = ids.getInt(i * 4L);
            out.add(new Device(id, name(id), channels(id, SCOPE_INPUT), channels(id, SCOPE_OUTPUT)));
        }
        return out;
    }

    public static List<String> inputNames() {
        List<String> r = new ArrayList<>();
        for (Device d : all()) if (d.inputChannels() > 0) r.add(d.name());
        return r;
    }

    public static List<String> outputNames() {
        List<String> r = new ArrayList<>();
        for (Device d : all()) if (d.outputChannels() > 0) r.add(d.name());
        return r;
    }

    /** 按名字找设备；空名字或找不到时返回系统默认设备（found=false 表示用了默认）。 */
    static Device find(String name, boolean input) {
        if (!name.isEmpty()) {
            for (Device d : all()) {
                if (d.name().equals(name) && (input ? d.inputChannels() : d.outputChannels()) > 0) return d;
            }
        }
        int id = getInt(SYSTEM_OBJECT, input ? PROP_DEFAULT_INPUT : PROP_DEFAULT_OUTPUT, SCOPE_GLOBAL);
        return new Device(id, name(id), channels(id, SCOPE_INPUT), channels(id, SCOPE_OUTPUT));
    }

    static String name(int id) {
        Memory addr = address(PROP_NAME, SCOPE_GLOBAL);
        Memory ref = new Memory(Native_POINTER_SIZE);
        IntByReference size = new IntByReference(Native_POINTER_SIZE);
        if (CoreAudio.I.AudioObjectGetPropertyData(id, addr, 0, null, size, ref) != 0) return "Device " + id;
        Pointer cf = ref.getPointer(0);
        if (cf == null) return "Device " + id;
        byte[] buf = new byte[512];
        boolean ok = CoreFoundation.I.CFStringGetCString(cf, buf, buf.length, CF_STRING_ENCODING_UTF8) != 0;
        CoreFoundation.I.CFRelease(cf);
        if (!ok) return "Device " + id;
        int len = 0;
        while (len < buf.length && buf[len] != 0) len++;
        return new String(buf, 0, len, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static final int Native_POINTER_SIZE = com.sun.jna.Native.POINTER_SIZE;

    /** 读 kAudioDevicePropertyStreamConfiguration（AudioBufferList），把各缓冲的声道数相加。 */
    static int channels(int id, int scope) {
        Memory addr = address(PROP_STREAM_CONFIGURATION, scope);
        IntByReference size = new IntByReference();
        if (CoreAudio.I.AudioObjectGetPropertyDataSize(id, addr, 0, null, size) != 0 || size.getValue() == 0) return 0;
        Memory abl = new Memory(size.getValue());
        if (CoreAudio.I.AudioObjectGetPropertyData(id, addr, 0, null, size, abl) != 0) return 0;
        int buffers = abl.getInt(0);
        int ch = 0;
        for (int i = 0; i < buffers; i++) ch += abl.getInt(8 + i * 16L);   // AudioBuffer.mNumberChannels
        return ch;
    }

    static int getInt(int id, int selector, int scope) {
        Memory addr = address(selector, scope);
        Memory v = new Memory(4);
        IntByReference size = new IntByReference(4);
        if (CoreAudio.I.AudioObjectGetPropertyData(id, addr, 0, null, size, v) != 0) return 0;
        return v.getInt(0);
    }

    static double sampleRate(int id) {
        Memory addr = address(PROP_NOMINAL_SAMPLE_RATE, SCOPE_GLOBAL);
        Memory v = new Memory(8);
        IntByReference size = new IntByReference(8);
        if (CoreAudio.I.AudioObjectGetPropertyData(id, addr, 0, null, size, v) != 0) return 48000;
        return v.getDouble(0);
    }

    /** 设备单向延迟（帧）：硬件延迟 + 安全偏移 + 当前 I/O 缓冲。 */
    static int oneWayLatencyFrames(int id, int scope) {
        return getInt(id, PROP_LATENCY, scope) + getInt(id, PROP_SAFETY_OFFSET, scope) + getInt(id, PROP_BUFFER_FRAME_SIZE, SCOPE_GLOBAL);
    }

    /** 设备的传输类型是蓝牙（kAudioDevicePropertyTransportType = 'blue' / 'blea'）。 */
    public static boolean isBluetooth(int id) {
        int t = getInt(id, PROP_TRANSPORT_TYPE, SCOPE_GLOBAL);
        return t == TRANSPORT_BLUETOOTH || t == TRANSPORT_BLUETOOTH_LE;
    }

    /**
     * 按名字找设备并判断是不是蓝牙：1 是、0 不是、-1 找不到。空名字 = 系统默认设备。
     * 名字可能来自别的后端（OpenAL），按 {@link dev.riffcraft.audio.io.DeviceNames#resolve} 的规则对上。
     */
    public static int isBluetooth(String name, boolean input) {
        if (name == null || name.isEmpty()) {
            int id = getInt(SYSTEM_OBJECT, input ? PROP_DEFAULT_INPUT : PROP_DEFAULT_OUTPUT, SCOPE_GLOBAL);
            return id == 0 ? -1 : isBluetooth(id) ? 1 : 0;
        }
        List<Device> all = all();
        List<String> names = new ArrayList<>();
        for (Device d : all) if ((input ? d.inputChannels() : d.outputChannels()) > 0) names.add(d.name());
        String resolved = dev.riffcraft.audio.io.DeviceNames.resolve(name, names);
        if (resolved == null) return -1;
        for (Device d : all) if (d.name().equals(resolved)) return isBluetooth(d.id()) ? 1 : 0;
        return -1;
    }

    static boolean isAlive(int id) {
        return getInt(id, PROP_IS_ALIVE, SCOPE_GLOBAL) != 0;
    }
}
