# RiffCraft 扩展接口文档 / Extension Guide

> 面向想给 RiffCraft 加内容的开发者：新吉他、新效果器、新音箱、新的信号链设备（Loop、鼓机……）、界面面板，以及和其他模组（如机械动力 Create）联动。
> For contributors who want to add guitars, pedals, amps, new signal-chain devices (looper, drum machine…), panels, or integrate with other mods such as Create.

**两种扩展方式**：
- **附属模组**（推荐）：依赖 RiffCraft，只用公开 API（`dev.riffcraft.api` 包 + `dev.riffcraft.audio.dsp.Effect`），不改本仓库。见第 0 节。
- **改本仓库 / 提 PR**：给模组本体加内容（第 2–9 节）。
**Two ways:** addon mods using the public API in `dev.riffcraft.api` (section 0), or PRs to this repository (sections 2–9). License: MIT.

目录 / Contents
0. 附属模组 API 速查（Addon API quick reference）
1. 项目结构速览
2. 加一把吉他（型号 / 配色）
3. 加一个效果器
4. 加一台音箱（新音色 / 新箱头 / 二合一）
5. 信号链：插口、连线、信号图（做新设备的入口）
6. 音频引擎：实时线程、信号链快照、在哪里插入新处理
7. 面板界面（实物面板布局）
8. 物品数据组件与网络包
9. 美术与资源生成规则（必须遵守）
10. 想做的功能：Loop / 乐队、鼓机、机械动力联动
11. 附属模组 API 规划
12. 测试与提交
13. 新手指南：吉他标签与 milestone 触发器（Guide: guitar tag & milestone trigger）

---

## 0. 附属模组 API 速查

API 版本：`RiffCraftApi.API_VERSION = 2`（有不兼容变化时加 1）。测试 `common/src/test/java/dev/riffcraft/api/AddonApiTest.java` 就是一个"模拟附属模组"，可以当示例看。

**加载器**：同一份 API 在 NeoForge 1.21.1 和 Fabric 1.21.1 上都可用。附属模组如果只依赖 `dev.riffcraft.api.*`，可以写在 `common` 里再分别打包。

**v1 → v2 迁移**：事件不再走 `NeoForge.EVENT_BUS`，改为 `RiffEvents` 里的注册表，两个加载器写法一样；类名和访问器（`getEntity`/`getGuitar`/`getAmount`/`setAmount`/`isCanceled`/`setCanceled` 等）没变。
```java
// v1（NeoForge 专用）
NeoForge.EVENT_BUS.addListener(GuitarStringWearEvent.class, e -> e.setAmount(e.getAmount() / 2));
// v2（NeoForge / Fabric 通用；RiffEvents 在包 dev.riffcraft.api.event）
RiffEvents.STRING_WEAR.register(e -> e.setAmount(e.getAmount() / 2));
RiffEvents.PLAY_STATE.register(e -> { /* 开始/停止、电平 */ });
```

**附属模组的初始化时机（`addAmpBlock`）**：必须在 RiffCraft 构建箱头方块实体类型之前调用，太晚会记警告并返回 false。
- NeoForge：在你的模组构造阶段调用。
- Fabric：注册是立即的，模组初始化顺序没有保证，所以请实现 `dev.riffcraft.api.RiffCraftAddon`，在 `fabric.mod.json` 里声明 `"entrypoints": { "riffcraft": ["你的.类"] }`，并加上 `"depends": { "riffcraft": "*" }`（保证 RiffCraft 先于你的模组加载），在 `onRiffCraftInit()` 里调用 `addAmpBlock`。RiffCraft 会先跑完所有 `"riffcraft"` 入口再注册。

| 想做什么 | 用什么 | 要点 |
|---|---|---|
| 新效果器 | `PedalDefinition` + `new PedalItem(def, props)` | 放板上/地上/手持/踩钉/存档都自动支持；面板读 `assets/<你的命名空间>/panels/<物品路径>.txt` |
| 新音箱 | `AmpModel`（`create()` 返回 `AmpProcessor`）+ `new AmpHeadBlock(props, model)` 或 `new ComboAmpBlock(props, model)` + `RiffCraftApi.addAmpBlock(方块)`（参数是任意 `Supplier<? extends Block>`，如 `Reg`）；**Fabric 必须在 `"riffcraft"` 入口里调用，见下** | 6 个参数；`knobOrder/knobNames` 决定面板；内置 `AmpVoicing` 也实现了它 |
| 在信号链里插处理（Loop、录音、全局 EQ…） | `ChainStage` + `RiffCraftApi.registerChainStage` | 位置：`PRE_PEDALS` / `POST_PEDALS` / `POST_AMP`；引擎启动时在音频线程创建 |
| 拿到处理后的声音（游戏内录音、乐队传输） | `AudioTap` + `RiffCraftApi.addOutputTap/removeOutputTap` | 每块一次（单声道 + 左右增益 + 采样率），随时可加减；异常会被吞掉 |
| 自己的方块串进信号链 | 方块实现 `dev.riffcraft.block.JackHost`（节点 `PEDAL`），方块实体实现 `PedalHost` | `chainPedals()` 按信号顺序返回效果器物品 |
| 新吉他 | `new GuitarItem(props, new GuitarEntry(...))` + 4 个模型变体（见 §2.4） | 演奏姿势、上弦/背带模型切换、背带染色、耐久条对**所有** `GuitarItem` 自动生效；模型可用本仓库生成器生成到你的命名空间（§2.5） |
| 新拨片 | `new PickItem(props, 厚度mm)` | 拨弦姿势自动生效；厚度影响拨弦动作 |
| 琴弦磨损规则 | 事件 `GuitarStringWearEvent`（`RiffEvents.STRING_WEAR.register(...)`，服务器） | 可取消、可改磨损量 |
| 演奏状态联动（成就、机械动力…） | 事件 `GuitarPlayStateEvent`（`RiffEvents.PLAY_STATE.register(...)`，服务器） | 开始/停止、电平 0–15，已限速 |
| 录音台录好一条音轨 | 事件 `TrackRecordedEvent`（`RiffEvents.TRACK_RECORDED.register(...)`，服务器） | 音轨文件和 song.json 都写好后每条触发一次；被拒、写盘失败、作废不触发；带世界、录音台坐标、歌 UUID、`RecordedTrack`（id、录音者、名字、采样数）、录音者 UUID |
| 录音台的歌开始/停止 | 事件 `SongPlaybackEvent`（`RiffEvents.SONG_PLAYBACK.register(...)`，服务器） | 只报走带变化（区块载入/卸载、服务器关闭不发；录音中卸载除外），定义见下；带世界、坐标、歌 UUID、`getSource()`（`SongSource.DESK` 录音台 / `SongSource.PLAYER` 唱机）、`isPlaying()`、`getStartedAtServerMs()`（停止为 −1） |
| 现在在放哪些歌 | `RiffCraftApi.currentSongs()`（服务器） | 不可变 `List<PlayingSong>`（维度 id、坐标、歌 UUID、歌名、BPM、小节数、开始时刻、loop 采样数、轨数、来源 `SongSource`：`DESK` 录音台 / `PLAYER` 唱机）；任何线程可调；没有服务器时为空 |
| 读/写物品状态 | 数据组件（§8）：`ModRegistry.STRINGS`、`STRAP`、`PEDAL_SETTINGS`、`GUITAR_SPEC`… | 用 `StringsItem.restring(stack)` 上满弦 |

