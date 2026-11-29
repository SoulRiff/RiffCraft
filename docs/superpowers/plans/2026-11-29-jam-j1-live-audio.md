# 联机演奏 J1：实时演奏声 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 联机时附近玩家能听到你经过效果器/音箱处理后的琴声，从你的位置传出、随距离衰减，稳定不断续；NeoForge 与 Fabric 共用同一份代码。
**Architecture:** 信号链末端的 `AudioTap` 把输出交给一个无锁环形缓冲；独立的编码线程用 Concentus（纯 Java Opus）压成 20 ms 帧，经 `Network` 发给服务器；服务器按距离与限速转发；收听端每个远端玩家一个抖动缓冲 + 解码器，混进本机音频引擎输出（衰减 + 声像 × 游戏音量）。全部写在 `common`。
**Tech Stack:** Java 21、Concentus（Opus 纯 Java，BSD-3，打包并改包名）、现有 `dev.riffcraft.platform.Network`、JUnit 5。
**Spec:** `docs/superpowers/specs/2026-11-29-multiplayer-jam-design.md` §3、§4、§11（J2 录音台/投影/同步、J3 唱片/分享另写计划）

**前置：** 多加载器 P1（`multiloader` 分支）已合并或本计划在其上继续。

## Global Constraints
- 玩家**不需要额外前置模组**；**不打包平台原生库**（Concentus 是纯 Java）。
- 音频线程里**不分配内存、不加锁、不做 I/O**（CONTRIBUTING 规则 4）。
- 实时演奏默认 **48 kbps**（可配 32–96），Opus 48 kHz 单声道、**20 ms** 一帧，客户端每 **40 ms** 发一包（2 帧 + 序号）。
- 转发范围 **48 格**，只发给能看到该玩家的人，不发回本人；服务器每人上行限速 **16 KB/s**；每个收听者最多混 **8 路**（最近的）。
- 抖动缓冲目标约 **80 ms**，自适应；丢包用 Opus 丢包补偿。
- 远端声音音量 = 距离衰减 × 游戏"主音量 × 唱片机/音乐盒"滑块 × K 菜单"其他玩家音量"。
- 两个加载器、同一份测试；包 id 不同于现有 7 个包。
- 下载 Concentus 前向用户说明并征得同意；只在功能分支上提交，不推送。

## Review Focus
1. **音频线程分配/加锁**：`AudioTap` 回调里只做环形缓冲写入 → `LiveCaptureRingTest` 断言写入路径零分配（循环写 10 万次前后 `ThreadMXBean.getThreadAllocatedBytes` 差为 0）。
2. **抖动缓冲越积越多（延迟慢慢变大）**：网络突发后缓冲应回落到目标 → `JitterBufferTest.recoversAfterBurst`。
3. **玩家下线/走远后残留音源**：发送方离开范围或下线，收听端 1 秒内释放该路 → `RemoteVoicesTest.releasesStaleVoice`。
4. **恶意/超大包**：服务器拒绝超出帧数、超出大小、来自未在弹奏玩家的包 → `LiveAudioRelayTest`。
5. **Concentus 与其他模组冲突**：改包名后 jar 里不出现 `org.concentus` 原包名 → Task 1 的 jar 检查步骤。

---

### Task 1: Concentus 打包 + `OpusCodec`
**Files:** Modify 根/`common`/`neoforge`/`fabric` Gradle（依赖 + shadow relocate 到 `dev.riffcraft.shaded.concentus`）、`CREDITS.md`（许可证）；Create `common/.../jam/codec/OpusCodec.java`；Test `jam/codec/OpusCodecTest.java`。
**Interfaces（Produces）:** `OpusCodec.encoder(int bitrateBps)` → `Encoder { int encode(float[] pcm20ms, byte[] out) }`；`OpusCodec.decoder()` → `Decoder { int decode(byte[] pkt, int len, float[] out); int conceal(float[] out) }`；常量 `SAMPLE_RATE=48000`、`FRAME=960`。
- [ ] 先问用户能否下载 Concentus（写明 maven 坐标、版本、大小、许可证）；同意后再继续。
- [ ] 测试 `roundTripSnr`：1 kHz 正弦 + 失真吉他样本（`DemoRenderTest` 已有的渲染输出）编码→解码，48 kbps 下 SNR ≥ 15 dB，延迟对齐后比较。`concealProducesBoundedOutput`：连续 3 次 `conceal` 输出幅度 ≤ 1.0 且不 NaN。
- [ ] 实现、通过；`./gradlew build` 后检查两个 jar：含 `dev/riffcraft/shaded/concentus/`，不含 `org/concentus/`。提交。

