# 第 1 期：低延迟音频引擎 + K 菜单 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把音频 I/O 从 Java Sound 换成 Minecraft 自带的 LWJGL OpenAL，往返延迟目标 ≤ 25 ms，并在 K 菜单显示实测延迟、输出设备选择和防回声提醒。

**Architecture:** `AudioEngine` 只负责 DSP 循环，I/O 抽象成 `AudioBackend` 接口，有 `OpenAlBackend`（默认）和 `JavaSoundBackend`（后备）两个实现。纯逻辑（PCM 转换、输出队列策略、延迟估算、设备列表解析）拆成无 Minecraft 依赖的小类，用 JUnit 测。OpenAL 播放用独立设备 + 线程局部上下文（`ALC_EXT_thread_local_context`），不碰 Minecraft 自己的声音引擎。

**Tech Stack:** Java 21 · NeoForge 21.1.77 · LWJGL OpenAL 3.3.3（Minecraft 自带）· JUnit 5

**Spec:** `docs/superpowers/specs/2026-11-27-riffcraft-v2-design.md`（§6.1）

## Global Constraints

- 不引入玩家需要另装的依赖；不打包原生库（只用 Minecraft 自带的 LWJGL OpenAL）。
- 支持 macOS 与 Windows；在用户的 Mac（输入设备 JAM BUDDY II）上实测。
- 往返延迟目标 ≤ 25 ms。
- 采样率 48000 Hz，内部单声道 float，输出立体声 16 位。
- 所有玩家可见文字同时提供 `zh_cn` 与 `en_us`，并同步写入 `tools/gen_assets.py` 的 `LANG`。
- 项目不是 git 仓库，用户没有要求提交：每个任务以"`clean build` 通过"为检查点，不做 git commit。
- 构建命令：`<scratchpad>/g.sh <tasks>`（已配置 JDK 21 和本地代理 127.0.0.1:7897）。下文写作 `g.sh`。

## Review Focus

1. 选中的输入/输出设备被拔掉或不存在 → 回退到系统默认，K 菜单显示原因，不崩溃（Task 4 测试 + Task 6 手测）。
2. 输出断流（CPU 卡顿导致 OpenAL 源进入 `AL_STOPPED`）→ 自动重新 `alSourcePlay`，不能永久无声（Task 4）。
3. 输出队列积压（输入输出时钟不同步）→ 丢弃最旧块，延迟不累积（Task 2 测试）。
4. 播放中打开 K 菜单点"测试输入"或切换设备 → 引擎重启，同一时刻只有一个音频线程（Task 5）。
5. 效果器板上开着延迟/混响类效果器 → K 菜单明确提示"正在使用延迟/混响，会产生回声感"，便于和真正的延迟问题区分（Task 5）。

---

## File Structure

| 文件 | 职责 |
|---|---|
| `src/main/java/dev/riffcraft/audio/io/AudioBackend.java` | 新建。I/O 接口 |
| `src/main/java/dev/riffcraft/audio/io/OpenAlBackend.java` | 新建。OpenAL 采集 + 流式播放 |
| `src/main/java/dev/riffcraft/audio/io/JavaSoundBackend.java` | 新建。从现有 `AudioEngine` 抽出的 Java Sound 实现 |
| `src/main/java/dev/riffcraft/audio/io/PcmCodec.java` | 新建。16 位 PCM ↔ float、软限幅 |
| `src/main/java/dev/riffcraft/audio/io/OutputQueuePolicy.java` | 新建。输出队列丢块策略 |
| `src/main/java/dev/riffcraft/audio/io/LatencyEstimate.java` | 新建。延迟分项与合计 |
| `src/main/java/dev/riffcraft/audio/io/DeviceNames.java` | 新建。解析 OpenAL 以 `\0` 分隔的设备名列表 |
| `src/main/java/dev/riffcraft/audio/AudioEngine.java` | 修改。只保留 DSP 循环，I/O 走 backend |
| `src/main/java/dev/riffcraft/ClientConfig.java` | 修改。新增输出设备、后端选择；缓冲默认 128 |
| `src/main/java/dev/riffcraft/client/ClientAudio.java` | 修改。把新配置传给引擎；提供"当前链路含时间类效果"查询 |
| `src/main/java/dev/riffcraft/client/screen/AudioSettingsScreen.java` | 修改。输出设备、后端、延迟显示、提醒框 |
| `src/main/resources/assets/riffcraft/lang/{zh_cn,en_us}.json`、`tools/gen_assets.py` | 修改。新文案 |
| `build.gradle` | 修改。加 JUnit 5 |
| `src/test/java/dev/riffcraft/audio/io/*Test.java` | 新建。单元测试 |

