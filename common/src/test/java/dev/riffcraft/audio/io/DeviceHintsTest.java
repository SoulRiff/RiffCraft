package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeviceHintsTest {
    @Test void windowsHandsFreeEndpointsMatch() {
        for (String n : new String[]{
                "Headset (WH-1000XM5 Hands-Free AG Audio)",
                "Headset Microphone (WH-1000XM5 Hands-Free AG Audio)",
                "OpenAL Soft on Headset (WH-1000XM5 Hands-Free AG Audio)",
                "Headset (Jabra Elite 85t Hands-Free)",
                "Headset (AirPods Pro Hands-Free AG Audio)",
                "头戴式耳机 (WH-1000XM5 Hands-Free AG Audio)",
                "OpenAL Soft on 头戴式耳机 (WH-1000XM5 Hands-Free AG Audio)",
                "耳机 (WH-1000XM5 免提)",
                "头戴式耳机 (Bluetooth Headset)",
                "Headset (WH-1000XM5)",
                "HANDSFREE (BT Speaker)",
        }) assertTrue(DeviceHints.isBluetoothHandsFree(n), n);
    }

    @Test void stereoSpeakersAndWiredDevicesDoNotMatch() {
        for (String n : new String[]{
                "Headphones (WH-1000XM5 Stereo)",
                "OpenAL Soft on Headphones (WH-1000XM5 Stereo)",
                "耳机 (WH-1000XM5 Stereo)",
                "Headphones (Realtek(R) Audio)",
                "Speakers (JAM BUDDY)",
                "麦克风 (JAM BUDDY II)",
                "MacBook Pro麦克风",
                "MacBook Pro扬声器",
                "Headset (Logitech USB Headset)",
                "Headset Earphone (HyperX Cloud Stereo)",
                "Microphone (Realtek(R) Audio)",
                "",
        }) assertFalse(DeviceHints.isBluetoothHandsFree(n), n);
        assertFalse(DeviceHints.isBluetoothHandsFree(null));
    }

    @Test void bluetoothMicOnMacIsNamedAfterTheHeadphones() {
        assertTrue(DeviceHints.isBluetoothMic("Kai的AirPods Pro"));
        assertTrue(DeviceHints.isBluetoothMic("WH-1000XM5"));
        assertTrue(DeviceHints.isBluetoothMic("Headset (WH-1000XM5 Hands-Free AG Audio)"));
        assertFalse(DeviceHints.isBluetoothMic("MacBook Pro麦克风"));
        assertFalse(DeviceHints.isBluetoothMic("JAM BUDDY II"));
        assertFalse(DeviceHints.isBluetoothMic("Headset Microphone (Logitech USB Headset)"));
        assertFalse(DeviceHints.isBluetoothMic(""));
    }
}
