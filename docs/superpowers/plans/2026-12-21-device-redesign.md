# 设备改版（去家具 + 录音台主机与监听音箱）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 唱机 / 刻录机 / 录音台去掉家具只留设备；录音台变成 1 格主机 + 2 格内自动配对的两只监听音箱，配好后录音台回放从音箱出声（按投影左右分声道）；老存档自动迁移。

**Architecture:** 三件设备仍走 `MultiblockBlock`，只把形状改小（唱机、主机单格，刻录机 2×1），超出新形状的老格子由主格方块实体的一次性迁移清掉。音箱是普通方块；配对是纯函数 `SpeakerPairing`，结果存在录音台方块实体并随更新标签同步。出声在客户端：`RemoteMix.MixSource` 加一个可选的"音箱对"快照，混音循环对它按两只音箱的位置各混一次。

**Tech Stack:** Java 21, Minecraft 1.21.1, NeoForge + Fabric (Architectury common), JUnit 5, Python 3 + PIL 资源生成（tools/）。

**Spec:** `docs/superpowers/specs/2026-12-21-device-redesign-design.md`

## Global Constraints

- 构建：`./run-mac.sh <tasks> --console=plain -x :neoforge:downloadAssets`；单测：`./run-mac.sh :common:test --tests '*ClassName' --console=plain -x :neoforge:downloadAssets`；每个任务结束跑 `./run-mac.sh :common:test :neoforge:compileJava :fabric:compileJava --console=plain -x :neoforge:downloadAssets`。
- Python 测试只跑相关模块（`python3 -m unittest tools.test_xxx`），全量 10 分钟的只在最后一个任务跑。跑完删掉多出来的 `common/src/main/resources/assets/riffcraft/textures/misc/projection_ring_{n,s}.png`。
- 代码注释用中文；每个新 UI / 物品字符串同时加到 `zh_cn.json` 和 `en_us.json`。
- 不改任何已有网络包格式；不加新包（配对走方块实体更新标签）。
- 方块 id 保持 `recording_desk`、`record_player`、`disc_burner`（老存档兼容）；新方块 id `monitor_speaker`。
- `CELL` 属性取值范围不变：录音台、刻录机 0..3，唱机 0..1。
- 美术：模型 / 贴图只由 tools/ 生成脚本产出（已批准的预览在 `tools/gen_compact.py`），2:1 半像素，每张新贴图带 LabPBR `_n` / `_s`，品牌只用致敬名 TAPEWELL / SPINWELL / GROOVEWELL。
- 配对范围：以主机为原点 x、y、z 各轴差 ≤ 2；侧向偏移 = 0 的不算；每侧取欧氏距离最近，同距按 (x, y, z) 字典序取小；一只音箱归最近的主机（同距按主机坐标字典序）。
- 声像：p = clamp(投影脚下位置相对主机中心在主机"右"轴上的分量 / 4.0, −1, 1)；gL = cos((p+1)·π/4)，gR = sin((p+1)·π/4)。
- 提交作者：`git -c user.name="Kai (SoulRiff)" -c user.email="325268922+Bocchi-1006@users.noreply.github.com" commit`，消息结尾 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。不 push。
- 不要在新的 run 目录创建 eula.txt。

## Review Focus

1. 老存档里的 2×2 录音台 / 2 高唱机 / 2×2 刻录机载入后：多余格子消失、不掉落物品、主格方块实体（歌、唱片、刻录内容）保留——Task 2 的迁移测试覆盖。
2. 老格子（cell ≥ 新形状大小）在迁移前收到邻居更新、被玩家挖、被爆炸：不崩溃（`cellPos`/`mainOf` 不能用越界下标），直接变空气——Task 2 的 `staleCellRemovesSelf` 测试。
3. 两台主机挨得近、共享候选音箱：每只音箱只配给一台，另一台退回投影出声——Task 3 的 `sharedSpeakerGoesToNearestHost`。
4. 配对后拆掉一只音箱 / 主机：另一只熄灯、声音无咔哒退回投影——Task 3 `removingSpeakerUnpairs` + Task 4 `routeSwitchRamps`。
5. 录音者站在 20 格外跟弹：伴奏不随距离变小、仍逐样本对齐——Task 4 `recorderHearsSpeakersUnattenuated`。

