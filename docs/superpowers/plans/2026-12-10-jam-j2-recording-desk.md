# 联机演奏 J2：录音台、投影乐手、同步播放 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 大家在一台录音台上一起录一首 loop 歌：每人录一轨，每轨留下一个和声音同步的投影乐手，所有人听到的节拍一致，歌跟世界一起保存。
**Architecture:**
- 服务器负责三件事：存歌（世界目录下的小文件）、跑每台录音台的录音状态机、记录"开始时刻"。服务器不为播放持续运转。
- 客户端负责：用类 NTP 的往返测量估计与服务器的时钟差，自己算当前 loop 位置；按需下载音轨，提前解码成 PCM；以投影位置为声源，接入 J1 的 `RemoteMix.addSource`。
- 投影是客户端渲染的假玩家：带录音者皮肤，重放 20 Hz 状态时间线。
- 全部代码写在 `common`。加载器层只做两件事：注册，以及挂一个世界渲染钩子。

**Tech Stack:** Java 21、Concentus（J1 已打包）、`dev.riffcraft.platform.Network`、`PanelLayout`、`tools/` Python 生成器、JUnit 5。
**Spec:** `docs/superpowers/specs/2026-11-29-multiplayer-jam-design.md` §5、§6、§7 里的"导出 WAV"、§8、§10、§11、§12、§14、§15。唱片、唱机、刻录机和 `.riffsong` 分享（§7 其余部分和 §13）放到 J3。

## Global Constraints
- 一台录音台 = 一首歌。BPM **40–240**，只做 4/4，长度 **1–32 小节**，预备拍 **1 小节**，节拍器可开关。有第一条音轨后，BPM、拍号、长度锁定；想改只能"清空全部"。
- 录音者必须在录音台 **16 格**内、手持吉他并在弹奏状态。同一时间只允许一人录。服务器状态机：空闲 → 预备拍 → 录音 → 上传 → 空闲。录音者断线、离开 16 格或停止弹奏，这一条作废。
- 上限（服务器设置）的默认值：每首 **8 轨**，每轨 **≤ 60 秒**，每台总音频 **≤ 4 MB**，孤立歌保留 **7 天**。
- 上传分块每块 **≤ 30 KB**。客户端进入录音台 **64 格**范围时，按需下载缺少的音轨，并按"歌 UUID + 音轨哈希"缓存。
- 时钟差误差目标 **< 5 ms**。走带位置用服务器单调时钟（毫秒），不用游戏刻。本机音频时钟漂移超过 **10 ms** 时平滑追上，不跳。
- 音频帧和 20 Hz 时间线都按"距本轨起点的采样位置"打时间戳，并用同一个延迟补偿往前移。
- 节拍器、已有音轨、其他玩家的声音走播放混音，不进 `AudioTap`，录不进去，也不传给别人。
- 权限：放置者是队长，队长可以加乐队成员（按 UUID 存）；OP 2 级视同队长。
  - 成员：录音、播放、停止、回到开头、静音 / 独奏、调自己音轨的音量、删自己的音轨。
  - 队长另外可以：改设置、删任何音轨、清空、管理成员、改歌名。
  - 其他人只能听和看。红石控制播放不受权限限制（有信号 = 播放）。
- 存储位置：`<世界>/data/riffcraft/songs/<歌UUID>/song.json` 加上 `<音轨ID>.opus`。方块实体只存歌 UUID。拆掉录音台时，歌移到 `orphaned/`。
- 声音输出：投影声音混进我们自己的引擎输出，按距离衰减加声像，再乘以"主音量 × 唱片机/音乐盒"滑块。实时玩家最多 8 路，加上当前所在歌的全部音轨。
- 投影：玩家模型加录音者皮肤（含纤细 / 标准手臂），不透明度约 **70%**，没有碰撞，不能被攻击；脚下一圈克制的淡光圈，不做全息科幻风。
- 外观：录音台参考多轨卡带录音机或调音台，形状照片测量，由 `tools/` 生成器出模型和贴图，不手画。2:1 半像素，带 LabPBR 法线 / 高光贴图，用致敬名。界面是实物面板（`PanelLayout`）。
- 所有新文字都要中英文。生存配方由 `tools/gen_data.py` 生成。
- 音频线程里**不分配内存、不加锁、不做 I/O**。解码在后台线程预先做好。
- 两个加载器跑同一份测试。只在功能分支上提交；推送按用户已批准的做法（`jam-j2` 分支）。

