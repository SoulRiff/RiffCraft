# 第 2 期：弹奏方式 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 左手吉他 + 右手拨片右键开始演奏；演奏时抱琴、右手随输入电平拨弦、不能移动、空格当踩钉；吉他按真人比例斜挎在身上；其他玩家能看到动作。

**Architecture:** 规则、动画曲线、踩钉目标、同步节流、服务端校验都做成不依赖 Minecraft 的纯类并用 JUnit 测；渲染用 NeoForge 的 `HumanoidModel.ArmPose` 枚举扩展（`enumextensions.json`）+ `IClientItemExtensions.getArmPose` 摆手臂，用玩家 `RenderLayer` 把吉他画在身上（模型自身的第三人称变换缩放为 0，避免重复绘制）；移动锁定用 `MovementInputUpdateEvent`；踩钉是一个只在演奏时生效的 `KeyMapping`（NeoForge 允许同键多绑定，非演奏时空格照常跳跃）；演奏状态 C2S 上报、服务端转发给附近玩家。

**Tech Stack:** Java 21 · NeoForge 21.1.77（Minecraft 1.21.1）· JUnit 5

**Spec:** `docs/superpowers/specs/2026-11-27-riffcraft-v2-design.md`（§6.2）

## Global Constraints

- 吉他放副手（左手），拨片放主手（右手）；手持拨片右键开始/停止，潜行也可停止。
- 演奏中 WASD、跳跃无效，可以转头；空格不跳跃，改为踩钉（键位可在原版"控制"里改，类别 RiffCraft）。
- 1 格 ≈ 1 米：电吉他全长约 1 格，木吉他约 1.05 格。
- 演奏状态同步：只同步"是否演奏 + 电平粗略值（0～15）"，最多每 4 tick 一次。
- 本期踩钉只做"按一下切换开/关"。规格里的"哇音按住踩下、松开回位"依赖第 4 期才有的哇音效果器，届时在踩钉逻辑里加按住/松开分支。
- 不新增玩家需要另装的依赖。
- 所有玩家可见文字提供 `zh_cn` 与 `en_us`，同步写入 `tools/gen_assets.py` 的 `LANG`。
- 项目不是 git 仓库，用户没要求提交：每个任务以 `g.sh clean build` 通过为检查点，不做 git commit。
- 构建命令 `g.sh` = `<scratchpad>/g.sh`。
- 纯逻辑类放在 `dev.riffcraft.client.play` / `dev.riffcraft.net` 下，**不得 import `net.minecraft.*`**（否则单元测试无法加载）。

## Review Focus

1. 演奏中换手、丢掉吉他或拨片、死亡、切维度 → 立即停止并解除移动锁定（Task 1 测试 + Task 5 手测）。
2. 踩钉绑定的效果器板被破坏、不在当前维度或距离 > 32 格 → 动作栏提示，不崩溃，服务端拒绝（Task 6 测试）。
3. 不在演奏时按空格 → 正常跳跃（Task 5 手测）。
4. 其他玩家下线或离开视野 → 他们的演奏状态过期清除，不会一直保持抱琴姿势（Task 3 测试）。
5. 伪造/越界的踩钉包（槽位越界、距离过远）→ 服务端拒绝（Task 6 测试）。

---

## File Structure

| 文件 | 职责 |
|---|---|
| `client/play/PlayRules.java` | 新建。根据双手物品判断能否开始/是否应停止（纯） |
| `client/play/StrumAnimator.java` | 新建。电平 + 时间 → 右臂角度（纯） |
| `client/play/FootswitchTarget.java` | 新建。踩钉目标（维度、坐标、槽位）的解析/格式化（纯） |
| `net/PlayStateThrottle.java` | 新建。演奏状态上报节流（纯） |
| `net/StompRules.java` | 新建。服务端踩钉包校验（纯） |
| `client/play/RemotePlayStates.java` | 新建。其他玩家的演奏状态缓存 + 过期（纯，键为 int 实体 id） |
| `item/PickItem.java` | 新建。拨片物品：右键开始/停止 |
| `item/GuitarItem.java` | 修改。普通右键改为提示，潜行接线行为保留到第 3 期 |
| `client/ClientAudio.java` | 修改。按 PlayRules 开始/停止；暴露本地电平 |
| `client/render/GuitarArmPoses.java` | 新建。两个 ArmPose 变换（按弦、拨弦）+ 物品客户端扩展 |
| `client/render/GuitarBodyLayer.java` | 新建。把吉他画在玩家身上 |
| `client/ClientEvents.java` | 修改。注册踩钉键位、客户端扩展、渲染层、移动锁定事件 |
| `net/ModNetwork.java` | 修改。新增 `PlayState`（C2S）、`PlayStateUpdate`（S2C）、`Stomp`（C2S） |
| `block/PedalboardBlockEntity.java`、`block/PedalboardBlock.java` | 修改。抽出 `toggleSlot(int)` 供空手右键和踩钉共用 |
| `client/screen/PedalboardScreen.java` | 修改。每个槽位加"绑定踩钉"按钮 |
| `ClientConfig.java` | 修改。`FOOTSWITCH_TARGET`（String，默认 `""`） |
| `META-INF/enumextensions.json`、`META-INF/neoforge.mods.toml` | 新建/修改。注册两个 ArmPose |
| `tools/guitar_display.py`、`tools/gen_accessories.py` | 新建。吉他显示变换（第三人称缩放 0）与拨片资源 |
| `src/test/java/dev/riffcraft/{client/play,net}/*Test.java` | 新建。单元测试 |