---

### Task 1: 监听音箱方块

**Files:**
- Create: `common/src/main/java/dev/riffcraft/block/MonitorSpeakerBlock.java`
- Modify: `common/src/main/java/dev/riffcraft/ModRegistry.java`（`MONITOR_SPEAKER` 方块 + `MONITOR_SPEAKER_ITEM`，创造栏紧跟录音台）
- Modify: `tools/gen_compact.py`（音箱资源名定为 `monitor_speaker`，方块状态按 `facing` × `paired` 选模型和 LED 部件）、`tools/gen_data.py`（掉落自身、配方）、`zh_cn.json` / `en_us.json`
- Test: `common/src/test/java/dev/riffcraft/block/MonitorSpeakerBlockTest.java`、`tools/test_gen_data.py`

**Interfaces:**
- Produces: `MonitorSpeakerBlock extends HorizontalDirectionalBlock`，`public static final BooleanProperty PAIRED`（默认 false）；放置时面向玩家；`static VoxelShape shapeFor(Direction facing)`（6.5×10×8 箱体，按预览的 x 5–11.5、z 4–12 转向）；`ModRegistry.MONITOR_SPEAKER`、`ModRegistry.MONITOR_SPEAKER_ITEM`。
- 音箱放下 / 拆掉时通知主机重算的钩子留给 Task 3（这里先不写）。

- [ ] **Step 1: 写测试** `MonitorSpeakerBlockTest`：`defaultIsUnpaired()`（默认状态 PAIRED=false）、`shapeRotatesWithFacing()`（NORTH 与 EAST 的 `shapeFor` 包围盒互为 90° 旋转、高 10/16）。`tools/test_gen_data.py` 现有 `test_every_block_drops` 覆盖掉落；新增 `test_monitor_speaker_recipe` 断言配方存在且产出 `riffcraft:monitor_speaker`。
- [ ] **Step 2: 运行确认失败** `./run-mac.sh :common:test --tests '*MonitorSpeakerBlockTest' ...` → 编译失败（类不存在）。
- [ ] **Step 3: 实现** 方块、注册、物品、资源、掉落、配方（中等造价，材料风格照 `gen_data.py` 里现有设备配方，自定）、中英文物品名。
- [ ] **Step 4: 运行通过** 上面的 Java 测试 + `python3 -m unittest tools.test_gen_data tools.test_multiblock`。
- [ ] **Step 5: 提交** `feat: 监听音箱方块`。

### Task 2: 三件设备缩成新形状 + 老存档迁移 + 换模型

**Files:**
- Modify: `common/src/main/java/dev/riffcraft/block/multi/MultiblockShape.java`、`MultiblockRules.java`、`MultiblockBlock.java`
- Modify: `RecordingDeskBlock.java`、`RecordingDeskBlockEntity.java`、`RecordPlayerBlock.java`、`RecordPlayerBlockEntity.java`、`DiscBurnerBlock.java`、`DiscBurnerBlockEntity.java`
- Modify: `tools/gen_compact.py`、`tools/gen_desk.py`、`tools/gen_turntable.py`、`tools/gen_lathe.py`、`tools/gen_gear.py`（让 `recording_desk` / `record_player` / `disc_burner` 三个 id 输出已批准的新模型；老 cell 下标的方块状态变体指向一个空模型 `riffcraft:block/empty_cell`，不能缺变体）；删除只被旧家具用的模型 / 贴图
- Test: `common/src/test/java/dev/riffcraft/block/multi/MultiblockRulesTest.java`（已有则加）、`RecordingDeskMigrationTest.java`、`RecordPlayerBlockTest.java`、新 `DeviceLayoutMigrationTest.java`；`tools/test_multiblock.py`

