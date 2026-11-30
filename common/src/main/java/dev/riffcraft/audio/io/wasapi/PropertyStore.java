package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;

/** IPropertyStore（propsys.h）。只读 FriendlyName。 */
public final class PropertyStore {
    private final ComObject com;

    PropertyStore(Pointer p) { com = new ComObject(p); }

    /** IPropertyStore::GetValue(PKEY_Device_FriendlyName) — vtable 5；读 VT_LPWSTR 后 PropVariantClear。 */
    public ComResult<String> getFriendlyName() {
        Memory pv = new Memory(PropVariant.SIZE_64);
        pv.clear(PropVariant.SIZE_64);
        int hr = com.invoke(WasapiVtable.IPropertyStore.GET_VALUE, WasapiNative.Guids.PKEY_DEVICE_FRIENDLY_NAME, pv);
        if (hr < 0) return ComResult.fail(hr);
        try {
            int vt = pv.getShort(PropVariant.VT_OFFSET) & 0xffff;
            if (vt != PropVariant.VT_LPWSTR) return ComResult.fail(WasapiIds.E_POINTER);
            String s = PropVariant.readUtf16z(pv.getPointer(PropVariant.VALUE_OFFSET), 1024);
            return s != null ? ComResult.of(hr, s) : ComResult.fail(WasapiIds.E_POINTER);
        } finally {
            WasapiNative.propVariantClear(pv);
        }
    }

    /** IUnknown::Release — vtable 2。幂等。 */
    public int release() { return com.release(); }
}
