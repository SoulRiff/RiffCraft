# 联机演奏 J4：鼓机 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 加一台用代码合成音色的步进式鼓机：8 个以上 1 小节 16 步的节奏预设，附近每台客户端按共享时钟在本地合成、拍子一致；在录音台上一键把它渲染成一条落在网格上的普通音轨。

**Architecture:**
- 声音：`jam/drum` 里一套纯 Java、确定性的合成器（8 种鼓声，启动时各算一次单发样本）和一个纯函数音序器 `DrumSequencer.render(pattern, bpm, volume, fromSample, out, frames)`——输出只取决于"从开始时刻起的绝对采样位置"，所以任意分块、任意客户端、服务器渲染鼓轨，结果都逐样本相同。
- 现场演奏：服务器只存方块实体状态（预设、BPM、音量、在放、开始时刻），用原版方块实体同步发给客户端；客户端每台热鼓机一个 `RemoteMix.MixSource`，用 J2 的 `TransportClock(bus::chunkServerNanos)` 取位置，从鼓机位置发声。
- 鼓轨：录音台命令 `ADD_DRUMS` → 服务器在工作线程里按歌的 BPM 和小节数渲染一整轮 → `OpusCodec` 编码成 RCTK v2（带编码器前导）→ 走 `SongService` 已有的"存音轨"路径，和录下来的音轨完全一样。
- 外观：J3 的生成器 + 部件模型 + BER 套路（单格，放在小架子上，比例按 §18 放大）；界面是 `PanelLayout` 面板，和 J3 录音台新界面同一套紧凑像素风格（§18）。

**Tech Stack:** Java 21、`dev.riffcraft.jam.client.RemoteMix`、`jam.clock.TransportClock`、`jam.codec.OpusCodec`、`dev.riffcraft.platform.Network`、`PanelLayout`、`tools/` Python 生成器与 `tools/preview_sets.py`、JUnit 5。

**Spec:** `docs/superpowers/specs/2026-11-29-multiplayer-jam-design.md` §17（鼓机），以及 §5（BPM 范围、16 格）、§11（服务器时钟、声音输出）、§12（成员 / 队长）、§15–§16（外观、状态显示、审美关卡、界面）、§18（比例与录音界面，2026-12-13 用户选定，和前文冲突时以 §18 为准）。前置：J3 计划 `docs/superpowers/plans/2026-12-12-jam-j3-discs.md` 全部完成（多方块框架、部件模型、`preview_sets.py`、`ScreenShots`、J3 Task 13 的录音台简易版"库乐队"界面和它的"新建音轨"菜单）。

## Global Constraints
- 鼓机：参考经典步进式鼓机（只用公开规格文字），用致敬名，由 `tools/` 生成器生成；1 格，放在小架子上（§16）。
- **比例**（§18，覆盖 §16 的"不拍脑袋放大缩小"和本计划旧版的 1 格 = 1 m）：沿用效果器、箱头和 J3 录音台的放大做法，放大到面板细节（步进键、打击垫、LCD）看得清，和录音台、效果器放在一起不显得一大一小。倍数由构建者定，写进 `tools/gen_drum.py` 文件头（`MM_PER_UNIT` + 它来自的真实尺寸），在审美关卡给用户看。
- 预设：自带至少 8 个，每个 1 小节 16 步，可带摇摆（shuffle）。
- BPM **40–240**（和 §5 相同），音量可调，有播放 / 停止。
- 红石：信号边沿切换播放 / 停止，和录音台一样（上升沿播放、下降沿停止）。
- 音色用代码合成（底鼓、军鼓、闭镲、开镲、拍手、通鼓、边击、吊镲），不下载、不使用任何采样文件。
- 服务器只存状态：预设、BPM、音量、是否在放、开始的服务器时间；附近每台客户端按共享时钟在本地合成，所有人听到的拍子一致，不传音频。
- 声音从鼓机的位置发出，按距离衰减，和其他远程声音一样。
- 录音台 16 格内有鼓机时，录音台界面音轨列表末尾的"新建音轨"菜单里出现"加入鼓轨"（§18：录音就是新建音轨，加鼓轨是另一种新建方式，不单独放一个键）；服务器用这首歌的 BPM 和小节数、鼓机当前的预设和音量渲染一整轮，编码成普通的 Opus 音轨存进歌里。
- 鼓轨精确落在网格上，不需要延迟补偿，占用普通音轨的名额和上限；录音者显示为"鼓机 · <预设名>"，没有投影，声音从鼓机放置的位置（相对录音台的偏移）发出；播放、导出 WAV、刻录、`.riffsong` 自动支持。
- 权限：鼓机谁都能用；往歌里加鼓轨要求成员或队长。
- 状态显示（§16）：16 个步进灯显示当前步；打击垫随击打闪亮；屏幕显示 BPM 和预设名；PLAY 灯亮。粗状态走方块状态 + 自发光，动画走 BER，Sodium + Iris 下正常显示。
- 审美关卡与界面截图（§16）：模型先出预览图，界面先出截图，用户认可后再接着做。
- **界面**（§18）：鼓机界面用和 J3 录音台新界面同一套紧凑像素风格（控件更小、像素风格）。功能归属不重复：鼓机预设、BPM、音量只在鼓机自己的界面；录音台界面只有"加入鼓轨"这一个入口，不提供任何鼓机设置；鼓轨进歌以后就是普通音轨，静音、独奏、音量、删除都走录音台音轨行。
- 所有新文字中英文（`tools/gen_assets.py` 的 `LANG`）；配方由 `tools/gen_data.py` 生成。
- 音频线程里**不分配内存、不加锁、不做 I/O**。
- 两个加载器跑同一份测试。只在功能分支上提交，推送要用户批准。

## 构建者决定（本计划定下，用户可改）
1. **名字与配方**：`DRUMWELL DR-16`（和 `TAPEWELL`、`SPINWELL`、`GROOVEWELL` 同一系列）；方块 id `drum_machine`。配方 `["BBB","RNR","ISI"]`：B 石质按钮、R 红石、N 音符盒、I 铁锭、S 木棍（小架子）。
2. **合成**：每种鼓声在类加载时算一次单发样本（48 kHz 单声道 `float[]`），峰值归一到 **0.5**；击打时按力度（`v / 127`）缩放后叠加。噪声用 xorshift32，每种鼓固定种子 `0x9E3779B9 ^ (ordinal × 0x85EBCA6B)`，所以每次击打的噪声都一样（和老式模拟鼓机一样），结果完全确定。总输出 `tanh(和 × 音量)`，永远不会到 ±1。

   | 鼓 | 做法（构建者取值） | 长度 |
   |---|---|---|
   | KICK 底鼓 | 正弦，音高从 150 Hz 指数降到 50 Hz（τ 40 ms），幅度 τ 300 ms；起头加 2 ms 的衰减噪声"咔" | 600 ms |
   | SNARE 军鼓 | 180 Hz + 330 Hz 正弦（τ 100 ms，占 0.4）+ 一阶高通 1.5 kHz 的噪声（τ 150 ms，占 0.6） | 400 ms |
   | CLOSED_HAT 闭镲 | 六个方波，频率 205.3、304.4、369.6、522.7、540、800 Hz（经典模拟鼓机镲片振荡器的公开常识值）相加，一阶高通 7 kHz，τ 40 ms | 150 ms |
   | OPEN_HAT 开镲 | 同上，τ 300 ms | 800 ms |
   | CLAP 拍手 | 噪声带通 1.2 kHz（二阶，Q 1），0 / 10 / 20 ms 三下短脉冲（τ 8 ms）+ 尾巴（τ 120 ms） | 400 ms |
   | TOM 通鼓 | 正弦 120 → 100 Hz（τ 80 ms），幅度 τ 250 ms | 600 ms |
   | RIM 边击 | 1.7 kHz + 480 Hz 正弦，τ 12 ms | 80 ms |
   | CRASH 吊镲 | 镲片方波组 + 噪声各半，一阶高通 5 kHz，τ 900 ms | 2000 ms |