---

### Task 1: 开始/停止规则 + 拨片物品

**Files:** Create `client/play/PlayRules.java`、`item/PickItem.java`、`tools/gen_accessories.py`；Modify `item/GuitarItem.java`、`client/ClientAudio.java`、`ModRegistry.java`、lang；Test `client/play/PlayRulesTest.java`

**Interfaces:**
- Produces:
  - `enum PlayRules.Verdict { OK, NEED_PICK_IN_MAIN_HAND, GUITAR_MUST_BE_OFFHAND, NO_GUITAR }`
  - `static Verdict PlayRules.check(boolean mainIsPick, boolean mainIsGuitar, boolean offIsGuitar)`
  - `static boolean PlayRules.mustStop(boolean playing, Verdict v, boolean dead, boolean dimensionChanged)`
  - `ModRegistry.PICK : DeferredItem<PickItem>`（id `pick`）
  - `ClientAudio.toggle()` 只在 `check(...) == OK` 时开始；`ClientAudio.localLevel(): float`（0～1，由 `ENGINE.inputPeak()` 平滑得出）

- [ ] **Step 1: 失败的测试** `PlayRulesTest`：
  - `check(true, false, true) == OK`
  - `check(false, false, true) == NEED_PICK_IN_MAIN_HAND`
  - `check(false, true, false) == GUITAR_MUST_BE_OFFHAND`
  - `check(true, false, false) == NO_GUITAR`
  - `mustStop(true, NEED_PICK_IN_MAIN_HAND, false, false) == true`；`mustStop(true, OK, true, false) == true`；`mustStop(true, OK, false, true) == true`；`mustStop(true, OK, false, false) == false`；`mustStop(false, NO_GUITAR, false, false) == false`
- [ ] **Step 2:** `g.sh test`，预期编译失败。
- [ ] **Step 3:** 实现 `PlayRules`。
- [ ] **Step 4:** `g.sh test`，预期 PASS。
- [ ] **Step 5:** 实现 `PickItem`（`use`：客户端调用 `ClientAccess.togglePlaying()`，非 OK 时在动作栏显示对应提示）；`GuitarItem.use` 非潜行时只显示提示 `message.riffcraft.hold_hint`；`ClientAudio.tick()` 每 tick 用 `PlayRules` 判断，`mustStop` 时 `stop()`（死亡用 `player.isDeadOrDying()`，维度变化用上一 tick 记录的 `level.dimension()` 比较）。拨片加入创造物品栏（紧跟吉他之后）。
- [ ] **Step 6:** `tools/gen_accessories.py`（复用 `gen_assets` 工具函数，只写拨片资源）：拨片模型为 1 个 0.2 厚的圆角三角形（用 3 段阶梯元素近似），贴图橙色（Tortex 0.60 的颜色 `(232,120,40)`），`gui`/`ground`/`firstperson`/`thirdperson` 变换使其在手里约 3 厘米大。
- [ ] **Step 7:** lang：`item.riffcraft.pick`（拨片 / Guitar Pick）、`message.riffcraft.need_pick`（右手拿拨片右键开始演奏 / Hold a pick in your main hand and right-click to play）、`message.riffcraft.guitar_offhand`（把吉他放在左手（副手） / Put the guitar in your off hand）、`message.riffcraft.no_guitar`（左手没有吉他 / No guitar in your off hand）、`message.riffcraft.hold_hint`（左手拿吉他，右手拿拨片右键开始演奏 / Guitar in off hand, pick in main hand, then right-click）。
- [ ] **Step 8:** `g.sh clean build`，预期通过。

