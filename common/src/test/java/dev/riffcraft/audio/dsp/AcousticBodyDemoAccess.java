package dev.riffcraft.audio.dsp;

/** 测试源码里的跳板：让别的包（DemoRenderTest）切到包内可见的 HOT 试听调音，不动公开 API。 */
public final class AcousticBodyDemoAccess {
    private AcousticBodyDemoAccess() {}

    public static void hot(AcousticBody b) { b.setVoicing(AcousticBody.Voicing.HOT); }
}
