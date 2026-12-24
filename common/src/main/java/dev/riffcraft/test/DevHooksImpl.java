package dev.riffcraft.test;

import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.net.LiveAudioSink;
import dev.riffcraft.platform.DevHooks;

/** {@link DevHooks} 的开发版实现：转给 {@link TestConfig} / {@link TestHooks}。由 DevHooks 按名字加载，不进发布的 jar。 */
public final class DevHooksImpl implements DevHooks {
    @Override public boolean active() { return TestConfig.ACTIVE; }
    @Override public boolean serverLoopback() { return TestConfig.SERVER_LOOPBACK; }
    @Override public boolean loopback() { return TestConfig.CURRENT.loopback(); }
    @Override public boolean sender() { return TestConfig.CURRENT.sender(); }
    @Override public boolean receiver() { return TestConfig.CURRENT.receiver(); }
    @Override public String remoteOut() { return TestConfig.CURRENT.remoteOut(); }
    @Override public void onLogin() { TestHooks.onLogin(); }
    @Override public void onClientTick() { TestHooks.onClientTick(); }
    @Override public LiveAudioSink wrapSink(LiveAudioSink sink) { return TestHooks.wrapSink(sink); }
    @Override public void onSource(RemoteMix.MixSource s, float[] block, int frames, boolean has) { TestHooks.onSource(s, block, frames, has); }
    @Override public void outputOpened(String device) { TestHooks.outputOpened(device); }
    @Override public void outputBackend(String label, String mode, String estimate) { TestHooks.outputBackend(label, mode, estimate); }
    @Override public void outputQueue(String desc) { TestHooks.outputQueue(desc); }
    @Override public void beginMixBlock(RemoteMix.Bus bus, long outMicros) { TestHooks.beginMixBlock(bus, outMicros); }
}
