# 自由站位录音 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal：** 玩家先接入录音台、建好预留位，再走到任意位置右键开始弹就开录。投影站在录音时的位置，录音台和唱机都能在面板里用按钮调整投影站位。

**Architecture：**
- 信号图把录音台当成链的终点：可以接在箱头的音箱输出、二合一的线路输出后面，也可以直接接吉他或效果器。
- 客户端解析出"我的链终点是录音台 X"后，每 2 秒向服务器声明一次。服务器在纯逻辑类 `DeskLinks` 里记接入状态和预留位，通过新的 optional S2C 包把绿 / 黄状态推给客户端。
- 客户端在绿点下开始弹奏时，发现有的 `SongCommand RECORD`。之后的预备拍、录音、上传沿用 J2 的 `RecordClient` / `TrackRecorder`。
- 站位调整用新的 optional C2S 包：
  - 录音台：改歌里 `TrackMeta.offset/yaw`。
  - 唱机：改方块实体上的覆盖表，并随新的 S2C 包同步给附近客户端。

**Tech Stack：** Java 21，Minecraft 1.21.1，NeoForge + Fabric（`common` 共享），JUnit 5。

**Spec：** `docs/superpowers/specs/2026-12-19-free-position-recording-design.md`

## Global Constraints

- 只做 1.21.1，NeoForge + Fabric 都要。共享代码在 `common/src/main/java/dev/riffcraft`，加载器代码只放在 `neoforge/`、`fabric/`。
- 不改现有网络包的二进制格式。新增包都走 optional 通道（`toServerOptional` / 对应的 S2C optional，和 `Milestone` 同一做法）。
- 录音对齐沿用现有延迟补偿，不能退化。录下的永远是录音者本机听到的那一路。
- 范围常量（各自独立，值相同）：
  - 接入 / 开录 / 录音中：`32` 格。
  - 投影偏移上限 `MAX_OFFSET = 34`（站位调整也用它）。
  - 无线接收器 `RANGE = 32`，不动。
- 心跳：客户端每 `2000` ms 重发接入声明；服务器 `5000` ms 没收到就当断开。
- 一条链只有一个终点。终点是录音台时，声音从录音台出来，箱体 / 二合一喇叭不响。
- 预留位只在服务器内存里：
  - 不写进歌文件、唱片、`.riffsong`、导出，不参与回放。
  - 建预留位时检查"预留位 + 已有音轨 ≤ 音轨上限"。
  - 一个玩家同一时间只能在一台录音台有预留位。
- HUD 点：绿 = 可录音；红闪 = 预备拍；红 = 录音中；灰 = 上传中；黄 = 同一台录音台别人在录。没预留位不显示。
- 站位调整：每下挪 `0.5` 格，转 `15°`。
  - 录音台：改歌，只能改自己的音轨，队长能改全部（同音量权限）。
  - 唱机：存方块实体覆盖，换唱片时清空，谁都能调。
- 新 milestone id `desk_connected`：服务器第一次接受某玩家的有效接入声明时授予。只进 `Milestones` 和允许列表的服务端发放，进度树不加节点。
- 代码注释用中文。新文字中英文都写（`zh_cn.json` + `en_us.json`）。公开文件只出现 "Kai (SoulRiff)"。
- 新界面（HUD 点、录音台新控件、唱机面板）要在游戏内截图，用户确认后才提交截图。
- 构建：`./run-mac.sh <tasks> --console=plain -x :neoforge:downloadAssets`。
- 提交作者：`-c user.name="Kai (SoulRiff)" -c user.email="325268922+Bocchi-1006@users.noreply.github.com"`，提交信息末尾加 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。

## Review Focus

