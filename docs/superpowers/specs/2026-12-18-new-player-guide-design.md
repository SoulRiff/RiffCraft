# 新手指南设计（首次设置向导 + 进度引导）

日期：2026-12-18　状态：待用户确认

## 1. 为什么做

0.2.0 试玩版发布后，新玩家主要是**在网上看了演示视频、自己下载来玩的陌生人**。他们有吉他和声卡，会弹琴，但不了解这个模组，也没有人在旁边教。

最容易劝退的是"把声音接进游戏"这一步：
- 在 K 菜单里选对设备和通道
- 系统麦克风权限
- 关掉声卡的直接监听
- 副手拿吉他、主手拿拨片
- 用线把吉他接到箱头

只要一步不对，玩家就会觉得"模组坏了"。另外，现在 156 个配方都不会出现在配方书里（没有解锁进度），新玩家连第一把吉他都不知道怎么做。

**成功标准**：新玩家进游戏后 **5 分钟内听到自己的吉他从游戏里的音箱出声**。之后的录音、刻唱片看过视频的人会自己想试，指南只负责指路。

## 2. 目标 / 非目标 / 反目标

**目标**
- 第一次拿起吉他时，提示玩家按 K；按 K 时走分步设置向导，直到电平表确认有信号。
- 原版进度页里加一栏 RiffCraft 进度，从"第一把吉他"一路引到"唱片进唱机"，每一步的说明就是下一步该做什么。
- 进度树的根节点把模组全部配方解锁进配方书。

**非目标**
- 不做说明书物品，也不做图文书界面。README 和视频承担"说明书"的角色。
- 不做自动回声检测。只问玩家"听到两遍声音了吗？"，并给出处理办法。
- 不改现有 K 菜单的功能，只在旁边加向导入口。

**反目标**（技术上能用，但这样就算失败）
- 向导挡住老玩家：已经设置好的玩家（配置文件里已有输入设备）不应被强制走向导。
- 弹出的提示太多、太吵：每个提示只出现一次，可以关掉。
- 联机服务器上的进度可以靠伪造数据包刷满，但不能借此影响任何玩法或物品。进度只是指引，只奖励配方。

## 3. 方案

| 方案 | 取舍 | 结论 |
|---|---|---|
| A. K 菜单首次设置向导 | 直接解决最难的一步；只管接通声音 | **采用** |
| B. 原版进度页加一栏 RiffCraft 进度 | 原版系统，工作量小，能顺带解锁配方书；但很难检测客户端的设备设置 | **采用**，与 A 互补 |
| C. 游戏内说明书 | 自己做图文书工作量最大；原版成书没有图；多数人不读 | 不做 |

用户选了 A + B（2026-12-18）。

## 4. 设计

### 4.1 首次设置向导（客户端）

**何时出现**
- `ClientConfig` 新增 `setupWizardDone`（布尔，默认 false）。
- **老玩家迁移**：读配置时，如果已经存过输入设备（说明设置过），就把 `setupWizardDone` 当作 true。
- 未完成向导时，**第一次副手拿吉他**，在动作栏显示一次提示"按 K 设置吉他输入"。每次启动游戏最多显示一次，在 `ClientHooks.onClientTick` / `ClientAudio.tick` 里检测。
- 未完成向导时按 K，打开向导而不是 `AudioSettingsScreen`。
- 向导每一页都有"跳过，进入完整设置"按钮，按下后同样算完成。
- `AudioSettingsScreen` 加一个"重新运行设置向导"按钮。

**页面**（一页一步，有上一步 / 下一步按钮）
1. **选输入**：输入设备、输入声道两个按钮（复用 K 菜单的控件和逻辑），旁边是实时电平表。
2. **弹几下**：电平表加一个"检测到信号"的勾。条件是 `ENGINE.inputPeak()` 超过噪声门线，并持续约 0.5 秒（具体阈值由实现决定）。
   - 10 秒没有信号时，按系统显示对应提示：
     - macOS：麦克风权限
     - Windows："允许桌面应用访问麦克风"
     - 通用：换声道、检查线
   - 已有的 `SilenceDetector`、`input_silent` 可以复用。
3. **听一听**：问"弹的时候有没有听到两遍声音或回音？"
   - 选"有"：显示关掉直接监听、不要叠加外部箱体模拟的说明（与 README 常见问题一致）。
   - 当前设备是蓝牙免提模式时，复用 `BluetoothCallMode` 的提示。