---

### Task 1: 测试基础设施 + PCM 转换

**Files:**
- Modify: `build.gradle`
- Create: `src/main/java/dev/riffcraft/audio/io/PcmCodec.java`
- Test: `src/test/java/dev/riffcraft/audio/io/PcmCodecTest.java`

**Interfaces:**
- Produces:
  - `static void PcmCodec.extractChannel(byte[] interleaved16le, int channels, int channel, float gain, float[] out, int frames)`
  - `static void PcmCodec.extractChannel(short[] interleaved, int channels, int channel, float gain, float[] out, int frames)`（OpenAL 读 `ShortBuffer`/`short[]` 用）
  - `static float PcmCodec.softLimit(float x)`（沿用现有算法：|x|>0.9 时 `0.9 + 0.1*tanh((|x|-0.9)*10)`，保号）
  - `static void PcmCodec.toStereo16(float[] mono, float gainL, float gainR, short[] outInterleaved, int frames)`
  - `static float PcmCodec.peak(float[] buf, int frames)`

- [ ] **Step 1:** 在 `build.gradle` 加 `testImplementation 'org.junit.jupiter:junit-jupiter:5.10.2'`、`testRuntimeOnly 'org.junit.platform:junit-platform-launcher'`，`tasks.named('test') { useJUnitPlatform() }`。
- [ ] **Step 2: 写失败的测试** `PcmCodecTest`：
  - `extractChannel_picksRightChannelAndScales`：字节输入为两帧立体声 `L=16384,R=-32768`、`L=0,R=8192`，取 channel 1、gain 2 → `[-2.0f, 0.5f]`（容差 1e-4）。
  - `softLimit_isIdentityBelowKneeAndBoundedAbove`：`softLimit(0.5f)==0.5f`；`softLimit(5f) < 1.0f && > 0.99f`；`softLimit(-5f) == -softLimit(5f)`。
  - `toStereo16_appliesGainsAndClamps`：mono `[0.5f]`，gainL 1、gainR 0 → `[16383, 0]`；mono `[3f]` gain 1 → 左声道值 ≤ 32767 且 > 32000。
  - `peak_returnsMaxAbs`：`[0.1f,-0.7f,0.3f]` → `0.7f`。
- [ ] **Step 3:** 运行 `g.sh test --tests '*PcmCodecTest'`，预期编译失败（类不存在）。
- [ ] **Step 4:** 实现 `PcmCodec`。
- [ ] **Step 5:** 再运行，预期 PASS。

### Task 2: 输出队列策略 + 延迟估算 + 设备名解析

**Files:**
- Create: `audio/io/OutputQueuePolicy.java`、`audio/io/LatencyEstimate.java`、`audio/io/DeviceNames.java`
- Test: `OutputQueuePolicyTest.java`、`LatencyEstimateTest.java`、`DeviceNamesTest.java`

**Interfaces:**
- Produces:
  - `record OutputQueuePolicy(int targetBlocks, int maxBlocks)`，`boolean shouldDrop(int queuedBlocks)`（`queuedBlocks >= maxBlocks` 时 true），`boolean needsRestart(boolean sourcePlaying, int queuedBlocks)`（源停了且队列里有数据时 true）。默认 `new OutputQueuePolicy(2, 4)`。
  - `record LatencyEstimate(double inputMs, double blockMs, double outputQueueMs, double deviceMs)`，`double totalMs()` 求和；`static double framesToMs(int frames, float sampleRate)`。
  - `static List<String> DeviceNames.parse(ByteBuffer nulSeparatedUtf8)`：按 `\0` 分割，遇到连续两个 `\0` 结束；空 buffer 或 null → 空列表。

- [ ] **Step 1: 写失败的测试**
  - `shouldDrop_atMax`：policy(2,4)：`shouldDrop(3)==false`，`shouldDrop(4)==true`。
  - `needsRestart_whenStoppedWithData`：`needsRestart(false, 1)==true`，`needsRestart(true, 1)==false`，`needsRestart(false, 0)==false`。
  - `framesToMs_128at48k`：`framesToMs(128, 48000f)` ≈ `2.6667`（容差 1e-3）。
  - `totalMs_sums`：`new LatencyEstimate(2.67, 2.67, 5.33, 10).totalMs()` ≈ `20.67`。
  - `parse_splitsOnNulAndStopsAtDoubleNul`：`"JAM BUDDY II\0MacBook Pro麦克风\0\0垃圾"`（UTF-8 字节）→ `["JAM BUDDY II", "MacBook Pro麦克风"]`；`parse(null)` → 空列表。