3. **开镲被闭镲掐断**：开镲响着时，下一个闭镲或开镲的击打开始处用 240 采样（5 ms）线性淡出掐掉。吊镲不掐。
4. **步与摇摆**：一步 = 十六分音符。第 `n` 步（从开始时刻起连续编号）的开始采样 = `floor(n × 720000 / bpm)`（720000 = 48000 × 60 / 4），全是 `long` 整数运算，不会越放越偏。摇摆 `swing`（50–75 %）作用在单位 `unit`（1 = 十六分、2 = 八分）的"后半拍"上：`n mod (2·unit) == unit` 的步再延后 `floor((swing − 50) × unit × 720000 / (50 × bpm))` 采样。
5. **预设格子**：一行一种鼓，16 个字符一步一个：`X` = 127（重音）、`x` = 96、`o` = 56（轻音）、`.` = 不打。行顺序固定为 K 底鼓、S 军鼓、C 闭镲、O 开镲、P 拍手、T 通鼓、R 边击、Y 吊镲；全是 `.` 的行可以省略。第 1 列是第一拍。8 个预设（只用常见的公开节奏型）：

   ```text
   rock8       摇滚八分        swing 50
     K X.......X.x.....
     S ....X.......X...
     C x.x.x.x.x.x.x.x.

   four_floor  四四拍舞曲      swing 50
     K X...X...X...X...
     P ....X.......X...
     O ..x...x...x...x.

   funk16      放克十六分      swing 54, unit 1
     K X..x......X..x..
     S ....X..o.o..X..o
     C XoXoXoXoXoXoXoXo

   shuffle     布鲁斯 shuffle  swing 67, unit 2
     K X.......X.......
     S ....X.......X...
     C X.x.X.x.X.x.X.x.

   half_time   半拍            swing 50
     K X.........x.....
     S ........X.......
     C x.x.x.x.x.x.x.x.

   metal2x     金属双踩        swing 50
     K XxxxXxxxXxxxXxxx
     S ....X.......X...
     C X...X...X...X...
     Y X...............

   one_drop    雷鬼 one drop   swing 60, unit 2
     K ........X.......
     R ........X.......
     C x.x.x.x.x.x.x.x.

   bossa       波萨诺瓦        swing 50
     K X..xX..xX..xX..x
     R X..x..x...x..x..
     C x.x.x.x.x.x.x.x.
   ```
   预设名语言键 `riffcraft.drum.preset.<id>`，中文名如上，英文名：Rock 8ths、Four on the Floor、Funk 16ths、Blues Shuffle、Half-Time、Metal Double Kick、Reggae One Drop、Bossa Nova。
6. **方块实体状态**：`preset`（id，默认 `rock8`）、`bpm`（40–240，默认 100）、`volume`（0–100 %，步长 5，默认 80）、`playing`、`startedAtServerMs`（服务器单调时钟 `SongService.nowMs()`）。用原版 `getUpdatePacket` / `getUpdateTag` 同步，不加 S2C 包。
   - **开始**：`startedAt = now + SongService.COUNT_IN_LEAD_MS`（400 ms）。若 16 格内有在放的录音台或唱机且 BPM 相同，改为对齐到它的下一个小节线（不早于 `now + 400`），这样鼓机能跟着 loop 打。 （用户 2026-12-13 确认）
   - **改 BPM**（在放时）：保持当前小节内的进度不跳——`newStart = now − frac × newBarMs`，`frac` 是改之前当前小节已走过的比例。
   - **换预设、改音量**：不重新开始。
   - **红石**：只看边沿，上升沿 = 播放（已在放则不动），下降沿 = 停止。
7. **操作包**：`DrumCommand(BlockPos pos, Op op, int value, String preset)` C2S，`Op { PLAY, STOP, PRESET, BPM, VOLUME }`。要求玩家在 8 格内；每人 `RateLimiter(10, 1000)`；BPM、音量夹到范围内，未知预设拒绝。谁都能用。
8. **客户端发声**：48 格内最近的 **4** 台鼓机是热的（有声源），换热有 4 格回差；声源按"投影"类处理（乘 主音量 × 唱片机/音符盒，按距离衰减和声像），位置是方块中心。
9. **鼓轨**：
   - 录音台 `SongPayloads.Op` 末尾加 `ADD_DRUMS`（无参数）。服务器自己找离录音台主格 16 格内最近的鼓机（距离相同取 `BlockPos.asLong` 最小的），客户端只决定按钮显不显示。
   - 检查顺序：权限（成员或队长）→ 16 格内有鼓机 → `phase == IDLE` → 上限（轨数 + 1 ≤ `maxTracks`；loop 时长 ≤ `maxTrackSeconds`；预估字节 = `samples / 960 × MAX_PACKET` 不超 `maxBytesPerSong` 剩余）。
   - 通过后录音台进入 `UPLOADING`（`recorder` = 按下的人，琥珀灯闪，别人不能录），在单线程工作者里渲染和编码；完成后回到服务器线程，再查一次歌没换、轨数和字节仍在上限内，然后走 `finish` 同一条存盘路径；任何一步失败都回到 `IDLE` 并提示原因，不写文件。
   - 渲染范围：采样 `[L, 2L + preSkip)`，`L = song.loopSamples()`（从第二轮开始取，所以上一轮的余音会自然接进开头，loop 首尾无缝），不足一帧的尾巴补 0。编码用 `TrackRecorder.BITRATE`（96 kbps），`preSkip = encoder.lookahead()`。
   - 元数据：`recorder = UUID.nameUUIDFromBytes(("riffcraft:drums:" + presetId) UTF-8)`，`recorderName = "drums:" + presetId`（≤ 16 字符；玩家名不可能带冒号，不会冲突），皮肤为空，`guitarId = ""`，`offset` = 鼓机方块中心相对录音台的偏移（和 `TrackRecorder` 写进 `TrackUploadBegin.offset` 的同一基准），`yaw = 0`；时间线只有一帧（`samplePos 0`、不在弹、电平 0、角度 0、偏移 0）。
   - 显示：客户端看到 `recorderName` 以 `drums:` 开头就显示 `riffcraft.drum.track_name`（"鼓机 · %s" / "Drums · %s"，参数是预设名），并且不画投影。
   - 删除：鼓轨没有真正的录音者，成员和队长都能删、调音量。 （用户 2026-12-13 确认）
