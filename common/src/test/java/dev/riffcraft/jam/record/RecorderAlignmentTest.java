package dev.riffcraft.jam.record;

import com.sun.management.ThreadMXBean;
import dev.riffcraft.jam.client.LiveCapture;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadChunk;
import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class RecorderAlignmentTest {
    static final double PERIOD = 1e9 / 48000;
    static final UUID ME = new UUID(0, 7);
    static final Song SONG = Song.create(new UUID(1, 1), new UUID(0, 1));   // 120 BPM、4 小节

    /** 测试用的录音机：假时钟（本机纳秒由测试推进；服务器 = 本机 + 固定偏移）、假编码器（记下 PCM）、同步编码。 */
    static final class Harness {
        final AtomicLong nanos;
        final long serverOffsetNanos = 123_456_789_000L;
        final List<float[]> pcm = new ArrayList<>();
        final List<CustomPacketPayload> sent = new ArrayList<>();
        final TrackRecorder recorder;
        int frameBytes = 100;

        /** pluckToTapMs = 引擎 inputMs + blockMs；clickToEarMs = 远程混音输出（节拍器）的输出延迟，负数 = 未知。 */
        Harness(AtomicLong nanos, double pluckToTapMs, double clickToEarMs) {
            this(nanos, () -> pluckToTapMs, () -> clickToEarMs, null);
        }

        Harness(AtomicLong nanos, DoubleSupplier pluckToTapMs, DoubleSupplier clickToEarMs,
                Supplier<LiveCapture.FrameEncoder> encoders) {
            this.nanos = nanos;
            recorder = new TrackRecorder(nanos::get, n -> n + serverOffsetNanos, pluckToTapMs, clickToEarMs,
                    encoders != null ? encoders : () -> (frame, out) -> {
                        pcm.add(frame.clone());
                        Arrays.fill(out, 0, frameBytes, (byte) 1);
                        return frameBytes;
                    }, sent::add, false);
        }

        long serverNanos(long local) { return local + serverOffsetNanos; }

        long serverMs(long local) { return Math.floorDiv(serverNanos(local), 1_000_000L); }

        float[] take() {
            float[] all = new float[pcm.size() * TrackRecorder.FRAME];
            for (int i = 0; i < pcm.size(); i++) System.arraycopy(pcm.get(i), 0, all, i * TrackRecorder.FRAME, TrackRecorder.FRAME);
            return all;
        }
    }

    private static int firstOnset(float[] x) {
        for (int i = 0; i < x.length; i++) if (Math.abs(x[i]) > 0.1f) return i;
        return -1;
    }

    /**
     * 纯函数：采集流第 0 个样本的服务器时刻 T0 = 5 s；各块锚点带 0～3 ms 的正向调度抖动。录音起点 7000 ms（流里第 96000 个样本）。
     * 录音者踩着咔嗒弹，往返延迟 L = 37 ms，所以每一拍的吉他声出现在流里"拍点 + 1776 样本"。
     * 补偿后的录音第一个起音必须落在 0 ± 240 样本（5 ms）。
     */
    @Test void compensatesRoundTrip() {
        long t0 = 5_000_000_000L;
        Random rnd = new Random(42);
        int blocks = 400, block = 256;
        long[] idx = new long[blocks], server = new long[blocks];
        for (int b = 0; b < blocks; b++) {
            idx[b] = (long) b * block;
            server[b] = t0 + Math.round(idx[b] * PERIOD) + (long) (rnd.nextDouble() * 3_000_000);
        }
        double origin = TrackRecorder.streamOriginServerNanos(idx, server, blocks);
        int lat = TrackRecorder.latencySamples(37.0);
        assertEquals(1776, lat);

        int startIdx = 96_000;
        float[] stream = new float[startIdx + lat + 2 * 48000];
        for (int k = -3; k < 4; k++) {   // 预备拍的后三拍 + 录音的前四拍
            int at = startIdx + k * 24000 + lat;
            for (int i = 0; i < 200; i++) stream[at + i] = (float) Math.sin(i * 0.3) * 0.8f + 0.5f;
        }
        long start = TrackRecorder.startIndex(origin, 7000, lat);
        float[] take = Arrays.copyOfRange(stream, (int) start, (int) start + 48000);
        int onset = firstOnset(take);
        assertTrue(Math.abs(onset) <= 240, "first onset at " + onset);
        // 不补偿的话会晚整整一个往返
        assertEquals(lat, start - TrackRecorder.startIndex(origin, 7000, 0));
    }

    /**
     * 模拟一条真实链路：节拍器走远程混音输出（渲染 → 出声 60 ms），吉他从拨弦到 tap 12 ms（引擎 inputMs + blockMs），
     * 引擎自己的输出排队 + 设备只有 3 ms。录音者踩着听到的咔嗒弹：吉他声在 tap 里比咔嗒的渲染时刻晚 72 ms。
     * 正确的 L = 12 + 60（DAW 惯例：输入延迟 + 回放输出延迟），第一个起音落在 0 ± 240 样本。
     */
    @Test void compensatesClickOutputPlusInputLatency() {
        double clickMs = 60, inputMs = 12;
        assertEquals(72.0, TrackRecorder.roundTripMs(inputMs, clickMs), 1e-9);
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        Harness h = new Harness(nanos, inputMs, clickMs);
        float[] take = recordClickTrain(h, nanos, clickMs + inputMs, 48000, null);
        int onset = firstOnset(take);
        assertTrue(Math.abs(onset) <= 240, "first onset at " + onset);
        assertEquals(TrackRecorder.latencySamples(72), h.recorder.lastLatencySamples());
    }

    /** 拨弦到 tap 只算引擎的输入缓冲 + 处理块；引擎自己的输出排队和设备延迟不算（咔嗒不走那条路）。 */
    @Test void pluckToTapExcludesEngineOutput() {
        var est = new dev.riffcraft.audio.io.LatencyEstimate(5, 7, 30, 40);
        assertEquals(12.0, TrackRecorder.pluckToTapMs(est), 1e-9);
        assertEquals(12.0, TrackRecorder.pluckToTapMs(new dev.riffcraft.audio.io.LatencyEstimate(5, 7, 0, 0)), 1e-9);
        assertEquals(0.0, TrackRecorder.pluckToTapMs(null), 1e-9);
    }

    /** 面板关了也不关预热的设备：在录 / 预备拍里 / 刚按了录音还没收到状态（3 秒内）。 */
    @Test void recordPendingKeepsWarmDevice() {
        assertTrue(TrackRecorder.recordPending(true, false, Long.MAX_VALUE));
        assertTrue(TrackRecorder.recordPending(false, true, Long.MAX_VALUE));
        assertTrue(TrackRecorder.recordPending(false, false, 500));
        assertFalse(TrackRecorder.recordPending(false, false, TrackRecorder.RECORD_REQUEST_HOLD_MS + 1));
    }

    /** 旧公式（引擎往返 = 输入 + 处理块 + 引擎输出排队 + 设备 = 15 ms）在同一条链路上差 57 ms，远超 5 ms。 */
    @Test void engineRoundTripFormulaWouldMiss() {
        double clickMs = 60, inputMs = 12, engineOutMs = 3;
        int lat = TrackRecorder.latencySamples(clickMs + inputMs);
        int startIdx = 96_000;
        float[] stream = new float[startIdx + lat + 48000];
        for (int i = 0; i < 200; i++) stream[startIdx + lat + i] = 0.9f;   // 第 1 拍的吉他声
        double origin = 5e9;   // 流第 0 个样本 = 服务器 5 s；录音起点 7000 ms = 第 96000 个样本
        int oldL = TrackRecorder.latencySamples(inputMs + engineOutMs);
        long oldStart = TrackRecorder.startIndex(origin, 7000, oldL);
        int oldOnset = firstOnset(Arrays.copyOfRange(stream, (int) oldStart, (int) oldStart + 48000));
        assertTrue(Math.abs(oldOnset) > 240, "old formula lands at " + oldOnset);
        assertEquals(TrackRecorder.latencySamples(57), oldOnset, 2);
        long newStart = TrackRecorder.startIndex(origin, 7000, lat);
        assertEquals(0, firstOnset(Arrays.copyOfRange(stream, (int) newStart, (int) newStart + 48000)));
    }

    /**
     * L 在起点冻结时才读（不是开录时）：引擎在预备拍中途才开（之前 tap 没有块、延迟未知、节拍器也还没对齐）。
     * 第一个起音仍落在 0 ± 240，时间线用同一个 L。
     */
    @Test void latencyReadWhenStartFreezesEngineStartsDuringCountIn() {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        long armNanos = nanos.get();
        boolean[] engineOn = {false};
        Harness h = new Harness(nanos, () -> engineOn[0] ? 12.0 : 0.0, () -> engineOn[0] ? 60.0 : -1.0, null);
        float[] take = recordClickTrain(h, nanos, 72, 48000, () -> {
            if (!engineOn[0] && nanos.get() - armNanos > 1_000_000_000L) engineOn[0] = true;   // 预备拍 2 秒，1 秒后才开引擎
            return engineOn[0];
        });
        int onset = firstOnset(take);
        assertTrue(Math.abs(onset) <= 240, "first onset at " + onset);
        int lat = h.recorder.lastLatencySamples();
        assertEquals(TrackRecorder.latencySamples(72), lat, "frozen L uses the anchored click latency and the live input latency");
        List<TimelineFrame> tl = h.recorder.lastTimeline();
        assertFalse(tl.isEmpty());
        assertEquals(0, tl.get(0).samplePos());
        // 时间线帧按 (t − 起点) − L 打位置：采样时刻是开录后每 50 ms，所以 (pos + L − 第一帧原始位置) 是 2400 的倍数
        long startMs = h.serverMs(armNanos) + 2000;
        long raw0 = TrackRecorder.timelinePos(h.serverNanos(armNanos + 50_000_000L), startMs, 0);
        TimelineFrame f = tl.get(tl.size() / 2);
        long r = Math.floorMod(f.samplePos() + lat - raw0, 2400);
        assertTrue(r <= 2 || r >= 2398, "same L shift as the audio: pos " + f.samplePos() + " residue " + r);
    }

    /**
     * 冻结时用节拍器最新的对齐值（精确，只在重新对齐时变），不是各 tick 的中位数：预备拍末尾重新对齐把 30 ms 改成 60 ms，
     * L 用 60 + 12；冻结之后再变（之后的重新对齐）不影响这一条。
     */
    @Test void freezeUsesLatestAnchoredClickDelay() {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        long armNanos = nanos.get();
        Harness[] hh = new Harness[1];
        DoubleSupplier click = () -> {
            long t = nanos.get() - armNanos;
            if (hh[0] != null && hh[0].recorder.lastLatencySamples() >= 0) return 300.0;   // 冻结之后的变化不算
            return t < 1_800_000_000L ? 30.0 : 60.0;   // 预备拍 2 秒，1.8 秒时重新对齐
        };
        Harness h = new Harness(nanos, () -> 12.0, click, null);
        hh[0] = h;
        float[] take = recordClickTrain(h, nanos, 72, 48000, null);
        assertEquals(TrackRecorder.latencySamples(72), h.recorder.lastLatencySamples());
        int onset = firstOnset(take);
        assertTrue(Math.abs(onset) <= 240, "first onset at " + onset);
    }

    /** 服务器在歌没放时留 400 ms 提前量：客户端 150 ms 后才收到状态、再过一个 tick 开录，预备拍第 1 拍还在将来。 */
    @Test void countInBeatStillAheadWhenClientArms() {
        long now = 100_000;
        long phaseStart = now + SongService.COUNT_IN_LEAD_MS;
        assertEquals(400, SongService.COUNT_IN_LEAD_MS);
        SongState st = new SongState(BlockPos.ZERO, SONG, ME, RecPhase.COUNT_IN, phaseStart);
        long armAt = now + 150 + 50;
        TrackRecorder.Arming a = TrackRecorder.armingFor(st, ME);
        Metronome.Schedule s = Metronome.Schedule.of(SONG, a.startServerMs());
        double firstClickMs = a.startServerMs() + s.beatStart(-4) * 1000.0 / 48000;
        assertTrue(firstClickMs > armAt, "beat -4 at " + firstClickMs + " vs arm at " + armAt);
        assertEquals(phaseStart, firstClickMs, 1.0);
    }

    /** 时间线上限：192 秒的一轮按 20 Hz 要 3840 帧，超过上限，就隔帧采样，仍然盖住整轮。 */
    @Test void longLoopTimelineDecimatesToCoverWholeLoop() {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        Harness h = new Harness(nanos, 0, -1);
        long length = 192L * 48000;
        long startMs = h.serverMs(nanos.get()) + 100;
        h.recorder.arm(BlockPos.ZERO, startMs, length);
        assertEquals(4800, h.recorder.timelineIntervalSamples(), "every other tick");
        for (long t = 0; t < 194_000; t += 50) {
            long sn = (startMs - 100 + t) * 1_000_000L;
            h.recorder.sampleTimeline(sn, true, (byte) 1, 0f, 0f, 0f, 0f, Vec3.ZERO);
        }
        List<TimelineFrame> tl = h.recorder.timelineForTest(0);
        assertTrue(tl.size() <= TrackRecorder.MAX_TIMELINE_FRAMES, "frames " + tl.size());
        assertEquals(0, tl.get(0).samplePos());
        assertTrue(tl.get(tl.size() - 1).samplePos() >= length - 2 * 4800, "covers the end: " + tl.get(tl.size() - 1).samplePos());
        assertTrue(Timeline.encode(tl).length <= dev.riffcraft.jam.net.SongPayloads.MAX_TIMELINE_BYTES);
    }

    @Test void encoderFactoryFailureCancels() {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        Harness h = new Harness(nanos, () -> 0, () -> -1, () -> { throw new IllegalStateException("no opus"); });
        h.recorder.arm(BlockPos.ZERO, h.serverMs(nanos.get()) + 100, 48000);
        float[] buf = new float[480];
        for (int i = 0; i < 5; i++) {
            h.recorder.tap().onBlock(buf, 480, 1f, 1f, 48000f);
            nanos.addAndGet(10_000_000L);
            h.recorder.tick(nanos.get() / 1_000_000L, h.serverNanos(nanos.get()));
        }
        assertFalse(h.recorder.active(), "tick noticed the dead session");
        assertEquals(-1, h.recorder.progress().getAsDouble());
        assertTrue(h.sent.isEmpty());
    }

    /**
     * 跑完整路径录一段"踩着咔嗒弹"的合成信号：第 k 拍（录音起点 + k × 500 ms）后 delayMs 处，吉他声进 tap。
     * engineRunning 为 null = 引擎一直在；返回 false 的块不送进 tap（引擎没开）。每块后 tick 一次并采一帧时间线（50 ms 一次）。
     */
    private static float[] recordClickTrain(Harness h, AtomicLong nanos, double delayMs, long length,
                                            java.util.function.BooleanSupplier engineRunning) {
        long startMs = h.serverMs(nanos.get()) + 2000;
        h.recorder.arm(BlockPos.ZERO, startMs, length);
        int block = 240;
        float[] buf = new float[block];
        long streamIdx = 0;
        double server0 = -1;
        long blocks = 0;
        while (!h.recorder.encoded()) {
            boolean on = engineRunning == null || engineRunning.getAsBoolean();
            if (on) {
                if (server0 < 0) server0 = h.serverNanos(nanos.get());
                for (int i = 0; i < block; i++) {
                    double tMs = (server0 + (streamIdx + i) * PERIOD) / 1e6 - startMs - delayMs;
                    double inBeat = ((tMs % 500) + 500) % 500;
                    buf[i] = tMs > -1500 && inBeat < 4 ? 0.9f : 0f;
                }
                h.recorder.tap().onBlock(buf, block, 1f, 1f, 48000f);
                streamIdx += block;
            }
            nanos.addAndGet(5_000_000L);
            long sn = h.serverNanos(nanos.get());
            if (++blocks % 10 == 0) h.recorder.sampleTimeline(sn, true, (byte) 3, 0f, 0f, 0f, 0f, Vec3.ZERO);
            h.recorder.tick(nanos.get() / 1_000_000L, sn);
            assertTrue(blocks < 4000, "never finished");
        }
        return h.take();
    }

    @Test void timelineGetsSameShift() {
        int lat = TrackRecorder.latencySamples(37.0);
        long startMs = 7000;
        assertEquals(4800 - lat, TrackRecorder.timelinePos(startMs * 1_000_000L + 100_000_000L, startMs, lat));
        assertEquals(-lat, TrackRecorder.timelinePos(startMs * 1_000_000L, startMs, lat));
    }

    /** 整条路径：tap（48 kHz 块）→ 环 → 同步编码。录下的第一个起音也落在 0 ± 240 样本。 */
    @Test void recordsAlignedTakeThroughTap() {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        Harness h = new Harness(nanos, 12.0, 25.0);
        long startMs = h.serverMs(nanos.get()) + 2000;
        h.recorder.arm(BlockPos.ZERO, startMs, 48000);
        assertTrue(h.recorder.active());
        int block = 256;
        float[] buf = new float[block];
        long streamIdx = 0;
        double server0 = h.serverNanos(nanos.get());   // 流里第 0 个样本的服务器纳秒
        while (!h.recorder.encoded()) {
            for (int i = 0; i < block; i++) {
                double tMs = (server0 + (streamIdx + i) * PERIOD) / 1e6 - startMs - 37.0;   // 听到第 k 拍后弹出的声音（25 + 12 ms）
                double inBeat = ((tMs % 500) + 500) % 500;
                buf[i] = tMs > -1500 && inBeat < 4 ? 0.9f : 0f;
            }
            h.recorder.tap().onBlock(buf, block, 1f, 1f, 48000f);
            streamIdx += block;
            nanos.set(2_000_000_000L + Math.round(streamIdx * PERIOD));
            h.recorder.tick(nanos.get() / 1_000_000L, h.serverNanos(nanos.get()));
            assertTrue(streamIdx < 48000 * 10, "never finished");
        }
        float[] take = h.take();
        assertEquals(50, h.pcm.size(), "48000 samples = 50 frames of 960");
        int onset = firstOnset(take);
        assertTrue(Math.abs(onset) <= 240, "first onset at " + onset);
        int second = firstOnset(Arrays.copyOfRange(take, 12000, take.length)) + 12000;
        assertEquals(24000, second, 240);
    }

    /** 上传：字节 = opus 文件 ++ 时间线；sha256 与服务器 ChunkAssembler 的算法一致；块 ≤ 30 KB；先发开始包。 */
    @Test void uploadsOpusThenTimelineWithServerSha() throws Exception {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        Harness h = new Harness(nanos, 0, -1);
        h.frameBytes = 700;   // 100 帧 × 702 字节 ≈ 70 KB → 3 块
        long startMs = h.serverMs(nanos.get()) + 2000;
        BlockPos desk = new BlockPos(10, 64, -3);
        h.recorder.arm(desk, startMs, 96000);
        h.recorder.setLook(new TrackRecorder.Look("riffcraft:strat_red", 0xFF0000, 14, true, new byte[0], "tex", true));
        float[] buf = new float[480];
        Vec3 base = new Vec3(12.5, 64, -1.5);
        while (h.recorder.uploadProgress() < 1.0) {
            h.recorder.tap().onBlock(buf, 480, 1f, 1f, 48000f);
            nanos.addAndGet(10_000_000L);
            long sn = h.serverNanos(nanos.get());
            if ((nanos.get() / 10_000_000L) % 5 == 0) {   // 每 50 ms 采一帧时间线
                h.recorder.sampleTimeline(sn, true, (byte) 9, 0.3f, 45f, -10f, 40f, base.add(0.25, 0, 0));
            }
            h.recorder.tick(nanos.get() / 1_000_000L, sn);
            assertTrue(nanos.get() < 30_000_000_000L, "never uploaded");
        }
        TrackUploadBegin begin = (TrackUploadBegin) h.sent.get(0);
        assertEquals(desk, begin.pos());
        assertEquals(96000, begin.samples());
        assertEquals(new Vec3(12.75, 64, -1.5).subtract(Vec3.atBottomCenterOf(desk)), begin.offset(), "offset = position at record start - desk");
        assertEquals(45f, begin.yaw());
        assertEquals("riffcraft:strat_red", begin.guitarId());
        assertEquals(14, begin.strapColor());
        assertTrue(begin.slimArms());
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int i = 1; i < h.sent.size(); i++) {
            TrackUploadChunk c = (TrackUploadChunk) h.sent.get(i);
            assertEquals(begin.uploadId(), c.uploadId());
            assertEquals(i - 1, c.index());
            assertTrue(c.data().length <= 30720);
            all.writeBytes(c.data());
        }
        byte[] bytes = all.toByteArray();
        assertEquals(begin.chunkCount(), h.sent.size() - 1);
        assertEquals(begin.totalBytes(), bytes.length);
        assertEquals(ChunkAssembler.sha256Hex(bytes), begin.sha256());
        int split = bytes.length - begin.timelineLength();
        OpusTrackFile opus = OpusTrackFile.decode(Arrays.copyOfRange(bytes, 0, split));
        assertEquals(100, opus.frames().size(), "96000 samples = 100 frames");
        List<TimelineFrame> tl = Timeline.decode(Arrays.copyOfRange(bytes, split, bytes.length));
        assertFalse(tl.isEmpty());
        assertEquals(0, tl.get(0).samplePos(), "first frame clamped to the take start");
        assertTrue(tl.get(tl.size() - 1).samplePos() < 96000);
        assertEquals(Vec3.ZERO, tl.get(0).offset(), "frame offsets are relative to the start position");
        assertTrue(tl.get(0).playing());
        assertEquals(9, tl.get(0).level());
    }

    @Test void armsFromCountInWithStartAndLength() {
        SongState st = new SongState(BlockPos.ZERO, SONG, ME, RecPhase.COUNT_IN, 10_000);
        TrackRecorder.Arming a = TrackRecorder.armingFor(st, ME);
        assertNotNull(a);
        assertEquals(12_000, a.startServerMs(), "phase start + one bar (2000 ms at 120 BPM)");
        assertEquals(SONG.loopSamples(), a.lengthSamples());
        assertEquals(384_000, a.lengthSamples());
        Song slow = SONG.withBpm(70).withBars(3);
        a = TrackRecorder.armingFor(new SongState(BlockPos.ZERO, slow, ME, RecPhase.COUNT_IN, 5_000), ME);
        assertEquals(5_000 + slow.barMs(), a.startServerMs());
        assertEquals(slow.loopSamples(), a.lengthSamples());
        assertNull(TrackRecorder.armingFor(st, new UUID(0, 8)), "someone else is recording");
        assertNull(TrackRecorder.armingFor(new SongState(BlockPos.ZERO, SONG, ME, RecPhase.RECORDING, 10_000), ME));
        assertNull(TrackRecorder.armingFor(new SongState(BlockPos.ZERO, SONG, ME, RecPhase.COUNT_IN, -1), ME));
        assertNull(TrackRecorder.armingFor(null, ME));
    }

    @Test void deskStateDecidesWhetherToKeepGoing() {
        assertTrue(TrackRecorder.deskWantsUs(new SongState(BlockPos.ZERO, SONG, ME, RecPhase.RECORDING, 0), ME));
        assertTrue(TrackRecorder.deskWantsUs(new SongState(BlockPos.ZERO, SONG, ME, RecPhase.UPLOADING, 0), ME));
        assertFalse(TrackRecorder.deskWantsUs(new SongState(BlockPos.ZERO, SONG, null, RecPhase.IDLE, 0), ME));
        assertFalse(TrackRecorder.deskWantsUs(new SongState(BlockPos.ZERO, SONG, new UUID(0, 8), RecPhase.RECORDING, 0), ME));
        assertFalse(TrackRecorder.deskWantsUs(null, ME), "desk removed");
    }

    @Test void cancelDropsUpload() {
        AtomicLong nanos = new AtomicLong(2_000_000_000L);
        Harness h = new Harness(nanos, 0, -1);
        h.frameBytes = 700;
        long startMs = h.serverMs(nanos.get()) + 2000;
        h.recorder.arm(BlockPos.ZERO, startMs, 96000);
        float[] buf = new float[480];
        while (h.sent.isEmpty()) {
            h.recorder.tap().onBlock(buf, 480, 1f, 1f, 48000f);
            nanos.addAndGet(10_000_000L);
            h.recorder.tick(nanos.get() / 1_000_000L, h.serverNanos(nanos.get()));
            assertTrue(nanos.get() < 30_000_000_000L);
        }
        assertEquals(1, h.sent.size(), "only the begin so far (paced)");
        double p = h.recorder.uploadProgress();
        assertTrue(p > 0 && p < 1, "progress " + p);
        assertEquals(p, h.recorder.progress().getAsDouble());
        h.recorder.cancel();
        assertFalse(h.recorder.active());
        assertEquals(-1, h.recorder.progress().getAsDouble());
        for (int i = 0; i < 200; i++) {
            nanos.addAndGet(50_000_000L);
            h.recorder.tap().onBlock(buf, 480, 1f, 1f, 48000f);
            h.recorder.tick(nanos.get() / 1_000_000L, h.serverNanos(nanos.get()));
        }
        assertEquals(1, h.sent.size(), "nothing sent after cancel");

        // 录到一半取消：什么都不发
        Harness h2 = new Harness(nanos, 0, -1);
        h2.recorder.arm(BlockPos.ZERO, h2.serverMs(nanos.get()) + 100, 96000);
        for (int i = 0; i < 50; i++) {
            h2.recorder.tap().onBlock(buf, 480, 1f, 1f, 48000f);
            nanos.addAndGet(10_000_000L);
            h2.recorder.tick(nanos.get() / 1_000_000L, h2.serverNanos(nanos.get()));
        }
        h2.recorder.cancel();
        for (int i = 0; i < 400; i++) {
            h2.recorder.tap().onBlock(buf, 480, 1f, 1f, 48000f);
            nanos.addAndGet(10_000_000L);
            h2.recorder.tick(nanos.get() / 1_000_000L, h2.serverNanos(nanos.get()));
        }
        assertTrue(h2.sent.isEmpty());
        assertFalse(h2.recorder.encoded());
    }

    @Test void tapWritePathAllocatesZero() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().getId();
        AtomicLong nanos = new AtomicLong(1_000_000_000L);
        Harness h = new Harness(nanos, 10, 20);
        h.recorder.arm(BlockPos.ZERO, h.serverMs(nanos.get()) + 2000, 48000 * 60);
        var tap = h.recorder.tap();
        float[] block = new float[128];
        for (int i = 0; i < 128; i++) block[i] = (float) Math.sin(i * 0.1);
        Runnable cycle = () -> {
            tap.onBlock(block, 128, 0.7f, 0.9f, 48000f);
            tap.onBlock(block, 128, 0.7f, 0.9f, 44100f);   // 重采样路径
        };
        for (int i = 0; i < 20_000; i++) cycle.run();
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }
}