**Interfaces:**
- Produces:
  - `MultiblockShape.DESK` = 单格；`RECORD_PLAYER` = 单格；`BURNER` = (0,0,0),(1,0,0)。
  - `MultiblockShape.LEGACY_DESK`、`LEGACY_RECORD_PLAYER`、`LEGACY_BURNER`（改版前的三个形状，只给迁移用）。
  - `MultiblockRules.staleCells(MultiblockShape legacy, MultiblockShape now) -> List<Integer>`（老形状里不在新形状的下标：录音台 [1,2,3]，唱机 [1]，刻录机 [2,3]）。
  - `MultiblockRules.trimLegacy(Cells w, MultiblockShape legacy, MultiblockShape now, BlockPos main, Direction f, Consumer<BlockPos> clear) -> int`：对每个 stale 下标，`w.isCell(p, f, i)` 为真才清（只清确实是本套的老格子），返回清掉的格数。
  - `MultiblockRules.siblingChanged`：`i >= s.size()` 时直接 `REMOVE_SELF`，不调 `mainOf`。`MultiblockBlock` 里所有拿 cell 下标算位置的地方（`updateShape`、`playerWillDestroy`、`getShape`、`tick`）对越界下标安全：形状为空、挖掉不掉落、变空气。
  - 三个主格方块实体 NBT 新增 `layout`（int）；`layout < 2` 时在服务端首次载入后排一次迁移：`trimLegacy(...)` 清老格子（`setBlock(p, AIR, UPDATE_ALL)`，不掉落），然后 `layout = 2`。录音台迁移时若清掉的格数 > 0，在主机位置 `Block.popResource` 2 个 `MONITOR_SPEAKER_ITEM`。新放下的方块直接 `layout = 2`。迁移幂等。
  - J2 单格旧录音台（没有 `multi` 标记）的旧逻辑（补格）删除：新 DESK 就是单格，`legacy` 只表示 `layout < 2`。
- 碰撞 / 选择框按预览尺寸：唱机约 16×7×12.5（贴底）、刻录机两格各自的箱体（控制箱 13×16、车床平台 ~4 高）、主机 16×12×16 以内按模型取。

- [ ] **Step 1: 写测试**
  - `MultiblockRulesTest.staleCellsPerDevice()`：断言三组 stale 下标如上。
  - `MultiblockRulesTest.trimLegacyClearsOnlyOwnCells()`：假 `Cells` 里老录音台 4 格齐全 → 清 3 格、返回 3；其中一格被别的方块占 → 只清 2 格。
  - `MultiblockRulesTest.staleCellRemovesSelf()`：`siblingChanged(w, DESK, pos, NORTH, 2) == REMOVE_SELF`，且不抛异常。
  - `DeviceLayoutMigrationTest`：录音台 `layout` 缺省（老存档）→ 迁移后 `layout == 2`、歌 UUID 不变、掉 2 音箱；再跑一次迁移不再掉；唱机迁移后唱片仍在；刻录机迁移后内容仍在。（用项目现有的方块实体 NBT 测试方式，见 `RecordingDeskMigrationTest`。）
  - `tools/test_multiblock.py`：每个设备方块状态对 CELL 全部取值都有变体，stale 下标指向 `empty_cell`。
- [ ] **Step 2: 运行确认失败**（新方法不存在 / 断言失败）。
- [ ] **Step 3: 实现** 形状、规则、方块安全处理、迁移、新模型接入（`gen_compact.py` 已有的 `record_player_deck` / `disc_burner_compact` / `recording_desk_host` 改名接管原 id），重新生成资源。
- [ ] **Step 4: 运行通过** Java 测试 + `python3 -m unittest tools.test_multiblock tools.test_gen_data tools.test_preview_sets`；两个加载器编译。
- [ ] **Step 5: 提交** `feat: 设备去家具，老存档迁移`。

### Task 3: 主机与音箱配对

**Files:**
- Create: `common/src/main/java/dev/riffcraft/block/SpeakerPairing.java`
- Modify: `RecordingDeskBlockEntity.java`（存 / 同步配对）、`RecordingDeskBlock.java`（放下、载入、拆掉时重算）、`MonitorSpeakerBlock.java`（放下 / 拆掉通知 2 格内主机）
- Test: `common/src/test/java/dev/riffcraft/block/SpeakerPairingTest.java`

