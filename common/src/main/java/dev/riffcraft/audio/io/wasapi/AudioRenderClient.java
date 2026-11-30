package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;

/** IAudioRenderClient（audioclient.h）。热路径同 {@link AudioCaptureClient}：不分配，单线程使用。 */
public final class AudioRenderClient {
    static final class Direct {
        private Direct() {}
        static native int renderGetBuffer(long self, int numFramesRequested, long ppData);
        static native int renderReleaseBuffer(long self, int numFramesWritten, int dwFlags);
    }

    static final HotBinding BINDING = new HotBinding(Direct.class,
            new String[]{"renderGetBuffer", "renderReleaseBuffer"},
            new int[]{WasapiVtable.IAudioRenderClient.GET_BUFFER, WasapiVtable.IAudioRenderClient.RELEASE_BUFFER});

    private final ComObject com;
    private final Memory out = new Memory(8);
    private final long outAddr;
    private long self;
    private final boolean direct;
    private final Function fGet, fRel;
    private final Object[] aGet, aRel;
    private final IntBoxes boxes;
    private static final Integer FLAGS_NONE = 0, FLAGS_SILENT = WasapiIds.AUDCLNT_BUFFERFLAGS_SILENT;

    AudioRenderClient(Pointer p, int maxFrames) {
        com = new ComObject(p);
        out.clear(8);
        outAddr = Pointer.nativeValue(out);
        self = Pointer.nativeValue(p);
        direct = BINDING.bindOrMatch(com);
        fGet = com.function(WasapiVtable.IAudioRenderClient.GET_BUFFER);
        fRel = com.function(WasapiVtable.IAudioRenderClient.RELEASE_BUFFER);
        aGet = new Object[]{p, 0, out};
        aRel = new Object[]{p, 0, FLAGS_NONE};
        boxes = new IntBoxes(maxFrames);
    }

    public boolean isDirect() { return direct; }

    /** IAudioRenderClient::GetBuffer — vtable 3。之后读 {@link #dataAddress}。 */
    public int getBuffer(int framesRequested) {
        if (self == 0) return WasapiIds.E_POINTER;
        if (direct) return Direct.renderGetBuffer(self, framesRequested, outAddr);
        aGet[1] = boxes.box(framesRequested);
        return fGet.invokeInt(aGet);
    }

    public long dataAddress() { return out.getLong(0); }

    /** IAudioRenderClient::ReleaseBuffer — vtable 4。flags：0 或 AUDCLNT_BUFFERFLAGS_SILENT。 */
    public int releaseBuffer(int framesWritten, int flags) {
        if (self == 0) return WasapiIds.E_POINTER;
        if (direct) return Direct.renderReleaseBuffer(self, framesWritten, flags);
        aRel[1] = boxes.box(framesWritten);
        aRel[2] = flags == 0 ? FLAGS_NONE : flags == WasapiIds.AUDCLNT_BUFFERFLAGS_SILENT ? FLAGS_SILENT : boxes.box(flags);
        return fRel.invokeInt(aRel);
    }

    /** IUnknown::Release — vtable 2。幂等。 */
    public int release() {
        self = 0;
        return com.release();
    }
}