4. **延迟**：显示 `ENGINE.latency().totalMs()` 和缓冲按钮，并给一句建议：延迟高时调小缓冲，持续爆音时调大缓冲。
5. **完成**：用两三行字加物品图标说明怎么弹出声音：
   - 副手拿吉他，主手拿拨片，右键开始弹。
   - 用乐器线把吉他接到箱头，箱头再接箱体。
   - 按 L 看 RiffCraft 进度。
   - 按下"完成"时写入 `setupWizardDone=true`。

**布局约束**：与 K 菜单相同，GUI 缩放 1–4、窗口 640×360 都不能重叠或出界，内容放不下时用已有的 `ScrollState` 滚动。界面风格沿用 K 菜单。

### 4.2 RiffCraft 进度（服务端数据包 + 触发器）

**进度栏**：新增 `data/riffcraft/advancement/guide/*.json`，栏目图标是一把吉他，背景沿用原版贴图。

| # | id | 标题（中文暂定） | 触发 | 说明（引向下一步） |
|---|---|---|---|---|
| 0 | `guide/root` | RiffCraft | `minecraft:tick`（进世界即完成），奖励**解锁全部 riffcraft 配方** | 打开配方书，做一把吉他和一个拨片 |
| 1 | `guide/first_guitar` | 第一把吉他 | `inventory_changed`，物品标签 `#riffcraft:guitars` | 按 K 设置输入，副手拿吉他、主手拿拨片，右键开始弹 |
| 2 | `guide/first_note` | 第一声 | `riffcraft:milestone{id:"first_note"}` | 用乐器线把吉他接到箱头 |
| 3 | `guide/plugged_in` | 插电 | `riffcraft:milestone{id:"amp_connected"}` | 试试在中间加效果器；或者找录音台 |
| 4 | `guide/pedal` | 踩下去 | `riffcraft:milestone{id:"pedal_in_chain"}` | （分支，可选） |
| 5 | `guide/first_track` | 第一轨 | `riffcraft:milestone{id:"track_recorded"}` | 用空白唱片在录音台的"更多"里刻录 |
| 6 | `guide/first_disc` | 母带 | `riffcraft:milestone{id:"disc_burned"}` | 把唱片放进唱机 |
| 7 | `guide/on_air` | 正在播放 | `riffcraft:milestone{id:"disc_played"}` | 完成，或者叫朋友来合奏 |
| 8 | `guide/band` | 乐队 | `riffcraft:milestone{id:"band_member"}` | （分支，可选） |

- 父子关系：0→1→2→3→5→6→7；4 挂在 3 下，8 挂在 5 下。
- 进度 2–8 只在玩家第一次达成时显示原版提示，原版机制本来就是这样。

**触发器**：一个自定义触发器 `riffcraft:milestone`，条件只有 `id`（字符串）。

| milestone | 由谁判定 | 在哪里触发 |
|---|---|---|
| `first_note` | 服务端 | 收到 `PlayState(playing=true, level>0)` 时（`ModNetwork` 已有的处理中） |
| `amp_connected` / `pedal_in_chain` | 客户端上报 | 客户端 `ClientAudio.build()` 解析出的信号链到达箱头（或含效果器），且正在弹、有电平时，发送新的 C2S 包 `Milestone(id)` |
| `track_recorded` | 服务端 | `SongService` 发出 `TRACK_RECORDED` 处，给录音者 |
| `disc_burned` | 服务端 | `DiscService` 刻录成功（包括导入刻录）后，给操作者 |
| `disc_played` | 服务端 | `RecordPlayerBlock` 放入唱片成功后，给放入者 |
| `band_member` | 服务端 | `SongService` 的 `ADD_MEMBER` 成功后，给被加入的成员 |

**`Milestone` 包的信任边界**
- 服务端只接受白名单里的 id（`amp_connected`、`pedal_in_chain`）。
- 限速：每个玩家每秒最多 2 个，超出的直接丢弃。
- 服务端额外要求该玩家副手拿着吉他（复用 `LiveAudioRelay.heldOk` 的判断）。
- 客户端每个 id 每次进入世界最多发一次。
- 后果有界：伪造的包最多让进度提前完成，不影响物品和玩法。

