package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WasapiIdsTest {
    private static byte[] hex(String s) {
        String[] p = s.trim().split("\\s+");
        byte[] b = new byte[p.length];
        for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
        return b;
    }

    @Test void guidStrings() {
        assertEquals("BCDE0395-E52F-467C-8E3D-C4579291692E", WasapiIds.CLSID_MM_DEVICE_ENUMERATOR.toUpperCase());
        assertEquals("A95664D2-9614-4F35-A746-DE8DB63617E6", WasapiIds.IID_IMM_DEVICE_ENUMERATOR.toUpperCase());
        assertEquals("1CB9AD4C-DBFA-4C32-B178-C2F568A703B2", WasapiIds.IID_IAUDIO_CLIENT.toUpperCase());
        assertEquals("7ED4EE07-8E67-4CD4-8C1A-2B7A5987AD42", WasapiIds.IID_IAUDIO_CLIENT3.toUpperCase());
        assertEquals("C8ADBD64-E71E-48A0-A4DE-185C395CD317", WasapiIds.IID_IAUDIO_CAPTURE_CLIENT.toUpperCase());
        assertEquals("F294ACFC-3146-4483-A7BF-ADDCA7C260E2", WasapiIds.IID_IAUDIO_RENDER_CLIENT.toUpperCase());
        assertEquals("A45C254E-DF1C-4EFD-8020-67D146A850E0", WasapiIds.PKEY_DEVICE_FRIENDLY_NAME_FMTID.toUpperCase());
        assertEquals(14, WasapiIds.PKEY_DEVICE_FRIENDLY_NAME_PID);
        assertEquals("00000001-0000-0010-8000-00AA00389B71", WasapiIds.KSDATAFORMAT_SUBTYPE_PCM.toUpperCase());
        assertEquals("00000003-0000-0010-8000-00AA00389B71", WasapiIds.KSDATAFORMAT_SUBTYPE_IEEE_FLOAT.toUpperCase());
    }

    @Test void guidByteOrderIsData1Data2Data3LittleEndianThenData4AsIs() {
        // IID_IAudioClient {1CB9AD4C-DBFA-4c32-B178-C2F568A703B2}
        assertArrayEquals(hex("4C AD B9 1C  FA DB  32 4C  B1 78  C2 F5 68 A7 03 B2"),
                WasapiIds.guidBytes(WasapiIds.IID_IAUDIO_CLIENT));
        assertArrayEquals(hex("95 03 DE BC  2F E5  7C 46  8E 3D  C4 57 92 91 69 2E"),
                WasapiIds.guidBytes(WasapiIds.CLSID_MM_DEVICE_ENUMERATOR));
        assertArrayEquals(hex("03 00 00 00  00 00  10 00  80 00  00 AA 00 38 9B 71"),
                WasapiIds.guidBytes(WasapiIds.KSDATAFORMAT_SUBTYPE_IEEE_FLOAT));
        assertArrayEquals(hex("01 00 00 00  00 00  10 00  80 00  00 AA 00 38 9B 71"),
                WasapiIds.guidBytes(WasapiIds.KSDATAFORMAT_SUBTYPE_PCM));
    }

    @Test void guidParseAcceptsBracesAndRejectsGarbage() {
        assertArrayEquals(WasapiIds.guidBytes("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2"),
                WasapiIds.guidBytes("{1cb9ad4c-dbfa-4C32-b178-c2f568a703b2}"));
        assertThrows(IllegalArgumentException.class, () -> WasapiIds.guidBytes("1CB9AD4C-DBFA-4c32-B178"));
        assertThrows(IllegalArgumentException.class, () -> WasapiIds.guidBytes("1CB9AD4C-DBFA-4c32-B178-C2F568A703BZ"));
    }

    @Test void propertyKeyIsGuidPlusPid() {
        byte[] k = WasapiIds.propertyKeyBytes(WasapiIds.PKEY_DEVICE_FRIENDLY_NAME_FMTID, WasapiIds.PKEY_DEVICE_FRIENDLY_NAME_PID);
        assertArrayEquals(hex("4E 25 5C A4  1C DF  FD 4E  80 20  67 D1 46 A8 50 E0  0E 00 00 00"), k);
    }

    @Test void hresultsAndFlags() {
        assertEquals(0x88890019, WasapiIds.AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED);
        assertEquals(0x88890004, WasapiIds.AUDCLNT_E_DEVICE_INVALIDATED);
        assertEquals(0x8889000A, WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        assertEquals(0x88890008, WasapiIds.AUDCLNT_E_UNSUPPORTED_FORMAT);
        assertEquals(0x8889000E, WasapiIds.AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED);
        assertEquals(0x08890001, WasapiIds.AUDCLNT_S_BUFFER_EMPTY);
        assertEquals(0, WasapiIds.S_OK);
        assertEquals(1, WasapiIds.S_FALSE);
        assertEquals(0x80004002, WasapiIds.E_NOINTERFACE);
        assertEquals(0x80010106, WasapiIds.RPC_E_CHANGED_MODE);
        assertEquals(0x00040000, WasapiIds.AUDCLNT_STREAMFLAGS_EVENTCALLBACK);
        assertEquals(0, WasapiIds.AUDCLNT_SHAREMODE_SHARED);
        assertEquals(1, WasapiIds.AUDCLNT_SHAREMODE_EXCLUSIVE);
        assertEquals(0, WasapiIds.E_RENDER);
        assertEquals(1, WasapiIds.E_CAPTURE);
        assertEquals(0, WasapiIds.E_CONSOLE);
        assertEquals(1, WasapiIds.E_MULTIMEDIA);
        assertEquals(1, WasapiIds.DEVICE_STATE_ACTIVE);
        assertEquals(0x17, WasapiIds.CLSCTX_ALL);
        assertEquals(0, WasapiIds.STGM_READ);
        assertEquals(0, WasapiIds.COINIT_MULTITHREADED);
        assertEquals(0x1, WasapiIds.AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY);
        assertEquals(0x2, WasapiIds.AUDCLNT_BUFFERFLAGS_SILENT);
        assertEquals(0, WasapiIds.WAIT_OBJECT_0);
        assertEquals(0x102, WasapiIds.WAIT_TIMEOUT);
        assertEquals(0xFFFFFFFF, WasapiIds.WAIT_FAILED);
        assertEquals(0xFFFE, WasapiIds.WAVE_FORMAT_EXTENSIBLE);
        assertEquals(1, WasapiIds.WAVE_FORMAT_PCM);
        assertEquals(3, WasapiIds.WAVE_FORMAT_IEEE_FLOAT);
    }

    @Test void succeededAndHex() {
        assertTrue(WasapiIds.succeeded(0));
        assertTrue(WasapiIds.succeeded(1));
        assertFalse(WasapiIds.succeeded(WasapiIds.AUDCLNT_E_DEVICE_IN_USE));
        assertEquals("0x8889000A", WasapiIds.hex(WasapiIds.AUDCLNT_E_DEVICE_IN_USE));
        assertEquals("AUDCLNT_E_DEVICE_IN_USE", WasapiIds.name(WasapiIds.AUDCLNT_E_DEVICE_IN_USE));
        // 终审 W1：电池没电的 JAM BUDDY 返回 0x88890026
        assertEquals(0x88890026, WasapiIds.AUDCLNT_E_RESOURCES_INVALIDATED);
        assertEquals("AUDCLNT_E_RESOURCES_INVALIDATED", WasapiIds.name(WasapiIds.AUDCLNT_E_RESOURCES_INVALIDATED));
        assertEquals("0x80070005", WasapiIds.name(0x80070005));
    }
}
