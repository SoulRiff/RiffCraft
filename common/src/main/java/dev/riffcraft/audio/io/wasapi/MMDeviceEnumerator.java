package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.WString;

import java.util.ArrayList;
import java.util.List;

import static dev.riffcraft.audio.io.wasapi.WasapiVtable.IMMDeviceEnumerator.*;

/** IMMDeviceEnumerator（mmdeviceapi.h）。调用线程须已 {@link WasapiNative#coInitializeMta()}。冷路径。 */
public final class MMDeviceEnumerator {
    /** 一个活动端点：id 用于 GetDevice，name 为 FriendlyName（读不到时等于 id）。 */
    public record DeviceInfo(String id, String name) {}

    private final ComObject com;

    private MMDeviceEnumerator(Pointer p) { com = new ComObject(p); }

    /** CoCreateInstance(CLSID_MMDeviceEnumerator, NULL, CLSCTX_ALL, IID_IMMDeviceEnumerator)。 */
    public static ComResult<MMDeviceEnumerator> create() {
        Memory out = ComObject.outSlot();
        int hr = WasapiNative.coCreateInstance(WasapiNative.Guids.CLSID_MM_DEVICE_ENUMERATOR, WasapiIds.CLSCTX_ALL,
                WasapiNative.Guids.IID_IMM_DEVICE_ENUMERATOR, out);
        Pointer p = ComObject.outPointer(out);
        return hr >= 0 && p != null ? ComResult.of(hr, new MMDeviceEnumerator(p)) : ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
    }

    /** EnumAudioEndpoints(dataFlow, DEVICE_STATE_ACTIVE) — vtable 3，再逐个 GetId / FriendlyName。单个设备失败则跳过。 */
    public ComResult<List<DeviceInfo>> enumerate(int dataFlow) {
        Memory out = ComObject.outSlot();
        int hr = com.invoke(ENUM_AUDIO_ENDPOINTS, dataFlow, WasapiIds.DEVICE_STATE_ACTIVE, out);
        Pointer cp = ComObject.outPointer(out);
        if (hr < 0 || cp == null) return ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
        ComObject coll = new ComObject(cp);
        List<DeviceInfo> list = new ArrayList<>();
        try {
            Memory count = new Memory(4);
            count.setInt(0, 0);
            int chr = coll.invoke(WasapiVtable.IMMDeviceCollection.GET_COUNT, count); // IMMDeviceCollection::GetCount — 3
            if (chr < 0) return ComResult.fail(chr);
            int n = count.getInt(0);
            for (int i = 0; i < n; i++) {
                Memory dev = ComObject.outSlot();
                int ihr = coll.invoke(WasapiVtable.IMMDeviceCollection.ITEM, i, dev); // IMMDeviceCollection::Item — 4
                Pointer dp = ComObject.outPointer(dev);
                if (ihr < 0 || dp == null) continue;
                MMDevice d = new MMDevice(dp);
                try {
                    ComResult<String> id = d.getId();
                    if (!id.ok()) continue;
                    ComResult<String> name = d.friendlyName();
                    list.add(new DeviceInfo(id.value(), name.ok() ? name.value() : id.value()));
                } finally {
                    d.release();
                }
            }
        } finally {
            coll.release();
        }
        return ComResult.of(hr, list);
    }

    /** GetDefaultAudioEndpoint — vtable 4。没有默认设备时 E_NOTFOUND。 */
    public ComResult<MMDevice> getDefault(int dataFlow, int role) {
        Memory out = ComObject.outSlot();
        int hr = com.invoke(GET_DEFAULT_AUDIO_ENDPOINT, dataFlow, role, out);
        return device(hr, out);
    }

    /** GetDevice(id) — vtable 5。 */
    public ComResult<MMDevice> getDevice(String id) {
        Memory out = ComObject.outSlot();
        int hr = com.invoke(GET_DEVICE, new WString(id), out);
        return device(hr, out);
    }

    private static ComResult<MMDevice> device(int hr, Memory out) {
        Pointer p = ComObject.outPointer(out);
        return hr >= 0 && p != null ? ComResult.of(hr, new MMDevice(p)) : ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
    }

    /** IUnknown::Release — vtable 2。幂等。 */
    public int release() { return com.release(); }
}
