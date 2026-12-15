package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * 服务器端按玩家分发的下发队列（导出的 .riffsong）：每个玩家每 tick 最多发 1 块（约 600 KB/s），
 * 第一块和 Begin 在同一个 tick 发；发完最后一块就从队列里拿掉。块在发的时候才从整份数据里切（不预先拷一份）。
 * 主线程用，不加锁。
 */
public final class DiscTransfers {
    private final int chunkBytes;
    private final Map<UUID, Deque<Transfer>> queues = new LinkedHashMap<>();

    public DiscTransfers() { this(SongPayloads.CHUNK_BYTES); }

    /** 测试用：换块大小（不超过 CHUNK_BYTES，包本身也卡着）。 */
    DiscTransfers(int chunkBytes) {
        if (chunkBytes < 1 || chunkBytes > SongPayloads.CHUNK_BYTES) throw new IllegalArgumentException("chunk " + chunkBytes);
        this.chunkBytes = chunkBytes;
    }

    private static final class Transfer {
        final UUID id;
        final byte[] data;
        final int chunks;
        final String sha;
        int sent;

        Transfer(UUID id, byte[] data, int chunkBytes) {
            this.id = id;
            this.data = data;
            this.chunks = (data.length + chunkBytes - 1) / chunkBytes;
            this.sha = ChunkAssembler.sha256Hex(data);
        }
    }

    /** 排队发给 player（数据的所有权交给本对象），返回分成几块。空数据或超过硬上限抛 IllegalArgumentException。 */
    public int enqueue(UUID player, UUID transferId, byte[] data) {
        if (data.length < 1 || data.length > SongPayloads.MAX_TOTAL_HARD) throw new IllegalArgumentException("size " + data.length);
        Transfer t = new Transfer(transferId, data, chunkBytes);
        queues.computeIfAbsent(player, k -> new ArrayDeque<>()).add(t);
        return t.chunks;
    }

    /** 每个服务器 tick：每个有队列的玩家发下一块（第一块之前先发 Begin）。 */
    public void tick(BiConsumer<UUID, CustomPacketPayload> send) {
        for (Iterator<Map.Entry<UUID, Deque<Transfer>>> it = queues.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Deque<Transfer>> e = it.next();
            Deque<Transfer> q = e.getValue();
            Transfer t = q.peekFirst();
            if (t == null) {
                it.remove();
                continue;
            }
            if (t.sent == 0) send.accept(e.getKey(), new DiscExportBegin(t.id, t.data.length, t.chunks, t.sha));
            int from = t.sent * chunkBytes;
            send.accept(e.getKey(), new DiscExportChunk(t.id, t.sent,
                    Arrays.copyOfRange(t.data, from, Math.min(t.data.length, from + chunkBytes))));
            if (++t.sent == t.chunks) {
                q.pollFirst();
                if (q.isEmpty()) it.remove();
            }
        }
    }

    /** 玩家下线：丢掉他的整个队列。 */
    public void forget(UUID player) { queues.remove(player); }

    /** 这次传输已经发了几块；不在队列里（发完了或被丢掉）为 -1。 */
    public int sent(UUID transferId) {
        for (Deque<Transfer> q : queues.values()) for (Transfer t : q) if (t.id.equals(transferId)) return t.sent;
        return -1;
    }
}