1. **心跳丢失 / 客户端崩溃**：玩家接入后客户端崩溃或掉包，服务器 5 秒后当作断开，正在进行的录音作废，预留位保留。测试：Task 3 `linkExpiresAfterFiveSeconds`。
2. **两个人同时在绿点开始弹**：只有一个人开录；另一个变黄，不报错、不丢预留位。测试：Task 3 `secondArmedPlayerWaits`。
3. **录到一半拔线 / 走出 32 格**：这一条作废、回到绿点，歌里不留半条音轨。测试：Task 3 `disconnectMidTakeAbandons`。
4. **站位调到上限外 / 非自己的音轨**：命令被拒，偏移不超过 34。唱机覆盖换唱片后清空。测试：Task 5 `moveClampedAndPermissioned`，Task 6 `overrideClearedOnDiscChange`。
5. **干声直连**：吉他直接插录音台（或和录音台无线配对），链解析成功、没有箱头，本机听到的是干声。测试：Task 1 `guitarStraightIntoDesk`，Task 2 `dryRouteHasNoAmp`。

---

### Task 1：信号图认录音台

**Files：**
- Modify：
  - `common/src/main/java/dev/riffcraft/signal/SignalGraph.java`
  - `common/src/main/java/dev/riffcraft/client/SignalScan.java`
  - `common/src/main/java/dev/riffcraft/block/RecordingDeskBlock.java`（实现 `JackHost`）
  - 二合一音箱方块（`block/` 下 combo 对应的类，加 `Jack.OUT`）
  - `common/src/main/java/dev/riffcraft/item/GuitarItem.java` / `block/RecordingDeskBlock.java`（拿吉他右键录音台 = 和录音台配对，写同一个 `WIRELESS_PAIR` 组件）
- Test：`common/src/test/java/dev/riffcraft/signal/SignalGraphTest.java`

**Interfaces：**
- Produces：
  - `SignalGraph.NodeKind.DESK`
  - `SignalGraph.Ok(List<Node> path, Optional<Node> amp, Optional<Node> desk)`：`amp`、`desk` 至少一个存在。
  - `SignalGraph.resolve(Node guitar, Collection<Edge> edges, Optional<Node> paired, boolean pairedInRange)`：签名不变；`paired` 可以是 `RECEIVER` 也可以是 `DESK`。
- 解析规则：
  - 走到 `AMP`：后面有边、并且指向 `DESK` 时，继续到 `DESK` 结束；否则在 `AMP` 结束（`desk` 为空）。
  - 走到 `DESK`：结束（`amp` 可能为空）。
  - `paired` 是 `DESK` 并且在范围内：直接 `Ok([], empty, desk)`。

- [ ] **Step 1：写失败测试**（`SignalGraphTest`）
  - `ampThenDeskViaSpeaker`：吉他 → 效果器 → AMP → DESK ⇒ `Ok(path=[pedal], amp=AMP, desk=DESK)`。
  - `guitarStraightIntoDesk`：吉他 → DESK ⇒ `Ok([], empty, DESK)`。
  - `wirelessPairedToDesk`：无边，`paired = DESK`，在范围内 ⇒ `Ok([], empty, DESK)`；不在范围内 ⇒ `Broken(WIRELESS_OUT_OF_RANGE, DESK)`。
  - `ampWithoutDeskUnchanged`：吉他 → AMP ⇒ `Ok([], AMP, empty)`。现有测试中按 `ok.amp()` 取值的，改成 `ok.amp().orElseThrow()`。
- [ ] **Step 2：运行，确认失败**

  Run：`./run-mac.sh :common:test --tests '*SignalGraphTest' --console=plain -x :neoforge:downloadAssets`

  Expected：编译失败（`DESK` 不存在）。
- [ ] **Step 3：实现**
  - 改 `SignalGraph`。
  - `SignalScan.scan`：音箱线只在一端是 `AMP`、另一端是 `DESK` 的 `SPEAKER_IN` 时加边（方向 AMP → DESK），其他音箱线照旧跳过。
  - `paired` 位置上的方块是 `RecordingDeskBlock` 时作为 `DESK` 节点，范围用 `RecordingDeskBlock.LINK_RANGE = 32`（本任务定义；客户端用它，服务器用 Task 3 的 `SongService.RECORD_RANGE`，同值）。
  - 录音台主格实现 `JackHost`：
    - 插口 `IN`（乐器线 / 跳线）和 `SPEAKER_IN`（音箱线），`nodeKind() = DESK`，`masterPos` 指向主格。
    - 插口位置放在现有模型背面能看到的地方。
  - 二合一加 `Jack.OUT`。
  - `JackRules` 允许音箱线连 `SPEAKER_OUT ↔ SPEAKER_IN`（现有规则已覆盖，确认录音台的 `SPEAKER_IN` 能用）。
  - 修所有 `ok.amp()` 调用点让它能编译：`ClientAudio.build` 在本任务里先在 `amp` 为空时走现有的"无箱头"分支，Task 2 再接管。
