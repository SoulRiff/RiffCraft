package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;

import static dev.riffcraft.audio.io.wasapi.WasapiVtable.IMMDevice.*;

/** IMMDevice（mmdeviceapi.h）。冷路径。 */
public final class MMDevice {
    private final ComObject com;

    MMDevice(Pointer p) { com = new ComObject(p); }

    /** IMMDevice::Activate — vtable 3。pActivationParams = NULL。 */
    ComResult<Pointer> activate(Pointer iid) {
        Memory out = ComObject.outSlot();
        int hr = com.invoke(ACTIVATE, iid, WasapiIds.CLSCTX_ALL, null, out);
        Pointer p = ComObject.outPointer(out);
        return hr >= 0 && p != null ? ComResult.of(hr, p) : ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
    }

    /** IMMDevice::OpenPropertyStore(STGM_READ) — vtable 4。 */
    public ComResult<PropertyStore> openPropertyStore() {
        Memory out = ComObject.outSlot();
        int hr = com.invoke(OPEN_PROPERTY_STORE, WasapiIds.STGM_READ, out);
        Pointer p = ComObject.outPointer(out);
        return hr >= 0 && p != null ? ComResult.of(hr, new PropertyStore(p)) : ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
    }

    /** IMMDevice::GetId — vtable 5。字符串由 COM 分配，读后 CoTaskMemFree。 */
    public ComResult<String> getId() {
        Memory out = ComObject.outSlot();
        int hr = com.invoke(GET_ID, out);
        Pointer p = ComObject.outPointer(out);
        if (hr < 0 || p == null) return ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
        try {
            String s = PropVariant.readUtf16z(p, 4096);
            return s != null ? ComResult.of(hr, s) : ComResult.fail(WasapiIds.E_POINTER);
        } finally {
            WasapiNative.coTaskMemFree(p);
        }
    }

    /** IMMDevice::GetState — vtable 6。 */
    public ComResult<Integer> getState() {
        Memory out = new Memory(4);
        out.setInt(0, 0);
        int hr = com.invoke(GET_STATE, out);
        return ComResult.of(hr, out.getInt(0));
    }

    /** 打开属性库读 PKEY_Device_FriendlyName，然后释放属性库。 */
    public ComResult<String> friendlyName() {
        ComResult<PropertyStore> s = openPropertyStore();
        if (!s.ok()) return ComResult.fail(s.hr());
        try {
            return s.value().getFriendlyName();
        } finally {
            s.value().release();
        }
    }

    /** IUnknown::Release — vtable 2。幂等。 */
    public int release() { return com.release(); }
}