10. **外观**（§18 放大比例，同 J3 构建者决定 11）：鼓机本体按一款经典步进式鼓机用户手册规格页的外形尺寸，乘构建者选的放大倍数（数值、出处和 `MM_PER_UNIT` 写进 `tools/gen_drum.py` 文件头，规格没给的注明"构建者取值"）。倍数的约束：机身宽 ≤ 16 单位（单格），放大后步进键和打击垫至少 1 单位宽、彼此能分清；和 J3 录音台的 4 轨机（约 26 mm/单位）放在一起不显得一大一小。放在一个小架子上（架子按真实家具高度，构建者取值，让面板约和录音桌面同高；架子加机身不超过 1 格高）。面板：一排 16 个步进键（每个带一颗灯）、8 个打击垫（每种鼓一个）、LCD、BPM 旋钮、音量旋钮、START/STOP 键和 PLAY 灯、铭牌 `DRUMWELL DR-16`。

## Review Focus
1. **在放时改 BPM**：大家听到的拍子不能跳、不能断，后进来的人也要接在同一位置。
   - **测试**：`DrumMachineStateTest.bpmChangeKeepsBarPhase`（Task 4）和 `DrumMachineSourceTest.twoClientsSampleAligned`（Task 5）。
2. **中途进来的人**（刚走近、刚登录、区块刚加载）：从正确位置接上，余音（吊镲 2 秒尾巴）也在，不从第一步重新开始。
   - **测试**：`DrumSequencerTest.lateStartIncludesTails`（Task 2）和 `DrumMachineSourceTest.lateJoinerAligned`（Task 5）。
3. **BPM 不能整除的歌**（例如 70 BPM：一小节 164571.43 采样）：鼓轨长度和 `song.loopSamples()` 完全相等，loop 接缝无爆音，多轮之后不漂。
   - **测试**：`DrumTrackRendererTest.oddBpmLoopExactAndSeamless`（Task 8）和 `DrumSequencerTest.noDriftAfter1000Bars`（Task 2）。
4. **加鼓轨被上限挡住**（轨数满、loop 超过每轨秒数、歌的字节不够）：拒绝并提示原因，录音台回到空闲，不写任何文件，不占名额。
   - **测试**：`DrumTrackServiceTest.limitsRejectNothingWritten`（Task 9）。
5. **渲染期间歌变了**（音轨被删、清空、改了设置、录音台被拆）：结果作废或重新校验，不会把鼓轨塞进一首已经不一样的歌里，也不会让录音台卡在 `UPLOADING`。
   - **测试**：`DrumTrackServiceTest.renderResultDiscardedIfSongChanged`、`deskBrokenDuringRender`（Task 9）。

---

所有 Java 路径都相对于 `common/src/main/java/dev/riffcraft/`，测试相对于 `common/src/test/java/dev/riffcraft/`。单测命令：`./run-mac.sh :common:test --tests '<全名>'`；生成器测试：`python3 -m unittest discover tools`。

### Task 1: 鼓声合成

**Files:**
- Create `jam/drum/DrumVoice.java`（`enum DrumVoice { KICK, SNARE, CLOSED_HAT, OPEN_HAT, CLAP, TOM, RIM, CRASH }`）、`jam/drum/DrumSynth.java`、`jam/drum/DrumKit.java`。
- Test `jam/drum/DrumSynthTest.java`、`jam/drum/BandEnergy.java`（测试工具：加汉宁窗的朴素 DFT，取前 4096 采样）。

**Interfaces:**
- Consumes：无。
- Produces：
  - `static float[] DrumSynth.synth(DrumVoice v)`：按构建者决定 2 的表合成，峰值 0.5，每次调用返回新数组。
  - `static float[] DrumKit.oneShot(DrumVoice v)`：类加载时算好、之后只读的共享数组（调用方不能写）。
  - `static final int DrumKit.MAX_TAIL_SAMPLES = 96_000`（最长的吊镲 2 秒）。
  - 测试工具 `static double BandEnergy.fraction(float[] x, double loHz, double hiHz)`、`static double rms(float[] x, int from, int to)`。

- [ ] **Step 1: 写失败的测试**
  - `deterministic`：每种鼓 `synth` 两次逐样本相等，并等于 `oneShot`。
  - `finitePeakHalfNoClip`：没有 NaN / 无穷；峰值 0.5 ± 1e-6；长度等于表里的长度。
  - `attackWithin1ms`：每种鼓 `|x| > 0.05` 的第一个采样下标 ≤ 48（鼓轨 ±48 的前提）。
  - `kickIsLow`：20–150 Hz 占比 > 0.6。
  - `snareHasBodyAndSnap`：150–400 Hz > 0.1，且 2–10 kHz > 0.25。
  - `closedHatShortAndBright`：5–20 kHz > 0.6；100 ms 以后的 RMS < 前 10 ms 的 0.05。
  - `openHatRings`：5–20 kHz > 0.6；200–250 ms 的 RMS > 前 10 ms 的 0.1。
  - `clapHasThreeBursts`：0.7–3 kHz > 0.4；前 25 ms 的 1 ms RMS 包络在 0、10、20 ms（各 ±2 ms）有三个局部最大。
  - `tomIsMid`：60–250 Hz > 0.6。
  - `rimIsShort`：99 % 的能量在前 60 ms；300–2500 Hz > 0.5。
  - `crashSustains`：4–20 kHz > 0.5；1.0–1.1 s 的 RMS > 前 50 ms 的 0.05。
- [ ] **Step 2: 运行，确认失败**（类不存在）。
- [ ] **Step 3: 实现。** 全部用 `double` 算，最后转 `float`；滤波器都是逐样本的一阶 / 二阶差分方程，状态从 0 开始。
- [ ] **Step 4: 运行 `DrumSynthTest`，全部通过。**
- [ ] **Step 5: 提交** `"J4 task 1: deterministic synthesized drum voices"`。

### Task 2: 节奏型、预设与音序器

**Files:**
- Create `jam/drum/DrumPattern.java`、`jam/drum/DrumPresets.java`、`jam/drum/DrumSequencer.java`。
- Test `jam/drum/DrumPresetsTest.java`、`jam/drum/DrumSequencerTest.java`。

**Interfaces:**
- Consumes：Task 1 的 `DrumKit.oneShot`、`MAX_TAIL_SAMPLES`。
- Produces：
  - `record DrumPattern(String id, int swing, int unit, byte[][] velocity)`：`velocity[voice.ordinal()][step]`，8 × 16，0–127；构造时校验 `swing` 50–75、`unit` 1 或 2，并做防御性拷贝。
  - `static DrumPattern DrumPresets.parse(String id, int swing, int unit, String... rows)`：每行 `"<字母> <16 个字符>"`，字母为 `K S C O P T R Y`，字符为 `X x o .`；格式不对抛 `IllegalArgumentException`。
  - `DrumPresets.ALL : List<DrumPattern>`（构建者决定 5 的 8 个，顺序即界面里的顺序）、`static DrumPattern byId(String id)`（未知返回 null）、`static DrumPattern next(String id, int dir)`（循环）。
  - `static long DrumSequencer.stepStart(DrumPattern p, int bpm, long n)`：构建者决定 4 的公式。
  - `static long DrumSequencer.barSamplesFloor(int bpm, long bars)` = `floor(bars × 16 × 720000 / bpm)`，与 `Song.loopSamples()` 相等。
  - `static void DrumSequencer.render(DrumPattern p, int bpm, float volume, long fromSample, float[] out, int frames)`：覆盖写 `out[0..frames)`；`fromSample` 是相对开始时刻的绝对采样位置，可以为负（开始前为静音）；包含所有在 `fromSample − MAX_TAIL_SAMPLES` 之后开始的击打的余音；按构建者决定 3 掐开镲；最后 `tanh(和 × volume)`。不分配内存。
  - `static int DrumSequencer.stepAt(DrumPattern p, int bpm, long sample)`（0–15，开始前为 −1）、`static long DrumSequencer.sinceHit(DrumPattern p, int bpm, DrumVoice v, long sample)`（距该鼓上一次击打的采样数，从没打过为 `Long.MAX_VALUE`）：BER 用。