- [ ] **Step 4：运行，确认通过**

  Run：`./run-mac.sh :common:test :neoforge:compileJava :fabric:compileJava --console=plain -x :neoforge:downloadAssets`

  Expected：BUILD SUCCESSFUL。
- [ ] **Step 5：提交** `"recording: desk is a signal-chain terminal"`

### Task 2：客户端：链终点是录音台时的声音

**Files：**
- Create：`common/src/main/java/dev/riffcraft/client/ChainEnd.java`（纯逻辑）
- Modify：`common/src/main/java/dev/riffcraft/client/ClientAudio.java`
- Test：`common/src/test/java/dev/riffcraft/client/ChainEndTest.java`

**Interfaces：**
- Consumes：Task 1 的 `SignalGraph.Ok`。
- Produces：
  - `record ChainEnd(Optional<BlockPos> amp, Optional<BlockPos> desk, BlockPos soundAt, boolean ampSim, int cabinets)`
  - `static ChainEnd of(SignalGraph.Ok ok, int ampCabinets)`：
    - 有 `desk` 时 `soundAt = desk`。
    - 箱头经音箱线到录音台时 `cabinets = max(1, ampCabinets)`（按一只箱体做箱体模拟）。
    - 干声直连时 `ampSim = false`。
  - `ClientAudio.connectedDesk()` → `Optional<BlockPos>`：最近一次 `build` 里链终点的录音台，Task 4 用。

- [ ] **Step 1：写失败测试**（`ChainEndTest`）
  - `ampOnlySoundsAtAmp`：`Ok(path, AMP@a, empty)` ⇒ `soundAt == a`，`desk` 空，`ampSim`。
  - `ampToDeskSoundsAtDesk`：`Ok(path, AMP@a, DESK@d)`，`ampCabinets = 0` ⇒ `soundAt == d`，`cabinets == 1`，`ampSim`。
  - `dryRouteHasNoAmp`：`Ok([], empty, DESK@d)` ⇒ `soundAt == d`，`!ampSim`，`amp` 空。
- [ ] **Step 2：运行，确认失败**

  Run：`./run-mac.sh :common:test --tests '*ChainEndTest' --console=plain -x :neoforge:downloadAssets`

  Expected：编译失败。
- [ ] **Step 3：实现**
  - `ChainEnd`。
  - `ClientAudio.build`：用 `ChainEnd` 决定声源位置（衰减 / 声像算法不变，只换位置）。
    - `ampSim == false` 时返回不带箱头的 `ChainConfig`（效果器照常），增益为 master（干声能听到）。
  - 在 `build` 里更新 `connectedDesk`。
- [ ] **Step 4：运行，确认通过**（同 Task 1 Step 4 的命令）
- [ ] **Step 5：提交** `"recording: hear the chain at the desk, dry route"`

### Task 3：服务器：接入、预留位、开录规则

**Files：**
- Create：
  - `common/src/main/java/dev/riffcraft/jam/song/DeskLinks.java`（纯逻辑）
  - `common/src/test/java/dev/riffcraft/jam/song/DeskLinksTest.java`
- Modify：
  - `common/src/main/java/dev/riffcraft/jam/song/SongService.java`：`RECORD_RANGE = 32`，`MAX_OFFSET = 34`；`record()` 和录音中的检查用 `DeskLinks`。
  - `common/src/main/java/dev/riffcraft/jam/net/SongPayloads.java`：新增 `DeskLink`（C2S）、`ArmState`（S2C）。
  - `common/src/main/java/dev/riffcraft/net/ModNetwork.java`：optional 注册。
  - `common/src/main/java/dev/riffcraft/guide/Milestones.java`：加 `DESK_CONNECTED = "desk_connected"`（服务端发放，不进 C2S 允许列表）。
  - `PayloadRoundTripTest`：新包往返。

