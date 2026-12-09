package dev.riffcraft.audio.io.wasapi;

/** 后端模式，按优先级从高到低。纯逻辑，不依赖 JNA / Minecraft。 */
public enum WasapiMode {
    EXCLUSIVE("exclusive"),
    SHARED_LOW("shared-low"),
    SHARED("shared"),
    OPENAL("openal");

    private final String label;
    WasapiMode(String label) { this.label = label; }
    public String label() { return label; }
}