- [ ] **Step 1: 写失败的测试**
  - `DrumPresetsTest`：
    - `eightPresetsWithExactGrids`：逐个比较 8 个预设的每一行和构建者决定 5 的文字完全相同（测试里再写一遍格子字符串，用 `parse` 的反函数 `toRows` 比较），以及 `swing`、`unit`。
    - `parseRejectsBadRows`：15 个字符、未知字母、未知字符都抛异常。
    - `idsFitRecorderName`：`"drums:" + id` 都 ≤ 16 字符。
  - `DrumSequencerTest`：
    - `stepStartExact`：120 BPM 第 4 步 = 24000；70 BPM 第 16 步 = 164571（向下取整）。
    - `swingSixteenths`：`funk16`、120 BPM 时第 1 步 = 6000 + `floor(4 × 6000 / 50)` = 6480；第 2 步不动。
    - `swingEighths`：`shuffle`、120 BPM 时第 2 步 = 12000 + `floor(17 × 2 × 720000 / 6000)` = 16080；第 1、3 步不动。
    - `barMatchesSongLoop`：对 40–240 的每个 BPM 和 1、7、32 小节，`barSamplesFloor == new Song(...).loopSamples()`。
    - `blockSplitInvariant`：`rock8` 渲染 10 秒，一次渲完和按随机块大小（1–4096）分块渲完逐样本相同（`==`，不是近似）。
    - `deterministicAcrossRuns`：两次渲染的 SHA-256 相同。
    - `lateStartIncludesTails`：`metal2x` 从第 2 小节第 1 步之后 100 ms 开始渲，结果等于从 0 开始渲的对应片段（吊镲余音在）。
    - `beforeStartIsSilent`：`fromSample = −4800` 的前 4800 个采样全 0。
    - `openHatChokedByClosedHat`：一个"第 0 步开镲、第 2 步闭镲"的测试节奏型，在第 2 步开始 240 采样之后，结果等于只有闭镲的节奏型。
    - `neverClips`：8 个预设 × 音量 1.0 × BPM 240，`|x| < 1`，没有 NaN。
    - `noDriftAfter1000Bars`：第 16000 步的开始采样 = `floor(16000 × 720000 / bpm)`，和第 0 步之间没有累计误差（对 40–240 每个 BPM）。
    - `stepAtAndSinceHit`：120 BPM、采样 6100 时 `stepAt == 1`；`four_floor` 底鼓在采样 24100 时 `sinceHit == 100`。
    - `renderNoAllocation`：沿用 J2 音频线程不分配的测试写法。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。** `render` 先用 `floor((fromSample − MAX_TAIL) × bpm / 720000) − 1`（不小于 0）找起始步，逐步往后直到步开始 ≥ `fromSample + frames`；每步按 `n mod 16` 查格子。
- [ ] **Step 4: 运行两个测试类，全部通过。**
- [ ] **Step 5: 提交** `"J4 task 2: drum patterns, eight presets and pure sequencer"`。

### Task 3: 鼓机模型、贴图与部件

**Files:**
- Create `tools/gen_drum.py`，由 `gen_gear.main()` 调用（和 `gen_desk`、`gen_turntable` 同一个路数）。
- Modify `tools/preview_sets.py`（登记 `drum_machine` 套）、`tools/test_gen_gear.py`。

**Interfaces:**
- Consumes：J3 Task 4 的 `write_part`、`preview_sets.SETS`、`Gr.box(..., emissive=True)`。
- Produces：
  - 方块模型 `block/drum_machine`（单格：小架子 + 机身 + 灭的步进灯、灭的打击垫、LCD 暗窗），blockstate 为 multipart：`facing` 四条基础模型，`playing=true → part/drum_play_on`、`playing=false → part/drum_play_off`。
  - 部件：`part/drum_step_led_on`（单颗步进灯，发光）、`part/drum_pad_flash`（单个打击垫的亮罩，发光）。
  - `assets/riffcraft/riffcraft_parts/drum_machine.json`：`steps[16][3]`（每颗步进灯的位置）、`pads[8][3]`（顺序同 `DrumVoice`）、`lcd{origin[3], width, height}`（LCD 平面，BER 在上面写字）。
  - 面板贴图 `panels/drum_machine.txt` 和 `textures/gui/drum_machine_panel.png`（界面用，Task 7 消费），旋钮 0 = BPM、1 = 音量。
  - `preview_sets.SETS["drum_machine"]`：停止、播放中（第 5 步灯亮、底鼓和闭镲垫亮、PLAY 灯亮）两个场景。

- [ ] **Step 1: 写失败的测试**（`tools/test_gen_gear.py`）
  - `test_drum_model_in_block`：所有元素在 0–16 内，2:1 半像素格子（坐标是 0.5 的倍数），贴图 32×32 规则同 `test_half_pixel_density`。
  - `test_drum_scale_from_header`（§18）：`gen_drum.MM_PER_UNIT` 存在；机身宽度 = 文件头里的规格毫米数 ÷ `MM_PER_UNIT`（±0.5），且 ≤ 16 单位；步进键宽 ≥ 1 单位；整个模型（架子 + 机身）高 ≤ 16。
  - `test_drum_parts_json`：16 个步进灯沿一条直线等距，8 个垫子，LCD 有宽高。
  - `test_drum_multipart_play_lamp`：两条 `when`，`drum_play_on` 和 `drum_step_led_on` 带 `neoforge_data`。
  - `test_drum_panel_knobs`：面板文件有 2 个旋钮、参数 0 和 1。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 写 `gen_drum.py`。** 文件头写清楚尺寸出处（只用公开规格文字，不下载、不描摹图片）；致敬名 `DRUMWELL DR-16`，不用真实品牌、型号或 logo；按 `guitar-model-lessons.md` 的半像素规则，步进键和垫子的颜色分段学经典步进鼓机"几组一个颜色"的做法，同色相邻部件拉开明度。运行 `python3 tools/gen_gear.py`。
- [ ] **Step 4: 运行 `python3 -m unittest discover tools`，全部通过。**
- [ ] **Step 5: 用户审美关卡（停）。** 运行 `python3 tools/preview_sets.py drum_machine --out docs/preview`，得到 `docs/preview/j4_drum_machine_*.png`（正面、斜上、暗处、和玩家对照，外加一张和 J3 录音台、效果器并排的比例对照）。控制者把图连同 `MM_PER_UNIT` 和真实尺寸发给用户，**等用户明确认可外观**后再提交；要改就改 `gen_drum.py` 的数据，重跑 Step 3–5。
- [ ] **Step 6: 提交**（含预览图） `"J4 task 3: DRUMWELL DR-16 model, panel and parts"`。

