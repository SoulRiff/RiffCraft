package dev.riffcraft.audio.io.wasapi;

/**
 * WASAPI / COM 的 GUID、HRESULT 与标志常量。纯 Java（不碰 JNA），Mac 上可测。
 * GUID 以 SDK 写法的字符串保存，{@link #guidBytes} 转成内存布局（Data1/2/3 小端，Data4 原样）。
 */
public final class WasapiIds {
    private WasapiIds() {}

    // ---- GUID（mmdeviceapi.h / audioclient.h / functiondiscoverykeys_devpkey.h / ksmedia.h） ----
    public static final String CLSID_MM_DEVICE_ENUMERATOR = "BCDE0395-E52F-467C-8E3D-C4579291692E";
    public static final String IID_IMM_DEVICE_ENUMERATOR = "A95664D2-9614-4F35-A746-DE8DB63617E6";
    public static final String IID_IAUDIO_CLIENT = "1CB9AD4C-DBFA-4c32-B178-C2F568A703B2";
    public static final String IID_IAUDIO_CLIENT3 = "7ED4EE07-8E67-4CD4-8C1A-2B7A5987AD42";
    public static final String IID_IAUDIO_CAPTURE_CLIENT = "C8ADBD64-E71E-48a0-A4DE-185C395CD317";
    public static final String IID_IAUDIO_RENDER_CLIENT = "F294ACFC-3146-4483-A7BF-ADDCA7C260E2";
    /** PKEY_Device_FriendlyName = { fmtid, pid 14 } */
    public static final String PKEY_DEVICE_FRIENDLY_NAME_FMTID = "a45c254e-df1c-4efd-8020-67d146a850e0";
    public static final int PKEY_DEVICE_FRIENDLY_NAME_PID = 14;
    public static final String KSDATAFORMAT_SUBTYPE_PCM = "00000001-0000-0010-8000-00aa00389b71";
    public static final String KSDATAFORMAT_SUBTYPE_IEEE_FLOAT = "00000003-0000-0010-8000-00aa00389b71";

    // ---- HRESULT（winerror.h / audioclient.h：AUDCLNT_ERR(n) = 0x88890000|n，AUDCLNT_SUCCESS(n) = 0x08890000|n） ----
    public static final int S_OK = 0;
    public static final int S_FALSE = 1;
    public static final int E_NOINTERFACE = 0x80004002;
    public static final int E_POINTER = 0x80004003;
    public static final int E_NOTFOUND = 0x80070490; // HRESULT_FROM_WIN32(ERROR_NOT_FOUND)：无默认设备
    public static final int RPC_E_CHANGED_MODE = 0x80010106;
    public static final int AUDCLNT_E_NOT_INITIALIZED = 0x88890001;
    public static final int AUDCLNT_E_DEVICE_INVALIDATED = 0x88890004;
    public static final int AUDCLNT_E_BUFFER_TOO_LARGE = 0x88890006;
    public static final int AUDCLNT_E_EVENTHANDLE_NOT_SET = 0x88890014;
    public static final int AUDCLNT_E_UNSUPPORTED_FORMAT = 0x88890008;
    public static final int AUDCLNT_E_DEVICE_IN_USE = 0x8889000A;
    public static final int AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED = 0x8889000E;
    public static final int AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED = 0x88890019;
    /** 端点的资源没了（实测：JAM BUDDY 电池没电时返回这个，而不是 DEVICE_INVALIDATED）。 */
    public static final int AUDCLNT_E_RESOURCES_INVALIDATED = 0x88890026;
    /** 端点的引擎周期已经被别的 IAudioClient3 流定了（InitializeSharedAudioStream 要了不同的周期）。 */
    public static final int AUDCLNT_E_ENGINE_PERIODICITY_LOCKED = 0x88890028;
    public static final int AUDCLNT_S_BUFFER_EMPTY = 0x08890001;

    // ---- 标志 / 枚举 ----
    public static final int AUDCLNT_SHAREMODE_SHARED = 0;
    public static final int AUDCLNT_SHAREMODE_EXCLUSIVE = 1;
    public static final int AUDCLNT_STREAMFLAGS_EVENTCALLBACK = 0x00040000;
    public static final int AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY = 0x1;
    public static final int AUDCLNT_BUFFERFLAGS_SILENT = 0x2;
    public static final int AUDCLNT_BUFFERFLAGS_TIMESTAMP_ERROR = 0x4;
    public static final int E_RENDER = 0, E_CAPTURE = 1;           // EDataFlow
    public static final int E_CONSOLE = 0, E_MULTIMEDIA = 1;       // ERole
    public static final int DEVICE_STATE_ACTIVE = 0x1;
    public static final int CLSCTX_ALL = 0x17;                      // INPROC_SERVER|INPROC_HANDLER|LOCAL_SERVER|REMOTE_SERVER
    public static final int STGM_READ = 0;
    public static final int COINIT_MULTITHREADED = 0;
    public static final int WAIT_OBJECT_0 = 0, WAIT_TIMEOUT = 0x102, WAIT_FAILED = 0xFFFFFFFF;
    public static final int WAVE_FORMAT_PCM = 1, WAVE_FORMAT_IEEE_FLOAT = 3, WAVE_FORMAT_EXTENSIBLE = 0xFFFE;