**Interfaces：**
- Produces：
  - `DeskLinks(LongSupplier nowMs)`，方法：
    - `boolean link(UUID player, DeskKey desk)`：刷新心跳；返回 true 表示这个玩家本次服务器运行里第一次接入（用于 milestone）。
    - `void unlink(UUID player)`
    - `Optional<DeskKey> linked(UUID player)`：超过 `5000` ms 没心跳返回空。
    - `String reserve(UUID player, DeskKey desk, int existingTracks, int maxTracks)`：`null` = 成功；否则拒绝原因：`"not linked"`、`"track limit"`、`"reserved elsewhere"`。
    - `void cancel(UUID player)`
    - `Optional<DeskKey> reservation(UUID player)`
    - `int reservedCount(DeskKey desk)`
    - `void forget(UUID player)`：下线。
    - `void deskRemoved(DeskKey desk)`
  - `SongService.record()` 新增前置条件：`linked == desk` 并且 `reservation == desk`，否则返回 `"not linked"` / `"no reservation"`。成功提交音轨后 `cancel(player)`。
  - 录音中（`advance` 里现在检查 `RECORD_RANGE` 的地方）：`linked(player)` 不是这台录音台 ⇒ 作废，同 "too far"。
  - `SongPayloads.DeskLink(BlockPos pos, LinkOp op)`，`LinkOp = {HEARTBEAT, DISCONNECT, RESERVE, CANCEL}`：服务端限速 `RateLimiter(4,1000)`；`HEARTBEAT` 校验距离 ≤ `RECORD_RANGE`、手持吉他、方块是录音台。
  - `SongPayloads.ArmState(BlockPos pos, boolean reserved, boolean busyByOther)`：服务器在预留位或录音台阶段变化时发给有预留位的玩家；`pos` 为 `BlockPos.ZERO` 且 `reserved = false` 表示没有。

- [ ] **Step 1：写失败测试**（`DeskLinksTest`，用可调时钟）
  - `reserveRequiresLink`：没 `link` 就 `reserve` ⇒ `"not linked"`。
  - `linkExpiresAfterFiveSeconds`：`link` 后时钟 +4999 ⇒ 仍是 linked；+5001 ⇒ 空。
  - `oneReservationPerPlayer`：在 A 预留后在 B `reserve` ⇒ `"reserved elsewhere"`。
  - `trackLimitCountsReservations`：`maxTracks = 2`、已有 1 轨、别人已预留 1 ⇒ `"track limit"`。
  - `firstLinkReported`：第一次 `link` 返回 true，之后 false；`forget` 后再 link 也是 false（milestone 只授予一次由进度系统保证，这里只要不重复上报）。
- [ ] **Step 2：在 `SongServiceTest` 加失败测试**
  - `recordNeedsLinkAndReservation`：没接入 ⇒ `"not linked"`；接入没预留 ⇒ `"no reservation"`；都有并且在弹 ⇒ `null`，进入 COUNT_IN。
  - `secondArmedPlayerWaits`：A、B 都预留，A `RECORD` 成功后 B `RECORD` ⇒ `"busy"`，B 的预留位还在。
  - `disconnectMidTakeAbandons`：A 录音中，时钟 +5001 不续心跳 ⇒ 回到 IDLE，歌里音轨数不变，A 的预留位还在。
  - `recordRangeIs32`：距离 31 可录、33 拒绝。
  - `reservationClearedAfterCommit`：A 录完上传成功 ⇒ `reservation(A)` 为空。
- [ ] **Step 3：运行，确认失败**

  Run：`./run-mac.sh :common:test --tests '*DeskLinksTest' --tests '*SongServiceTest' --console=plain -x :neoforge:downloadAssets`
- [ ] **Step 4：实现** `DeskLinks`、`SongService` 改动、两个包和注册。服务器处理 `DeskLink`：
  - `HEARTBEAT` 时调 `link`，第一次授予 `Milestones.DESK_CONNECTED`。
  - 录音台被拆时调 `deskRemoved`。
  - 下线调 `forget`（同 `MilestoneGate.forget` 的挂钩处）。
  - `RiffSongFile` 用 `SongService.MAX_OFFSET`，自动跟着变成 34。