### Task 4: 鼓机方块、方块实体与操作包

**Files:**
- Create `block/DrumMachineBlock.java`（`HorizontalDirectionalBlock`；`FACING`、`POWERED`、`PLAYING`；单格，`EntityBlock`）、`block/DrumMachineBlockEntity.java`、`jam/drum/DrumMachineState.java`、`jam/drum/DrumPayloads.java`、`jam/drum/DrumServer.java`（处理操作包、红石）。
- Modify `ModRegistry`、`ModNetwork`（新包 id 不能重复）、两个加载器的注册、`tools/gen_data.py`（配方、`loot_self`）、`tools/gen_assets.py`（`block.riffcraft.drum_machine` = "鼓机" / "Drum Machine"，8 个预设名）。
- Test `jam/drum/DrumMachineStateTest.java`、`jam/drum/DrumServerTest.java`；更新 `PayloadRoundTripTest`。

**Interfaces:**
- Consumes：Task 2 的 `DrumPresets`、`DrumSequencer.barSamplesFloor`；J2 的 `SongService.nowMs()`、`COUNT_IN_LEAD_MS`、`playingSongs()`（找 16 格内在放的歌对齐）、`RateLimiter`。
- Produces：
  - `record DrumMachineState(String preset, int bpm, int volumePercent, boolean playing, long startedAtServerMs)`，`DEFAULT = ("rock8", 100, 80, false, -1)`：
    - `DrumMachineState play(long now, OptionalLong alignBarStartMs, int alignBpm)`：构建者决定 6 的开始规则；已在放则原样返回；
    - `stop()`、`withPreset(String)`、`withVolume(int)`（夹到 0–100 再取 5 的倍数）、`withBpm(int bpm, long now)`（夹到 40–240，在放时按构建者决定 6 重新锚定）；
    - `CompoundTag save()`、`static DrumMachineState load(CompoundTag)`（未知预设回到 `rock8`，数值夹到范围内）。
  - `DrumMachineBlockEntity.state()`、`setState(DrumMachineState)`（`setChanged` + `sendBlockUpdated`，并在 `playing` 变化时改方块状态 `PLAYING`）。
  - `record DrumCommand(BlockPos pos, DrumCommand.Op op, int value, String preset) implements CustomPacketPayload`，`preset` ≤ 32 字符。
  - `static String DrumServer.command(DrumMachineState current, DrumCommand c, double distance, long now, OptionalLong align, int alignBpm, Consumer<DrumMachineState> apply)`：null = 成功，否则返回错误键 `riffcraft.drum.error.{too_far,unknown_preset,rate_limited}`。
  - `static DrumMachineState DrumServer.redstone(DrumMachineState s, boolean was, boolean now, long nowMs, OptionalLong align, int alignBpm)`。
  - `static OptionalLong DrumServer.alignBar(List<PlayingSong> songs, String dim, BlockPos pos, int bpm, long now)`：16 格内、BPM 相同、在放的歌中最近的那个的下一个小节线（≥ `now + 400`）。

- [ ] **Step 1: 写失败的测试**
  - `DrumMachineStateTest`：
    - `playStartsAfterLead`：`startedAt == now + 400`。
    - `playAlignsToNextBarOfSameBpmSong`：歌在 `t0` 开始、120 BPM（每小节 2000 ms），`now = t0 + 4700` → `startedAt == t0 + 6000`；`now = t0 + 5700` → `t0 + 8000`（400 ms 提前量不够就再等一小节）。
    - `bpmChangeKeepsBarPhase`（Review Focus 1）：120 BPM 在放、当前在小节的 25 % 处，改成 60 BPM 后同一时刻仍在 25 % 处，`stepAt` 相同。
    - `presetAndVolumeDoNotRestart`。
    - `clampsAndRoundsVolume`：103 → 100，42 → 40。
    - `loadSanitises`：未知预设、BPM 999、负音量都被修正。
  - `DrumServerTest`：
    - `anyoneCanUse`：没有任何权限检查（不需要 `Actor`）。
    - `tooFarRejected`：距离 8.1 格拒绝。
    - `unknownPresetRejected`。
    - `redstoneRisingPlaysFallingStops`：上升沿开始、再上升沿不重新开始、下降沿停止。
  - `PayloadRoundTripTest`：`DrumCommand` 往返；`preset` 超过 32 字符时解码抛 `DecoderException`。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。** 方块：右键打开界面（客户端 `ClientAccess.openDrumMachine(BlockPos)`，界面在 Task 7，本任务先放一个空的占位界面类）；红石在 `neighborChanged` 里检测边沿，和 `RecordingDeskBlock.redstoneLatch` 同一写法；`onRemove` 时没有要清理的东西（服务器不为鼓机持续运转）。
- [ ] **Step 4: 运行测试，全部通过。** `:neoforge:runServer`、`:fabric:runServer` 启动到 Done，没有 missing model / recipe 错误。
- [ ] **Step 5: 提交** `"J4 task 4: drum machine block, state and command packet"`。

### Task 5: 客户端现场合成（共享时钟）

**Files:**
- Create `jam/drum/DrumMachineSource.java`（`RemoteMix.MixSource`）、`jam/drum/DrumMachines.java`（客户端：已加载鼓机的登记、选热、挂到 `RemoteMix.global()`）。
- Modify `DrumMachineBlockEntity`（客户端 `onLoad` / `setRemoved` / 收到同步时通知 `DrumMachines.CLIENT`）、`platform/ClientHooks.onClientTick`（每 tick `DrumMachines.CLIENT.tick(playerPos)`）。
- Test `jam/drum/DrumMachineSourceTest.java`、`jam/drum/DrumMachinesTest.java`（沿用 J2 `SongPlaybackTest` 的假 bus 和假 sync）。

**Interfaces:**
- Consumes：Task 2 的 `DrumSequencer.render`；Task 4 的 `DrumMachineState`；J2 的 `RemoteMix.Bus`、`TransportClock`、`ClockSync`。
- Produces：
  - `DrumMachineSource(BlockPos pos, ClockSync sync, RemoteMix.Bus bus)`，`void setState(DrumMachineState s)`（游戏线程写一个不可变快照到 `volatile` 字段），`projection() == true`，`position()` = 方块中心。
  - `read(float[] block, int frames)`：`sync` 未同步或没在放时返回 false；否则 `raw = clock.nextAudioSample(frames)`（`TransportClock.setSong(startedAtServerMs, barSamplesFloor(bpm, 1))`；只用它返回的不取模的绝对位置，不自己取模，所以 BPM 不能整除时也不会漂），然后 `DrumSequencer.render(pattern, bpm, volume/100f, raw, block, frames)`。状态变化（停、换 BPM）时用 J2 `SongPlayback.RAMP_SAMPLES`（240）淡出旧声音，不爆音。
  - `DrumMachines`：`static final DrumMachines CLIENT`、`void loaded(BlockPos, DrumMachineState)`、`void unloaded(BlockPos)`、`void tick(Vec3 player)`、`Set<BlockPos> hot()`；热的上限 4、范围 48 格、回差 4 格（构建者决定 8）。