- [ ] **Step 2:** 运行 `g.sh test`，预期失败。
- [ ] **Step 3:** 实现三个类。
- [ ] **Step 4:** 运行 `g.sh test`，预期全部 PASS。

### Task 3: `AudioBackend` 接口 + 从 `AudioEngine` 抽出 Java Sound 后端

**Files:**
- Create: `audio/io/AudioBackend.java`、`audio/io/JavaSoundBackend.java`
- Modify: `audio/AudioEngine.java`

**Interfaces:**
- Consumes: Task 1 `PcmCodec`，Task 2 `OutputQueuePolicy`、`LatencyEstimate`
- Produces:
  ```java
  public interface AudioBackend extends AutoCloseable {
      /** 打开设备并开始采集/播放。inputDevice/outputDevice 为空串表示系统默认。失败抛 Exception。 */
      void open(String inputDevice, String outputDevice, int blockFrames) throws Exception;
      /** 阻塞直到读满一块；把所选通道写入 out（长度 blockFrames），乘以 gain。返回 false 表示应停止。 */
      boolean readBlock(int channel, float gain, float[] out) throws Exception;
      /** 写一块立体声；内部按 OutputQueuePolicy 丢块/重启。 */
      void writeBlock(float[] mono, float gainL, float gainR) throws Exception;
      LatencyEstimate latency();
      String name();            // "OpenAL" / "Java Sound"
      String warning();         // 回退原因等，无则 ""
      @Override void close();
  }
  ```
  - `AudioEngine.start(String inputDevice, String outputDevice, String backend, int channel, int blockFrames, double inputGain, double outputVolume, double gateDb)`（`backend` 取 `"auto" | "openal" | "javasound"`）
  - `AudioEngine.latency(): LatencyEstimate`、`AudioEngine.backendName(): String`、`AudioEngine.warning(): String`
  - `static List<String> AudioEngine.listInputDevices()` / `listOutputDevices()`：auto/openal 时用 OpenAL 枚举（`ALC_CAPTURE_DEVICE_SPECIFIER`、`ALC_ALL_DEVICES_SPECIFIER`，经 `DeviceNames.parse`），javasound 时用现有 Mixer 枚举。

- [ ] **Step 1:** 把现有 `AudioEngine.run()` 里的 Java Sound 打开/读/写逻辑原样搬进 `JavaSoundBackend`（立体声失败退单声道、按名字找 mixer、找不到退默认并记 `warning`），输出积压用 `OutputQueuePolicy` 判断；`latency()` 用 `framesToMs` 估算输入缓冲 + 块 + 输出已排队字节。
- [ ] **Step 2:** `AudioEngine.run()` 改成：按 `backend` 选择实现（Task 4 之前 `"auto"` 也用 Java Sound）→ `open` → 循环 `readBlock` → 噪声门 → `processChain` → `writeBlock`；异常写入 `status`；`finally` 里 `close()`。删除 `AudioEngine` 中已搬走的代码和 `softLimit`。
- [ ] **Step 3:** `ClientAudio.startEngine()` 改调新 `start` 签名（输出设备、后端先传 `""`、`"javasound"`，Task 5 接配置）。
- [ ] **Step 4:** 运行 `g.sh clean build`，预期 BUILD SUCCESSFUL 且测试通过。
- [ ] **Step 5: 手测回归**：`g.sh runClient`，按 K → 测试输入，电平表会动；日志出现 `Audio started` 且无 `Audio engine failed`。

### Task 4: OpenAL 后端

**Files:**
- Create: `audio/io/OpenAlBackend.java`
- Modify: `audio/AudioEngine.java`（`"auto"`/`"openal"` 选 OpenAL；OpenAL `open` 抛异常时 `"auto"` 自动退回 Java Sound，并把原因写进 `warning()`）

**Interfaces:**
- Consumes: Task 3 `AudioBackend`、Task 1/2 的工具类
- Produces: `OpenAlBackend implements AudioBackend`，`name()` = `"OpenAL"`