- [ ] **Step 5：运行，确认通过**（`:common:test :neoforge:compileJava :fabric:compileJava`）
- [ ] **Step 6：提交** `"recording: desk links, reservations, 32-block range"`

### Task 4：客户端流程：心跳、HUD 点、右键开录、录音台面板

**Files：**
- Create：
  - `common/src/main/java/dev/riffcraft/jam/record/ArmClient.java`
  - `common/src/main/java/dev/riffcraft/jam/record/ArmDot.java`（纯逻辑：状态 → 颜色 / 是否闪）
  - `common/src/main/java/dev/riffcraft/client/render/RecordHud.java`
  - 测试 `ArmDotTest`、`ArmClientTest`（纯逻辑部分）
- Modify：
  - `platform/ClientHooks.java`：加 `renderRecordHud`，NeoForge 和 Fabric 分别注册，和 `renderTunerHud` 一样。
  - `RecordingDeskScreen.java`、`DeskControls.java`
  - `RecordClient.java`（`noteRecordRequested` 由 `ArmClient` 调用）
  - 中英文语言文件

**Interfaces：**
- Consumes：
  - Task 2 的 `ClientAudio.connectedDesk()`。
  - Task 3 的 `DeskLink` / `ArmState` / `SongCommand RECORD`。
- Produces：
  - `enum ArmDot.State { NONE, READY, COUNT_IN, RECORDING, UPLOADING, WAITING }`
  - `static ArmDot.State ArmDot.of(ArmState s, SongState desk, UUID me, boolean uploading)`
  - 颜色：READY `0xFF40C060`，COUNT_IN / RECORDING `0xFFE04040`（COUNT_IN 每 250 ms 闪），UPLOADING `0xFF909090`，WAITING `0xFFE0C040`。
  - `ArmClient.onTick()`：
    - `connectedDesk` 存在时每 `2000` ms 发 `HEARTBEAT`；从有变成没有时发一次 `DISCONNECT`。
    - 发现"上一 tick 没在弹、这一 tick 在弹"，并且状态是 READY，就发 `SongCommand(pos, RECORD, …)`，并调 `RecordClient.noteRecordRequested()`。
  - `static boolean ArmClient.shouldStartTake(boolean wasPlaying, boolean playing, ArmDot.State st)`：纯函数。
- 录音台面板：
  - 录音键改成"新建音轨"：发 `RESERVE`。
    - 没接入时灰掉，标签 `gui.riffcraft.desk.connect_first` = "先用乐器线或无线把信号接进录音台" / "Connect your signal to the desk first (cable or wireless)"。
    - 有自己的预留位时变成"取消"：发 `CANCEL`。
    - 自己在录时仍是"停止"（`STOP_RECORD`），不变。
  - 状态行在 READY 时显示 `gui.riffcraft.desk.armed` = "已准备：去你想站的地方，右键开始弹" / "Ready: go where you want to stand and start playing"。
  - 现有的 `InputStatus` 输入灯保留（有输入设备就亮）。`PLAY_HINT` 不再用于录音键（录音键不再需要"先弹"），文字键可以留着不删。
- HUD 点：左下角，距左 `4`、距底 `30`（在聊天框之上，避开物品栏），直径 `6`。READY 时旁边写短字 `gui.riffcraft.hud.armed` = "可录音" / "Armed"。

- [ ] **Step 1：写失败测试**
  - `ArmDotTest`：
    - 无预留 ⇒ NONE。
    - 有预留、录音台 IDLE ⇒ READY。
    - 我在 COUNT_IN / RECORDING ⇒ 对应状态。
    - 上传中 ⇒ UPLOADING。
    - 有预留、录音台被别人占（`busyByOther`）⇒ WAITING。
  - `ArmClientTest.shouldStartTake`：
    - `(false, true, READY)` ⇒ true。
    - `(true, true, READY)` ⇒ false。
    - `(false, true, WAITING)` ⇒ false。
    - `(false, true, NONE)` ⇒ false。