**Interfaces:**
- Produces:
  - `record SpeakerPairing.Pair(@Nullable BlockPos left, @Nullable BlockPos right) { boolean complete(); }`
  - `static Pair SpeakerPairing.choose(BlockPos host, Direction facing, Collection<BlockPos> speakers, Collection<BlockPos> otherHosts)`：按 Global Constraints 的规则；`otherHosts` 用来判"这只音箱是否更靠近别的主机"（更近或同距且主机坐标字典序更小 → 不归我）。
  - `static double SpeakerPairing.lateral(BlockPos host, Direction facing, Vec3 p)`：p 相对主机中心在"右"轴（`facing.getClockWise()`，按方块朝向约定确认左右与玩家面对设备时一致）上的分量；Task 4 复用。
  - `RecordingDeskBlockEntity.speakers() -> SpeakerPairing.Pair`；NBT 键 `spkL` / `spkR`（长整型 BlockPos），在 `getUpdateTag` 里同步；变化时 `sendBlockUpdated`。
  - `RecordingDeskBlock.repair(ServerLevel, BlockPos host)`：扫 5×5×5 找音箱和其它主机，`choose`，存结果，给新配上的音箱设 `PAIRED=true`、掉出去的设 false（只在它没被别的主机配上时）。
  - `MonitorSpeakerBlock`：`onPlace` / `onRemove` 对 2 格内（同范围）所有主机调 `repair`。
- [ ] **Step 1: 写测试** `SpeakerPairingTest`：
  - `picksNearestEachSide()`：主机 (0,0,0) 朝 NORTH，音箱在 (−2,0,0)、(−1,0,0)、(2,0,0) → left=(−1,0,0)、right=(2,0,0)（先用 `lateral` 断言 NORTH 时 x 负为左，若方块约定相反则以"玩家面向设备正面时的左右"为准并在测试里写明）。
  - `ignoresDirectlyInFrontAndOutOfRange()`：(0,0,−1) 不算；(3,0,0) 不算；(1,2,−2) 算右。
  - `tieBreaksLexicographically()`：(−1,0,−1) 与 (−1,0,1) 同距 → 取 (−1,0,−1)。
  - `sharedSpeakerGoesToNearestHost()`：主机 A (0,0,0)、B (3,0,0)，音箱 (2,0,0) → 归 B，A 的 right 为空。
  - `removingSpeakerUnpairs()`：候选去掉右音箱后 `complete()==false`。
  - `lateralRotatesWithFacing()`：同一点在 NORTH / SOUTH 下符号相反、在 EAST 下用 z 轴。
- [ ] **Step 2: 运行确认失败。**
- [ ] **Step 3: 实现** 纯函数 + 方块实体存储同步 + 方块钩子。
- [ ] **Step 4: 运行通过** + 两个加载器编译。
- [ ] **Step 5: 提交** `feat: 录音台主机与监听音箱配对`。

### Task 4: 回放从音箱出声

**Files:**
- Modify: `common/src/main/java/dev/riffcraft/jam/client/RemoteMix.java`（`MixSource` 加 `default SpeakerRoute route() { return null; }`；混音循环对非空 route 分两路混）
- Create: `common/src/main/java/dev/riffcraft/jam/client/SpeakerRoute.java`
- Modify: `common/src/main/java/dev/riffcraft/jam/play/SongPlayback.java`（录音台来源的 Track 每次 `updateSoundPositions` 时算 route）、`SongPlaybacks.java` / `PlaybackClient.java`（把主机方块实体的 `speakers()` 和朝向传给录音台的回放；唱机不传）
- Test: `common/src/test/java/dev/riffcraft/jam/client/SpeakerRouteTest.java`、`RemoteMixTest`（已有则加）、`SongPlaybackTest`（已有则加）