示例（附属模组里的效果器）：
```java
public static final PedalDefinition FLANGER = new PedalDefinition() {
    public String itemId() { return "myaddon:pedal_flanger"; }
    public int knobCount() { return 3; }
    public String knobKey(int i) { return new String[]{"knob.myaddon.rate", "knob.myaddon.depth", "knob.myaddon.feedback"}[i]; }
    public float defaultValue(int i) { return 0.5f; }
    public Effect createEffect(float sampleRate) { return new MyFlanger(sampleRate); }   // 实时：不分配、不加锁
};
public static final DeferredItem<PedalItem> FLANGER_ITEM =
        ITEMS.register("pedal_flanger", () -> new PedalItem(FLANGER, new Item.Properties().stacksTo(1)));
```
示例（输出监听，做游戏内录音）：
```java
RiffCraftApi.addOutputTap((mono, n, gl, gr, sr) -> myRingBuffer.write(mono, n));   // 音频线程：只拷贝
```

**录音台事件的细节**（J2 新增，API 版本仍是 2：只加不改）：
- 三个录音台接口都只在服务器上有意义，事件在服务器主线程同步触发。和其他 `RiffEvents` 一样，监听器抛异常只记日志，不影响后面的监听器，也不影响录音台本身（上传照样成功、播放照样开始）。
- **"在放"的定义**：每首歌存一个开始时刻（loop 位置 0 对应的服务器单调时钟毫秒，`System.nanoTime() / 1_000_000`，不是墙钟），≥ 0 = 在放，−1 = 停。
- **`currentSongs()` 是"现在有哪些在放"的唯一依据**；`SONG_PLAYBACK` 只报走带变化（transition），不要靠累积事件推算在放的集合：
  - `playing = true`：播放键 / 红石上升沿让停着的歌开始；"回到开头"（新的开始时刻）；停着的歌按"录音"时为了让 loop 0 对齐录音起点定下的开始时刻（可能在将来，预备拍后才出声）。已经在放时再按播放、红石再给信号，不发。
  - `playing = false`：停止键 / 红石下降沿；录音作废时恢复成原来停着的状态；拆掉一台正在放的录音台。
  - **不发**：区块载入 / 卸载（录音台进出内存，在放的歌会出现在 / 消失于 `currentSongs()`）、服务器关闭、写盘失败（命令被拒，状态没变）。
  - **例外**：录音中（预备拍或录音阶段）卸载录音台所在区块，这条录音作废；如果歌是为了这次录音才开始的（原本停着），开始时刻恢复成停着，这时**会**报一次 `playing = false`。
```java
RiffEvents.TRACK_RECORDED.register(e -> LOGGER.info("{} recorded {} samples at {}", e.getRecorder(), e.getTrack().samples(), e.getPos()));
RiffEvents.SONG_PLAYBACK.register(e -> { if (e.isPlaying()) startLights(e.getLevel(), e.getPos()); else stopLights(e.getPos()); });
for (PlayingSong s : RiffCraftApi.currentSongs()) { /* s.bpm()、s.startedAtServerMs()…… */ }
```

**把别的声音混进玩家听到的世界声（`RemoteMix`，客户端）**：联机演奏声就是走这条路。附属模组（比如以后的 Loop 投影、鼓机）实现 `dev.riffcraft.jam.client.RemoteMix.MixSource`，用 `RemoteMix.addSource(src)` 加入、`RemoteMix.removeSource(src)` 移除。混音器按 `position()` 做距离衰减（线性平方、范围 48 格）和左右声像，再输出到独立的 OpenAL 设备，不需要声卡。
```java
RemoteMix.addSource(new RemoteMix.MixSource() {
    private volatile Vec3 pos = Vec3.ZERO;            // 主线程每 tick 换一个新的不可变 Vec3
    public Vec3 position() { return pos; }             // null = 位置未知，不混入
    public boolean read(float[] block, int frames) {   // 音频输出线程；frames 通常 480（10 ms @ 48 kHz，单声道）
        return myLoop.copyNext(block, frames);         // false = 这一块没声音
    }
});
```
- **线程契约**：`read()` 在音频输出线程里调用——每块 10 ms，但输出线程每次补队列时会**连着调最多 4 块**（一次补满约 40 ms 的缓冲），所以别按墙钟节拍假设调用间隔；**不分配、不加锁、不做 I/O**，也别调 MC 的 API；欠载就返回 false 或补零，不要等。`position()` 同样在音频线程调，只返回已经存好的引用。
- 来源列表是写时复制的数组，`addSource`/`removeSource` 可在任意线程调用，不阻塞音频线程。
- **听得到的条件**：附属模组的声源和远端玩家一样受玩家设置控制——关掉"听其他玩家"（`HEAR_OTHERS`）或把"其他玩家音量"调到 0 就听不到；只有独立输出线程 RiffCraft-JamOut 在跑时才会被 `read()`（总线上一有声源它就会打开，空了约 30 秒后关闭）。服务器和客户端的"最近 8 路"上限只针对玩家的实时演奏声，不限制附属模组的声源。
- **不是稳定 API**：`RemoteMix` 在 `dev.riffcraft.jam.client`，不在有版本承诺的 `dev.riffcraft.api` 里，以后的版本可能改动。

**线程规则**：`Effect`、`AmpProcessor`、`ChainStage` 产生的处理器、`AudioTap` 都在音频线程里调用——不分配、不加锁、不做 I/O；和主线程交换数据用 volatile 或无锁环形缓冲。
**客户端/服务器**：声音只在本地客户端生成；`ChainStage`/`AudioTap` 只在客户端有意义，注册放在客户端设置里。

---

## 1. 项目结构速览

