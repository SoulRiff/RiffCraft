package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;

/**
 * IAudioCaptureClient（audioclient.h）。热路径方法不分配：输出参数在构造时预分配的原生内存里，
 * 调用走 {@link HotBinding} 直接映射（槽地址不匹配时走预分配参数数组的 Function 回退路径）。
 * 只能在一个线程（音频线程）上调用。
 */
public final class AudioCaptureClient {
    /** 直接映射目标；方法名就是 HotBinding 的符号名。参数：this、指针（long）、UINT32（int）。 */
    static final class Direct {
        private Direct() {}
        static native int captureGetBuffer(long self, long ppData, long pNumFrames, long pFlags, long pDevPos, long pQpcPos);
        static native int captureReleaseBuffer(long self, int numFramesRead);
        static native int captureGetNextPacketSize(long self, long pNumFrames);
    }

    static final HotBinding BINDING = new HotBinding(Direct.class,
            new String[]{"captureGetBuffer", "captureReleaseBuffer", "captureGetNextPacketSize"},
            new int[]{WasapiVtable.IAudioCaptureClient.GET_BUFFER, WasapiVtable.IAudioCaptureClient.RELEASE_BUFFER,
                    WasapiVtable.IAudioCaptureClient.GET_NEXT_PACKET_SIZE});

    // out 内存布局
    private static final int O_DATA = 0, O_FRAMES = 8, O_FLAGS = 12, O_DEVPOS = 16, O_QPC = 24, O_NEXT = 32, OUT_SIZE = 40;

    private final ComObject com;
    private final Memory out = new Memory(OUT_SIZE);
    private final long outAddr;
    private long self;
    private final boolean direct;
    // 回退路径：预分配的参数数组与函数
    private final Function fGet, fRel, fNext;
    private final Object[] aGet, aRel, aNext;
    private final IntBoxes boxes;

    /** @param maxFrames 设备缓冲帧数（回退路径预装箱 ReleaseBuffer 的帧数参数） */
    AudioCaptureClient(Pointer p, int maxFrames) {
        com = new ComObject(p);
        out.clear(OUT_SIZE);
        outAddr = Pointer.nativeValue(out);
        self = Pointer.nativeValue(p);
        direct = BINDING.bindOrMatch(com); // 同时校验 3 个槽非空
        fGet = com.function(WasapiVtable.IAudioCaptureClient.GET_BUFFER);
        fRel = com.function(WasapiVtable.IAudioCaptureClient.RELEASE_BUFFER);
        fNext = com.function(WasapiVtable.IAudioCaptureClient.GET_NEXT_PACKET_SIZE);
        aGet = new Object[]{p, out.share(O_DATA), out.share(O_FRAMES), out.share(O_FLAGS), out.share(O_DEVPOS), out.share(O_QPC)};
        aRel = new Object[]{p, 0};
        aNext = new Object[]{p, out.share(O_NEXT)};
        boxes = new IntBoxes(maxFrames);
    }

    public boolean isDirect() { return direct; }

    /** IAudioCaptureClient::GetBuffer — vtable 3。之后读 {@link #dataAddress}/{@link #frames}/{@link #flags}。无数据时 AUDCLNT_S_BUFFER_EMPTY。 */
    public int getBuffer() {
        if (self == 0) return WasapiIds.E_POINTER;
        if (direct) return Direct.captureGetBuffer(self, outAddr + O_DATA, outAddr + O_FRAMES, outAddr + O_FLAGS, outAddr + O_DEVPOS, outAddr + O_QPC);
        return fGet.invokeInt(aGet);
    }

    public long dataAddress() { return out.getLong(O_DATA); }
    public int frames() { return out.getInt(O_FRAMES); }
    public int flags() { return out.getInt(O_FLAGS); }
    public long devicePosition() { return out.getLong(O_DEVPOS); }
    public long qpcPosition() { return out.getLong(O_QPC); }

    /** IAudioCaptureClient::ReleaseBuffer — vtable 4。 */
    public int releaseBuffer(int framesRead) {
        if (self == 0) return WasapiIds.E_POINTER;
        if (direct) return Direct.captureReleaseBuffer(self, framesRead);
        aRel[1] = boxes.box(framesRead);
        return fRel.invokeInt(aRel);
    }

    /** IAudioCaptureClient::GetNextPacketSize — vtable 5。之后读 {@link #nextPacketFrames}。 */
    public int getNextPacketSize() {
        if (self == 0) return WasapiIds.E_POINTER;
        if (direct) return Direct.captureGetNextPacketSize(self, outAddr + O_NEXT);
        return fNext.invokeInt(aNext);
    }

    public int nextPacketFrames() { return out.getInt(O_NEXT); }

    /** IUnknown::Release — vtable 2。幂等。 */
    public int release() {
        self = 0;
        return com.release();
    }
}