## 构建者决定（本计划定下，用户可改）
- **延迟补偿量**：用 K 菜单显示的**往返**延迟估计（`AudioEngine.latency()`），不是只用输出延迟。录音者听到的节拍晚了"输出延迟"，弹的声音进到 tap 又晚了"输入延迟"，两段加起来才是回放时要往前挪的量。spec 写的是"输出延迟估计"；改用往返，是为了兑现 spec 的反目标"踩准了回放却晚半拍"。
- **录音码率**：Opus **96 kbps**（实时演奏是 48 kbps）。按这个码率，一轨 60 秒约 720 KB，4 MB 能装 5 条满长轨；8 轨 × 30 秒的典型用法装得下。
- **皮肤**：录音时优先存皮肤 PNG 原始字节（从 `SkinManager` 的本地缓存文件读，只接受 64×64 或 64×32 且 ≤ 16 KB），同时记下手臂模型。读不到 PNG 就只存 GameProfile 的 textures 属性；两者都没有就用按 UUID 选的默认皮肤。
- **投影渲染**：每轨一个客户端专用的 `ProjectionPlayer extends RemotePlayer`，不加进世界，在世界渲染阶段用 `EntityRenderDispatcher` 画。这样抱琴姿势、背带、扫弦动画都复用真人玩家的渲染路径（§14）。
- **唱片放进录音台**：J3 再做。

## Review Focus
1. **录音者的网格对齐**：录音者踩在第 1 拍上的音，回放时应落在第 1 拍 ±5 ms，不能晚一个往返延迟。由 `RecorderAlignmentTest.compensatesRoundTrip` 测（合成节拍 + 已知延迟）。
2. **长时间播放后各客户端漂移**：两个客户端的本机音频时钟分别比服务器快 / 慢 100 ppm，放 10 分钟，位置差 < 10 ms，而且没有跳变。由 `TransportClockTest.twoDriftingClientsStayAligned` 测。
3. **上传中途断线或恶意分块**：乱序、重复、超总长、块数不符、超每块 30 KB、哈希不符、非录音者上传——都要拒绝，并且不留半个文件。由 `ChunkAssemblerTest` 和 `SongServiceTest.rejectsUploadFromNonRecorder` 测。
4. **录音中的作废条件**：录音者断线、离开 16 格、停止弹奏，状态机都要回到空闲，别人能接着录。由 `SongServiceTest.abandonsOn*` 三个测试覆盖。
5. **服务器重启后**：歌、音轨、成员都还在；在放的歌按"开始时刻"恢复播放；录到一半的那一条丢弃。由 `SongStoreTest.survivesReload` 和 `SongServiceTest.recordingNotRestoredAfterRestart` 测。

---

### Task 1: 歌的数据模型与存储
**Files:** Create `jam/song/Song.java`（设置、音轨元数据、成员、队长、歌名）、`jam/song/TrackMeta.java`、`jam/song/SongLimits.java`（从 `ServerConfig` 读取）、`jam/song/SongStore.java`（读写 `song.json` 与 `.opus` 文件、孤立目录、7 天清理）、`jam/song/OpusTrackFile.java`（格式：魔数 `RCTK` + 版本 1 + 采样起点 + 帧数 + 每帧 `u16 长度 + 数据`）。Modify `ServerConfig`（新增 `songs.maxTracks=8`、`songs.maxTrackSeconds=60`、`songs.maxBytesPerSong=4194304`、`songs.orphanDays=7`）。Test `SongStoreTest`、`OpusTrackFileTest`。
**Interfaces（Produces）:**
- `Song`（不可变 record，用 `withX` 方法修改）：`UUID id`、`String name`、`int bpm`、`int bars`、`boolean metronome`、`UUID leader`、`Set<UUID> members`、`List<TrackMeta> tracks`、`long startedAtServerMs`（−1 = 停止）。另有 `boolean settingsLocked()`（有音轨即锁）、`long loopSamples()`（48 kHz：`bars*4*60*48000/bpm`）。
- `TrackMeta`：`UUID id`、`UUID recorder`、`String recorderName`、`String sha256`、`int bytes`、`int samples`、`float volume`、`boolean muted`、`boolean solo`、`Vec3 offset`（相对录音台）、`float yaw`。
- `SongStore(Path root)`：`Optional<Song> load(UUID)`、`void save(Song)`（原子写：先写 `.tmp` 再改名）、`void writeTrack(UUID song, UUID track, byte[] data)`、`byte[] readTrack(...)`、`void orphan(UUID)`、`void purgeOrphans(Instant now)`。
- [ ] 测试：
  - `roundTripsSongJson`；
  - `survivesReload`：新开一个 `SongStore` 读回同一首歌，内容相等；
  - `atomicSaveLeavesNoPartialOnCrash`：模拟改名前抛异常，旧文件不变；
  - `orphanThenPurgeAfter7Days`；
  - `loopSamplesAt120Bpm4Bars == 384000`；
  - `rejectsPathTraversalIds`：UUID 只能用 `toString()` 拼路径，构造畸形名字要抛异常；
  - `OpusTrackFileTest.roundTrip`、`rejectsBadMagic`、`rejectsTruncated`。
