package dev.riffcraft.audio.io.wasapi;

/**
 * COM vtable 序号。来源：Windows SDK 头文件里接口方法的声明顺序（MIDL 生成的 C 接口 Vtbl 结构体同序）；
 * 每个接口先是 IUnknown 的 3 个槽（0 QueryInterface、1 AddRef、2 Release），派生接口接在基接口之后。
 * 改任何一个数都必须同步改 {@code WasapiVtableTest} 并写明头文件出处：序号错一个就是调错函数 → 崩溃。
 */
public final class WasapiVtable {
    private WasapiVtable() {}

    /** 槽 idx 在 vtable 内的字节偏移。 */
    public static long slotOffset(int idx, int pointerSize) { return (long) idx * pointerSize; }

    /** unknwn.h：IUnknown */
    public static final class IUnknown {
        private IUnknown() {}
        public static final int QUERY_INTERFACE = 0;   // IUnknown::QueryInterface(REFIID, void**)
        public static final int ADD_REF = 1;           // IUnknown::AddRef()
        public static final int RELEASE = 2;           // IUnknown::Release()
    }

    /** mmdeviceapi.h：IMMDeviceEnumerator : IUnknown */
    public static final class IMMDeviceEnumerator {
        private IMMDeviceEnumerator() {}
        public static final int ENUM_AUDIO_ENDPOINTS = 3;                      // EnumAudioEndpoints(EDataFlow, DWORD, IMMDeviceCollection**)
        public static final int GET_DEFAULT_AUDIO_ENDPOINT = 4;                // GetDefaultAudioEndpoint(EDataFlow, ERole, IMMDevice**)
        public static final int GET_DEVICE = 5;                                // GetDevice(LPCWSTR, IMMDevice**)
        public static final int REGISTER_ENDPOINT_NOTIFICATION_CALLBACK = 6;   // RegisterEndpointNotificationCallback(IMMNotificationClient*)
        public static final int UNREGISTER_ENDPOINT_NOTIFICATION_CALLBACK = 7; // UnregisterEndpointNotificationCallback(IMMNotificationClient*)
    }

    /** mmdeviceapi.h：IMMDeviceCollection : IUnknown */
    public static final class IMMDeviceCollection {
        private IMMDeviceCollection() {}
        public static final int GET_COUNT = 3; // GetCount(UINT*)
        public static final int ITEM = 4;      // Item(UINT, IMMDevice**)
    }

    /** mmdeviceapi.h：IMMDevice : IUnknown */
    public static final class IMMDevice {
        private IMMDevice() {}
        public static final int ACTIVATE = 3;            // Activate(REFIID, DWORD dwClsCtx, PROPVARIANT*, void**)
        public static final int OPEN_PROPERTY_STORE = 4; // OpenPropertyStore(DWORD stgmAccess, IPropertyStore**)
        public static final int GET_ID = 5;              // GetId(LPWSTR*)
        public static final int GET_STATE = 6;           // GetState(DWORD*)
    }

    /** propsys.h：IPropertyStore : IUnknown */
    public static final class IPropertyStore {
        private IPropertyStore() {}
        public static final int GET_COUNT = 3; // GetCount(DWORD*)
        public static final int GET_AT = 4;    // GetAt(DWORD, PROPERTYKEY*)
        public static final int GET_VALUE = 5; // GetValue(REFPROPERTYKEY, PROPVARIANT*)
        public static final int SET_VALUE = 6; // SetValue(REFPROPERTYKEY, REFPROPVARIANT)
        public static final int COMMIT = 7;    // Commit()
    }

    /** audioclient.h：IAudioClient : IUnknown */
    public static final class IAudioClient {
        private IAudioClient() {}
        public static final int INITIALIZE = 3;          // Initialize(AUDCLNT_SHAREMODE, DWORD, REFERENCE_TIME, REFERENCE_TIME, const WAVEFORMATEX*, LPCGUID)
        public static final int GET_BUFFER_SIZE = 4;     // GetBufferSize(UINT32*)
        public static final int GET_STREAM_LATENCY = 5;  // GetStreamLatency(REFERENCE_TIME*)
        public static final int GET_CURRENT_PADDING = 6; // GetCurrentPadding(UINT32*)
        public static final int IS_FORMAT_SUPPORTED = 7; // IsFormatSupported(AUDCLNT_SHAREMODE, const WAVEFORMATEX*, WAVEFORMATEX**)
        public static final int GET_MIX_FORMAT = 8;      // GetMixFormat(WAVEFORMATEX**)
        public static final int GET_DEVICE_PERIOD = 9;   // GetDevicePeriod(REFERENCE_TIME* default, REFERENCE_TIME* min)
        public static final int START = 10;              // Start()
        public static final int STOP = 11;               // Stop()
        public static final int RESET = 12;              // Reset()
        public static final int SET_EVENT_HANDLE = 13;   // SetEventHandle(HANDLE)
        public static final int GET_SERVICE = 14;        // GetService(REFIID, void**)
    }

    /** audioclient.h：IAudioClient2 : IAudioClient（只记序号，本后端不调用） */
    public static final class IAudioClient2 {
        private IAudioClient2() {}
        public static final int IS_OFFLOAD_CAPABLE = 15;     // IsOffloadCapable(AUDIO_STREAM_CATEGORY, BOOL*)
        public static final int SET_CLIENT_PROPERTIES = 16;  // SetClientProperties(const AudioClientProperties*)
        public static final int GET_BUFFER_SIZE_LIMITS = 17; // GetBufferSizeLimits(const WAVEFORMATEX*, BOOL, REFERENCE_TIME*, REFERENCE_TIME*)
    }

    /** audioclient.h：IAudioClient3 : IAudioClient2 */
    public static final class IAudioClient3 {
        private IAudioClient3() {}
        public static final int GET_SHARED_MODE_ENGINE_PERIOD = 18;         // GetSharedModeEnginePeriod(const WAVEFORMATEX*, UINT32* default, UINT32* fundamental, UINT32* min, UINT32* max)
        public static final int GET_CURRENT_SHARED_MODE_ENGINE_PERIOD = 19; // GetCurrentSharedModeEnginePeriod(WAVEFORMATEX**, UINT32*)
        public static final int INITIALIZE_SHARED_AUDIO_STREAM = 20;        // InitializeSharedAudioStream(DWORD, UINT32 periodFrames, const WAVEFORMATEX*, LPCGUID)
    }

    /** audioclient.h：IAudioCaptureClient : IUnknown */
    public static final class IAudioCaptureClient {
        private IAudioCaptureClient() {}
        public static final int GET_BUFFER = 3;           // GetBuffer(BYTE**, UINT32* frames, DWORD* flags, UINT64* devPos, UINT64* qpcPos)
        public static final int RELEASE_BUFFER = 4;       // ReleaseBuffer(UINT32 framesRead)
        public static final int GET_NEXT_PACKET_SIZE = 5; // GetNextPacketSize(UINT32*)
    }

    /** audioclient.h：IAudioRenderClient : IUnknown */
    public static final class IAudioRenderClient {
        private IAudioRenderClient() {}
        public static final int GET_BUFFER = 3;     // GetBuffer(UINT32 framesRequested, BYTE**)
        public static final int RELEASE_BUFFER = 4; // ReleaseBuffer(UINT32 framesWritten, DWORD flags)
    }
}
