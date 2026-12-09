package dev.riffcraft.audio.dsp;

/** 测试源码里的跳板：让别的包（DemoRenderTest）切换包内可见的调音（HOT = 游戏默认，SUBTLE = 含蓄版对照），不动公开 API。 */
public final class AcousticBodyDemoAccess {
    private AcousticBodyDemoAccess() {}

    public static void hot(AcousticBody b) { b.setVoicing(AcousticBody.Voicing.HOT); }

    public static void subtle(AcousticBody b) { b.setVoicing(AcousticBody.Voicing.SUBTLE); }
}