- [ ] 实现、通过、提交。

### Task 2: 状态时间线编码
**Files:** Create `jam/song/Timeline.java`、`jam/song/TimelineFrame.java`；Test `TimelineTest`。
**Interfaces（Produces）:**
- `TimelineFrame` record：`int samplePos`、`boolean playing`、`byte level`、`float strumPhase`、`float yaw`、`float pitch`、`float bodyYaw`、`Vec3 offset`；
- `Timeline.encode(List<TimelineFrame>) -> byte[]` 与 `decode(byte[])`（量化：角度 1/100 度用 `short`，位置 1/256 格用 `short`）；
- `TimelineFrame Timeline.sample(List<TimelineFrame>, int samplePos)`：在相邻两帧之间线性插值，`playing`、`level` 取前一帧；
- 吉他外观不随时间变，单独存在 `TrackMeta` 的扩展字段：`String guitarId`、`int color`、`int strapColor`、`boolean strung`、`byte[] skinPng`、`String skinTextures`、`boolean slimArms`。这些字段在 Task 1 的 record 里一起加上；Task 2 只管时间线。
- [ ] 测试：
  - `roundTripWithinQuantization`；
  - `sampleInterpolates`；
  - `sampleClampsBeforeFirstAndAfterLast`；
  - `sizeFor60sAt20HzUnder40KB`。
- [ ] 实现、通过、提交。

### Task 3: 时钟同步与走带时钟
**Files:** Create `jam/clock/ClockSync.java`（客户端）、`jam/clock/TransportClock.java`；Modify `net/ModNetwork.java`（`ClockPing(long clientNanos)` C2S、`ClockPong(long clientNanos, long serverMs)` S2C；服务器每人限速 4 次/秒）；Test `ClockSyncTest`、`TransportClockTest`。
**Interfaces（Produces）:**
- `ClockSync`：`void onPong(long sentNanos, long serverMs, long recvNanos)`；`long serverNowMs(long nowNanos)`；`boolean synced()`（至少 5 个样本后为真）。
- 估计方法：取往返最小的 25% 样本，偏移 = `serverMs − (sent+recv)/2`，取中位数。进服后先每 200 ms 发一次，共发 8 次；之后每 5 秒一次。
- `TransportClock`：`void setSong(long startedAtServerMs, long loopSamples)`；`long positionSamples(long serverNowMs)`，返回值取模 loop；`long nextAudioPosition(int frames)`，由音频块推进。
  - 每个音频块把本机推进量和 `ClockSync` 算出的期望位置比较。差 > 480 样本（10 ms）时，把播放速率在 ±0.5% 以内调整去追；差 > 1 秒时直接跳（视为暂停或重新开始）。
- [ ] 测试：
  - `ClockSyncTest.offsetWithin5msUnderJitter`：真实偏移 +1234 ms，单程延迟 20–120 ms 随机，30 个样本后误差 < 5 ms；
  - `ignoresAsymmetricOutliers`；
  - `TransportClockTest.wrapsAtLoop`；
  - `twoDriftingClientsStayAligned`：见 Review Focus 2；
  - `noJumpUnder1s`：每块位置增量在 frames × [0.995, 1.005] 之内；
  - `jumpsOnRestart`。