实现要点（每条都是一个决定，照做）：
- **采集**：`ALC11.alcCaptureOpenDevice(name 或 null, 48000, AL_FORMAT_STEREO16, blockFrames * 8)`，失败再试 `AL_FORMAT_MONO16`；`alcCaptureStart`。`readBlock` 轮询 `alcGetInteger(dev, ALC_CAPTURE_SAMPLES)`，不足一块时 `Thread.onSpinWait()`，累计等待超过 200 ms 返回 false 并设 `warning`（设备被拔）。
- **播放设备与上下文**：`alcOpenDevice(name 或 null)`；上下文属性 `ALC_FREQUENCY=48000`、`ALC_REFRESH=48000/blockFrames`（让 OpenAL Soft 用小周期）；`alcCreateContext`。**不要**调用 `alcMakeContextCurrent`（会改掉 Minecraft 的全局上下文），在音频线程上用 `EXTThreadLocalContext.alcSetThreadContext(ctx)`，然后 `AL.createCapabilities(ALC.createCapabilities(dev))`，再 `AL.setCurrentThread(caps)`。若设备不支持 `ALC_EXT_thread_local_context`，`open` 抛异常（由 `"auto"` 退回 Java Sound）。
- **流式播放**：1 个源 + 6 个缓冲轮转；`writeBlock` 先 `alSourceUnqueueBuffers` 回收已播完的，队列数 ≥ `policy.maxBlocks` 就丢掉这一块（不排队）；排队后若 `policy.needsRestart(state==AL_PLAYING, queued)` 则 `alSourcePlay`。数据经 `PcmCodec.toStereo16` 写入直接内存 `ShortBuffer`（预分配，循环内不分配）。
- **设备延迟**：若支持 `SOFTDeviceClock`，用 `alcGetInteger64v(dev, ALC_DEVICE_LATENCY_SOFT)`（纳秒）填 `deviceMs`，否则按 `2 * blockFrames` 估算。
- **断开检测**：若支持 `ALC_EXT_disconnect`，每 100 块查一次 `ALC_CONNECTED`，为 0 时 `readBlock`/`writeBlock` 返回/抛出，引擎停止并显示"输出设备已断开"。
- **close**：停止并删除源和缓冲、`alcSetThreadContext(0)`、销毁上下文、关闭播放设备、`alcCaptureStop` + `alcCaptureCloseDevice`。必须在打开它的音频线程里调用（`AudioEngine.run` 的 `finally`）。

- [ ] **Step 1:** 实现 `OpenAlBackend`。
- [ ] **Step 2:** `AudioEngine` 接入并实现 `"auto"` 回退。
- [ ] **Step 3:** 运行 `g.sh clean build`，预期通过。
- [ ] **Step 4: 手测**：`g.sh runClient` → K → 测试输入：日志 `Audio started: backend=OpenAL`；电平表会动；用 JAM BUDDY II 弹，确认有声。再在 K 菜单把输入设备切到一个不存在的名字（手改 `run/config/riffcraft-client.toml` 的 `inputDevice="不存在"`），确认退回默认并显示原因、不崩溃。
- [ ] **Step 5: 手测断流恢复**：演奏时按 F3+T 重载资源（制造卡顿），之后声音应在 1 秒内恢复。

### Task 4b: CoreAudio 后端（macOS，借鉴库乐队）

**Files:**
- Create: `audio/io/FloatRing.java`（单生产者单消费者 float 环形缓冲）、`audio/io/RealtimeProcessor.java`、`audio/io/coreaudio/{CoreAudioLib.java, CoreAudioDevices.java, CoreAudioBackend.java}`
- Modify: `audio/AudioEngine.java`（采样率改为实例字段；`auto` 在 macOS 先试 CoreAudio；回调式后端时引擎线程只负责等待和刷新延迟）
- Test: `FloatRingTest.java`

**Interfaces:**
- `FloatRing(int capacity)`：`int write(float[] src, int n)`、`int read(float[] dst, int n)`、`int available()`、`void skip(int n)`、`void clear()`
- `interface RealtimeProcessor { void process(float[] monoInOut, int frames, float[] outGains /*[L,R]*/); }`
- `CoreAudioBackend`：`void start(String in, String out, int blockFrames, int channel, float inputGain, RealtimeProcessor p)`、`float sampleRate()`、`LatencyEstimate latency()`、`String warning()`、`void close()`；`static List<String> listInputDevices()/listOutputDevices()`

- [ ] FloatRing 测试先行：写满后 write 返回实际写入数；跨尾部回绕读写数据正确；skip 后 available 减少。
- [ ] 实现 FloatRing、JNA 绑定（CoreAudio / AudioToolbox / CoreFoundation）、设备枚举（名称、输入/输出通道数、默认设备）、两个 AUHAL（输入回调 → 环形缓冲；输出渲染回调 → 取数据 → 处理 → 写左右声道），回调线程用 `CallbackThreadInitializer` 常驻附着，回调对象强引用。
- [ ] 环形缓冲积压超过 2 块时丢弃到 1 块（延迟上限）。
- [ ] 独立探针程序（不进游戏）做声学回环测试，与 OpenAL 的 76 ms 对比。