```
common/src/main/java/dev/riffcraft/       与加载器无关的全部游戏代码（下面是它的子目录）
  RiffCraft.java / ModRegistry.java      模组公共初始化；所有方块、物品、方块实体、数据组件、菜单、创造标签页的注册（经 `platform.Reg`）
  platform/                               加载器接缝：Platform、Reg、RegistryHelper、Network、ClientHooks、CommonHooks；common 只依赖这些接口
  config/                                 JSON 配置（config/riffcraft-client.json）与旧 toml 迁移
  ClientConfig.java                       客户端设置（声卡、缓冲、拾音器类型…），保存在 config/riffcraft-client.json
  audio/  AudioEngine, ChainConfig        音频线程与"信号链快照"
  audio/dsp/                              所有 DSP（Effect 接口、AmpSim、各效果器、调音、拾音器换声…）——纯 Java，可单元测试
  audio/io/                               声卡后端：CoreAudio（macOS）、OpenAL（Windows/Linux 默认）、Java Sound（兜底）
  block/                                  箱头、箱体、二合一、效果器板、地上的效果器、接收器、展示方块
  catalog/                                GeneratedCatalog（由生成器写，勿手改）、GuitarEntry、SpecLines
  client/                                 演奏状态机 ClientAudio、客户端钩子 platform.ClientHooks（各加载器在自己的客户端入口里接线）、信号扫描 SignalScan
  client/render/                          手臂姿势、背带、线缆、展示架、调音 HUD 等渲染
  client/screen/                          面板界面（PanelView/PanelKnob）、K 菜单、效果器板界面
  entity/                                 CableEntity（连线实体）
  item/                                   吉他、效果器、拨片、背带、琴弦、线材等物品
  net/                                    网络包（ModNetwork）与服务端规则（踩钉、限速、琴弦磨损）
  signal/                                 插口、线材、信号图（纯逻辑）
  ui/                                     面板布局解析与旋钮手感（纯逻辑）
common/src/main/resources/assets/riffcraft/      模型、贴图（含 LabPBR _n/_s）、语言、面板布局 panels/*.txt —— 大多由 tools/ 生成
common/src/main/resources/data/riffcraft/        配方、掉落表 —— 由 tools/gen_data.py 生成
neoforge/src/main/java/dev/riffcraft/platform/neoforge/   NeoForge 入口与接缝实现、事件接线；`META-INF/` 里有 neoforge.mods.toml、enumextensions.json、服务注册
fabric/src/main/java/dev/riffcraft/fabric/                Fabric 入口与接缝实现、Rendering API 发光、`mixin/`（手臂姿势、物品栏装饰、创造标签页等）
tools/                                    Python 生成器（模型/贴图/语言/目录/配方）与测试
docs/                                     设计文档、本文档、架构与移植说明
```

**原则**：凡是"纯逻辑"（DSP、规则、布局解析）都放在不依赖 Minecraft 的类里，用 JUnit 测；资源一律由生成器产出，不手改生成物。

---

## 2. 加一把吉他

吉他全部来自**目录文件** `tools/catalog/guitars.json`，生成器一次产出：物品注册（`GeneratedCatalog.java`）、模型（含 4 个状态变体）、贴图与 LabPBR、语言、配方。

### 2.1 目录条目字段

```jsonc
{
  "id": "stratoblaster",                       // 型号 id（物品 id = guitar_<id>_<配色 id>）
  "brand": {"zh_cn": "Fendrix", "en_us": "Fendrix"},   // 致敬名，不能用真实商标
  "model": {"zh_cn": "Stratoblaster", "en_us": "Stratoblaster"},
  "kind": "electric",                          // electric | acoustic
  "body": "s_type",                            // 琴身模板，见 tools/models/outlines.py 的 BODY_META / _BODIES
  "tagline": {"zh_cn": "…", "en_us": "…"},     // 悬停第二行金色一句话
  "specs": {                                    // Shift 展开的参数；部分字段会被生成器解析：
    "pickups":   {"en_us": "Pickups: 3 × single-coil (SSS)", "zh_cn": "…"},   // → 拾音器排布与音色类型
    "fretboard": {"en_us": "Fretboard: rosewood, 21 frets", "zh_cn": "…"},   // → 指板木材、品数、品记样式
    "hardware":  {"en_us": "Hardware: chrome", "zh_cn": "…"},                 // → 五金颜色
    "body": …, "neck": …, "bridge": …, "controls": …
  },
  "colors": [
    {"id": "sunburst3", "zh_cn": "三色日落", "en_us": "3-Tone Sunburst",
     "rgb": [220, 140, 60], "second": [40, 20, 10], "guard": [238, 238, 228]}   // second：日落边缘色；guard：护板色
  ]
}
```

生成器从文字里解析的关键词（写错就会走默认值）：

| 字段 | 解析规则 | 代码 |
|---|---|---|
| pickups | `(SSS)`/`(HH)`/`(HSS)`…；`humbucker`/`single`/`active`/`wide-range`/`wide single`/`toaster`/`piezo` | `gen_catalog.pickup_voice`、`models/guitar.pickup_layout` |
| fretboard | `rosewood`/`maple`/`roasted maple`/`ebony`；`NN frets`；`trapezoid`/`block`/`bird`/`sharkfin`/`crown`/`vine`/`shell` | `guitar.fretboard_wood`、`pixel.fret_count`、`guitar.inlays` |
| hardware | `gold`/`black`/`nickel`（默认 chrome） | `guitar.hardware` |

**木吉他琴箱音色（`body` 选箱型）。** `kind` 为 `acoustic` 时，同一个 `body` 字段也决定声音里的琴箱模拟（`dsp/AcousticBody`，拾音器换声之后、效果器之前）：`"d_type"` → D 型大箱（低频厚、中频挖得深）、`"jumbo"` → Jumbo（空气峰最宽、最响）、`"ga_cut"` → GA 缺角（均衡、光泽多）。映射在 `AcousticBody.Type.forGuitar(acoustic, body)`：木吉他的 `body` 不是这三个之一（包括附属模组自己的新琴身，或旧物品没有目录条目、`body` 为 null）时一律按 **D_TYPE**；电吉他（`kind: electric`）不管 `body` 是什么都不加琴箱。附属模组 `new GuitarEntry(...)` 时同样按 `GuitarEntry.body()` 走这条规则。

### 2.2 新琴身 / 新琴头形状