**注册**：给 `RegistryHelper` 加一个注册 `CriterionTrigger` 的方法，两个加载器各自实现（NeoForge 用 `DeferredRegister<CriterionTrigger<?>>`，Fabric 用 `Registry.register(BuiltInRegistries.TRIGGER_TYPES, …)`）。这条要写进 ARCHITECTURE-AND-PORTING 的对照表，26.3 移植时要换。

**配方解锁**：根进度的 `rewards.recipes` 列出所有 `data/riffcraft/recipe/*.json`。加一个单元测试，断言这个列表与配方目录完全一致，以后新增配方忘了加时测试会失败。

**物品标签**：新建 `data/riffcraft/tags/item/guitars.json`，列出全部吉他物品，或由已有注册表生成。同样用测试保证覆盖所有 `GuitarItem`。

### 4.4 细节决定（审阅后补充，均为构建者决定）

1. **配方列表由生成器写出**：`tools/` 里新增一个小脚本，扫描 `data/riffcraft/recipe/*.json`，写出根进度的 `rewards.recipes`。单元测试负责发现列表与目录不一致。所有新资源都放在 `common/src/main/resources`，包括 `data/riffcraft/advancement/`、`data/riffcraft/tags/item/` 和 `assets/riffcraft/lang`。
2. **老玩家判定**：改为看配置文件。加载时如果 `config/riffcraft-client.json` 已经存在，但里面没有 `setupWizardDone` 字段，说明是旧版本留下的，直接视为已完成向导。只有第一次生成配置文件的新玩家才会走向导。不再用"是否存过输入设备"判断，因为选"系统默认"时存的也是空字符串。
3. **`first_note` 也检查手持**：服务端要求该玩家副手拿吉他（`heldOk`）才发放，与 `Milestone` 包一致。
4. **服务端 milestone 在有 `ServerPlayer` 的地方发放**：
   - `disc_burned` 在刻录或导入的网络处理里、结果为成功之后发放。`DiscService` 内部只有 UUID，所以不在那里发。
   - `disc_played` 在 `RecordPlayerBlock.useItemOn` 返回 INSERTED 后发放。
   - `track_recorded` 在 `TRACK_RECORDED` 处，用 UUID 从服务器取在线玩家，取不到就跳过。
5. **`band_member`**：被加入的成员在线时立即发放，不在线就跳过，不补发。下次被加入其他乐队时还有机会拿到。
6. **吉他标签**：`#riffcraft:guitars` 是普通的数据包标签文件，附属模组可以往里追加。测试断言本模组注册的每个 `GuitarItem` 都在标签里。
7. **向导状态机**：每一页随时都能按"下一步"，"检测到信号"的勾只是提示，不是门槛。第 3 页的回答只决定是否显示说明，不改任何设置。"上一步"返回时保留已选的值。
8. **版本范围**：只实现 1.21.1 的两个加载器。26.3 只在移植对照表里记一行。

### 4.3 文本

- 新增的文本键同时写 `zh_cn.json` 和 `en_us.json`，提示文字简短。
- 原版进度的说明能显示约两行，所以描述尽量控制在 40 个汉字 / 80 个英文字符以内。

## 5. 约束

- Minecraft 1.21.1，NeoForge + Fabric，共享代码放在 `common`。
- 代码注释用中文。公开文件里只出现 "Kai (SoulRiff)"，不出现真实品牌名。
- 新增界面要在游戏内截图，经用户确认后再提交（沿用界面关卡）。
- 测试：
  - 向导的页面状态机（下一步的条件、跳过、老玩家迁移）写纯逻辑测试。
  - milestone 包的白名单和限速写测试。
  - 配方列表、标签覆盖写测试。
- 不改现有网络包的格式。`Milestone` 是新增的 C2S 包。

## 6. 留给实现者决定

- "有信号"的阈值和持续时间、10 秒无信号的判定。
- 向导各页的具体排版（要符合 K 菜单风格和布局约束）。
- 进度标题和说明的最终措辞，最后统一交给用户过目。
- 吉他标签手写还是生成。

## 7. 之后

指南做完后发布 **0.2.0 试玩版**（jam-j2 合并进 main，包含 J2、J3 和本指南），并写演示视频的分镜脚本。两者不在本设计范围内。