- [ ] **Step 2：运行，确认失败**
- [ ] **Step 3：实现。** 在 `ClientHooks` 的 tick、登出里接上 `ArmClient`（登出清状态）。
- [ ] **Step 4：运行，确认通过**（`:common:test :neoforge:compileJava :fabric:compileJava`）
- [ ] **Step 5：截图。**
  - `ScreenShots` 加 3 张：
    - `desk-connect-first`：没接入。
    - `desk-armed`：有预留、READY。
    - `hud-armed`：HUD 绿点；如果截图夹具不方便拍 HUD，就拍一张录音台背景上的 HUD。
  - `tools/ui_shots_run.sh` 的数量跟着改。
  - **停下，把截图给用户确认（界面关卡）**，确认后再提交截图。
- [ ] **Step 6：提交** `"recording: arm at the desk, start a take by playing anywhere"`

### Task 5：录音台面板里调投影站位

**Files：**
- Create：
  - `common/src/main/java/dev/riffcraft/jam/song/ProjectionMove.java`（纯逻辑：步长、上限、权限）
  - 测试 `ProjectionMoveTest`
- Modify：
  - `SongPayloads.java`：新增 `MoveProjection` C2S（optional）。
  - `ModNetwork.java`
  - `SongService.java`：`moveTrack(...)`。
  - `RecordingDeskScreen.java`、`RecordingDeskLayout.java`：选中音轨后出现 `← → ↑ ↓ ⟲ ⟳`（录音台不做"恢复"，`TrackMeta` 不加字段）。

**Interfaces：**
- Produces：
  - `MoveProjection(BlockPos pos, UUID track, int dx, int dz, int dyaw, boolean reset)`：`dx`、`dz` 是半格步数（−1/0/1），`dyaw` 是 15° 步数（−1/0/1），以录音台朝向为参照（← → 是录音台的左右）。
  - `static Optional<TrackMeta> ProjectionMove.apply(TrackMeta t, int dx, int dz, int dyaw, Direction deskFacing)`：越过 `MAX_OFFSET` ⇒ empty（拒绝）。
  - 权限：`SongPermissions` 里和音量（`Op.VOLUME`）一样的规则。

- [ ] **Step 1：写失败测试**
  - `ProjectionMoveTest`：
    - `stepIsHalfBlock`：dx=1、朝北的录音台 ⇒ offset.x +0.5（朝向换算见实现）。
    - `yawStep15`：dyaw=1 ⇒ yaw +15。
    - `moveClampedAndPermissioned`：offset 长度 33.8 再往外 ⇒ empty。
  - `SongServiceTest`：
    - 非队长改别人的音轨 ⇒ `"denied"`；队长可以；本人可以。
    - 改完 `song.tracks()` 的 offset 变了，之后刻的唱片快照带新值。
- [ ] **Step 2：运行，确认失败**
- [ ] **Step 3：实现。** 面板按钮按住不连发，一次点击一步。
- [ ] **Step 4：运行，确认通过**
- [ ] **Step 5：截图** `desk-move`（选中一条音轨显示方向键）。**停下给用户确认**，确认后再提交截图。
- [ ] **Step 6：提交** `"recording: move projections from the desk panel"`

### Task 6：唱机面板与站位覆盖

**Files：**
- Create：
  - `common/src/main/java/dev/riffcraft/client/screen/RecordPlayerScreen.java`
  - `common/src/main/java/dev/riffcraft/jam/disc/PlayerOverrides.java`（纯逻辑：trackId → (offset, yaw) 覆盖表，NBT 编解码）
  - 测试 `PlayerOverridesTest`
- Modify：
  - `RecordPlayerBlock.java`：空手右键改为打开面板；面板里有"取出唱片"按钮，代替原来空手右键取出。手拿唱片右键放唱片不变。
  - `RecordPlayerBlockEntity.java`：存覆盖，换 / 取唱片时清空。
  - `SongPayloads.java`：
    - `MoveProjection` 复用：服务器按 `pos` 处的方块是唱机还是录音台分流。
    - 新 S2C `PlayerOffsets(BlockPos pos, Map<UUID, Offset>)`（optional），发给和这台唱机 `SongState` 同一批接收者。
    - 新 C2S `EjectDisc(BlockPos pos)`（optional）。
  - 唱机渲染：
    - `RecordPlayerRenderer.java` / 投影位置计算处：先用覆盖，再做 `SourceRotation` 旋转。
    - 覆盖以"唱机朝向下的偏移"存储，和录音台面板的左右一致。

