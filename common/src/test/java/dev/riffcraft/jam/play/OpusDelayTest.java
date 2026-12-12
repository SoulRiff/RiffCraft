package dev.riffcraft.jam.play;

import dev.riffcraft.jam.codec.OpusCodec;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadChunk;
import dev.riffcraft.jam.record.TrackRecorder;
import dev.riffcraft.jam.song.OpusTrackFile;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** 端到端：真 Opus 编码的录音 → 文件 → 回放解码，编码器延迟（lookahead）要补掉，起音落在 0 ± 48 样本（1 ms）。 */
class OpusDelayTest {
    static final double PERIOD = 1e9 / 48000;
    static final long OFFSET = 123_456_789_000L;

    @Test void encoderReportsLookahead() {
        assertTrue(OpusCodec.encoder(96_000).lookahead() > 0, "Concentus AUDIO mode has a non-zero lookahead");
    }

    @Test void recordedOnsetDecodesAtZero() throws Exception {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        List<CustomPacketPayload> sent = new ArrayList<>();
        TrackRecorder rec = new TrackRecorder(nanos::get, n -> n + OFFSET, () -> 0, () -> -1,
                TrackRecorder.opusEncoders(), sent::add, false);
        long startMs = Math.floorDiv(nanos.get() + OFFSET, 1_000_000L) + 2000;
        int length = 48_000;
        rec.arm(BlockPos.ZERO, startMs, length);
        int block = 240;
        float[] buf = new float[block];
        long idx = 0;
        double server0 = nanos.get() + OFFSET;
        int guard = 0;
        while (rec.uploadProgress() < 1.0) {
            for (int i = 0; i < block; i++) {
                double tMs = (server0 + (idx + i) * PERIOD) / 1e6 - startMs;
                buf[i] = tMs >= 0 && tMs < 4 ? 0.9f : 0f;   // 第 1 拍上一个 4 ms 的冲击，之前全是静音
            }
            rec.tap().onBlock(buf, block, 1f, 1f, 48000f);
            idx += block;
            nanos.addAndGet(5_000_000L);
            long sn = nanos.get() + OFFSET;
            if (guard % 10 == 0) rec.sampleTimeline(sn, true, (byte) 3, 0f, 0f, 0f, 0f, Vec3.ZERO);
            rec.tick(nanos.get() / 1_000_000L, sn);
            assertTrue(++guard < 6000, "never uploaded");
        }
        TrackUploadBegin begin = (TrackUploadBegin) sent.get(0);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 1; i < sent.size(); i++) all.writeBytes(((TrackUploadChunk) sent.get(i)).data());
        byte[] bytes = all.toByteArray();
        int split = bytes.length - begin.timelineLength();
        OpusTrackFile file = OpusTrackFile.decode(Arrays.copyOfRange(bytes, 0, split));
        assertTrue((long) file.frames().size() * OpusCodec.FRAME >= length + file.preSkip(),
                "enough frames to cover the length after the pre-skip");
        TrackCache.Decoded d = SongPlaybacks.decode(bytes, begin.timelineLength(), begin.sha256(), begin.samples(),
                length, new byte[0], "");
        assertEquals(length, d.pcm().length);
        int onset = -1;
        for (int i = 0; i < d.pcm().length; i++) if (Math.abs(d.pcm()[i]) > 0.1f) { onset = i; break; }
        assertTrue(onset >= 0 && Math.abs(onset) <= 48, "onset at " + onset);
    }
}
