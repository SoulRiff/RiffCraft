package dev.riffcraft.jam.record;

import dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadChunk;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;
import java.util.function.Consumer;

/**
 * 一条录音的上传队列（主线程，由客户端 tick 推进）：先发 {@link TrackUploadBegin}，再按序发各块。
 * <p>限速：服务器对开始包和块合起来按每人 40 次 / 秒（固定窗口）限速。这里每两次发送至少隔 {@link #MIN_INTERVAL_MS}，
 * 任何 1 秒内最多 26 个，给网络抖动造成的扎堆留余量；卡顿后连着补跑的 tick 也不会一口气发出去。
 * 一轨 60 秒 @ 96 kbps 约 720 KB = 24 块，约 1.2 秒传完。
 * <p>断线 / 取消时 {@link #drop()}：剩下的不再发。
 */
public final class UploadQueue {
    /** 两次发送的最小间隔（毫秒）。 */
    public static final long MIN_INTERVAL_MS = 40;

    private final Consumer<CustomPacketPayload> sender;
    private TrackUploadBegin begin;
    private List<byte[]> chunks;
    /** 已发包数（开始包算 1 个）。 */
    private int sent;
    private long lastSentMs;

    public UploadQueue(Consumer<CustomPacketPayload> sender) { this.sender = sender; }

    /** 排一条上传（替换掉原来的）。chunks 由 SongPayloads.split 切好。 */
    public void start(TrackUploadBegin begin, List<byte[]> chunks) {
        this.begin = begin;
        this.chunks = List.copyOf(chunks);
        sent = 0;
        lastSentMs = Long.MIN_VALUE;
    }

    /** 主线程每 tick：到时间就发下一个包（每次最多一个）。 */
    public void tick(long nowMs) {
        if (begin == null || sentAll()) return;
        if (lastSentMs != Long.MIN_VALUE && nowMs - lastSentMs < MIN_INTERVAL_MS) return;
        lastSentMs = nowMs;
        if (sent == 0) sender.accept(begin);
        else sender.accept(new TrackUploadChunk(begin.uploadId(), sent - 1, chunks.get(sent - 1)));
        sent++;
    }

    /** 丢掉（取消、断线）。 */
    public void drop() {
        begin = null;
        chunks = null;
        sent = 0;
    }

    public boolean active() { return begin != null; }

    /** 开始包和所有块都发出去了。 */
    public boolean sentAll() { return begin != null && sent >= chunks.size() + 1; }

    /** 已发包 / 总包数（0～1）；没有上传时 −1。 */
    public double progress() { return begin == null ? -1 : (double) sent / (chunks.size() + 1); }
}
