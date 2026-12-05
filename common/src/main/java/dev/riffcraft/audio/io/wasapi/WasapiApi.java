package dev.riffcraft.audio.io.wasapi;

import java.util.List;

/**
 * WASAPI 后端用到的全部原生操作的一层薄接口：真实实现 {@link NativeWasapiApi} 包装 Task 2 的绑定类，
 * 测试用假实现，这样打开顺序、模式回退、线程/释放顺序、音频循环都能在 Mac 上测。
 *
 * <p>约定：所有 {@code release()} 幂等；{@link Capture}/{@link Render}/{@link Client#currentPadding} 与
 * {@link #waitForSingleObject} 是热路径（音频线程每个周期调用），实现不得分配、不得加锁。
 * 格式一律用 WAVEFORMATEX(TENSIBLE) 原始字节传递（独占：{@link WaveFormatExtensible#encode}；共享：混音格式的 raw）。
 */
public interface WasapiApi {
    /** CoInitializeEx(NULL, COINIT_MULTITHREADED) 的 HRESULT。 */
    int coInitializeMta();

    void coUninitialize();

    /** 自动复位事件；失败返回 0（原因见 {@link #lastOsError()}）。 */
    long createEvent();

    /** 本线程上一次原生调用后的 GetLastError（JNA 保存的值）；只在失败路径上调用。默认 0 = 不知道。 */
    default int lastOsError() { return 0; }

    void closeHandle(long handle);

    /** 热路径。WAIT_OBJECT_0 / WAIT_TIMEOUT / WAIT_FAILED。 */
    int waitForSingleObject(long handle, int timeoutMs);

    /** 热路径：WaitForMultipleObjects({h0, h1}, FALSE, timeout)。WAIT_OBJECT_0 + 下标 / WAIT_TIMEOUT / WAIT_FAILED。 */
    int waitForTwo(long h0, long h1, int timeoutMs);

    /** MMCSS 任务；失败返回 0。 */
    long mmcssEnter(String task);

    void mmcssLeave(long handle);

    ComResult<Enumerator> createEnumerator();

    /** 直接映射绑定失败的原因（null = 没失败或还没绑定）。 */
    String hotBindingFailure();

    interface Enumerator {
        ComResult<List<MMDeviceEnumerator.DeviceInfo>> enumerate(int dataFlow);

        ComResult<Device> defaultDevice(int dataFlow);

        /** GetDefaultAudioEndpoint(dataFlow, role)（eConsole / eMultimedia）。默认实现忽略 role。 */
        default ComResult<Device> defaultDevice(int dataFlow, int role) { return defaultDevice(dataFlow); }

        ComResult<Device> device(String id);

        void release();
    }

    interface Device {
        /** 端点 id；读不到返回 null。 */
        String id();

        /** IMMDevice::GetState（DEVICE_STATE_*）；读不到返回 -1。 */
        default int state() { return -1; }

        /** Activate(IID_IAudioClient) + 尝试 QueryInterface(IID_IAudioClient3)。 */
        ComResult<Client> activate();

        void release();
    }

    interface Client {
        boolean hasClient3();

        /** 独占模式 IsFormatSupported（ppClosestMatch = NULL），返回 HRESULT（只有 S_OK 才算支持）。 */
        int isFormatSupportedExclusive(byte[] format);

        ComResult<MixFormat> mixFormat();

        ComResult<AudioClient.DevicePeriod> devicePeriod();

        ComResult<AudioClient.EnginePeriod> sharedModeEnginePeriod(byte[] format);

        /** IAudioClient3::GetCurrentSharedModeEnginePeriod 的周期帧数（初始化之后的实际值）。 */
        ComResult<Integer> currentSharedModeEnginePeriod();

        int initialize(int shareMode, int streamFlags, long bufferHns, long periodHns, byte[] format);

        int initializeSharedAudioStream(int streamFlags, int periodFrames, byte[] format);

        ComResult<Integer> bufferSize();

        ComResult<Long> streamLatency();

        int setEventHandle(long handle);

        int start();

        int stop();

        int reset();

        /** 热路径：GetCurrentPadding 的 HRESULT，值见 {@link #paddingFrames}。 */
        int currentPadding();

        int paddingFrames();

        ComResult<Capture> captureClient(int maxFrames);

        ComResult<Render> renderClient(int maxFrames);

        boolean isDirect();

        void release();
    }

    /** IAudioCaptureClient（热路径）。 */
    interface Capture {
        int getNextPacketSize();

        int nextPacketFrames();

        int getBuffer();

        int frames();

        int flags();

        /** 把 GetBuffer 拿到的数据前 bytes 个字节拷到 dst（不分配）。 */
        void copy(byte[] dst, int bytes);

        int releaseBuffer(int frames);

        boolean isDirect();

        void release();
    }

    /** IAudioRenderClient（热路径）。 */
    interface Render {
        int getBuffer(int frames);

        /** 把 src 前 bytes 个字节写进 GetBuffer 拿到的缓冲（不分配）。 */
        void write(byte[] src, int bytes);

        int releaseBuffer(int frames, int flags);

        boolean isDirect();

        void release();
    }
}
