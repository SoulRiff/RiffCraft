package dev.riffcraft.platform;

import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.net.LiveAudioSink;
import org.slf4j.LoggerFactory;

/**
 * 开发测试钩子的接口（端到端延迟、截图冒烟）。发布的 jar 里只有这个空接口；实现 {@code dev.riffcraft.test.DevHooksImpl}
 * 和整个 dev.riffcraft.test 包只在开发环境（或 -PdevTools 构建）里有，而且要设了 -Driffcraft.test.* 才加载。
 * 正式代码不得直接引用 dev.riffcraft.test（ReleaseContentTest 会查）。
 */
public interface DevHooks {
    DevHooks INSTANCE = load();
    /** 客户端钩子要不要动；不动时各调用点只多一次静态布尔判断。 */
    boolean ACTIVE = INSTANCE.active();

    default boolean active() { return false; }
    /** 服务器把发送者自己的实时音频也发回给他。 */
    default boolean serverLoopback() { return false; }
    default boolean loopback() { return false; }
    default boolean sender() { return false; }
    default boolean receiver() { return false; }
    /** 强制远程混音输出用的设备；null = 不动。 */
    default String remoteOut() { return null; }

    default void onLogin() {}
    default void onClientTick() {}
    default LiveAudioSink wrapSink(LiveAudioSink sink) { return sink; }
    default void onSource(RemoteMix.MixSource s, float[] block, int frames, boolean has) {}
    default void outputOpened(String device) {}
    default void outputBackend(String label, String mode, String estimate) {}
    default void outputQueue(String desc) {}
    default void beginMixBlock(RemoteMix.Bus bus, long outMicros) {}

    private static DevHooks load() {
        try {
            if (System.getProperty("riffcraft.test.role") != null || System.getProperty("riffcraft.test.loopback") != null)
                return (DevHooks) Class.forName("dev.riffcraft.test.DevHooksImpl").getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | LinkageError | SecurityException e) {
            LoggerFactory.getLogger("RiffCraft").warn("Development test hooks are not in this build: {}", e.toString());
        }
        return new DevHooks() {};
    }
}