- [ ] **Step 1: 写失败的测试**
  - `DrumMachineSourceTest`：
    - `twoClientsSampleAligned`：两个假客户端的本机时钟差 137 ms、块大小分别 480 和 441，同一服务器时刻对应的输出逐样本相同（`==`）（Review Focus 1）。
    - `lateJoinerAligned`：第二个客户端晚 3.3 秒才挂上，之后的输出和第一个逐样本相同（Review Focus 2）。
    - `bpmChangeNoClick`：在放时改 BPM，切换点前后相邻采样差 < 0.2。
    - `notSyncedIsSilent`、`stoppedIsSilent`。
    - `readNoAllocation`。
  - `DrumMachinesTest`：
    - `nearestFourAreHot`：6 台在 5–40 格，热的是最近 4 台；50 格外的不热。
    - `hysteresis4Blocks`：第 5 台比第 4 台近 3 格时不换，近 5 格时换。
    - `unloadRemovesSourceFromBus`。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行测试，全部通过。** 在 `runClient` 里放一台鼓机、开始播放，走远声音变小、左右声像正确；开两个客户端，站在一起听两台机器的声音一致（录屏或各导一段声音对比起点）。
- [ ] **Step 5: 提交** `"J4 task 5: client-side drum synthesis on the shared bus clock"`。

### Task 6: 鼓机状态显示（BER）

**Files:**
- Create `client/render/DrumMachineRenderer.java`、`client/render/DrumVisuals.java`（纯逻辑）。
- Modify `platform/ClientHooks.registerRenderers`。
- Test `client/render/DrumVisualsTest.java`。

**Interfaces:**
- Consumes：Task 2 的 `stepAt` / `sinceHit`；Task 3 的部件名和 `riffcraft_parts/drum_machine.json`；Task 4 的方块实体状态；J3 的 `PartModels`、`PartLayout`；J2 的 `DeskClient.nowMs()`。
- Produces：
  - `record DrumVisuals(int litStep, float[] padGlow, String lcdTop, String lcdBottom)`，`static DrumVisuals of(DrumMachineState s, DrumPattern p, long serverNowMs)`：
    - `litStep` = 在放时 `stepAt(p, bpm, (serverNow − startedAt) × 48)`，停止或开始前为 −1；
    - `padGlow[voice]` = 上一次击打后 120 ms 内从 1 线性降到 0；
    - `lcdTop` = `"BPM " + bpm`（三位右对齐），`lcdBottom` = 预设的本地化名字（超过 LCD 宽度时截断，不滚动）。
- **BER**：在 `litStep` 那颗灯的位置画 `drum_step_led_on`；`padGlow > 0` 的垫子画 `drum_pad_flash`（`FULL_BRIGHT`，颜色乘 `padGlow`）；LCD 两行字用 `Font.drawInBatch`，`DisplayMode.POLYGON_OFFSET`，`FULL_BRIGHT`，绿色字，缩放到 LCD 平面里。PLAY 灯由方块状态负责。

- [ ] **Step 1: 写失败的测试**
  - `litStepFollowsServerClock`：120 BPM、开始后 760 ms 为第 6 步（每步 125 ms）。
  - `swingShiftsLitStep`：`shuffle`、120 BPM，第 2 步的灯在 335 ms 才亮（16080 采样）。
  - `padGlowDecays`：底鼓击打后 0 ms 为 1、60 ms 为 0.5、120 ms 及以后为 0。
  - `stoppedShowsNothing`：`litStep == −1`，全部垫子 0，LCD 仍显示 BPM 和预设。
  - `sameServerTimeSameVisuals`：两组不同本机时间、相同服务器时间结果相同。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行测试，全部通过。**
- [ ] **Step 5: 用户审美关卡（停）。** 夜晚在 `runClient` 里放一台播放 `funk16` 的鼓机，F2 截两张（近看面板、站在 3 格外），存到 `docs/preview/j4_drum_machine_ingame_*.png`。控制者把图发给用户，等用户认可后再提交。
- [ ] **Step 6: 提交**（含截图） `"J4 task 6: drum machine step LEDs, pad flashes and LCD"`。

### Task 7: 鼓机界面

**Files:**
- Create `client/screen/DrumMachineScreen.java`、`client/screen/DrumMachineLayout.java`（替换 Task 4 的占位）。
- Modify `test/ScreenShots.java`（`plan()` 加 `drum-stopped`、`drum-playing`）、`tools/gen_assets.py`（界面文字）。
- Test `client/screen/DrumMachineLayoutTest.java`。

**Interfaces:**
- Consumes：Task 3 的面板贴图和 `panels/drum_machine.txt`；Task 4 的 `DrumCommand`；Task 6 的 `DrumVisuals`；J2 的 `PanelLayout`、`PanelKey`、`PanelKnob`。
- Produces：`DrumMachineLayout.of(int width, int height, int guiScale)`（`guiScale` 先经 `RecordingDeskLayout.effectiveScale` 夹），控件键 `preset_prev`、`preset_next`、`lcd`、`bpm_knob`、`bpm_digits`、`bpm_minus`、`bpm_plus`、`volume_knob`、`play`、`steps`（16 颗灯的一排，只显示）、`done`。
- **界面内容**（§18：和 J3 录音台新界面同一套紧凑像素风格，控件尺寸沿用 J3 Task 13 的构建者取值——键 12×12、数码管字高 7 GUI 像素）：
  - 只放鼓机自己的设置，不放任何录音台、K 菜单的功能。
  - 和方块同一块面板：`DRUMWELL DR-16` 铭牌、LCD 显示预设名和 BPM、三位数码管 BPM（旋钮拖动 + ± 键，按住 Shift 一次 10）、音量旋钮（0–100 %，5 % 一格）、START/STOP 键带 PLAY 灯、16 颗步进灯随节拍跑（用 `DrumVisuals`），8 个打击垫随击打闪。
  - 每次操作立刻发 `DrumCommand`；旋钮拖动时只在松手时发 BPM（避免每帧发包），数码管拖动中先显示本地值。
  - 所有控件在 GUI 缩放 1–4（按 J3 的 `RecordingDeskLayout.effectiveScale` 夹）× 窗口 640×360、854×480、1280×720、1920×1080 下不重叠，并且都在面板外框之内。

- [ ] **Step 1: 写失败的测试**
  - `DrumMachineLayoutTest.allControlsFitAtEveryScale`：上面四种窗口 × 缩放 1–4。
  - `DrumMachineLayoutTest.stepsAreSixteenEvenlySpaced`。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行测试，全部通过；跑 `tools/ui_shots_run.sh /tmp/ui-j4`，`docs/preview/` 多出 4 张 `ui-drum-*.png`。**
- [ ] **Step 5: 用户界面关卡（停）。** 控制者把 4 张截图发给用户，**等用户明确认可**后再提交；要改就改布局或面板贴图，重跑 Step 3–5。
- [ ] **Step 6: 提交**（含截图） `"J4 task 7: drum machine panel screen"`。

### Task 8: 鼓轨渲染与编码

**Files:**
- Create `jam/drum/DrumTrackRenderer.java`、`jam/drum/DrumTracks.java`。
- Test `jam/drum/DrumTrackRendererTest.java`。

