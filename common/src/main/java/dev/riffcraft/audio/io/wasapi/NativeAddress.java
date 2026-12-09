package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Pointer;

/**
 * 可重设地址的 Pointer：音频线程拿到 GetBuffer 的 dataAddress() 后 {@link #set} 一下，
 * 再用 {@code read/write(offset, byte[], idx, len)} 与预分配的堆数组交换数据，不分配
 * （{@code Pointer.getByteBuffer} 每次都会新建 DirectByteBuffer）。
 */
public final class NativeAddress extends Pointer {
    public NativeAddress() { super(0); }

    public NativeAddress set(long address) {
        this.peer = address;
        return this;
    }

    public long address() { return peer; }
}