- 琴身：在 `tools/models/outlines.py` 的 `_BODIES` 加轮廓（毫米，y=0 琴尾、x=0 中线、+x 高音侧），在 `BODY_META` 加厚度、琴桥位置、弦长、琴头名、拾音器/旋钮/开关位置。
- 琴头：在 `_HEADSTOCKS` 加轮廓（y=0 上弦枕，左右各 21 mm 的上弦枕端点标 `"c"`），单排弦钮的琴头加进 `models/guitar.py` 的 `INLINE_HEADS`；型号专用琴头写进 `_HEADSTOCK_BY_MODEL`。
- **形状必须来自真实照片或公开授权的矢量轮廓**，并在条目上方注释来源、作者、许可证，同时写进 `CREDITS.md`。工具：
  - `tools/trace/headstock_svg.py`：把 Commons 的单路径 SVG 转成毫米轮廓（按 42 mm 上弦枕校准）。
  - `tools/trace/trace_frontal.py`：正面照逐行描边。
  - `tools/trace/rectify_gilmore.py`：斜拍照片的透视校正示例（弦柱等距 + 上弦枕宽度）。
- 做完逐项核对：
  - 琴桥：指板末端应在琴颈槽口往里约 64 mm，不对就是琴桥位置错了；照片比例用"弦鞍 → 指板末端 = 弦长 × 2^(−品数/12) + 约 5 mm"核对，不要只信琴身宽。
  - 拾音器从弦鞍量起（mm）：S 型 40 / 99 / 159，T 型 45 / 155，LP 型 42 / 146；旋钮和开关的位置逐个从照片量。
  - 镶嵌按型号、不按品牌；包边颜色以目录文字为准；木吉他（20 品）音孔上沿正好碰到指板末端。
  - 取样到格子后只删单格毛刺，不自动补缺口（缺口往往就是腰线和琴头的特征）。

### 2.3 生成与验证

```bash
cd tools
python3 gen_catalog.py      # GeneratedCatalog.java + 语言
python3 gen_guitars.py      # 77 把 × 4 个模型变体 + 贴图 + _n/_s
python3 gen_data.py         # 配方（每个型号需要一个唯一"标志物"，见 GUITAR_SIGNATURE）
python3 -m unittest models.test_models test_gen_catalog test_gen_data test_guitar_variants
```

### 2.4 吉他物品的状态与模型变体

每把吉他有 4 个物品模型：`guitar_x`（没上弦、没背带，带 overrides）、`_strung`、`_strap`、`_strung_strap`。
状态来自物品数据组件（见第 8 节），由各加载器客户端入口（`NeoForgeClientEvents` / `RiffCraftFabricClient`）经 `ClientHooks` 注册的物品属性 `riffcraft:strung`、`riffcraft:strap` 切换；背带颜色由物品颜色处理器按 `tintindex 0` 染色。
**任何显示吉他的地方都用 `ItemRenderer.renderStatic(stack, …)`**，状态就会自动一致（手上、物品栏、展示方块都是这样做的）。

### 2.5 附属模组用生成器做模型

生成器可以把结果写进你的命名空间，不碰本模组资源（`test_guitar_variants.test_addon_namespace_generation` 验证）：
```bash
cd tools
RIFF_MOD_ID=myaddon RIFF_RESOURCES=/path/to/myaddon/src/main/resources RIFF_CATALOG=/path/to/my_guitars.json RIFF_JAVA_OUT= \
  python3 -c "import gen_catalog, gen_guitars; gen_catalog.write_all(); gen_guitars.generate()"
```
- 输出：`assets/myaddon/models/item/guitar_*`（4 个变体，切换条件仍是 `riffcraft:strung` / `riffcraft:strap`）、贴图与 `_n/_s`、语言。
- `RIFF_JAVA_OUT=` 为空：不写 `GeneratedCatalog.java`，你在自己的代码里 `new GuitarEntry(...)` 注册物品（字段见 `catalog/GuitarEntry.java`）。
- 新琴身/琴头轮廓目前要加在本仓库的 `outlines.py`（欢迎 PR）。
- 同样支持 `gen_gear.py`（`RIFF_MOD_ID`、`RIFF_RESOURCES`）和 `gen_data.py`。

---

## 3. 加一个效果器

### 3.1 DSP：实现 `Effect`

```java
package dev.riffcraft.audio.dsp;
public interface Effect {
    void setParams(float[] params);   // 旋钮值，0..1，每个音频块调用一次（可能每块都调）
    void process(float[] buf, int n); // 单声道，原地处理 n 个样本（48 kHz，块长 64–1024）
    default void reset() {}
}
```

**实时约束（必须遵守）**：`process` 和 `setParams` 在音频线程里运行——**不分配内存、不加锁、不做 I/O**。缓冲在构造函数里预分配；滤波系数变化时才重算（`Biquad.set` 自带"没变就不算"）。
可用工具：`Biquad`（LP/HP/PEAK/LOWSHELF/HIGHSHELF，双精度）、`Reverb`、`PitchDetector`、`Notes`。
为 DSP 写 JUnit 测试（参考 `common/src/test/java/dev/riffcraft/audio/dsp/Batch*DspTest.java`：有界、mix=0 直通、参数方向正确）。

### 3.2 注册：`PedalType`

```java
// item/PedalType.java
MY_FLANGER("pedal_brand_fl", new String[]{"rate", "depth", "feedback"}, new float[]{0.4f, 0.6f, 0.3f}, MyFlanger::new),
```
- 第 1 个参数是物品 id（`ModRegistry` 会按枚举自动注册物品）；旋钮名用语言键 `knob.riffcraft.<名>`。
- 最多 3 个旋钮（面板与模型按 3 个位置设计）；0 个旋钮也可以（如调音表）。
- **不要改已有枚举的顺序**（加在末尾或调音表前即可）。

### 3.3 模型、面板、配方、语言

1. `tools/gen_gear.py` 的 `PEDALS` 加一项：`color`、`brand`、`model`（致敬名）、`sub`（功能名）、`style`（`round` 圆形开关 / `pad` 大踩板 / `treadle` 铰链踏板）、`ink`、`cap`。生成器会写出模型、开灯/关灯两个状态、面板布局 `panels/<id>.txt`。
2. `tools/gen_data.py` 的 `PEDAL_SIGNATURE` 给它一个唯一的标志物（配方：石头按钮 / 铁锭 + 标志物 + 铁锭 / 铁锭 + 红石 + 铁锭）。
3. 语言：`item.riffcraft.<id>`、新旋钮名 `knob.riffcraft.<名>`（中英各一份）。
4. 试听：在 `common/src/test/java/dev/riffcraft/audio/DemoRenderTest.java` 加一个 Demo，运行
   `RIFF_DEMO=1 ./gradlew :common:test --tests '*DemoRenderTest' --rerun`，在 `audio-demos/` 里听。

---

## 4. 加一台音箱

