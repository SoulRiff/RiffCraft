# 第 3 期：效果器板尺寸 + 实体连接线 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 效果器可以单独放在地上；效果器板有小/中/大三种（3/6/10 个）；用看得见、能打掉、有长度上限的线把吉他、效果器、效果器板、箱头、箱体连起来；无线接收器免拉线；信号断了在动作栏说清楚哪里断了。

**Architecture:** 信号路径解析、接口规则、插口选择、板子槽位布局都是不依赖 Minecraft 的纯类（JUnit 测）。每根线是一个 `CableEntity`（两端各是"方块位置 + 插口"或"玩家 UUID"），服务端检查长度和端点并在失效时掉落；客户端按实体两端画下垂曲线。客户端每 tick 收集附近的线，交给 `SignalGraph` 解析出"吉他 → …… → 箱头"的效果器顺序，生成 `ChainConfig`。原来"潜行右键插线"的 `GuitarLink` 机制删除。

**Tech Stack:** Java 21 · NeoForge 21.1.77 · JUnit 5

**Spec:** `docs/superpowers/specs/2026-11-27-riffcraft-v2-design.md` §6.3

## Global Constraints

- 插口：吉他（玩家）1 个输出；效果器、效果器板各 1 输入 1 输出；箱头 1 输入 + 1 音箱输出；箱体 1 音箱输入；无线接收器 1 输出。
- 线：乐器线 3 m（上限 8 格）、乐器线 6 m（上限 16 格）、跳线（上限 2 格）、音箱线（上限 6 格，只能接 音箱输出→音箱输入）。乐器线/跳线只能接 输出→输入。
- 一个插口只能插一根线；输出只能接输入；类型不符拒绝并提示。
- 断开：左键打线 → 掉落成物品；超过上限或端点方块被破坏 → 掉落。
- 箱头放在同朝向箱体正上方仍自动组成音箱（保留），音箱线是另一种组法。
- 无线接收器：手持吉他右键接收器配对；距离上限 32 格，超出时动作栏提示信号丢失、无声。
- 效果器板：小 3 个（1×1）、中 6 个（2×1）、大 10 个（3×1）；板内效果器按槽位顺序串联（槽位 0 靠近输入插口），自动画短跳线。
- 电吉他没接到箱头 → 无声并提示"没接音箱"；木吉他没接线 → 干声。
- 品牌致敬名在第 4 期统一做；本期物品名用中性名（小型/中型/大型效果器板、3 米乐器线 等）。
- 不新增依赖；所有文字 `zh_cn` + `en_us` 并同步 `tools/gen_assets.py` 的 `LANG`；不做 git commit，检查点 = `g.sh clean build`。
- 纯逻辑类放 `dev.riffcraft.signal`，不得 import `net.minecraft.*`。

## Review Focus

1. 接成环（A→B→A）或从输出接回自己的输入 → 解析不死循环，提示"接成了环"（Task 1 测试）。
2. 线的一端所在方块被破坏、区块卸载、玩家下线/死亡 → 线掉落或在下次加载时清理，不留下悬空线，不崩溃（Task 4 手测 + Task 3 测试）。
3. 两根线插同一个插口（包括并发点击）→ 第二根被拒绝（Task 2 测试 + 服务端在放置时再查一次）。
4. 效果器板被破坏时板上的效果器全部掉落；多格板任一部分被破坏，整块拆除不留残块（Task 5 手测）。
5. 无线接收器超出 32 格或被拆除 → 提示信号丢失，不崩溃；同时又插着线时以线为准（Task 1 测试）。

---

## File Structure