**Interfaces：**
- Consumes：Task 5 的 `ProjectionMove.apply`（同样的步长和上限）。
- Produces：
  - `PlayerOverrides.put(UUID track, Vec3 offset, float yaw)`、`get(UUID)`、`clear()`、`CompoundTag save()`、`static PlayerOverrides load(CompoundTag)`。
  - 面板显示：曲名、轨数、音轨列表、方向键、"恢复原样"（删掉这条覆盖）、"取出唱片"。

- [ ] **Step 1：写失败测试**（`PlayerOverridesTest`）
  - `roundTripsNbt`。
  - `overrideClearedOnDiscChange`：调用方块实体的 `setDisc(other)` 后 `get(track)` 为空。可以用纯逻辑包装测；直接构造方块实体太难时，把"换唱片 ⇒ 清空"放进一个纯静态方法再测。
  - `moveOnPlayerUsesSameLimit`：超过 34 ⇒ 拒绝。
- [ ] **Step 2：运行，确认失败**
- [ ] **Step 3：实现。** 谁都能调唱机覆盖（同红石控制，没有权限检查），服务器限速沿用 `SongService` 的命令限速。
- [ ] **Step 4：运行，确认通过**
- [ ] **Step 5：截图** `player-panel`。**停下给用户确认**，确认后再提交截图。
- [ ] **Step 6：提交** `"record player: panel, eject button, projection overrides"`

### Task 7：指南、文档、清单、构建与冒烟

**Files：**
- Modify：
  - 语言文件："第一轨"进度说明改为 "把信号接进录音台、新建音轨，然后右键开始弹" / "Connect to the desk, add a track, then start playing"（≤ 40 个汉字 / 80 个英文字符）。
  - `README.md` / `README.en.md`："四轨录音台"一节改写录音步骤（接入 → 新建音轨 → 去想站的地方右键开弹；范围 32 格；站位可在面板调；唱机空手右键打开面板）。
  - `docs/EXTENDING.md` §13：milestone id 列表加 `desk_connected`。
  - `docs/ARCHITECTURE-AND-PORTING.md`：移植对照表加一行（录音台节点、`DeskLink`、`ArmState`、`MoveProjection`、`PlayerOffsets`、`EjectDisc`）。
  - `docs/test-checklist-2026-11-28.md`：新增 "R. 自由站位录音" 一节（R-1…），NF / FB 各勾一次：
    - 有线接入（箱头 → 录音台音箱线；二合一线路输出 → 录音台；吉他直接插录音台 = 干声）。
    - 无线经接收器、无线直配录音台。
    - 新建音轨 → HUD 绿点 → 走开 20 格右键 → 预备拍 → 录音 → 投影站在那里。
    - 两人同时绿点，一人开录、另一人变黄，录完变回绿。
    - 录音中拔线或走出 32 格 → 作废、回绿。
    - 客户端强关 5 秒后服务器作废。
    - 录音台面板挪 / 转投影，刻唱片后新站位跟着走。
    - 唱机面板调站位、恢复原样、取出唱片、换唱片后覆盖清空。
    - 链终点是录音台时声音从录音台出来、箱体不响。
- [ ] **Step 1：写上面的文档和清单。** 文档可以交给 DeepSeek 起草，控制者核对事实。
- [ ] **Step 2：构建与冒烟。**
  - `./run-mac.sh clean build` 通过；`python3 -m unittest discover tools` 通过。
  - `tools/ui_shots_run.sh` 截图数和新增界面一致。
  - 两个加载器的 `runServer` 都开到 Done，日志没有 `advancement` / `Couldn't load` / `Unknown criterion` 报错。
- [ ] **Step 3：提交** `"recording: docs, checklist, build"`