### Task 5: 配置项 + K 菜单（输出设备、后端、延迟、提醒、回声来源提示）

**Files:**
- Modify: `ClientConfig.java`、`client/ClientAudio.java`、`client/screen/AudioSettingsScreen.java`、两个 lang 文件、`tools/gen_assets.py` 的 `LANG`

**Interfaces:**
- Consumes: Task 3/4 的 `AudioEngine.start/latency/backendName/warning/listOutputDevices`
- Produces:
  - `ClientConfig.OUTPUT_DEVICE`（String，默认 `""`）、`ClientConfig.BACKEND`（String，默认 `"auto"`，取值 `auto|openal|javasound`）；`BUFFER_FRAMES` 默认改为 128，范围 64～1024。
  - `ClientAudio.timeBasedEffectsActive(): boolean`：当前链路里有开启的 `DELAY` 或 `REVERB` 时为 true。

界面布局（从上到下，宽 300）：
1. 标题
2. **黄色提醒框**（`0x55FFC040` 底、黄色边、多行文字，自动换行）：
   - zh：`为避免回声：① 关闭声卡/耳放/无线系统的"直接监听"；② 不要开启任何外接效果器、箱头或箱体模拟、IR；③ 只输入干净的吉他直入（DI）信号。`
   - en：`To avoid echo: ① turn off Direct Monitor on your interface/headphone amp/wireless; ② don't use any external pedals, amp or cab simulation, or IRs; ③ feed only a clean DI guitar signal.`
3. 输入电平表
4. 输入设备（按钮循环）· 输出设备（按钮循环）
5. 输入通道 · 缓冲（64/128/256/512）· 音频后端（自动/OpenAL/Java Sound）
6. 输入增益 · 输出音量
7. **延迟行**：`估算延迟：%s ms（%s）`，数值 ≤ 25 绿色、≤ 40 黄色、否则红色；第二个参数为后端名。
8. 若 `warning()` 非空：红字显示。
9. 若 `timeBasedEffectsActive()`：橙字 `效果器板上开着延迟/混响，回声感可能来自它们` / `A delay or reverb is on in your chain — the echo may come from it`。
10. 测试输入 · 完成
11. macOS 麦克风权限提示（沿用）

- [ ] **Step 1:** 加配置项并让 `ClientAudio.startEngine()` 传入 `OUTPUT_DEVICE`、`BACKEND`。
- [ ] **Step 2:** 实现 `timeBasedEffectsActive()`（基于上一 tick 生成的 `ChainConfig`：任一 `pedalTypes[i]` 为 `DELAY`/`REVERB` 且 `pedalOn[i]`）。
- [ ] **Step 3:** 按上面的布局改 `AudioSettingsScreen`；切换设备/后端/缓冲时，若引擎在运行则重启（`ClientAudio.startEngine()` 内部先 `stop()` 再 `start`，保证只有一个音频线程）。
- [ ] **Step 4:** 新增 lang 键（两个 json + `gen_assets.py` 的 `LANG` 同步）：`gui.riffcraft.warning_echo`、`gui.riffcraft.output_device`、`gui.riffcraft.backend`、`gui.riffcraft.backend.auto|openal|javasound`、`gui.riffcraft.latency`、`gui.riffcraft.echo_from_fx`、`gui.riffcraft.device_disconnected`。
- [ ] **Step 5:** 运行 `g.sh clean build`，预期通过。
- [ ] **Step 6: 手测**：K 菜单在 GUI 缩放 2、3、4 和窗口 854×480 下都不重叠、不出框；切换后端和缓冲时延迟数值随之变化；演奏中点"测试输入"不会出现两个 `RiffCraft-Audio` 线程（`jstack <pid> | grep RiffCraft-Audio` 只有一行）。

### Task 6: 实测与用户验收

**Files:** 无代码改动（除非实测发现问题，回到对应任务修）

- [ ] **Step 1:** 用 Java Sound 后端（K 菜单切到 Java Sound）记录 K 菜单显示的延迟，作为修复前基线；再切回自动（OpenAL）记录修复后数值。两组数字写进交付说明。
- [ ] **Step 2:** 检查 `run/logs/latest.log`：无 `RiffCraft` 相关 ERROR。
- [ ] **Step 3:** 请用户用 JAM BUDDY II 实际试弹（板上延迟/混响关闭），确认"不再听到两遍声音"。若仍有回声，按 superpowers:systematic-debugging 排查（重点：OpenAL 实际周期大小、输出设备是否与 JAM BUDDY 同一设备、是否有其他程序在监听输入），不要猜着改。