| 文件 | 职责 |
|---|---|
| `signal/Jack.java` | 新建。`enum Jack { IN, OUT, SPEAKER_IN, SPEAKER_OUT }` |
| `signal/CableType.java` | 新建。四种线：最大长度、可接的插口（纯） |
| `signal/JackRules.java` | 新建。某种线能否连接两个插口（纯） |
| `signal/JackPicker.java` | 新建。按点击位置选插口（纯） |
| `signal/BoardLayout.java` | 新建。三种板子的槽位坐标与输入/输出插口位置（纯） |
| `signal/SignalGraph.java` | 新建。节点/边 → 有序路径或具体错误（纯） |
| `entity/CableEntity.java` | 新建。连接线实体 |
| `client/render/CableRenderer.java` | 新建。画下垂曲线 + 插头 |
| `item/CableItem.java` | 新建。拉线 |
| `block/PedalBlock.java`、`block/PedalBlockEntity.java` | 新建。放在地上的效果器 |
| `block/WirelessReceiverBlock.java` | 新建。无线接收器 |
| `block/PedalboardBlock.java`、`PedalboardBlockEntity.java`、`client/render/PedalboardRenderer.java`、`menu/PedalboardMenu.java`、`client/screen/PedalboardScreen.java` | 修改。三种尺寸、多格结构、按 `BoardLayout` 布局 |
| `block/AmpHeadBlockEntity.java` | 修改。箱体数 = 堆叠的 + 音箱线连的 |
| `item/GuitarItem.java`、`item/GuitarLink.java` | 修改/删除。去掉潜行插线；新增 `wireless_pair` 数据组件 |
| `item/PedalItem.java` | 修改。右键地面放置效果器方块 |
| `client/ClientAudio.java` | 修改。用 `SignalGraph` 生成信号链 + 断线提示 |
| `client/screen/PedalScreen.java`、`net/ModNetwork.java` | 修改。地上效果器的旋钮调节与踩钉 |
| `ModRegistry.java`、lang、`tools/gen_accessories.py` | 修改。注册与资源 |

---

### Task 1: 信号图解析（纯逻辑）

**Files:** Create `signal/SignalGraph.java`；Test `signal/SignalGraphTest.java`

**Interfaces:**
- Produces:
  - `enum NodeKind { GUITAR, RECEIVER, PEDAL, BOARD, AMP }`
  - `record Node(NodeKind kind, long id)`（`id` 用 `BlockPos.asLong()`；吉他用玩家实体 id）
  - `record Edge(Node from, Node to)`（from 的输出 → to 的输入）
  - `sealed interface Result`：`Ok(List<Node> path)`（从吉他/接收器之后到箱头之前的节点，按信号顺序，最后一个是 AMP 节点单独放在 `Ok.amp()`）、`Error(Reason reason, Node at)`
  - `enum Reason { NO_CABLE_FROM_GUITAR, DEAD_END, LOOP, NO_AMP, WIRELESS_OUT_OF_RANGE }`
  - `static Result SignalGraph.resolve(Node guitar, Collection<Edge> edges, Optional<Node> pairedReceiver, boolean receiverInRange)`：从吉他出发；吉他没有出线时若有配对接收器且在范围内，从接收器继续；沿边走，到 AMP 结束；某节点没有出线 → `DEAD_END(at)`；重复访问 → `LOOP(at)`；吉他没线且没接收器 → `NO_CABLE_FROM_GUITAR`；有接收器但超范围 → `WIRELESS_OUT_OF_RANGE`。

- [ ] **Step 1: 失败的测试**（每条一个测试方法）：
  - 吉他→踏板A→板B→箱头C：`Ok([A,B])`，amp=C
  - 吉他直连箱头：`Ok([])`
  - 吉他→A，A 无出线：`Error(DEAD_END, A)`
  - 吉他→A→B→A：`Error(LOOP, A)`
  - 没有任何边、无接收器：`Error(NO_CABLE_FROM_GUITAR, guitar)`
  - 吉他没线、接收器 R 在范围内、R→C(amp)：`Ok([])`
  - 同上但 `receiverInRange=false`：`Error(WIRELESS_OUT_OF_RANGE, R)`
  - 吉他有线又有接收器：走线，不走接收器
  - 走到不是 AMP 但也没有出边的 RECEIVER/BOARD 末端：`DEAD_END`