音箱的声音由 `AmpSim` + `AmpVoicing`（音色类型）决定；方块由 `AmpHeadBlock`（箱头）/`ComboAmpBlock`（二合一）承载，共用 `AmpHeadBlockEntity`（6 个参数：增益、低音、中音、高音、临场感/混响/削减、总音量）。

1. **音色**：`AmpVoicing` 加一个值；在 `AmpSim.setVoicing` 设箱体滤波（共鸣、凹陷、临场、两级低通），在 `setParams` 设音色控制与第 5 个旋钮的含义，在 `process` 设前级增益、第二级、功放饱和。失真部分已经 4 倍过采样（`AmpAliasTest` 保证混叠 < −45 dB）。
2. **面板**：`ComboRules.order/names` 给出旋钮显示顺序与名字（`PanelRulesTest` 检查覆盖 6 个参数）。
3. **方块**：`ModRegistry` 里 `new AmpHeadBlock(gear(), AmpVoicing.X)` 或 `new ComboAmpBlock(gear(), AmpVoicing.X)`，并把方块加进 `AMP_HEAD_BE` 的有效方块列表、创造标签页（附属模组：调用 `RiffCraftApi.addAmpBlock(方块)` 即可，不用改本仓库；时机见"附属模组的初始化时机"）。
4. **模型与面板布局**：在 `gen_gear.py` 仿照 `amp_head_rockvault()` / `combo_ac()` 写模型，调用 `write_panel(...)` 输出面板（旋钮位置 = 模型上旋钮的位置，`GenGearPanelTest` 会核对）。
5. 箱体：直接 `new CabinetBlock(gear())`，外形与插口保持和已有箱体一致即可叠放/连线。

---

## 5. 信号链：插口、连线、信号图

做任何**新的信号链设备**（Loop 踏板、鼓机、混音台、DI 盒、录音机……）都从这里接入。

### 5.1 `JackHost`（方块实现）

```java
public interface JackHost {
    @Nullable Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type); // 玩家点到的插口
    boolean hasJack(BlockState state, Jack jack);                                      // 这个方块有哪些插口
    Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack);                       // 线头画在哪（世界坐标）
    default BlockPos masterPos(BlockState state, BlockPos pos) { return pos; }         // 多格方块的主块
    SignalGraph.NodeKind nodeKind();                                                    // 在信号图里是什么
}
```
- `Jack`：`IN`、`OUT`、`SPEAKER_IN`、`SPEAKER_OUT`。`CableType`：乐器线 3 m/6 m、跳线、音箱线（最大长度、是否音箱线）。
- 插口位置用 `JackHost.local(state, pos, lx, ly, lz)`（朝北模型的局部坐标；**模型 x 大 = 观众左**）。

### 5.2 信号图

`SignalGraph.resolve(guitar, edges, pairedReceiver, receiverInRange)` 从吉他出发沿连线走到音箱，返回 `Ok(path, amp)` 或 `Broken(reason, at)`（断线提示）。
节点类型 `NodeKind { GUITAR, RECEIVER, PEDAL, BOARD, AMP }`。新设备通常是：
- **串在链上的效果类设备**（如 Loop 踏板）：作为 `PEDAL` 节点即可，客户端 `ClientAudio.build` 会把路径上的效果器展开进 `ChainConfig`。
- **声源类设备**（如鼓机）：不在吉他到音箱的路径上，需要新增节点类型和"多声源混音"（见第 10 节）。

纯逻辑测试：`common/src/test/java/dev/riffcraft/signal/SignalGraphTest.java`。

---

## 6. 音频引擎

```
声卡输入 → [输入降噪 NoiseGate] → [拾音器换声 PickupVoicer] → [木吉他琴箱 AcousticBody，仅木吉他] → 效果器 1..N → [AmpSim：4× 过采样前级/音色/功放 → 临场 → 箱体] → 混响(部分音色) → 立体声输出（按距离/方向的声像）
```

- **线程**：`AudioEngine` 自己的音频线程；主线程每 tick 生成一份不可变的 `ChainConfig` 快照（`ClientAudio.tick` → `ENGINE.setConfig`），音频线程每块读一次。**主线程和音频线程只通过这份快照与 volatile 字段通信**。
- `ChainConfig(pedalTypes, pedalOn, pedalParams, hasAmp, ampParams, cabinets, gainL, gainR, ampModel, pickupReal, pickupTarget, bodyType)`（`bodyType` 为 null = 不加木吉他琴箱）。
- 效果器实例由引擎按槽位缓存（类型变了才重建）。
- 后端：`AudioBackend`（`open/readBlock/writeBlock/latency/pause/resume`）。macOS 默认 CoreAudio（JNA，低延迟），其他系统默认 OpenAL（LWJGL 自带），Java Sound 兜底。
- 声音在**本地客户端**生成，本机零延迟监听。联机时（`dev.riffcraft.jam`）信号链输出再经 Opus 编码发给服务器，服务器只转发给 48 格内能看到你的玩家，对方客户端按位置混进 `RemoteMix`（见第 3 节"把别的声音混进玩家听到的世界声"）；网络延迟约 50–200 ms，所以是"听得到"而不是同步合奏。

---

## 7. 面板界面

- 生成器为每台设备写 `assets/riffcraft/panels/<设备id>.txt`（纯文本，单位：贴图像素，每单位 8 像素）：
  ```
  texture riffcraft:item/gear/gen/<哈希>
  crop 0 0 120 56
  knob <u> <v> <半径> <参数下标> <名字键|-> <帽色> <指针色> <刻度色>
  switch <u0> <v0> <u1> <v1>        # 效果器：点这里 = 开/关
  led <u0> <v0> <u1> <v1>
  screen <u0> <v0> <u1> <v1>        # 调音表显示窗
  gui <贴图> <图宽> <图高> <w> <h> <ox> <oy> <onX|-1>        # 可选：界面专用的整机图
  frames <x> <y> <边长> <每行几张> <张数> <密度>              # 可选：旋钮转动的逐帧图（和 gui 同一张图里）
  ```
- `gui`：界面画的不是模型贴图的裁片，而是打好光的整机正面图（`textures/gui/panels/<id>.png`，普通 PNG，不需要 `_n/_s`）。`w h` 是整机图的大小，`ox oy` 是面板 `crop` 的左上角落在整机图里的位置，所以旋钮、灯、开关的坐标都不用改；`onX` 是"开着"那张图在贴图里的 x（没有两种状态写 -1）。
- `frames`：从 −135° 到 +135° 均分的旋钮小图，`密度` 是每个面板像素几个贴图像素。没有这两行的面板（附属模组的旧面板）照旧用 `texture` + `crop` 画。
- 自带设备由 `tools/gen_gui_panels.py`（效果器、箱头、一体音箱：直接拍模型）和 `tools/gen_gui_devices.py`（录音台、刻录机、唱机：同一套材质画的面板 + 机身边框）生成，`gen_gear.py` 最后会调用它们。
- Java：`ui/PanelLayout.parse`（纯逻辑、可测）、`client/screen/PanelView`（绘制）、`PanelKnob`（拖动/滚轮/双击；手感在 `ui/KnobMath`）。
- 新设备只要生成器写出布局，界面就能直接用实物面板；没有布局时自动退回原版滑条。