- [ ] 实现、通过、提交。

### Task 4: 分块传输与歌的网络包
**Files:** Create `jam/net/ChunkAssembler.java`、`jam/net/SongPayloads.java`。包的种类：
- `SongState` S2C：录音台 pos、`Song` 的公开部分、录音状态（谁在录、阶段、阶段开始的服务器时刻）；
- `SongCommand` C2S：pos、`enum Op { RECORD, STOP_RECORD, PLAY, STOP, REWIND, MUTE, SOLO, VOLUME, DELETE_TRACK, CLEAR, SET_SETTINGS, RENAME, ADD_MEMBER, REMOVE_MEMBER }` 加参数；
- `TrackUploadBegin` C2S：pos、总字节、块数、sha256、samples、时间线长度、元数据；
- `TrackUploadChunk` C2S：上传 id、序号、字节；
- `TrackRequest` C2S：歌 UUID、音轨 UUID；
- `TrackDataBegin` / `TrackDataChunk` S2C。

Modify `ModNetwork` 注册这些包，新包 id 不能和已有的重复。Test `ChunkAssemblerTest`，并在 `PayloadRoundTripTest` 里加上所有新包。
**Interfaces（Produces）:**
- `ChunkAssembler(int maxTotal, int maxChunk=30720, String sha256, int count)`：`Result accept(int index, byte[] data)`，返回 `OK / DONE / REJECTED(reason)`；`byte[] result()`。
- `SongPayloads.split(byte[] data, int chunk) -> List<byte[]>`。
- [ ] 测试：
  - `ChunkAssemblerTest.reassemblesOutOfOrder`；
  - `rejectsDuplicateIndex`；
  - `rejectsOversizeChunk`；
  - `rejectsTotalOverLimit`；
  - `rejectsHashMismatch`；
  - `rejectsIndexOutOfRange`；
  - `PayloadRoundTripTest` 覆盖全部新包；
  - `songCommandRejectsUnknownOp`。
- [ ] 实现、通过、提交。

### Task 5: 服务器上的录音台服务（状态机、权限、上限）
**Files:** Create `jam/song/SongService.java`，按录音台 pos 和歌 UUID 管理，在服务器 tick 里推进；`jam/song/SongPermissions.java`。Modify 服务器 tick 和玩家登出钩子（两个加载器都走现有平台事件）。Test `SongServiceTest`、`SongPermissionsTest`。
**Interfaces:**
- Consumes：Task 1 的 `SongStore` / `Song`；Task 4 的包和 `ChunkAssembler`。
- Produces：
  - `SongService.onCommand(ServerPlayer, SongCommand)`；
  - `onUploadBegin` / `onUploadChunk`；
  - `onTrackRequest`，回复分块；
  - `tick(long serverMs, Function<UUID, PlayerView> players)`，其中 `PlayerView(Vec3 pos, boolean playing, boolean online)` 用于测试注入；
  - `Optional<Song> songAt(BlockPos)`；
  - `RecordingPhase phase(BlockPos)`：`IDLE / COUNT_IN / RECORDING / UPLOADING`。
- 录音开始时刻：
  - 没有音轨时 = 当前时刻 + 1 小节预备拍；
  - 有音轨且在放时 = 下一轮开头，再往前加 1 小节预备拍提示；
  - 录音时长 = 一轮。
- 结束后进入 `UPLOADING`。30 秒没传完就作废。
- 状态变化时，向 64 格内的玩家广播 `SongState`。
- [ ] 测试：
  - `secondRecorderRejectedWhileBusy`；
  - `abandonsOnDisconnect`、`abandonsOnLeave16`、`abandonsOnStopPlaying`；
  - `recordStartsOnNextLoopWhenPlaying`；
  - `settingsLockedAfterFirstTrack`；
  - `rejectsUploadFromNonRecorder`；
  - `rejectsTrackOverLimits`：第 9 轨、61 秒、超过 4 MB 各一例；
  - `memberCanDeleteOwnNotOthers`、`leaderCanDeleteAny`、`opLevel2IsLeader`、`outsiderCanOnlyListen`；
  - `recordingNotRestoredAfterRestart`；
  - `playingSongResumesFromStartTimeAfterRestart`。