**Interfaces:**
- Consumes: `SpeakerPairing.Pair`、`SpeakerPairing.lateral`（Task 3）；`ArmClient.linkedDesk()`、`ArmClient.arm()`（已有）。
- Produces:
  - `record SpeakerRoute(Vec3 left, Vec3 right, float gainL, float gainR, boolean unattenuated)`，`static SpeakerRoute of(Vec3 left, Vec3 right, double lateral, boolean unattenuated)` 按 Global Constraints 的声像公式算 gainL / gainR；音箱声源位置 = 音箱方块中心。
  - 混音：`route != null` 时，对 left、right 各做一次现有的"衰减 + 按听者方向声像"混音（各乘 gainL / gainR）；`unattenuated` 时 att = 1。route 为 null 时行为与现在完全一致（投影位置）。route 在主线程整体替换（volatile 引用），音频线程只读，零分配。
  - `unattenuated` = 本机玩家 `ArmClient.linkedDesk()` 等于这台主机且处于可录音 / 录音中（按 `ArmClient.arm()` 的状态判断，实施者读 `ArmState` 定具体字段）。
  - 路由切换（null ↔ 非空、音箱变化）用 Track 现有 RAMP（`RAMP_SAMPLES`）淡出旧、淡入新，不咔哒；不改 TransportClock 定位。
- [ ] **Step 1: 写测试**
  - `SpeakerRouteTest.centeredIsEqualPower()`：lateral 0 → gainL == gainR ≈ 0.7071。
  - `SpeakerRouteTest.fullLeftAtFourBlocks()`：lateral −4 和 −9 → gainL ≈ 1、gainR ≈ 0。
  - `RemoteMixTest.routeMixesFromBothSpeakers()`：一个只有左音箱有增益的 route，听者站在右音箱旁 → 输出来自左音箱方向（右声道 < 左声道按现有 pan 约定），且投影位置被忽略。
  - `RemoteMixTest.recorderHearsSpeakersUnattenuated()`：`unattenuated=true`、听者离音箱 20 格 → 输出幅度等于 1 格内时的幅度。
  - `SongPlaybackTest.routeSwitchRamps()`（或等价位置）：route 从 null 变非空的那一块，输出没有超过 RAMP 的阶跃（首样本幅度小于稳态）。
  - `SongPlaybackTest.recordPlayerIgnoresSpeakers()`：唱机来源始终 route == null。
- [ ] **Step 2: 运行确认失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行通过** + 两个加载器编译。
- [ ] **Step 5: 提交** `feat: 录音台回放从监听音箱出声`。

### Task 5: 插口位置、文档、预览、全量验证

**Files:**
- Modify: `RecordingDeskBlock.java` 的 `jackPosition` / `pickJack`（按新主机模型背面对齐；刻录机、唱机若有插口同理）
- Modify: `README.md`、`README.en.md`、`docs/ARCHITECTURE-AND-PORTING.md`、`docs/test-checklist-2026-11-28.md`（新增 S 段：放音箱配对 / 拆音箱 / 两台主机抢音箱 / 老存档迁移 / 录音者远处跟弹 / 唱机不变）、`docs/EXTENDING.md`（若提到形状）
- Modify: `docs/preview/`（用已批准的新预览替换 j3_desk_* / j3_record_player_* / j3_burner_* 并加 j3_monitor_speaker_*、j3_combo_*；旧家具预览删除）——用户已在 2026-12-21 批准这批美术
- Test: 现有插口测试（`RecordingDeskBlockTest` 里若有 jack 断言就更新数值）

- [ ] **Step 1: 更新插口测试的期望坐标**（主机背面中心，按模型背面 z 与高度取），运行确认失败。
- [ ] **Step 2: 实现插口位置**，运行通过。
- [ ] **Step 3: 写文档与清单 S 段**，中英文 README 一致。
- [ ] **Step 4: 生成并替换 docs/preview**（`python3 tools/gen_gear.py` 的预览流程），不要提交批准范围以外的新 PNG。
- [ ] **Step 5: 全量验证**：`./run-mac.sh clean :common:test :neoforge:compileJava :fabric:compileJava --console=plain -x :neoforge:downloadAssets` 全绿；`python3 -m unittest discover tools` 全绿；删 stray projection_ring；`git status` 干净。
- [ ] **Step 6: 提交** `docs: 设备改版文档、清单与预览`。