- [ ] **Step 2:** `g.sh test` 预期编译失败 → **Step 3** 实现 → **Step 4** 预期 PASS。

### Task 2: 插口、线种类、选插口、板子布局（纯逻辑）

**Files:** Create `signal/{Jack,CableType,JackRules,JackPicker,BoardLayout}.java`；Test 对应 `*Test.java`

**Interfaces:**
- `enum CableType { INSTRUMENT_3M(8), INSTRUMENT_6M(16), PATCH(2), SPEAKER(6) }`，`double maxLength()`，`boolean speaker()`
- `static boolean JackRules.canConnect(CableType t, Jack a, Jack b)`：非音箱线：一端 OUT 一端 IN（顺序无关）；音箱线：一端 SPEAKER_OUT 一端 SPEAKER_IN。
- `static boolean JackRules.free(Jack j, long pos, Collection<long[]> occupied)`：`occupied` 元素为 `{pos, jack.ordinal()}`；该插口已被占用返回 false。
- `static Jack JackPicker.forPedal(double localX)`：效果器正面朝向玩家时，`localX`（0～1，玩家视角从左到右）≥ 0.5 → IN（右侧输入，和真实效果器一致），否则 OUT。
- `static Jack JackPicker.forAmp(boolean speakerCable)`：音箱线 → SPEAKER_OUT，否则 IN。
- `enum BoardSize { SMALL(3,1), MEDIUM(6,2), LARGE(10,3) }`（槽位数、占几格宽）
- `static double[][] BoardLayout.slots(BoardSize s)`：每个槽位中心（以整块板为 0～width 的局部 x，z 0～1），槽位均匀分布、槽位 0 最靠近输入端（局部 x 最大）。
- `static double BoardLayout.inputX(BoardSize s)` = width − 0.05，`outputX` = 0.05。

- [ ] **Step 1: 失败的测试**：
  - `canConnect(INSTRUMENT_3M, OUT, IN)`、`(…, IN, OUT)` 为 true；`(INSTRUMENT_3M, OUT, OUT)` false；`(SPEAKER, SPEAKER_OUT, SPEAKER_IN)` true；`(SPEAKER, OUT, IN)` false；`(PATCH, SPEAKER_OUT, SPEAKER_IN)` false。
  - `free(IN, 5, [{5, IN}])` false；`free(OUT, 5, [{5, IN}])` true。
  - `forPedal(0.8) == IN`、`forPedal(0.2) == OUT`；`forAmp(true) == SPEAKER_OUT`。
  - `slots(SMALL).length == 3`、`slots(MEDIUM).length == 6`、`slots(LARGE).length == 10`；每种尺寸 `slots[0][0] > slots[n-1][0]`；所有 x 在 (0, width) 内且相邻间距 ≥ 0.25。
- [ ] **Step 2～4:** 失败 → 实现 → 通过。

### Task 3: 连接线实体 + 渲染 + 拉线物品

**Files:** Create `entity/CableEntity.java`、`client/render/CableRenderer.java`、`item/CableItem.java`；Modify `ModRegistry.java`、`client/ClientEvents.java`、lang、`tools/gen_accessories.py`；Test `signal/CableEndTest.java`