---

## 8. 物品数据组件与网络包

| 数据组件 | 类型 | 用途 |
|---|---|---|
| `riffcraft:pedal_settings` | `PedalSettings(on, knobs)` | 效果器开关与旋钮 |
| `riffcraft:guitar_spec` | `GuitarSpec(model, color)` | 预留给制琴系统（优先于目录） |
| `riffcraft:guitar_id` | UUID | 线插在"哪一把"吉他上 |
| `riffcraft:wireless_pair` | BlockPos | 配对的无线接收器 |
| `riffcraft:strap` | DyeColor | 背带颜色（没有 = 没背带） |
| `riffcraft:strings` | int 0..3600 | 琴弦剩余寿命（演奏秒数，没有 = 没上弦） |
| `riffcraft:cable_start` | CableEnd | 拿着线材时第一端 |

| 网络包 | 方向 | 内容 |
|---|---|---|
| `AmpParam` | C→S | 箱头旋钮 |
| `PedalParam` / `PedalBlockParam` / `BoardPedalParam` | C→S | 手持 / 地上 / 板上效果器旋钮与开关 |
| `PlayState` | C→S | 演奏状态 + 电平（每人每秒最多 25 个；服务器据此磨损琴弦） |
| `PlayStateUpdate` | S→C | 转发给附近玩家（拨弦动画） |
| `Stomp` | C→S | 空格踩钉（需拿着吉他、非旁观者、32 格内） |

---

## 9. 美术与资源规则（PR 必须遵守）

1. **致敬名**：品牌、型号、配色都不能用真实商标；不复制原厂 logo 图形，只印致敬名文字（见 `CREDITS.md`）。
2. **形状来自真实照片/公开授权矢量图**，注明来源与许可证。
3. **半像素 2:1**：琴身几何 0.5 单位一格、贴图每单位 2 像素，细化 4×4 加淡质感；琴头 0.25 单位一格（每单位 4 像素）；品丝、品记、文字等部件画在细节层。
4. 每张贴图都有 LabPBR `_n`/`_s`（生成器自动）；`_n` 的 alpha 是高度，**一律 255**（透明处也是），否则开视差的光影会把模型拉变形；发光部件模型元素加 `"neoforge_data": {"block_light": 15, "sky_light": 15}`。
5. **方块模型在 0..16 内**（Sodium/光影不画方块外的几何）；更高的东西做成两格方块。
6. 不手改生成物；改生成器，再跑测试。

---

## 10. 想做的功能：怎么接

### 10.1 Loop 踏板 / 游戏内乐队
- **单人 Loop**：在 `audio/dsp` 写 `Looper implements Effect`（预分配环形缓冲，如 60 s × 48 kHz ≈ 11 MB float；录/放/叠录状态由参数或新增网络包控制），注册成 `PedalType`；踩钉（空格）已能切换开关，录制/叠录可扩展 `Stomp` 包或做长按逻辑。
- **多人乐队**：实时演奏声已经有了（`dev.riffcraft.jam`：Opus 编码 → 服务器按距离转发 → 客户端 `RemoteMix` 按位置混音，见第 6 节）。网络延迟（50–200 ms）让实时合奏对不齐，所以接下来的工作是 Loop 合奏：录下的 Loop 按本机输出延迟补偿后对齐小节，作为 `RemoteMix.MixSource` 混进世界声。
- **小节同步**：做一个"节拍器/主时钟"方块，用服务器 tick 广播 BPM 与小节起点，Loop 和鼓机按它对齐。

### 10.2 鼓机
- 声源设备：新增 `NodeKind.SOURCE`（或单独的混音节点），引擎在输出前混入鼓机的样本（样本放资源包 `assets/riffcraft/sounds/drums/*.ogg`，在引擎线程预解码成 float 数组）。
- 步进音序器界面可复用面板系统（`PanelLayout` + 自定义按钮格子）。

### 10.3 机械动力（Create）联动
- 做成**可选依赖**：配方 JSON 用 NeoForge 条件 `"neoforge:conditions": [{"type": "neoforge:mod_loaded", "modid": "create"}]`，Create 不在时自动忽略。
- **吉他制作自动化**：用 Create 的序列组装（sequenced assembly）做"琴身 → 装琴颈 → 装拾音器 → 上弦"的流程；琴身/琴颈等中间件物品需要先在本模组里加（制琴系统计划，`GuitarSpec` 组件已预留）。
- **上弦/换弦自动化**：机械手（Deployer）拿琴弦对着吉他使用 → 调用 `StringsItem.restring`（Deployer 会触发物品 `use`/交互，必要时提供一个可被 Deployer 触发的方块，如"琴弦工作台"）。
- **动力驱动的效果器**（创意）：旋转速度 → 颤音/旋转扬声器（Leslie）速度。

### 10.4 制琴系统（作者计划）
`GuitarSpec(modelId, colorId)` 组件已经预留：以后手工造琴时写入组件，`GuitarItem.spec(stack)` 优先读组件；模型选择也应改成按组件选（目前按物品 id）。

---

## 11. 附属模组 API：已有与后续

已有（API 版本 2）：`PedalDefinition`、`AmpModel`/`AmpProcessor`、`ChainStage`、`AudioTap`、`PedalHost`、`RiffCraftApi`（插入点、输出监听、额外箱头方块、`currentSongs()`）、事件 `GuitarStringWearEvent`/`GuitarPlayStateEvent`/`TrackRecordedEvent`/`SongPlaybackEvent`（`getSource()` 返回 `SongSource`）；客户端钩子对所有 `GuitarItem`/`PickItem`/`PedalItem` 自动生效；生成器支持写入其他命名空间。

内建设备（J3）：**母带唱片 / 唱机 / 唱片刻录机**——在录音台（致敬名 TAPEWELL TW-4）用空白唱片刻出母带唱片，唱机（SPINWELL SW-12）放唱片快照（`SongSource.PLAYER`，只读、循环播放），刻录机（GROOVEWELL GL-70）导出 / 导入 `.riffsong`。它们就是用 `SongSource`、`currentSongs()`、`SongPlaybackEvent` 这套 API 做的，附属模组想知道"现在谁在放唱片"就用这些。文件格式见 §11.1，做新设备要用的多方块与部件模型见 §11.2。