**Interfaces:**
- Consumes：Task 2 的 `DrumSequencer.render`、`barSamplesFloor`；J2 的 `OpusCodec`、`OpusTrackFile`（v2，`preSkip`）、`Timeline`、`TimelineFrame`、`TrackRecorder.BITRATE`、`ChunkAssembler.sha256Hex`、`SongPlaybacks.decode`（测试里用客户端同一条解码路径）。
- Produces：
  - `record DrumTrackRenderer.Rendered(byte[] opus, byte[] timeline, int samples, String sha256)`：`sha256` 按 `opus ++ timeline` 计算，和上传的音轨同一规则。
  - `static Rendered DrumTrackRenderer.render(DrumPattern p, int bpm, int bars, float volume)`：构建者决定 9 的渲染范围和编码参数；`samples = barSamplesFloor(bpm, bars)`。
  - `DrumTracks`：`PREFIX = "drums:"`、`static boolean isDrum(TrackMeta m)`、`static String recorderName(String presetId)`、`static UUID recorderUuid(String presetId)`、`static String presetOf(TrackMeta m)`（不是鼓轨返回 null）、`static TimelineFrame silentFrame()`。

- [ ] **Step 1: 写失败的测试**
  - `kickOnsetAtSampleZero`：只有"第 1 步底鼓"的测试节奏型、120 BPM、1 小节，编码再经 `SongPlaybacks.decode` 解码（跳过 `preSkip`）后，第一个 `|x| > 0.1 × 峰值` 的采样下标在 0 ± 48。
  - `rock8AlignedByCrossCorrelation`：`rock8`、97 BPM、2 小节，解码结果和 `DrumSequencer.render` 的原始 PCM 做互相关，峰值滞后在 −48…48。
  - `oddBpmLoopExactAndSeamless`（Review Focus 3）：70 BPM、3 小节，`samples == Song.loopSamples()`；解码后最后 48 个采样和最前 48 个采样接起来的差分最大值 < 首尾以外任意位置差分最大值的 2 倍（没有接缝爆音）。
  - `deterministic`：同样的输入渲两次，`sha256` 相同。
  - `fileDecodesAndFitsLimits`：`OpusTrackFile.decode` 通过，`frames × 960 ≤ samples + preSkip + 960`；`Timeline.decode` 得到 1 帧。
  - `namesAndUuid`：`recorderName("four_floor") == "drums:four_floor"`；`isDrum` 对玩家录的音轨为 false；同一预设的 `recorderUuid` 相同、不同预设不同。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。** 渲染和编码一次性做完，不碰任何世界或网络状态，方便在工作线程里跑。
- [ ] **Step 4: 运行 `DrumTrackRendererTest`，全部通过；记下 60 秒鼓轨的渲染 + 编码耗时（写进提交说明，供 Task 9 决定超时）。**
- [ ] **Step 5: 提交** `"J4 task 8: render and Opus-encode a grid-exact drum track"`。

### Task 9: 录音台"加入鼓轨"

**Files:**
- Create `jam/drum/DrumTrackService.java`（服务器：找鼓机、检查、工作线程、回到服务器线程存盘）。
- Modify：
  - `SongPayloads.Op`：末尾加 `ADD_DRUMS`。
  - `SongPermissions`：成员可以 `ADD_DRUMS`；`VOLUME`、`DELETE_TRACK` 对鼓轨成员也可以（构建者决定 9）。
  - `SongService`：`command` 里处理 `ADD_DRUMS`（交给 `DrumTrackService`）；把 `finish` 里"建 `TrackMeta`、写文件、广播、发 `TRACK_RECORDED`"那段抽成 `String commitTrack(Desk d, TrackMeta meta, byte[] opus, byte[] timeline)`，上传和鼓轨共用；`shutdown` 时停掉工作线程，正在渲染的作废。
  - `SongPlayback`：`DrumTracks.isDrum(meta)` 的音轨不出投影（`projections()` 跳过），声音位置仍按偏移算。
  - `client/screen/DeskControls.java`（`boolean drums(boolean drumNearby)`）、`RecordingDeskLayout`（J3 Task 13 的"新建音轨"菜单：`ADD_MENU` 变成 `List.of("add_rec", "add_drums")`，不加独立的键，§18）、`RecordingDeskScreen`（菜单里的"加入鼓轨"一项只在 `DrumMachines.CLIENT` 里有一台离录音台主格 16 格内时显示，不可按时变灰并悬停提示原因；音轨行的名字显示"鼓机 · <预设名>"，头像位置画一个鼓机小图标代替皮肤脸）。
  - `test/ScreenShots.java`：`plan()` 加 `desk-add-drums`（"新建音轨"菜单展开、附近有鼓机），GUI 缩放 2 和 3 各一张。
  - `gen_assets.py`：`gui.riffcraft.desk.add_drums`、`riffcraft.drum.track_name`、`riffcraft.drum.error.{none_nearby,busy,limit,io}`。
- Test `jam/drum/DrumTrackServiceTest.java`；更新 `SongPermissionsTest`、`DeskControlsTest`、`RecordingDeskLayoutTest`、`SongPlaybackTest`、`PayloadRoundTripTest`（`Op` 新值）。

**Interfaces:**
- Consumes：Task 8 的 `DrumTrackRenderer.render`、`DrumTracks`；Task 4 的方块实体状态；J2 / J3 的 `SongService`、`DeskKey`、`Actor`、`SongLimits`、`LampSink`（`UPLOADING` 时琥珀灯闪，J3 Task 6）。
- Produces：
  - `DrumTrackService(SongService songs, Function<DeskKey, Optional<DrumFound>> findDrum, Executor worker, Executor serverThread)`；`record DrumFound(BlockPos pos, DrumMachineState state)`。
  - `String DrumTrackService.request(Actor a, DeskKey key, long now)`：null = 已开始渲染；否则错误键。检查顺序见构建者决定 9。
  - `void DrumTrackService.onRendered(DeskKey key, UUID songId, int trackCountAtStart, Rendered r, TrackMeta meta)`：服务器线程里再查 `songId` 相同、录音台还在、`phase == UPLOADING` 且 `recorder` 是发起人、上限仍满足，然后 `commitTrack`；否则丢弃并把录音台放回 `IDLE`。
  - 渲染超时 10 秒（Task 8 量出的耗时远小于这个值时保持 10 秒）：超时作废、回到 `IDLE`、提示 `io`。