### Task 2: 拨弦动画曲线 + 手臂姿势 + 身上的吉他

**Files:** Create `client/play/StrumAnimator.java`、`client/render/GuitarArmPoses.java`、`client/render/GuitarBodyLayer.java`、`src/main/resources/META-INF/enumextensions.json`、`tools/guitar_display.py`；Modify `META-INF/neoforge.mods.toml`、`client/ClientEvents.java`、所有吉他物品模型的 `display`；Test `StrumAnimatorTest.java`

**Interfaces:**
- Consumes: Task 1 `ClientAudio.localLevel()`、`PlayRules`
- Produces:
  - `static float StrumAnimator.armPitch(float level, double timeSeconds)`：返回右臂 xRot 偏移（弧度）。`level < 0.02` 时返回常量 `REST = -0.35f`（手停在弦上方）；否则 `REST + amplitude * sin(2π * rate * t)`，`amplitude = 0.12 + 0.33 * min(1, level*3)`，`rate = 3 + 5 * min(1, level*3)`（Hz）。
  - ArmPose 名称：`RIFFCRAFT_FRET`（按弦，左臂）、`RIFFCRAFT_STRUM`（拨弦，右臂），构造参数 `(boolean twoHanded=false, IArmPoseTransformer)`，变换器分别为 `GuitarArmPoses.FRET` 与 `GuitarArmPoses.STRUM`（`public static final IArmPoseTransformer` 字段）。
  - `float GuitarArmPoses.levelOf(LivingEntity e)`：本地玩家用 `ClientAudio.localLevel()`，其他玩家用 Task 3 的 `RemotePlayStates`（Task 3 之前返回 0）。
  - `boolean GuitarArmPoses.isPlaying(LivingEntity e)`：同上。

`enumextensions.json`：
```json
{
  "entries": [
    {"enum": "net/minecraft/client/model/HumanoidModel$ArmPose", "name": "RIFFCRAFT_FRET",
     "constructor": "(ZLnet/neoforged/neoforge/client/IArmPoseTransformer;)V",
     "parameters": {"class": "dev/riffcraft/client/render/GuitarArmPoses", "field": "FRET_PARAMS"}},
    {"enum": "net/minecraft/client/model/HumanoidModel$ArmPose", "name": "RIFFCRAFT_STRUM",
     "constructor": "(ZLnet/neoforged/neoforge/client/IArmPoseTransformer;)V",
     "parameters": {"class": "dev/riffcraft/client/render/GuitarArmPoses", "field": "STRUM_PARAMS"}}
  ]
}
```
（`FRET_PARAMS`/`STRUM_PARAMS` 是 `EnumProxy<HumanoidModel.ArmPose>`，按 NeoForge 21.1 枚举扩展的写法；若该版本要求 `parameters` 为列表形式，按 javap 出来的 `ExtensionInfo` 调整并在台账记录。）`neoforge.mods.toml` 的 `[[mods]]` 下加 `enumExtensions="META-INF/enumextensions.json"`。

姿势与渲染（初始值，Task 5 手测时微调）：
- 按弦（左臂，副手吉他，演奏中）：`xRot = -1.05`、`yRot = 0.75`、`zRot = 0`。
- 拨弦（右臂，主手拨片，演奏中）：`xRot = StrumAnimator.armPitch(...)`、`yRot = -0.25`。
- 非演奏时两种物品都返回 `ArmPose.ITEM`（原版姿势）。
- `GuitarBodyLayer`：玩家任一手拿 `GuitarItem` 时，在 `body.translateAndRotate` 之后：`translate(0.02, 0.62, -0.22)` → `rotateZ(58°)`（琴颈指向左上）→ 演奏中额外 `rotateX(-8°)` 让琴身贴近身体 → `scale(0.57)` → `ItemRenderer.renderStatic(stack, ItemDisplayContext.NONE, ...)`。模型长 28 单位 × 0.57 ≈ 1 格。
- 吉他模型 `display` 的 `thirdperson_righthand/lefthand` 改为 `scale [0,0,0]`（避免手里再画一把）；`tools/guitar_display.py` 提供 `GUITAR_DISPLAY` 字典，`gen_acoustic.py` 引用它，`guitar_st.json` 用同一脚本一次性补丁（不全量重跑 `gen_assets.py`，原因见第 1 期台账）。
- 第一人称：吉他在副手且演奏中时，`applyForgeHandTransform` 把吉他放在画面左下、琴颈斜向左上（初始：`translate(-0.35, -0.45, -0.75)`、`rotateZ(55°)`、`rotateY(15°)`、`scale(0.6)`），返回 true。