### 11.1 `.riffsong` v1 格式（26.3 移植作者与第三方读写）

写给把 RiffCraft 移植到 26.3 的作者，以及想做 `.riffsong` 读写 / 校验 / 生成工具的第三方。实现：`jam/disc/RiffSongFile.java`（读写）、`RiffSong.java`（公开数据）、`OpusTrackFile.java` / `Timeline`（各段字节）；golden 文件 `common/src/test/resources/riffsong/golden-v1.riffsong`（795 字节，读写的逐字节比对基准）。

**字节布局（全部大端）**

```
RSNG  u16=1  段1  段2  …  段N
```

- 文件头 6 字节：魔数 `R S N G`（4 字节）+ 版本 u16（`VERSION = 1`）。
- 之后是一串段，每段 5 字节头：`u8 种类 + u32 长度`（大端）+ 数据。
- 段种类：`1 = SONG_JSON`、`2 = TRACK_OPUS`、`3 = TRACK_TIMELINE`、`4 = TRACK_SKIN`。
- 顺序固定：先 1 个 `SONG_JSON`，然后每轨依次 `TRACK_OPUS`、`TRACK_TIMELINE`、`TRACK_SKIN`（皮肤段允许 0 字节）。
- 段种类或顺序不对、少段、多出尾巴字节，都拒绝。

**JSON 字段**（严格模式，紧凑写、字段顺序固定——golden 文件靠它逐字节一致）

- 顶层只含公开子集：`format`（= 1）、`name`、`bpm`、`bars`、`metronome`、`deskFacing`（水平朝向：`north`/`south`/`east`/`west`）、`tracks[]`。
- 可选字段：`credits{artist, producer, notes}`（三个都要有，读出后截断、过滤格式码）、`labelColor`（染料名，如 `light_blue`，不认识的名字 `bad_label_color`）。写时只在不是默认值时写，没有这两个字段的旧文件照样能读。
- 每轨 `tracks[]` 字段：`recorderName`、`samples`、`volume`、`muted`、`solo`、`offset[3]`、`yaw`、`guitarId`、`color`、`strapColor`、`strung`、`slimArms`。
- 文件**不带**录音者 UUID，也不带 GameProfile 的 `textures` 属性（里面有 profileId，隐私）；皮肤只存 PNG（`TRACK_SKIN` 段）和 `slimArms` 标记。读出时录音者 UUID 由名字派生：`UUID.nameUUIDFromBytes("riffsong:" + name)`，同名的录音者在任何服务器上得到同一个 UUID。
- 缺字段、重复字段、未知字段都拒绝；类型必须完全对上（`"120"` 不算数字、`7` 不算字符串）。

**硬上限（常量值）**

| 项目 | 常量 | 值 |
|---|---|---|
| 格式版本 | `RiffSongFile.VERSION` | 1 |
| 整个文件 | `HARD_MAX_FILE` = `SongPayloads.MAX_TOTAL_HARD` | 67 108 864（64 MiB） |
| JSON 段 | `MAX_JSON` | 131 072（128 KiB） |
| 每轨 timeline 段 | `MAX_TIMELINE_BYTES` | 65 536（64 KiB） |
| 每轨皮肤段 | `MAX_SKIN_PNG` | 16 384（16 KiB） |
| 轨数 | `MAX_TRACKS` | 32 |
| 每轨采样数 | `samples` | 1 … `MAX_SAMPLES` = 48 000 × 600 = 28 800 000 |
| 歌名 | `MAX_NAME` | 48（`sanitize` 后） |
| 录音者名 | `MAX_PLAYER_NAME` | 16 |
| 吉他 id | `MAX_ID_STRING` | 64，正则 `[a-z0-9_.-]+:[a-z0-9_.-]+(/[a-z0-9_.-]+)*`，不能含 `..`、不能以 `/` 开头 |
| 速度 | `MIN_BPM` … `MAX_BPM` | 40 … 240 |
| 小节数 | `MIN_BARS` … `MAX_BARS` | 1 … 32 |
| 每轨音量 | `volume` | 截到 0 … 1 |
| 录音偏移 | `offset` | 恰好 3 个有限数，长度 ≤ `MAX_OFFSET` = 18 |
| 吉他颜色 | `color` | 0 … 0xFFFFFF（16 777 215） |
| 背带颜色 | `strapColor` | −1 … 15 |
| Opus 头 | `OPUS_HEADER_BYTES` | 13：魔数 `R C T K` + 版本 u8（`OpusTrackFile.VERSION = 2`）+ 预跳过 i32 + 帧数 i32 |
| Opus 预跳过 | `MAX_PRE_SKIP` | 4 800（100 ms） |
| Opus 帧长 | `FRAME_SAMPLES` | 960 样本（20 ms @ 48 kHz） |

`guitarId` 不合格就当 `""`（没拿琴），不拒绝整首歌。`deskFacing` 只接受水平方向。

**升级与版本规则**

- 魔数 + 版本号是硬契约：版本 ≠ 1 直接 `unsupported_version`，不猜。`format` 字段也必须等于版本（= 1），对不上算坏字段。
- v1 里 `credits` / `labelColor` 是可选字段：加新字段必须可选（旧文件没它也能读），并且不能改已有字段的含义，这样旧文件逐字节不变。
- 要不兼容的格式变化时，把版本号 +1 而不是悄悄改 v1；读者按版本分支。
- 音轨里套的 Opus 文件是独立小格式（`OpusTrackFile`，版本 2）：版本 1 的"采样起点恒为 0、没补编码器延迟"，J2 没发布过，直接拒收。

**读者必须拒绝、不能猜**

社区文件不可信。`RiffSongFile.read()` 只做格式检查和硬上限（服务器上限另由 `check()` 检查）：

- 所有长度先和剩余字节、该段上限比较，**再分配内存**（恶意大长度不能逼出大数组）。
- JSON 严格模式：语法错、宽松语法、NaN / 无穷大、截断都算 `bad_json`；缺 / 重复 / 未知字段、类型或范围不对分别拒绝。
- 每轨的 Opus（`OpusTrackFile.decode`）、时间线（`Timeline.decode`）、皮肤（`SongService.skinOk`）都校验，对不上就拒绝；音频不能比声明的采样数长。
- 只抛 `RiffSongException`（`problem.key` 是短名，`langKey()` = `riffcraft.riffsong.error.<key>`），不抛别的异常。
- `RiffSongFile.check(song, limits)` 按服务器设置再查：`track_limit`（轨数）、`loop_too_long` / `track_too_long`（每轨秒数）、`song_size`（音频总字节），返回全部问题。