**Interfaces:**
- Consumes: Task 2 `CableType`、`Jack`、`JackRules`
- Produces:
  - `record CableEnd(long pos, Jack jack, Optional<UUID> player)`（纯，放 `signal` 包）：`static CableEnd block(long pos, Jack j)`、`static CableEnd player(UUID id)`；`boolean isPlayer()`。测试：同一方块同插口 equals；玩家端 `isPlayer()`。
  - `CableEntity`：同步数据 `END_A`、`END_B`（`CompoundTag` 序列化的 `CableEnd`）、`TYPE`（`CableType` ordinal）；`noPhysics = true`、不受重力；位置 = 两端中点下方 0.3（下垂点），碰撞箱 0.25×0.25×0.25，`isPickable() = true`；`hurt(...)` → 在中点掉落对应 `CableItem` 并 `discard()`；服务端每 10 tick 检查：两端仍有对应插口的方块（玩家端：玩家在线、同维度、副手是吉他）、两端距离 ≤ `maxLength`，否则掉落 + `discard()`；存档读写两端和类型。
  - `CableEntity.endPosition(CableEnd e, Level l): Optional<Vec3>`：方块端 = 方块中心 + 插口偏移（效果器：输入在右侧、输出在左侧，按朝向换算；板子：按 `BoardLayout.inputX/outputX`；箱头输入在正面右下，音箱输出在背面；箱体音箱输入在背面；接收器输出在正面）；玩家端 = 玩家右胯位置（`position + (0, 0.9, 0)` 再向右偏 0.25）。
  - `CableRenderer`：两端之间 16 段，下垂 = `0.15 * 长度`（抛物线近似悬链线），宽 0.04 的四边形带，乐器线黑色、跳线随机鲜艳色（按实体 id 取色）、音箱线粗 1.5 倍深灰；两端各画一个 0.06 的银色插头方块。
  - `CableItem(CableType type)`：数据组件 `cable_start`（`CableEnd`，可选）。
    - 右键方块：方块没有插口 → 忽略；按方块类型选插口（效果器 `JackPicker.forPedal`、板子按点击位置离输入端近还是输出端近、箱头 `forAmp(type.speaker())`、箱体 SPEAKER_IN、接收器 OUT）；没有 `cable_start` → 记录为起点并在动作栏显示"已插入：<设备> 的 <插口>"；有起点 → 检查 `JackRules.canConnect`、两个插口都空闲、距离 ≤ 上限 → 生成实体、消耗 1 个、清除起点；否则动作栏说明原因（类型不符/插口已占用/太远）。
    - 右键空气且副手是吉他：作为"吉他输出"端（起点或终点，规则同上）。
    - 潜行右键空气：清除起点。
  - 物品：`instrument_cable_3m`、`instrument_cable_6m`、`patch_cable`、`speaker_cable`；模型为一卷线（生成器画圆环），颜色区分。
- [ ] **Step 1:** `CableEndTest` 失败 → 实现 `CableEnd` → 通过。
- [ ] **Step 2:** 实现实体、渲染、物品与注册（`EntityType` 用 `MobCategory.MISC`，`clientTrackingRange(10)`，`updateInterval(20)`）。
- [ ] **Step 3:** `g.sh clean build` 通过。

### Task 4: 地上的效果器 + 无线接收器 + 箱头/箱体插口

**Files:** Create `block/PedalBlock.java`、`block/PedalBlockEntity.java`、`block/WirelessReceiverBlock.java`、`client/render/PedalBlockRenderer.java`；Modify `item/PedalItem.java`、`item/GuitarItem.java`、`block/AmpHeadBlockEntity.java`、`client/screen/PedalScreen.java`、`net/ModNetwork.java`、`ModRegistry.java`、lang；Delete `item/GuitarLink.java`（及 `GUITAR_LINK` 组件）

**Interfaces:**
- `PedalBlockEntity`：存一个效果器 `ItemStack`（类型 + 设置）；`toggle(): boolean`（同板子槽位的切换逻辑与音效）；破坏时掉落该物品（保留设置）。
- `PedalItem.useOn`：点击方块顶面且目标不是效果器板 → 在上方放置 `PedalBlock`（朝向玩家），消耗物品；在效果器板上 → 原有装板逻辑。
- `PedalBlock`：空手右键 → `toggle()`；潜行空手右键 → 打开 `PedalScreen` 的方块模式（新增 `PedalBlockParam(BlockPos, int index, float value)` C2S，服务端校验距离 ≤ 8）；`PedalScreen` 方块模式也有"绑定踩钉"按钮（`FootswitchTarget` 的 slot 写 0，服务端 `Stomp` 遇到 `PedalBlockEntity` 时直接 `toggle()`）。
- `WirelessReceiverBlock`：手持吉他（任一手）右键 → 吉他写入数据组件 `wireless_pair`（`BlockPos`），动作栏"已配对"；无方块实体。
- `GuitarItem`：删除潜行插线/拔线；悬停提示改为显示无线配对状态与"用连接线把吉他接到效果器或箱头"。
- `AmpHeadBlockEntity.countCabinets()`：堆叠箱体数 + 从本箱头 SPEAKER_OUT 出发的音箱线另一端的箱体数（最多合计 2）。