    public static boolean succeeded(int hr) { return hr >= 0; }

    /**
     * 设备没了（拔掉 / 电池没电 / 驱动把端点撤了）：DEVICE_INVALIDATED 或 RESOURCES_INVALIDATED。
     * 两个一律按"断开"处理（不是"卡住"）。
     */
    public static boolean deviceGone(int hr) { return hr == AUDCLNT_E_DEVICE_INVALIDATED || hr == AUDCLNT_E_RESOURCES_INVALIDATED; }

    public static String hex(int hr) { return String.format("0x%08X", hr); }

    /** 日志用：已知 HRESULT 的名字，否则十六进制。 */
    public static String name(int hr) {
        return switch (hr) {
            case S_OK -> "S_OK";
            case S_FALSE -> "S_FALSE";
            case E_NOINTERFACE -> "E_NOINTERFACE";
            case E_POINTER -> "E_POINTER";
            case E_NOTFOUND -> "E_NOTFOUND";
            case RPC_E_CHANGED_MODE -> "RPC_E_CHANGED_MODE";
            case AUDCLNT_E_NOT_INITIALIZED -> "AUDCLNT_E_NOT_INITIALIZED";
            case AUDCLNT_E_DEVICE_INVALIDATED -> "AUDCLNT_E_DEVICE_INVALIDATED";
            case AUDCLNT_E_BUFFER_TOO_LARGE -> "AUDCLNT_E_BUFFER_TOO_LARGE";
            case AUDCLNT_E_EVENTHANDLE_NOT_SET -> "AUDCLNT_E_EVENTHANDLE_NOT_SET";
            case AUDCLNT_E_UNSUPPORTED_FORMAT -> "AUDCLNT_E_UNSUPPORTED_FORMAT";
            case AUDCLNT_E_DEVICE_IN_USE -> "AUDCLNT_E_DEVICE_IN_USE";
            case AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED -> "AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED";
            case AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED -> "AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED";
            case AUDCLNT_E_RESOURCES_INVALIDATED -> "AUDCLNT_E_RESOURCES_INVALIDATED";
            case AUDCLNT_E_ENGINE_PERIODICITY_LOCKED -> "AUDCLNT_E_ENGINE_PERIODICITY_LOCKED";
            case AUDCLNT_S_BUFFER_EMPTY -> "AUDCLNT_S_BUFFER_EMPTY";
            default -> hex(hr);
        };
    }

    /** "XXXXXXXX-XXXX-XXXX-XXXX-XXXXXXXXXXXX"（可带花括号）→ GUID 的 16 字节内存布局。 */
    public static byte[] guidBytes(String s) {
        String g = s.trim();
        if (g.startsWith("{") && g.endsWith("}")) g = g.substring(1, g.length() - 1);
        if (g.length() != 36 || g.charAt(8) != '-' || g.charAt(13) != '-' || g.charAt(18) != '-' || g.charAt(23) != '-')
            throw new IllegalArgumentException("bad GUID: " + s);
        long d1 = hexField(g, 0, 8, s);
        long d2 = hexField(g, 9, 13, s);
        long d3 = hexField(g, 14, 18, s);
        byte[] b = new byte[16];
        b[0] = (byte) d1; b[1] = (byte) (d1 >> 8); b[2] = (byte) (d1 >> 16); b[3] = (byte) (d1 >> 24);
        b[4] = (byte) d2; b[5] = (byte) (d2 >> 8);
        b[6] = (byte) d3; b[7] = (byte) (d3 >> 8);
        b[8] = (byte) hexField(g, 19, 21, s);
        b[9] = (byte) hexField(g, 21, 23, s);
        for (int i = 0; i < 6; i++) b[10 + i] = (byte) hexField(g, 24 + 2 * i, 26 + 2 * i, s);
        return b;
    }

    /** PROPERTYKEY { GUID fmtid; DWORD pid; }：20 字节。 */
    public static byte[] propertyKeyBytes(String fmtid, int pid) {
        byte[] b = new byte[20];
        System.arraycopy(guidBytes(fmtid), 0, b, 0, 16);
        b[16] = (byte) pid; b[17] = (byte) (pid >> 8); b[18] = (byte) (pid >> 16); b[19] = (byte) (pid >> 24);
        return b;
    }

    private static long hexField(String g, int from, int to, String orig) {
        long v = 0;
        for (int i = from; i < to; i++) {
            int d = Character.digit(g.charAt(i), 16);
            if (d < 0) throw new IllegalArgumentException("bad GUID: " + orig);
            v = (v << 4) | d;
        }
        return v;
    }
}
