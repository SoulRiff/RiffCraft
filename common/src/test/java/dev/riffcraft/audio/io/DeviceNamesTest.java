package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DeviceNamesTest {
    private static final List<String> WIN = List.of(
            "OpenAL Soft on 麦克风 (Realtek(R) Audio)",
            "OpenAL Soft on 麦克风 (JAM BUDDY II)",
            "OpenAL Soft on Microphone (NVIDIA Broadcast)");

    @Test
    void exactMatchWins() {
        assertEquals(WIN.get(1), DeviceNames.resolve(WIN.get(1), WIN));
    }

    @Test
    void emptyMeansDefault() {
        assertEquals("", DeviceNames.resolve("", WIN));
    }

    @Test
    void matchesWithoutOpenAlPrefixAndCase() {
        assertEquals(WIN.get(1), DeviceNames.resolve("麦克风 (jam buddy ii)", WIN));
    }

    @Test
    void uniqueSubstringMatches() {
        // 在 Mac 上设好的名字 / Java Sound 的名字，在 Windows 的 OpenAL 列表里只出现在括号里
        assertEquals(WIN.get(1), DeviceNames.resolve("JAM BUDDY II", WIN));
    }

    @Test
    void ambiguousOrMissingGivesNull() {
        assertNull(DeviceNames.resolve("麦克风", WIN));
        assertNull(DeviceNames.resolve("Scarlett Solo", WIN));
    }

    @Test
    void windowsReplugNumberPrefixStillMatches() {
        // 拔插 USB 声卡后 Windows 会把名字改成 "2- JAM BUDDY II"，反过来也一样
        List<String> after = List.of("OpenAL Soft on 麦克风 (2- JAM BUDDY II)", "OpenAL Soft on 麦克风 (e2eSoft iVCam)");
        assertEquals(after.get(0), DeviceNames.resolve("OpenAL Soft on 麦克风 (JAM BUDDY II)", after));
        assertEquals(WIN.get(1), DeviceNames.resolve("OpenAL Soft on 麦克风 (2- JAM BUDDY II)", WIN));
        assertEquals(WIN.get(1), DeviceNames.resolve("OpenAL Soft on 麦克风 (12- JAM BUDDY II)", WIN));
    }

    @Test
    void replugNumberAmbiguityGivesNull() {
        // 两个都去掉序号后一样：不猜（和"唯一包含"那一步一样）
        assertNull(DeviceNames.resolve("Mic (3- X)", List.of("Mic (X)", "Mic (2- X)")));
    }

    @Test
    void displayStripsPrefix() {
        assertEquals("麦克风 (JAM BUDDY II)", DeviceNames.display(WIN.get(1)));
        assertEquals("MacBook Pro麦克风", DeviceNames.display("MacBook Pro麦克风"));
    }
}
