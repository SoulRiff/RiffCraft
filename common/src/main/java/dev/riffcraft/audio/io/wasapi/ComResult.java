package dev.riffcraft.audio.io.wasapi;

/** 冷路径 COM 调用结果：HRESULT + 输出值（失败时 value 为 null）。 */
public record ComResult<T>(int hr, T value) {
    public boolean ok() { return hr >= 0 && value != null; }

    public static <T> ComResult<T> of(int hr, T value) { return new ComResult<>(hr, hr >= 0 ? value : null); }

    public static <T> ComResult<T> fail(int hr) { return new ComResult<>(hr, null); }

    @Override public String toString() { return WasapiIds.name(hr) + (value != null ? " " + value : ""); }
}