- [ ] **Step 1: 失败的测试** `StrumAnimatorTest`：
  - `armPitch(0f, 1.234) == -0.35f`
  - 对 `level=1`，在 1 秒内按 1 ms 取样：最大值 − 最小值 ≈ `2*0.45`（容差 0.02）
  - `level=0.05` 的振幅小于 `level=1` 的振幅
- [ ] **Step 2:** `g.sh test` 预期失败 → **Step 3** 实现 → **Step 4** 预期 PASS。
- [ ] **Step 5:** 实现 `GuitarArmPoses`、`GuitarBodyLayer`、enum 扩展与 mods.toml；在 `ClientEvents` 用 `RegisterClientExtensionsEvent` 给所有 `GuitarItem` 和 `PICK` 注册扩展，用 `EntityRenderersEvent.AddLayers` 给 `getSkins()` 的每种皮肤加 `GuitarBodyLayer`。
- [ ] **Step 6:** 更新吉他模型 display（脚本 + 重新运行 `gen_acoustic.py`）。
- [ ] **Step 7:** `g.sh clean build` 通过；`runClient` 启动到主菜单，日志无 enum extension 或 RiffCraft 错误。

### Task 3: 演奏状态同步

**Files:** Create `net/PlayStateThrottle.java`、`client/play/RemotePlayStates.java`；Modify `net/ModNetwork.java`、`client/ClientAudio.java`、`client/render/GuitarArmPoses.java`；Test `PlayStateThrottleTest.java`、`RemotePlayStatesTest.java`

**Interfaces:**
- Produces:
  - `PlayStateThrottle`：`boolean shouldSend(boolean playing, int level, long tick)`。播放状态变化时立刻发送；电平（0～15）变化且距上次发送 ≥ 4 tick 时发送；否则不发。
  - `RemotePlayStates`：`void put(int entityId, boolean playing, int level, long tick)`、`boolean playing(int entityId, long tick)`、`float level(int entityId, long tick)`（0～1）、`void expire(long tick)`（删除 40 tick 未更新的条目）、`void clear()`。
  - 网络：`PlayState(boolean playing, byte level)` C2S；`PlayStateUpdate(int entityId, boolean playing, byte level)` S2C，服务端收到 `PlayState` 后用 `PacketDistributor.sendToPlayersTrackingEntity(player, ...)` 转发。演奏中客户端至少每 20 tick 重发一次当前状态（防过期）。

- [ ] **Step 1: 失败的测试**：
  - `shouldSend(true, 3, 0) == true`；同状态同电平 `shouldSend(true, 3, 1) == false`；电平变化但只隔 2 tick `shouldSend(true, 5, 2) == false`；隔 4 tick `shouldSend(true, 5, 4) == true`；`shouldSend(false, 5, 5) == true`（状态变化立刻发）。
  - `RemotePlayStates`：`put(7, true, 15, 100)` 后 `playing(7, 110) == true`、`level(7,110) == 1.0f`；`expire(141)` 后 `playing(7, 141) == false`；`clear()` 后为空。
- [ ] **Step 2～4:** 失败 → 实现 → 通过。
- [ ] **Step 5:** 接入网络与 `GuitarArmPoses.levelOf/isPlaying`；客户端登出（`ClientPlayerNetworkEvent.LoggingOut`）时 `clear()`，每 tick `expire`。
- [ ] **Step 6:** `g.sh clean build` 通过。

### Task 4: 移动锁定

**Files:** Modify `client/ClientEvents.java`（或新建 `client/play/MovementLock.java` 订阅事件）

**Interfaces:** Consumes `ClientAudio.isPlaying()`。

- [ ] **Step 1:** 订阅 `MovementInputUpdateEvent`：演奏中先读取 `input.shiftKeyDown`，为 true 则调用 `ClientAudio.stop()` 并提示 `message.riffcraft.stop`；否则把 `forwardImpulse`、`leftImpulse` 设 0，`up/down/left/right/jumping/shiftKeyDown` 设 false。
- [ ] **Step 2:** `g.sh clean build` 通过（行为在 Task 5 手测）。

### Task 5: 踩钉键位 + 手测姿势/锁定

**Files:** Create `client/play/FootswitchTarget.java`；Modify `client/ClientEvents.java`、`ClientConfig.java`、lang；Test `FootswitchTargetTest.java`