- [ ] **Step 1: 写失败的测试**（工作线程和服务器线程都用同步的假 `Executor`，可以控制先后）
  - `memberAndLeaderCanAddDrums`、`outsiderDenied`。
  - `noDrumNearbyRejected`：17 格外的鼓机不算。
  - `picksNearestDrum`：两台分别在 5 格和 9 格，用 5 格那台的预设和音量。
  - `busyDuringRecordingRejected`。
  - `limitsRejectNothingWritten`（Review Focus 4）：轨数满、loop 61 秒（默认每轨 60 秒）、歌的字节不够，三种都返回 `limit`、`phase == IDLE`、歌目录里没有新文件。
  - `addsNormalTrack`：成功后歌多一条音轨，`recorderName == "drums:rock8"`、皮肤为空、`offset` = 鼓机中心相对录音台、`samples == loopSamples`；`TRACK_RECORDED` 触发一次；`LampSink` 依次收到 `UPLOADING`、`OFF`。
  - `firstTrackLocksSettings`：空歌加鼓轨后设置被锁（和录第一条音轨一样）。
  - `renderResultDiscardedIfSongChanged`（Review Focus 5）：渲染途中清空了歌 / 删了一条轨 / 换了歌，结果丢弃，`phase == IDLE`，没有新文件。
  - `deskBrokenDuringRender`：渲染途中录音台被拆，结果丢弃，孤立目录里的歌没有被改。
  - `shutdownCancelsRender`。
  - `memberCanDeleteDrumTrackButNotOthersTrack`（`SongPermissionsTest`）。
  - `drumTrackHasNoProjection`（`SongPlaybackTest`）：`projections()` 不含鼓轨，`updateSoundPositions` 仍给鼓轨声源设位置。
  - `drumsButtonRules`（`DeskControlsTest`）：外人 false；成员在有鼓机、空闲时 true；没鼓机、在录时 false。
  - `RecordingDeskLayoutTest`：`addMenuHasRecAndDrums`（`ADD_MENU == [add_rec, add_drums]`，展开后两项在 J3 的四种窗口 × 缩放 1–4 下不重叠、在面板内）；J3 的 `mainViewHasNoForeignControls` 照常通过，`MAIN` 里没有 `drums` / `add_drums`，`DeskDrawer.ITEMS` 仍恰好是那五项（`drawerHoldsExactlyMovedFunctions` 照常通过）。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。** 工作线程用一个守护线程的单线程 `ExecutorService`（名字 `RiffCraft-DrumRender`），在 `SongService.start` 里建、`shutdown` 里关。
- [ ] **Step 4: 运行测试，全部通过；J2 的 `SongServiceTest`、J3 的全部测试照常通过。** 在 `runClient` 里：放鼓机和录音台、在"新建音轨"菜单里选"加入鼓轨"，琥珀灯闪一下后出现"鼓机 · 摇滚八分"一轨，没有投影，声音从鼓机那边来；再录一轨吉他，跟鼓轨对拍；刻唱片、放进唱机、导出 WAV、导出 `.riffsong` 再导入，鼓轨都在。
- [ ] **Step 5: 用户界面关卡（停）。** 跑 `tools/ui_shots_run.sh /tmp/ui-j4-desk`，`docs/preview/` 多出 2 张 `ui-desk-add-drums-*.png`。控制者把截图发给用户，**等用户明确认可**后再提交。
- [ ] **Step 6: 提交**（含截图） `"J4 task 9: add a drum track from the desk's new-track menu"`。

### Task 10: API、文档、语言与配方

**Files:**
- Modify：
  - `api/RiffCraftApi.java`：`List<DrumPresetInfo> drumPresets()`（只读：`id`、语言键、`swing`、`unit`、`String[] rows`）；`api/DrumPresetInfo.java`（record）。
  - `api/event/TrackRecordedEvent.java` 的注释：鼓轨也会触发，录音者 UUID 是合成的，可用新加的 `boolean isDrumTrack()` 判断。
  - `docs/EXTENDING.md`：§0 速查加鼓机；新增"鼓机"小节（状态字段、同步方式、预设格子写法、为什么输出是确定的）；"留待以后"写第三方预设注册、每步可编辑的音序器、多小节节奏型。
  - `docs/ARCHITECTURE-AND-PORTING.md`：鼓机只用原版方块实体同步，26.3 移植时注意 `getUpdatePacket` 的改名。
  - `README.md` / `README.en.md`：鼓机段落（预设列表、红石、加入鼓轨）。
  - `tools/gen_assets.py`：检查本计划所有语言键都有中英两份（`tools/test_lang.py` 覆盖）；`tools/gen_data.py`：配方 `drum_machine`（构建者决定 1）。
  - `CREDITS.md`：写明鼓声全部代码合成，没有采样；鼓机外形尺寸的规格文字出处。
- Test 更新 `jam/song/ApiEventsTest`（`drumTrackFiresTrackRecordedWithFlag`）、新增 `api/DrumPresetsApiTest`（`listsEightPresetsReadOnly`：返回的列表和数组改了不影响内部）；`tools/test_gen_data.py`（`test_drum_recipe`）。

**Interfaces:**
- Consumes：Task 2 的 `DrumPresets.ALL`；Task 8 的 `DrumTracks.isDrum`。
- Produces：`record DrumPresetInfo(String id, String nameKey, int swing, int unit, List<String> rows)`。

- [ ] **Step 1: 写失败的测试。**
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现，写文档，运行 `python3 tools/gen_assets.py && python3 tools/gen_data.py`。**
- [ ] **Step 4: 运行 `./run-mac.sh :common:test` 和 `python3 -m unittest discover tools`，全部通过。**
- [ ] **Step 5: 提交** `"J4 task 10: drum machine API, docs, lang and recipe"`。

### Task 11: 测试清单与构建

**Files:**
- Modify `docs/test-checklist-2026-11-28.md`（新增 J4 段），新建 `docs/superpowers/notes/jam-j4-deferred.md`（实施中的决定和留待以后的事，沿用 J2 的写法）。

- [ ] **Step 1: 写 J4 测试清单。** NeoForge 和 Fabric 各勾一次，单机加两个客户端能做：
  - 8 个预设逐个听一遍，节奏型和名字对得上；shuffle、one drop 有摇摆感。
  - BPM 40 和 240、音量 0 和 100；在放时改 BPM 不断拍。
  - 两个客户端站在一起，鼓声不"重影"（拍子一致）；一人走远，声音按距离变小、左右声像正确；中途进来的人接在同一拍上。
  - 红石：拉杆开 → 开始、关 → 停止。
  - 鼓机挨着在放的录音台（同 BPM）开始时，对齐到下一小节。
  - 夜里不开光影：PLAY 灯、跑动的步进灯、打击垫闪亮、LCD 字都看得清。
  - 比例和界面（§18）：鼓机摆在录音台、效果器旁边比例不跳；鼓机界面和录音台界面是同一套紧凑像素风格，GUI 缩放 1–4、窗口缩到 640×360 都不重叠、不出界；"加入鼓轨"只在录音台"新建音轨"菜单里，录音台界面没有任何鼓机设置。
  - 加入鼓轨：成员可以、外人看不到按钮或按了被拒；轨数满时提示；加完和吉他轨一起放、导出 WAV、刻唱片、`.riffsong` 导出再导入都有鼓轨；鼓轨没有投影，声音从鼓机原来的位置来（唱机里按朝向转过去）。
  - **Sodium + Iris**（各加载器对应版本，开一个光影包）：鼓机模型、发光灯、BER 的步进灯 / 垫子 / LCD 字都正常，不闪烁、不错位，日志没有 mixin 报错。
- [ ] **Step 2: 构建与检查。**
  - `./run-mac.sh clean build` 通过；`python3 -m unittest discover tools` 通过。
  - 两个 jar 按 CONTRIBUTING 的发版清单检查；jar 里没有任何音频文件（`unzip -l` 里不应有 `.wav` / `.ogg`）。
  - 两个加载器的专用服务器都能启动到 Done。
  - `tools/ui_shots_run.sh` 跑通，界面截图和 Task 7 认可的一致。
- [ ] **Step 3: 提交** `"J4 task 11: test checklist, deferred notes, build"`。