### 11.2 多方块与部件模型（给做新设备的附属作者）

想加一台多格设备（刻录机 2×1 就是例子；唱机和录音台主机现在都是单格，仍走同一套类），用 `dev.riffcraft.block.multi` 三个类：`MultiblockShape`（格子表）、`MultiblockRules`（规则，纯逻辑）、`MultiblockBlock`（基类，只做调用和世界读写）。

- **局部坐标约定**（`MultiblockShape`）：局部坐标 `(右, 上, 后)`。"右" = 站在正面看过去观众的右手边 = `facing.getCounterClockWise()`，"后" = `facing.getOpposite()`。格 0 必须 `(0,0,0)`，是**主格**（放置时点中的那一格）。整套整体放下 / 整体拆掉，只从主格战利品表掉 1 个物品。与生成器 `tools/models/gear.py` 的 `SHAPES` 一致。
- **只有主格（cell 0）有方块实体**：因为实现了 `EntityBlock`，每一格的方块状态都报 `hasBlockEntity() == true`，但只有主格真的 `newBlockEntity` 返回非 null；子类用 `newMainEntity()` 建主格实体。**别假设每一格都有方块实体**——交互先用 `MultiblockBlock.main(state, pos)` 转发到主格。
- 子类要提供：静态常量 `CELL = IntegerProperty.create("cell", 0, n-1)`（`cellProperty()`，父类构造时就会用到，必须是静态常量）、每格碰撞箱 `cellShape(facing, cell)`。旧存档补格（`legacy()`）默认关，只有录音台覆盖（J2 单格旧存档）。
- **部件模型**（转盘、唱臂、磁带轴、刻纹头……）：生成器把每个部件写进 `assets/riffcraft/models/part/*.json`（标准 MC 模型 JSON，以部件自己的转轴为原点），BER 只做平移 + 旋转，所以离线预览和游戏里是同一份几何。它们作为独立模型额外加载（NeoForge `ModelEvent.RegisterAdditional`、Fabric `ModelLoadingPlugin`，见 ARCHITECTURE-AND-PORTING §4）。`PartModels.get(id)` 取烘焙好的模型（`models/part/x.json` → 模型 id `riffcraft:part/x`），找不到给紫黑缺失模型不抛异常。
- **部件位置**：生成器写 `assets/riffcraft/riffcraft_parts/<方块>.json`（如 `recording_desk.json` / `record_player.json` / `disc_burner.json`），Java 只读不手抄数字。坐标是朝北、主格坐标系（1/16 格；主格 x 0…16，观众右手边那格 x −16…0）。字段：`reel_pivots[]`（转轴）、`meters[]`（电平表 `origin`/`step`/`count`/`yellow_from`/`red_from`）、`platterCenter` + `armPivot` + `armRestDeg`/`armPlayDeg`（唱机）、`platterCenter` + `headFrom`/`headTo`（刻录机，刻纹头沿 `headFrom → headTo` 直线走，位置 = progress / 4）。解析在 `client/render/PartLayout.java`，缓存到下次资源重载。

后续可考虑（需要时再做，欢迎 PR）：
1. 吉他目录做成数据包 + 按 `guitar_spec` 组件选模型（物品不用一型一注册，适合制琴系统）。
2. 新的信号图节点类型（声源：鼓机、采样器）。（多声源混音的入口已有：`RemoteMix.addSource`，见 §0。）
3. 把纯逻辑（`audio.dsp`、`signal`、`ui`、`api`）拆成独立的 `riffcraft-api` 构件发布到 Maven。
4. 服务器端的"音频转发"接口：J1 已有内置转发（`riffcraft:live_audio_up/down`，见 ARCHITECTURE-AND-PORTING §8）；对接语音模组仍可考虑。
5. 把母带唱片放回录音台继续编辑（现在唱片是只读快照，放不回录音台改）。
6. 唱片快照的垃圾回收（每张唱片在 `data/riffcraft/discs/` 下存一份不可变副本，目前没有 GC）。

---

## 12. 测试与提交

```bash
./gradlew :common:test  # Java（JUnit 5；测试类路径没有 Minecraft 类，所以逻辑要放在纯类里）
cd tools && python3 -m unittest models.test_outlines models.test_raster models.test_models models.test_pbr \
  models.test_pixfont test_gen_catalog test_gen_display test_gen_gear test_gen_data test_guitar_variants test_lang
./gradlew build       # neoforge/build/libs/riffcraft-neoforge-1.21.1-<版本>.jar 与 fabric/build/libs/riffcraft-fabric-1.21.1-<版本>.jar
./gradlew :neoforge:runClient   # 或 :fabric:runClient
```
（需要 JDK 21；Windows 上用 `gradlew.bat`。）
提交前：所有测试通过；新增内容有测试；新素材写进 `CREDITS.md`；见 `CONTRIBUTING.md`。

---

## 13. 新手指南：吉他标签与 milestone 触发器

RiffCraft 的新手引导（按 L 的 RiffCraft 进度标签页、K 菜单里的设置向导）有两处对附属模组开放：

**物品标签 `#riffcraft:guitars`**（内置文件 `data/riffcraft/tags/item/guitars.json`）
- "第一把吉他"进度（`minecraft:inventory_changed`）用这个标签判断背包里有没有吉他。弹奏本身（以及 `first_note`）仍然要求物品是 `GuitarItem`，只加标签不能让别的物品弹出声音。
- 附属模组用普通的数据标签把自己的吉他物品追加进去：在自己的模组（或数据包）里放同名的 `data/riffcraft/tags/item/guitars.json`，写 `"replace": false`：
```json
{
  "replace": false,
  "values": ["myaddon:guitar_traveler"]
}
```
- 不要写 `"replace": true`，否则会把内置吉他全部顶掉。

**进度触发器 `riffcraft:milestone`**
- 条件字段 `id`（字符串）。附属模组可以在自己的进度里用它当判据：
```json
{
  "criteria": {
    "done": { "trigger": "riffcraft:milestone", "conditions": { "id": "track_recorded" } }
  }
}
```
- 内置 id：`first_note`、`amp_connected`、`pedal_in_chain`、`track_recorded`、`disc_burned`、`disc_played`、`band_member`、`desk_connected`（服务器第一次接受某玩家的有效录音台接入声明时发放）。
- `first_guitar` **不是** milestone——它是原版的 `minecraft:inventory_changed`（物品为 `#riffcraft:guitars`），不能用作上面的 `id`。
- 服务器只发放内置的这几个 id，附属模组不能注册新的 milestone id。