**Interfaces:**
- Produces:
  - `record FootswitchTarget(String dimension, int x, int y, int z, int slot)`；`static Optional<FootswitchTarget> parse(String)`（格式 `dimension|x|y|z|slot`，任何字段非法返回 empty）；`String format()`。
  - `KeyMapping ClientEvents.FOOTSWITCH`：名 `key.riffcraft.footswitch`，默认 `GLFW_KEY_SPACE`，类别 `key.categories.riffcraft`，冲突上下文为自定义 `IKeyConflictContext`：`isActive()` = `ClientAudio.isPlaying()`，`conflicts(other)` = `other == this`。
  - 演奏中 `FOOTSWITCH.consumeClick()` 为 true 时：解析 `ClientConfig.FOOTSWITCH_TARGET`；空或非法 → 动作栏 `message.riffcraft.footswitch_unbound`；维度不同或距离 > 32 → `message.riffcraft.footswitch_far`；否则发 `Stomp`（Task 6）。

- [ ] **Step 1: 失败的测试**：`parse("minecraft:overworld|10|64|-5|2")` 得到对应字段；`format()` 往返一致；`parse("")`、`parse("a|b|c")`、`parse("minecraft:overworld|1|2|3|-1")` 均为 empty。
- [ ] **Step 2～4:** 失败 → 实现 → 通过。
- [ ] **Step 5:** 注册键位与处理逻辑；lang：`key.riffcraft.footswitch`（踩钉 / Footswitch）、`message.riffcraft.footswitch_unbound`（踩钉还没绑定：潜行右键效果器板，在界面里点"绑定踩钉" / Footswitch not bound: sneak-right-click a pedalboard and press "Bind footswitch"）、`message.riffcraft.footswitch_far`（绑定的效果器板太远或不在这个维度 / The bound pedalboard is too far away or in another dimension）。
- [ ] **Step 6:** `g.sh clean build` 通过。
- [ ] **Step 7: 手测**（`runClient`，创造模式）：左手吉他右手拨片右键开始 → F5 看到抱琴、右手随弹奏强弱摆动、吉他约 1 格长斜挎在身上；WASD/空格不移动不跳；潜行停止；不演奏时空格正常跳；换手/扔掉拨片立即停止。姿势数值不合适就在 `GuitarArmPoses`/`GuitarBodyLayer` 里调整，并截图（F2）给用户确认。

### Task 6: 踩钉生效（服务端）+ 效果器板绑定按钮

**Files:** Create `net/StompRules.java`；Modify `net/ModNetwork.java`、`block/PedalboardBlockEntity.java`、`block/PedalboardBlock.java`、`client/screen/PedalboardScreen.java`、lang；Test `StompRulesTest.java`

**Interfaces:**
- Consumes: Task 5 `FootswitchTarget`
- Produces:
  - `static boolean StompRules.valid(double distanceSq, int slot, int slotCount, boolean sameDimension)`：`sameDimension && distanceSq <= 32*32 && slot >= 0 && slot < slotCount`。
  - `Stomp(BlockPos pos, int slot)` C2S；服务端：`StompRules.valid` 通过且该位置是 `PedalboardBlockEntity` 且槽位有效果器 → `be.toggleSlot(slot)`（和空手右键踩开关同一段逻辑，含音效与方块更新）。
  - `PedalboardScreen`：每个槽位下方一个小按钮"绑定踩钉 / Bind"，点击把 `FootswitchTarget(当前维度, 板坐标, 槽位).format()` 写入 `ClientConfig.FOOTSWITCH_TARGET` 并保存；已绑定的槽位按钮显示为"✔ 已绑定 / ✔ Bound"。

- [ ] **Step 1: 失败的测试**：`valid(100, 0, 3, true) == true`；`valid(33*33, 0, 3, true) == false`；`valid(100, 3, 3, true) == false`；`valid(100, -1, 3, true) == false`；`valid(100, 0, 3, false) == false`。
- [ ] **Step 2～4:** 失败 → 实现 → 通过。
- [ ] **Step 5:** 抽出 `PedalboardBlockEntity.toggleSlot(int slot): boolean`，`useWithoutItem` 改为调用它；实现 `Stomp` 处理与界面按钮；lang `gui.riffcraft.bind_footswitch`、`gui.riffcraft.footswitch_bound`。
- [ ] **Step 6:** `g.sh clean build` 通过。
- [ ] **Step 7: 手测**：绑定一个槽位 → 演奏中按空格，该效果器 LED 和声音切换；破坏效果器板后按空格有提示不崩溃。

### Task 7: 交付

- [ ] **Step 1:** `g.sh clean build`，全部单元测试通过。
- [ ] **Step 2:** `runClient` 日志无 RiffCraft 错误。
- [ ] **Step 3:** 请用户实际试：动作、比例、拨片、移动锁定、空格踩钉、按 ESC 停止。