- [ ] 实现、通过、提交。

### Task 6: 录音台方块、物品、模型、配方、语言
**Files:**
- Create `block/RecordingDeskBlock.java`（朝向，红石信号：有信号 = 播放，信号消失 = 停止，不受权限限制）和 `block/RecordingDeskBlockEntity.java`（只存歌 UUID；放置时用放置者作队长新建歌；拆掉时 `SongService.orphan`）。
- Modify `ModRegistry` 和两个加载器的注册；`tools/gen_gear.py`（或新建 `tools/gen_desk.py`）：按公开的多轨卡带录音机 / 调音台照片测量出模型、贴图和 PBR；`tools/gen_data.py`（配方：铁锭、红石、音符盒、黑色混凝土，由构建者定）；中英语言文件；创造模式分区。
- Test：`tools/test_gen_*.py` 新增一个模型尺寸断言；`RecordingDeskBlockTest`（红石边沿、放置者成为队长）。
- [ ] 测参考照片前，先在 `tools/ref_downloads/` 记下来源和许可证（只用公开授权或自己测量的数据）。
- [ ] 测试：`redstoneRisingEdgePlays`、`redstoneFallingEdgeStops`、`placerBecomesLeader`、`breakingOrphansSong`；生成器测试；数据生成后 `git diff` 只有新增文件。
- [ ] 实现。`./run-mac.sh :neoforge:runServer` 和 `:fabric:runServer` 都能启动到 Done，日志里没有 missing model / recipe 错误。提交。

### Task 7: 录音台界面
**Files:** Create `client/screen/RecordingDeskScreen.java`，用 `PanelLayout` 加实物面板，内容包括：
- 走带键：录音、停止、播放、回到开头；
- BPM 数码管和小节数旋钮；
- 节拍器开关；
- 每轨一条：推子、静音 / 独奏键、录音者名字、删除键；
- 成员列表：队长可添加附近玩家或移除；
- 歌名输入框；
- 状态行：谁在录、处于哪个阶段、上传进度；
- "导出 WAV"按钮（Task 11）。

Modify 菜单和打开方式。Test `RecordingDeskLayoutTest`（GUI 缩放 1 / 2 / 3 时控件不重叠、不越界，沿用 `AudioScreenLayout` 测试的写法）。
- [ ] 测试：
  - `controlsDisabledByRole`：外人只能看，成员不能改设置；
  - `recordGreyedWhileOtherRecording`；
  - 布局测试。
- [ ] 实现、通过、提交。

### Task 8: 客户端录音（节拍器、采集、对齐、上传）
**Files:** Create `jam/record/Metronome.java`（生成 1 kHz / 1.5 kHz 重拍短咔嗒，走播放混音的 `MixSource`，位置 = 听者自己，不衰减）、`jam/record/TrackRecorder.java`（新开一个 `AudioTap` 订阅 → 无锁环 → 编码线程 Opus 96 kbps；20 Hz 采样本机状态生成时间线；在录音起点按往返延迟往前裁剪；结束后上传）、`jam/record/UploadQueue.java`（进度、断线丢弃）。Test `RecorderAlignmentTest`、`MetronomeTest`。
**Interfaces:**
- Consumes：J1 的 `AudioTap`、`OpusCodec.encoder`、`RemoteMix.addSource`；Task 3 的 `TransportClock`；Task 4 的包。
- Produces：`TrackRecorder.arm(BlockPos desk, long startServerMs, long lengthSamples)`、`void cancel()`、`DoubleSupplier progress()`。
- [ ] 测试：
  - `compensatesRoundTrip`：喂进延迟 L = 37 ms 的合成节拍，裁剪后第一个起音落在 0 ± 240 样本（5 ms）内；
  - `metronomeNotInTap`：节拍器响时 tap 收到的是静音；
  - `metronomeAccentOnBeat1`；
  - `cancelDropsUpload`；
  - `tapWritePathAllocatesZero`：沿用 J1 的分配测试写法。
- [ ] 实现、通过、提交。

