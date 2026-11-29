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
                "頭戴式耳機 (WH-1000XM5 Hands-Free AG Audio)",
                "耳机 (WH-1000XM5 免提)",
                "Headset (WH-1000XM5 HFP)",
                // Win11 合并后的名字：要有另一个明确的蓝牙字样
                "Headset (WH-1000XM5 Bluetooth)",
                "头戴式耳机 (蓝牙耳机)",
                "頭戴式耳機 (藍牙)",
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
                "Headset Earphone (Jabra EVOLVE 20 MS)",
                "Headset Microphone (Jabra Evolve2 30)",
                "Headset Earphone (HyperX Cloud Stereo)",
                "Headphones (USB-C Earbuds)",
                "Headset (USB-C Earbuds)",
                "Headset (WH-1000XM5)",   // 只有型号：可能是合并后的蓝牙名，也可能是有线连接，不猜
                "Microphone (Realtek(R) Audio)",
                "",
        }) assertFalse(DeviceHints.isBluetoothHandsFree(n), n);
        assertFalse(DeviceHints.isBluetoothHandsFree(null));
    }

    @Test void macNameFallbackOnlyWhenTransportIsUnknown() {
        assertTrue(DeviceHints.looksBluetooth("Kai的AirPods Pro"));
        assertTrue(DeviceHints.looksBluetooth("WH-1000XM5"));
        assertTrue(DeviceHints.looksBluetooth("Galaxy Buds2 Pro"));
        assertTrue(DeviceHints.looksBluetooth("Buds Pro"));
        assertTrue(DeviceHints.looksBluetooth("Bluetooth Headset"));
        assertFalse(DeviceHints.looksBluetooth("USB-C Earbuds"));
        assertFalse(DeviceHints.looksBluetooth("Jabra Evolve2 30"));
        assertFalse(DeviceHints.looksBluetooth("MacBook Pro麦克风"));
        assertFalse(DeviceHints.looksBluetooth("JAM BUDDY II"));
        assertFalse(DeviceHints.looksBluetooth(""));
    }
}
