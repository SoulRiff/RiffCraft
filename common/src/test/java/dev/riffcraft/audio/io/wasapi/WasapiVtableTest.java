package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * vtable 序号对照表：Windows SDK 头文件里接口方法的声明顺序（IUnknown 0/1/2 之后从 3 开始）。
 * 表是独立手写的，不从 WasapiVtable 推导；改常量必须同时改这里并说明来源。
 */
class WasapiVtableTest {
    @Test void iUnknown() { // unknwn.h
        assertEquals(0, WasapiVtable.IUnknown.QUERY_INTERFACE);
        assertEquals(1, WasapiVtable.IUnknown.ADD_REF);
        assertEquals(2, WasapiVtable.IUnknown.RELEASE);
    }

    @Test void immDeviceEnumerator() { // mmdeviceapi.h
        assertEquals(3, WasapiVtable.IMMDeviceEnumerator.ENUM_AUDIO_ENDPOINTS);
        assertEquals(4, WasapiVtable.IMMDeviceEnumerator.GET_DEFAULT_AUDIO_ENDPOINT);
        assertEquals(5, WasapiVtable.IMMDeviceEnumerator.GET_DEVICE);
        assertEquals(6, WasapiVtable.IMMDeviceEnumerator.REGISTER_ENDPOINT_NOTIFICATION_CALLBACK);
        assertEquals(7, WasapiVtable.IMMDeviceEnumerator.UNREGISTER_ENDPOINT_NOTIFICATION_CALLBACK);
    }

    @Test void immDeviceCollection() { // mmdeviceapi.h
        assertEquals(3, WasapiVtable.IMMDeviceCollection.GET_COUNT);
        assertEquals(4, WasapiVtable.IMMDeviceCollection.ITEM);
    }

    @Test void immDevice() { // mmdeviceapi.h
        assertEquals(3, WasapiVtable.IMMDevice.ACTIVATE);
        assertEquals(4, WasapiVtable.IMMDevice.OPEN_PROPERTY_STORE);
        assertEquals(5, WasapiVtable.IMMDevice.GET_ID);
        assertEquals(6, WasapiVtable.IMMDevice.GET_STATE);
    }

    @Test void iPropertyStore() { // propsys.h
        assertEquals(3, WasapiVtable.IPropertyStore.GET_COUNT);
        assertEquals(4, WasapiVtable.IPropertyStore.GET_AT);
        assertEquals(5, WasapiVtable.IPropertyStore.GET_VALUE);
        assertEquals(6, WasapiVtable.IPropertyStore.SET_VALUE);
        assertEquals(7, WasapiVtable.IPropertyStore.COMMIT);
    }

    @Test void iAudioClient() { // audioclient.h
        assertEquals(3, WasapiVtable.IAudioClient.INITIALIZE);
        assertEquals(4, WasapiVtable.IAudioClient.GET_BUFFER_SIZE);
        assertEquals(5, WasapiVtable.IAudioClient.GET_STREAM_LATENCY);
        assertEquals(6, WasapiVtable.IAudioClient.GET_CURRENT_PADDING);
        assertEquals(7, WasapiVtable.IAudioClient.IS_FORMAT_SUPPORTED);
        assertEquals(8, WasapiVtable.IAudioClient.GET_MIX_FORMAT);
        assertEquals(9, WasapiVtable.IAudioClient.GET_DEVICE_PERIOD);
        assertEquals(10, WasapiVtable.IAudioClient.START);
        assertEquals(11, WasapiVtable.IAudioClient.STOP);
        assertEquals(12, WasapiVtable.IAudioClient.RESET);
        assertEquals(13, WasapiVtable.IAudioClient.SET_EVENT_HANDLE);
        assertEquals(14, WasapiVtable.IAudioClient.GET_SERVICE);
    }

    @Test void iAudioClient2() { // audioclient.h, IAudioClient2 : IAudioClient
        assertEquals(15, WasapiVtable.IAudioClient2.IS_OFFLOAD_CAPABLE);
        assertEquals(16, WasapiVtable.IAudioClient2.SET_CLIENT_PROPERTIES);
        assertEquals(17, WasapiVtable.IAudioClient2.GET_BUFFER_SIZE_LIMITS);
    }

    @Test void iAudioClient3() { // audioclient.h, IAudioClient3 : IAudioClient2
        assertEquals(18, WasapiVtable.IAudioClient3.GET_SHARED_MODE_ENGINE_PERIOD);
        assertEquals(19, WasapiVtable.IAudioClient3.GET_CURRENT_SHARED_MODE_ENGINE_PERIOD);
        assertEquals(20, WasapiVtable.IAudioClient3.INITIALIZE_SHARED_AUDIO_STREAM);
    }

    @Test void iAudioCaptureClient() { // audioclient.h
        assertEquals(3, WasapiVtable.IAudioCaptureClient.GET_BUFFER);
        assertEquals(4, WasapiVtable.IAudioCaptureClient.RELEASE_BUFFER);
        assertEquals(5, WasapiVtable.IAudioCaptureClient.GET_NEXT_PACKET_SIZE);
    }

    @Test void iAudioRenderClient() { // audioclient.h
        assertEquals(3, WasapiVtable.IAudioRenderClient.GET_BUFFER);
        assertEquals(4, WasapiVtable.IAudioRenderClient.RELEASE_BUFFER);
    }

    @Test void slotByteOffsetOn64Bit() {
        assertEquals(0, WasapiVtable.slotOffset(0, 8));
        assertEquals(24, WasapiVtable.slotOffset(3, 8));
        assertEquals(160, WasapiVtable.slotOffset(20, 8));
        assertEquals(80, WasapiVtable.slotOffset(20, 4));
    }
}