### Task 9: 客户端下载、缓存、同步播放
**Files:** Create `jam/play/TrackCache.java`（内存上限 64 MB，LRU，键为歌 UUID + sha256）、`jam/play/SongPlayback.java`（每台在 64 格内的录音台一个实例：缺轨时请求下载；后台线程把整轨解码成 float PCM；每轨一个 `MixSource`，位置 = 录音台 + 投影偏移，由 `TransportClock` 驱动；处理静音 / 独奏 / 音量）。Test `SongPlaybackTest`、`TrackCacheTest`。
**Interfaces:**
- Consumes：Task 3、Task 4，以及 `RemoteMix.MixSource`。
- Produces：
  - `SongPlayback.trackSample(UUID track, long loopPos) -> float`（测试用）；
  - `List<ProjectionState> projections(long serverNowMs)`，其中 `ProjectionState(TrackMeta meta, TimelineFrame frame, Vec3 worldPos)`，给 Task 10 用。
- [ ] 测试：
  - `soloSilencesOthers`；
  - `muteSilences`；
  - `requestsOnlyMissingTracks`；
  - `cacheEvictsLru`；
  - `readAllocatesZero`：`MixSource.read` 路径零分配；
  - `audioAndTimelineShareClock`：同一 loop 位置下，声音的起音和时间线里 `playing` 变 true 的时刻差 < 1 帧（50 ms 内）。
- [ ] 实现、通过、提交。

### Task 10: 投影乐手渲染
**Files:** Create `client/render/ProjectionPlayer.java`（`RemotePlayer` 子类，不加进世界；皮肤用录下的 PNG 注册成 `DynamicTexture`，或解析 textures 属性，或用默认皮肤；手持吉他物品按 `TrackMeta` 构造）、`client/render/ProjectionRenderer.java`（每帧从 `SongPlayback.projections` 更新姿势、朝向和 `RemotePlayStates`，让扫弦动画读到电平；用 `EntityRenderDispatcher` 以 70% 透明度画，再加脚下光圈）。Modify 两个加载器的世界渲染钩子：NeoForge 用 `RenderLevelStageEvent.Stage.AFTER_ENTITIES`，Fabric 用 `WorldRenderEvents.AFTER_ENTITIES`，都经平台接口转发。Test `ProjectionStateTest`（纯逻辑：时间线到姿势参数的映射，不渲染）。
- [ ] 测试：
  - `poseFollowsTimeline`；
  - `skinFallbackOrder`：PNG → 属性 → 默认；
  - `rejectsNon64Skin`。
- [ ] 实现、通过。`runClient` 里手动检查：录一轨后投影出现、皮肤正确、抱琴、扫弦和声音同步、半透明、能穿过。截图存到 `run/screenshots/`。提交。

### Task 11: 导出 WAV、公开 API
**Files:**
- Create `jam/play/WavExport.java`：在后台线程把当前各轨按音量和静音 / 独奏混成立体声 16-bit WAV，声像按投影相对录音台左右；保存到 `<游戏目录>/riffcraft/exports/<歌名>-<yyyyMMdd-HHmmss>.wav`，文件名过滤非法字符；完成后在聊天栏提示路径。
- Modify `api/event/RiffEvents.java`，新增 `TRACK_RECORDED`（服务器端，音轨保存后触发）和 `SONG_PLAYBACK`（开始 / 停止时触发）；`RiffCraftApi` 新增只读的 `currentSongs()`；`docs/EXTENDING.md` §0。
- Test `WavExportTest`、`ApiEventsTest`。
- [ ] 测试：
  - `wavHeaderAndLength`；
  - `sanitizesFileName`；
  - `exportStartsAtLoopZero`：用于 §10 的两机比对；
  - `trackRecordedFiresOnceAfterSave`；
  - `songPlaybackFiresOnStartStop`。
- [ ] 实现、通过、提交。

### Task 12: 文档、测试清单、构建
**Files:** Modify `README.md` / `README.en.md`（录音台功能段落）、`docs/test-checklist-2026-11-28.md`（新增 J2 段；每项都要能在单机 + 两客户端下做，包括 §10 的"两机导出 WAV 起点误差 < 20 ms"）、`CREDITS.md`（参考照片的来源）。
- [ ] `./run-mac.sh clean build` 通过；两个 jar 按 CONTRIBUTING 发版清单检查；两个加载器的专用服务器都能启动到 Done；Mac 上用 `riffcraft.test.role=loopback` 加一个录音台跑一次自动录音冒烟（录 1 轨、重进世界、投影仍在）。提交。
