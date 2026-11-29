package dev.riffcraft.audio.io.coreaudio;

import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/** macOS CoreAudio / AudioToolbox / CoreFoundation 的最小 JNA 绑定（只包含 RiffCraft 用到的部分）。 */
final class CoreAudioLib {
    private CoreAudioLib() {}

    static int fourcc(String s) {
        return (s.charAt(0) << 24) | (s.charAt(1) << 16) | (s.charAt(2) << 8) | s.charAt(3);
    }

    // ---- AudioObject 属性 ----
    static final int SYSTEM_OBJECT = 1;
    static final int SCOPE_GLOBAL = fourcc("glob"), SCOPE_INPUT = fourcc("inpt"), SCOPE_OUTPUT = fourcc("outp");
    static final int ELEMENT_MAIN = 0;
    static final int PROP_DEVICES = fourcc("dev#");
    static final int PROP_DEFAULT_INPUT = fourcc("dIn "), PROP_DEFAULT_OUTPUT = fourcc("dOut");
    static final int PROP_NAME = fourcc("lnam");
    static final int PROP_STREAM_CONFIGURATION = fourcc("slay");
    static final int PROP_NOMINAL_SAMPLE_RATE = fourcc("nsrt");
    static final int PROP_BUFFER_FRAME_SIZE = fourcc("fsiz");
    static final int PROP_LATENCY = fourcc("ltnc");
    static final int PROP_SAFETY_OFFSET = fourcc("saft");
    static final int PROP_IS_ALIVE = fourcc("livn");
    static final int PROP_TRANSPORT_TYPE = fourcc("tran");
    static final int TRANSPORT_BLUETOOTH = fourcc("blue"), TRANSPORT_BLUETOOTH_LE = fourcc("blea");

    // ---- AudioUnit ----
    static final int K_AUDIO_UNIT_TYPE_OUTPUT = fourcc("auou"), K_SUBTYPE_HAL = fourcc("ahal"), K_MANUFACTURER_APPLE = fourcc("appl");
    static final int UNIT_SCOPE_GLOBAL = 0, UNIT_SCOPE_INPUT = 1, UNIT_SCOPE_OUTPUT = 2;
    static final int BUS_OUTPUT = 0, BUS_INPUT = 1;
    static final int PROP_ENABLE_IO = 2003, PROP_CURRENT_DEVICE = 2000, PROP_SET_INPUT_CALLBACK = 2005;
    static final int PROP_SET_RENDER_CALLBACK = 23, PROP_STREAM_FORMAT = 8, PROP_MAX_FRAMES_PER_SLICE = 14;
    static final int FORMAT_LINEAR_PCM = fourcc("lpcm");
    static final int FLAGS_FLOAT_PACKED_NONINTERLEAVED = 1 | 8 | 32;
    static final int CF_STRING_ENCODING_UTF8 = 0x08000100;

    interface CoreAudio extends Library {
        CoreAudio I = Native.load("CoreAudio", CoreAudio.class);

        int AudioObjectGetPropertyDataSize(int objectId, Pointer address, int qualifierSize, Pointer qualifier, IntByReference outSize);
        int AudioObjectGetPropertyData(int objectId, Pointer address, int qualifierSize, Pointer qualifier, IntByReference ioSize, Pointer outData);
    }

    interface AudioToolbox extends Library {
        AudioToolbox I = Native.load("AudioToolbox", AudioToolbox.class);

        Pointer AudioComponentFindNext(Pointer inComponent, Pointer description);
        int AudioComponentInstanceNew(Pointer component, PointerByReference outInstance);
        int AudioComponentInstanceDispose(Pointer instance);
        int AudioUnitSetProperty(Pointer unit, int id, int scope, int element, Pointer data, int dataSize);
        int AudioUnitGetProperty(Pointer unit, int id, int scope, int element, Pointer data, IntByReference ioDataSize);
        int AudioUnitInitialize(Pointer unit);
        int AudioUnitUninitialize(Pointer unit);
        int AudioOutputUnitStart(Pointer unit);
        int AudioOutputUnitStop(Pointer unit);
        int AudioUnitRender(Pointer unit, Pointer ioActionFlags, Pointer inTimeStamp, int inBusNumber, int inNumberFrames, Pointer ioData);
    }

    interface CoreFoundation extends Library {
        CoreFoundation I = Native.load("CoreFoundation", CoreFoundation.class);

        /** 返回 Boolean（uint8），必须映射成 byte：映射成 Java boolean 时高位未定义。 */
        byte CFStringGetCString(Pointer str, byte[] buffer, long bufferSize, int encoding);
        void CFRelease(Pointer cf);
    }

    /** AURenderCallback：OSStatus (*)(void*, AudioUnitRenderActionFlags*, const AudioTimeStamp*, UInt32, UInt32, AudioBufferList*) */
    interface RenderCallback extends Callback {
        int callback(Pointer refCon, Pointer ioActionFlags, Pointer inTimeStamp, int inBusNumber, int inNumberFrames, Pointer ioData);
    }

    /** AudioObjectPropertyAddress { UInt32 selector, scope, element } */
    static Memory address(int selector, int scope) {
        Memory m = new Memory(12);
        m.setInt(0, selector);
        m.setInt(4, scope);
        m.setInt(8, ELEMENT_MAIN);
        return m;
    }

    /** AudioStreamBasicDescription（40 字节）：float32 非交错。 */
    static Memory floatFormat(double sampleRate, int channels) {
        Memory m = new Memory(40);
        m.setDouble(0, sampleRate);
        m.setInt(8, FORMAT_LINEAR_PCM);
        m.setInt(12, FLAGS_FLOAT_PACKED_NONINTERLEAVED);
        m.setInt(16, 4);          // bytesPerPacket
        m.setInt(20, 1);          // framesPerPacket
        m.setInt(24, 4);          // bytesPerFrame（非交错：每个缓冲一个声道）
        m.setInt(28, channels);
        m.setInt(32, 32);         // bitsPerChannel
        m.setInt(36, 0);
        return m;
    }

    static Memory componentDescription() {
        Memory m = new Memory(20);
        m.setInt(0, K_AUDIO_UNIT_TYPE_OUTPUT);
        m.setInt(4, K_SUBTYPE_HAL);
        m.setInt(8, K_MANUFACTURER_APPLE);
        m.setInt(12, 0);
        m.setInt(16, 0);
        return m;
    }

    static void check(int status, String what) {
        if (status != 0) throw new IllegalStateException(what + " failed: OSStatus " + status + " (" + fourccString(status) + ")");
    }

    static String fourccString(int v) {
        char[] c = {(char) ((v >> 24) & 0xff), (char) ((v >> 16) & 0xff), (char) ((v >> 8) & 0xff), (char) (v & 0xff)};
        for (char ch : c) if (ch < 32 || ch > 126) return Integer.toString(v);
        return new String(c);
    }

    static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase().contains("mac");
    }
}