- [ ] **Step 1:** 实现以上；lang 新增所有方块/物品/提示键。
- [ ] **Step 2:** `g.sh clean build` 通过。

### Task 5: 三种尺寸的效果器板（多格）

**Files:** Modify `block/PedalboardBlock.java`、`PedalboardBlockEntity.java`、`client/render/PedalboardRenderer.java`、`menu/PedalboardMenu.java`、`client/screen/PedalboardScreen.java`、`ModRegistry.java`、lang、生成器（板子模型按宽度生成 1/2/3 格三套）

**Interfaces:**
- Consumes: Task 2 `BoardSize`、`BoardLayout`
- `PedalboardBlock` 新增方块状态 `PART`（0～width−1，0 号为主块，带方块实体）；放置时检查朝向右侧（从玩家看）连续 width 格可放，否则失败并提示"空间不够"；破坏任一部分 → 拆除全部部分、主块掉落板子物品和所有效果器；交互、碰撞箱按部分各自返回；非主块的交互转发给主块。
- 注册 `pedalboard_small`、`pedalboard_medium`、`pedalboard_large`；槽位数分别 3/6/10；`PedalboardMenu`/`Screen` 按槽位数排两行（>6 时）；踩钉绑定按钮跟随槽位。
- 渲染：效果器位置来自 `BoardLayout.slots`，相邻效果器之间画短跳线（复用 `CableRenderer` 的带状绘制，固定下垂 0.02）。

- [ ] **Step 1:** 实现；`g.sh clean build` 通过。
- [ ] **Step 2: 手测**：三种板子都能放、装满、拆除时全部掉落；空间不够时提示。

### Task 6: 客户端用信号图生成信号链 + 断线提示

**Files:** Modify `client/ClientAudio.java`；Create `client/SignalScan.java`

**Interfaces:**
- Consumes: Task 1 `SignalGraph`、Task 3 `CableEntity`、Task 4/5 方块实体
- `SignalScan.scan(Player p): SignalGraph.Result + 各节点对应的方块实体`：取玩家 48 格内所有 `CableEntity`，把每根线转成 `Edge`（玩家端 = 本地玩家的 GUITAR 节点；按插口方向确定 from/to）；`pairedReceiver` 来自副手吉他的 `wireless_pair`，`receiverInRange` = 距离 ≤ 32 且方块仍是接收器。
- `ClientAudio.build()`：`Ok` → 按路径展开效果器（板子按槽位顺序展开其中开着/关着的效果器），箱头参数与声像沿用原逻辑；`Error` → 电吉他静音、木吉他干声（`hasAmp=false`，增益正常）；每 40 tick 最多提示一次，内容按原因：
  - `NO_CABLE_FROM_GUITAR`：吉他没有接线（用乐器线连到效果器或箱头，或配对无线接收器）
  - `DEAD_END`：<设备名> 的输出没有接线
  - `LOOP`：线路接成了环（<设备名>）
  - `NO_AMP`：没有接到箱头
  - `WIRELESS_OUT_OF_RANGE`：无线信号丢失：离接收器太远
- [ ] **Step 1:** 实现；`g.sh clean build` 通过。

### Task 7: 交付

- [ ] **Step 1:** `g.sh clean build`，全部单元测试通过；`runClient` 日志无 RiffCraft 错误。
- [ ] **Step 2: 手测清单**（给用户）：放地上效果器并拉线；三种板子；箱头接箱体（堆叠和音箱线两种）；打断线掉落；拉太远自动断开；无线接收器配对与超距；故意少接一段看提示。