### Task 2: 抖动缓冲
**Files:** Create `jam/net/JitterBuffer.java`；Test `JitterBufferTest.java`。
**Interfaces:** `JitterBuffer(int targetMs)`：`void push(int seq, byte[] frame, long arrivalNanos)`、`Pull pull()`（返回帧 / `CONCEAL` / `SILENCE`）、`int depthMs()`。
- [ ] 测试：`inOrderPassesThrough`、`reordersWithinWindow`、`lostFrameReturnsConceal`、`recoversAfterBurst`（500 ms 突发后 2 秒内深度回到目标 ±20 ms）、`startsAfterTargetFill`、`duplicateIgnored`、`seqWrapAround`。
- [ ] 实现（单线程使用；不在音频线程分配：帧池预分配）、通过、提交。

### Task 3: 网络包与服务器转发
**Files:** Create `jam/net/LiveAudioPayload.java`（C2S：seq、帧数、帧字节；S2C：另加发送者 entity id）、`jam/net/LiveAudioRelay.java`（服务器：校验、限速、选收听者）；Modify `net/ModNetwork.java`（注册两个包）、服务器设置（新增 `liveAudio.enabled`、`liveAudio.range`、`liveAudio.maxBytesPerSecond`）；Test `LiveAudioRelayTest.java`、`PayloadRoundTripTest`（加两个包）。
**Interfaces:** `LiveAudioRelay.onPacket(ServerPlayer from, LiveAudioPayload p) -> List<ServerPlayer> recipients`（纯逻辑部分 `select(...)` 可在测试里用假玩家位置测）。
- [ ] 测试：往返编解码；`rejectsWhenNotPlaying`、`rejectsOversize`（> 2 帧或 > 400 字节/帧）、`rateLimited`（超过 16 KB/s 丢弃）、`selectsWithinRangeExcludingSender`、`disabledByConfig`。
- [ ] 实现、通过、提交。

### Task 4: 客户端采集与播放
**Files:** Create `jam/client/LiveCapture.java`（`AudioTap` → 无锁 SPSC 环形缓冲 → 编码线程 → `Platform.get().network().sendToServer`）、`jam/client/RemoteVoices.java`（每发送者：`JitterBuffer` + `Decoder` + 位置；最多 8 路最近的；超时释放）、`jam/client/RemoteMix.java`（音频线程从预解码好的块里取样，按距离衰减 + 声像混入输出）；Modify 音频引擎输出处（找到 `ChainRunner`/`AudioEngine` 的输出混合点，加一个"附加混音源"接口，供 J2 的投影复用）、`ClientHooks`（客户端 tick 更新位置、登出清理）；Test `LiveCaptureRingTest`、`RemoteVoicesTest`、`RemoteMixTest`（衰减曲线：0 格 = 1.0，48 格 = 0，单调；声像左右正确）。
**Interfaces（Produces，J2 复用）:** `RemoteMix.addSource(MixSource)`/`removeSource`，`MixSource { boolean read(float[] block, int frames); Vec3 position(); }`。
- [ ] 先写测试并看到失败；实现；通过。
- [ ] 只在本机"正在弹奏"时采集发送；停止弹奏后发 0 包。
- [ ] 提交。

### Task 5: K 菜单与设置
**Files:** Modify `ClientConfig`/`RiffConfig`（`otherPlayersVolume` 0–2 默认 1，`mutedPlayers` 列表）、`AudioSettingsScreen`（"其他玩家音量"滑块；附近正在弹奏的玩家列表 + 静音按钮）、语言文件生成器（中英文）；Test `ConfigMigrationTest` 补新字段默认值。
- [ ] 测试、实现、通过；Python `test_lang` 通过；提交。

### Task 6: 验证与文档
- [ ] 两个加载器构建 + 全部测试 + 客户端启动日志无错误。
- [ ] 联机手测（需要用户：两台电脑或同机两个客户端连局域网）：A 弹、B 在 10 格外听到；走远变小；5 分钟不断续；A 下线 B 的声音 1 秒内停。写进测试清单新一节 J1。
- [ ] 更新 README（中英）功能列表、`docs/EXTENDING.md`（`RemoteMix.addSource` 作为附属模组可用的混音入口）、`CREDITS.md`（Concentus）。
- [ ] 提交；整体审查。
