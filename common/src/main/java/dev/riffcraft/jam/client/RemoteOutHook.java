package dev.riffcraft.jam.client;

import dev.riffcraft.audio.io.wasapi.WasapiRemoteStream;
import dev.riffcraft.test.TestConfig;

import java.util.List;

/**
 * 测试钩子 {@code -Driffcraft.test.remoteOut=<名字子串>|#<序号>}：强制远程混音输出用某个设备（只有设了才动）。
 * 序号是 WASAPI 渲染端点的枚举顺序（WasapiProbe --list-only 打印的 #N）；WASAPI 路径和 OpenAL 回退都用它。
 */
final class RemoteOutHook {
    private RemoteOutHook() {}

    /** 设了的话是规格（"#2" / 子串），否则 null。 */
    static String spec() { return TestConfig.ACTIVE ? TestConfig.CURRENT.remoteOut() : null; }

    /**
     * OpenAL 回退：把规格换成 OpenAL 设备名。{@code #N} 先按 WASAPI 枚举顺序取端点名，再找名字里含它的 OpenAL 设备
     * （OpenAL Soft 叫 "OpenAL Soft on &lt;端点名&gt;"）；子串直接在 OpenAL 设备里找。找不到 → null。
     */
    static String openAlName(String spec, List<String> wasapiNames, List<String> alNames) {
        if (spec == null || spec.isBlank()) return null;
        String want = spec.trim().startsWith("#") ? WasapiRemoteStream.pickDevice(spec, wasapiNames) : spec.trim();
        return want == null ? null : WasapiRemoteStream.pickDevice(want, alNames);
    }
}
