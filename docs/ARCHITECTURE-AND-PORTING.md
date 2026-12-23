# RiffCraft 技术总结与移植指南 / Architecture & Porting Notes

> 目的：把这次制作里的技术细节集中记下来，以后把模组移植到**其他 Minecraft 版本**或**其他加载器（Fabric / Forge / Quilt）**时，照这份文档就能知道哪些可以原样搬、哪些要重写。
> 当前目标：**Minecraft 1.21.1 / Java 21**，mod 版本 0.2.0；同一份代码出两个加载器的 jar：**NeoForge 21.1.77** 和 **Fabric（Loader 0.16.14 + Fabric API 0.116.18）**。

---

## 0. 多加载器结构（Architectury Loom）

```
common/      全部游戏代码、资源（assets/data）、JUnit 测试；不依赖任何加载器 API
neoforge/    NeoForge 入口 + 接缝实现 + 事件接线；neoforge.mods.toml、enumextensions.json
fabric/      Fabric 入口 + 接缝实现 + mixin（手臂姿势、物品栏装饰、移动输入、创造标签页访问器）+ Rendering API 发光；fabric.mod.json；共用的 `riffcraft.accesswidener` 在 common
```
- **接缝 `dev.riffcraft.platform`**（common 里的接口，由各加载器模块用 `ServiceLoader` 提供实现）：
  - `Platform`：加载器入口与各子接缝的总门面；
  - `Reg` / `RegistryHelper`：注册（方块、物品、方块实体、数据组件、菜单、实体、创造标签页），物品 id 与旧存档一致；
  - `Network`：网络包收发（包结构和 `StreamCodec` 在 common，通道注册在各加载器）；
  - `ClientHooks`：客户端接线（按键、物品属性、颜色、渲染器、HUD、手臂姿势、物品栏装饰、移动输入）；
  - `CommonHooks`：服务器侧事件（玩家 tick 琴弦磨损、放置/使用规则等）。
- **加载器胶水放哪**：只有"向加载器注册/订阅"的代码放 `neoforge/` 或 `fabric/`；任何能放进 common 的逻辑都放 common，由接缝回调进去。
- **API 事件**：`RiffEvents`（common，自带的简单注册表）取代 `NeoForge.EVENT_BUS`，两个加载器行为一致（API v2）。
- **配置**：`config/riffcraft-client.json`（common 自己读写，不依赖 `ModConfigSpec`）；旧的 `riffcraft-client.toml` 首次启动时迁移一次，原文件不动。
- **构建**：`./gradlew build` 产出 `neoforge/build/libs/riffcraft-neoforge-1.21.1-<版本>.jar` 和 `fabric/build/libs/riffcraft-fabric-1.21.1-<版本>.jar`（不是 `-dev-shadow`）；common 被合并进两个 jar。
- **已知差异（Fabric 与 NeoForge）**：
  - 踩钉默认键 G（Fabric 没有按键冲突上下文；NeoForge 是 Space，只在演奏时生效）。同一个键只能有一个映射，Fabric 上把它改成 Space 会让跳跃或踩钉失效。
  - LED/宝石灯靠 Fabric Rendering API 发光；需要实现该 API 的渲染器（原版 Indigo，或 Sodium 0.6+），不需要 Indium。
  - 展示方块在 Fabric 上跳过视锥剔除（距离限制照旧）。
  - 光影：NeoForge 用 Sodium/Iris 的 NeoForge 版；Fabric 用 Sodium + Iris（Sodium 0.6+ 自带 Fabric Rendering API，LED 发光不需要 Indium）。

---

## 1. 分层：哪些和 Minecraft 无关

| 层 | 包 / 目录 | 依赖 Minecraft? | 移植时 |
|---|---|---|---|
| DSP | `audio/dsp` | 否（纯 Java） | 原样复制 |
| 声卡 I/O | `audio/io`、`audio/io/coreaudio` | 只依赖 LWJGL OpenAL、JNA、Java Sound（MC 自带 LWJGL 与 JNA） | 原样复制；确认目标版本仍自带 LWJGL OpenAL 与 JNA |
| 音频引擎 | `audio/AudioEngine`（设备、线程）、`audio/ChainRunner`（信号链实时处理，可测）、`ChainConfig` | 否（通过 API 接口引用效果器/音箱） | 原样复制 |
| 公开 API | `api/*`（`PedalDefinition`、`AmpModel`、`ChainStage`、`AudioTap`、`RiffCraftApi`、`RiffEvents`）；`api/PedalHost` 依赖 MC | 大部分否 | 事件是自带注册表，不需要改写 |
| 规则/布局（纯逻辑） | `signal/*`、`ui/*`、`block/*Rules`、`item/*Rules`、`PickGauges`、`StrapSwap`、`client/play/*Rules` 等 | 否 | 原样复制（都有 JUnit 测试） |
| 目录数据 | `catalog/*`（`GeneratedCatalog` 由生成器写） | 否 | 原样复制 |
| 资源生成器 | `tools/*.py` | 输出 MC 模型 JSON 格式 | 见第 5 节（模型 JSON 格式随版本变） |
| 游戏接入 | `ModRegistry`、`block/*Block*`、`item/*Item`、`net/*`、`client/*`（在 `common/`，经 `platform` 接缝） | 是 | 按第 4 节逐项改 |
| 加载器胶水 | `neoforge/`、`fabric/` | 是 | 新加载器照这两个模块写一个 |

**经验**：一开始就把"能测的逻辑"从 MC 类里拆出来（JUnit 的测试类路径里没有 MC 类，不拆根本没法测）。移植时这部分最省事。

---

## 2. 音频：低延迟实时链路

- **采样率 48 kHz、单声道处理、块长 64–1024（默认 128）**，立体声只在输出时按声像增益展开。
- **线程模型**：一个音频线程循环 `readBlock → 处理 → writeBlock`。主线程每 tick 发一份不可变 `ChainConfig` 快照；DSP 对象只在音频线程里创建/使用。
  音频线程里**不分配、不加锁、不 I/O**；需要给渲染线程的数据（调音读数、电平）走 `volatile`。
- **后端**：
  - macOS：`CoreAudioBackend`（JNA 直接调 AudioUnit/HAL），延迟最低。
  - Windows/Linux：`OpenAlBackend`（LWJGL 的 OpenAL Soft：采集扩展 + 流式播放）。
    坑：OpenAL Soft 打开/关闭设备时持有全局锁，MC 渲染线程每 tick 查设备会被卡住（Windows 上约 1 秒）→ 演奏停止时**暂停而不关闭**设备（`pause/resume`），进世界时预热（`prewarm`）。
  - `JavaSoundBackend` 兜底。
  - 输出队列策略 `OutputQueuePolicy`（积压时丢块/重启）、`JitterGate`、`RingTrim` 控制延迟漂移。
- **DSP 要点**：
  - `Biquad`（RBJ cookbook，双精度状态，"参数没变不重算"）。
  - `AmpSim`：输入高通 → **4 倍过采样**（8 阶巴特沃斯插值/抽取）内做亮音电容、两级不对称削波、音色控制、功放饱和 → 临场 → 箱体 EQ（共鸣、凹陷、临场峰、两级低通）。5 种音色 `AmpVoicing`（BRIT/CLEAN_US/CHIME/HIGH_GAIN/THICK）只是参数不同。
    不做过采样时混叠只有 −24 dB（"数码毛刺"），做了之后 −86 dB；CPU ≈ 单核 3.5%。
  - `PickupVoicer`：用"去掉真实拾音器谐振峰 → 加上目标谐振峰 → 低频/电平差"把玩家真琴换成游戏里型号的拾音器性格。
  - 调音：简化 YIN（`PitchDetector`），4096 样本一检测，结果 `TunerReadout`（volatile）。
- **试听工具**：`DemoRenderTest`（`RIFF_DEMO=1`）用改进 Karplus-Strong + 拾音器谐振生成合成 DI，输出各音箱/效果器的 WAV 和统计（响度、频谱重心、波峰因数）；也可读 `audio-demos/my_di.wav` 用真琴录音。调音色先在这里听、看数据，再进游戏。

---

## 3. 游戏玩法实现要点

- **演奏**：副手吉他 + 主手拨片右键开始（`PlayRules`），移动锁定、空格踩钉（同键多绑定，只在演奏时生效）。
- **姿势**：`HumanoidModel.ArmPose` 枚举扩展（NeoForge `enumextensions.json`：`RIFFCRAFT_FRET`、`RIFFCRAFT_STRUM`）+ `IClientItemExtensions`（第三人称手臂姿势、第一人称"抱琴"变换）；身体层 `GuitarBodyLayer` 把琴画在身上，背带 `StrapRenderer` 用原版羊毛贴图画成多段带子。
- **信号链**：连线是实体 `CableEntity`（两端：方块+插口，或玩家 UUID+吉他 id）；客户端每 tick `SignalScan` 收集附近连线建图，`SignalGraph.resolve` 走路径；断线时提示原因。
- **琴弦**：物品组件 `strings`（剩余演奏秒数），服务器 `StringWear` 按 `PlayState`（真在出声）每秒 −1；没弦不能弹（`NEED_STRINGS`）。
- **展示方块**：方块实体存一把吉他（`has_guitar` 总是写进同步标签，避免空标签不同步）；两格高方块拆上半格时把下半格当正常挖掉来掉落。
- **界面**：实物面板 = 用设备模型打光拍出来的正面图（`textures/gui/panels/*.png`）+ 生成器导出的旋钮位置（`panels/*.txt`，格式见 EXTENDING 第 7 节）。
- **生存**：掉落表与配方由 `tools/gen_data.py` 生成；效果器板、地上的效果器、展示方块里的吉他由代码掉落（不能再加掉落表，否则掉两份）。

---

## 4. 加载器/版本相关的接触点（移植清单）

现状：NeoForge 和 Fabric 两列都已实现（见第 0 节）；"Fabric 对应"列记录的是当初的方案，实际用法以 `fabric/` 模块为准。Forge/Quilt 照这张表写新的接缝实现即可。

| 功能 | NeoForge 1.21.1 用法 | Fabric 对应 | 备注 |
|---|---|---|---|
| 注册 | `DeferredRegister`（方块、物品、方块实体、菜单、数据组件、实体、创造标签页） | `Registry.register` + 初始化入口 | 物品 id 不变即可兼容存档 |
| 进度触发器注册 | `DeferredRegister<CriterionTrigger<?>>`（`Registries.TRIGGER_TYPE`，`RegistryHelper.trigger`） | `Registry.register(BuiltInRegistries.TRIGGER_TYPES, …)` | 自定义触发器 `riffcraft:milestone`，条件只有 `id` |
| 数据组件 | `DataComponentType.builder().persistent(codec).networkSynchronized(streamCodec)` | 同（原版 API） | 1.20.5 以前没有组件，要改回 NBT |
| 网络包 | `RegisterPayloadHandlersEvent`、`CustomPacketPayload` + `StreamCodec` | `PayloadTypeRegistry` + `ServerPlayNetworking/ClientPlayNetworking` | 包结构可原样复用 |
| 菜单（效果器板） | `IMenuTypeExtension.create`（额外数据：方块位置 + 槽位数） | `ExtendedScreenHandlerType` | |
| 客户端设置 | `ModConfigSpec`（`ClientConfig`） | 自己写 JSON 配置或用 Cloth Config | |
| 手臂姿势 | `enumextensions.json` 扩展 `ArmPose` + `IClientItemExtensions.getArmPose/applyForgeHandTransform` | 无枚举扩展：mixin `PlayerRenderer#getArmPose` / `HumanoidModel#setupAnim`、`ItemInHandRenderer` | 改动最大的一块 |
| 物品属性（模型切换） | `ItemProperties.register(item, id, fn)` | `ModelPredicateProviderRegistry` | 1.21.4+ 改成 `assets/<ns>/items/*.json` 的 `condition/select` |
| 物品染色（背带） | `RegisterColorHandlersEvent.Item` | `ColorProviderRegistry.ITEM` | 1.21.4+ 改成物品定义里的 tint source |
| 物品栏图标（换成 `models/icon/`，上弦 / 没上弦、灯亮 / 灯灭各一张） | mixin `GuiGraphics#renderItem` | mixin `GuiGraphics#renderItem` | `ItemIcons.swap` |
| HUD（调音） | `RegisterGuiLayersEvent.registerAboveAll` | `HudRenderCallback`（新版 `HudLayerRegistrationCallback`） | |
| 渲染层（背上的琴） | `EntityRenderersEvent.AddLayers` | `LivingEntityFeatureRendererRegistrationCallback` | |
| 方块实体渲染器 | `EntityRenderersEvent.RegisterRenderers` | `BlockEntityRendererFactories.register` | |
| 部件模型（`models/part/*.json`） | `ModelEvent.RegisterAdditional` → `e.register(ModelResourceLocation.standalone(id))`；查找 `ModelManager.getModel(standalone(id))`（`NeoForgeClientEvents.additionalModels`） | `PreparableModelLoadingPlugin.register` → `ctx.addModels(ids)`；查找 `FabricBakedModelManager.getModel(id)`（`RiffCraftFabricClient`） | 注册和查找都由 common 的 `ClientHooks.registerPartModels/setPartModelLookup` 收口；**26.3 移植必须替换这两个入口** |
| 模型里的发光 | 元素上 `"neoforge_data": {"block_light": 15, "sky_light": 15}` | 无：改用单独的发光渲染（如 BER 里用全亮度画）或 Fabric Rendering API 材质 | 不开光影时 LED/宝石灯靠它发光 |
| 渲染类型 | 模型 JSON `"render_type": "minecraft:cutout"` / `"translucent"` | Fabric：`BlockRenderLayerMap` | |
| 玩家 tick（琴弦磨损） | `PlayerTickEvent.Post` | `ServerTickEvents` 遍历玩家 | |
| 创造标签页分段 | `ScreenEvent.Render.Pre/Post`（改物品列表 + 画标题） | mixin `CreativeModeInventoryScreen` | |
| 录音台接入与站位（自由站位录音） | 纯逻辑 `jam/song/DeskLinks`（接入、预留位、心跳）、`ProjectionMove`；包 `DeskLink`（C2S 声明接入）、`ArmState`（S2C 绿/黄状态）、`MoveProjection`（C2S 调站位）、`PlayerOffsets`（S2C 唱机覆盖）、`EjectDisc`（C2S 取出唱片），全是 optional 通道（`toServerOptional` / `toClientOptional`）；录音台是信号图的链终点 | 同（包走 `PayloadTypeRegistry` 的 optional 注册） | 5 个包二进制格式独立，旧包不动；唱机覆盖存方块实体 |
| 资源路径 | `data/<ns>/recipe/`、`data/<ns>/loot_table/`（1.21 单数目录） | 同 | 1.20.x 是复数 `recipes/`、`loot_tables/` |
| 配方 JSON | 1.21.1：`{"item": "minecraft:x"}`，结果 `{"id": …, "count": …}` | 同 | 1.21.2+ 原料可直接写字符串；生成器里改一处 |

**升级到 1.21.4 以后要特别注意**：物品模型选择从 `overrides` 改成 `assets/<ns>/items/<id>.json`（物品定义），我们的"4 个吉他变体 + 背带染色"要改写成 `condition`（组件存在）+ `tints`。生成器 `gen_guitars.py` 只需改输出格式，模型本身（elements）不变。
**26.x 及以后**：GUI 与世界渲染管线又有大改（提交式渲染、GUI 提取），`client/screen` 与 `client/render` 需要按新 API 重写；纯逻辑与资源不受影响。

---

## 5. 资源生成管线（tools/）

```
catalog/guitars.json ─┬─ gen_catalog.py → GeneratedCatalog.java、语言、物品模型入口
                      ├─ gen_guitars.py → models/pixel.py（半像素建模） → 77 把 × 4 变体 + 贴图 + _n/_s
                      └─ gen_data.py   → 配方、掉落表
gen_gear.py   → 效果器、箱头/箱体/二合一、效果器板、线材、接收器、录音台/唱机/刻录机/监听音箱 + 面板布局 panels/*.txt 和界面图
gen_display.py、gen_straps.py、gen_accessories.py、gen_pbr_assets.py → 展示方块、背带、拨片、琴弦、LabPBR
trace/        → 从 SVG/照片测量轮廓的工具；box_preview.py 纯 PIL 预览
```
- 依赖：Python 3 + Pillow（没有 numpy 也能跑）。
- 吉他建模：`models/outlines.py`（毫米轮廓与元数据）→ `models/raster.py`（多边形栅格化、合并矩形）→ `models/pixel.py`（格子上色、五金、琴头、品丝、琴弦/背带部件）→ `models/detail.py`（4×4 细化与材质细节）→ `models/pbr.py`（LabPBR 法线/高光图）。
- 模型 JSON 是标准 MC 格式（每个元素一个盒子，uv 0..16），可导入 Blockbench；元素数每个模型 < 400。

---

## 6. 踩过的坑（移植/扩展时别再踩）

1. **方块模型超出 0..16 的几何在 Sodium/光影下不画** → 高的东西做成两格方块（三脚架、展示柜）；唱机、录音台主机、刻录机已去掉家具，只剩设备本体。
2. 方块实体同步：空的 update tag 不会触发客户端更新 → 关键字段（`has_guitar`）总是写。
3. Python `round` 是银行家舍入 → 半格吸附用 `floor(v*2+0.5)/2`，否则同样大小的旋钮会一大一小。
4. 朝北模型的正面贴图 **u = 16 − x**（观众左 = 模型 x 大）；插口位置、面板旋钮都按这个换算（一个老 bug 就是插口画在了另一侧）。
5. 模型盒子坐标会被吸附到格子：贴图上的刻度/弦柱位置也必须在同一格子上，否则错开（二合一旋钮曾偏 0.25 格）。
6. 同名类覆盖：写新文件前先查有没有同名类（降噪效果器曾覆盖了引擎的输入降噪 `NoiseGate`，后来从 jar 字节码逐条恢复）。
7. 音色"不对味"的头号原因是**混叠**和**测试素材本身太亮**（合成拨弦），先解决这两个再调 EQ。
8. 换音箱响度差太大（干净音箱 −18 dB）→ 输出补偿，用试听统计核对。
9. 照片测量：斜拍照片先做透视校正（等距弦柱拟合一维射影 + 上弦枕宽度定比例和角度）；颜色抠图时防止影子/背景连通进来（只取和琴头面连通的区域，允许跨过细弦）。
10. 16 像素物品图标里看不到细节（琴弦） → 用图标装饰（小标记、耐久条）表达状态。

---

## 7. 关键文件索引

| 想改什么 | 看这里 |
|---|---|
| 总体设计与分期 | `docs/superpowers/specs/2026-11-27-riffcraft-v2-design.md` |
| 各期设计 | `docs/superpowers/specs/*.md`；实施计划 `docs/superpowers/plans/*.md` |
| 吉他建模经验 | `docs/superpowers/notes/guitar-model-lessons.md` |
| 扩展接口 | `docs/EXTENDING.md` |
| 素材来源与许可证 | `CREDITS.md` |
| 试玩清单 | `docs/test-checklist-2026-11-28.md` |

开发过程台账（每期的决定与理由）在 `.superpowers/sdd/*/progress.md`（不进开源仓库，本地备份里有）。

---

## 8. J1 联机实时演奏声 / Live audio (J1)

数据通路：本地处理后的单声道（不含本地输出音量）→ Opus（Concentus，内置并重定位到 `dev.riffcraft.shaded.concentus`，48 kbps，20 ms 一帧，两帧一包）→ 服务器转发（范围 8–48 格、默认 48，限速，按 PlayRules 过滤，每个听者只转最近的 8 个活跃发送者）→ 听者抖动缓冲 → 独立 OpenAL 输出（距离衰减 + 声像）。
包（两个加载器共用，走原版自定义载荷）：`riffcraft:live_audio_up`（客户端→服务器：seq u16、epoch u8、帧数 1–2、帧）、`riffcraft:live_audio_down`（服务器→客户端：同上加发送者实体 id）、`riffcraft:live_audio_config`（服务器→客户端，登录时发一次：enabled、range）。服务器设置 `config/riffcraft-server.json`（`liveAudio.enabled/range/maxBytesPerSecond`，启动时读取）。
跨版本：这三个包都是**可选频道**（NeoForge `registrar.optional()`；Fabric 本来就可选），原有 7 个包保持必需，所以 0.1.0 与 0.1.1 可以互相加入（0.2.0 加了新方块和物品，注册表对不上，服务器和玩家要一起更新）。服务器只给 `Network.canSend(player, LiveAudioDown.TYPE)` 为真的玩家转发、只给有 config 频道的玩家发 config；客户端只有在 `Network.serverAccepts(LiveAudioUp.TYPE)` 且收到 enabled = true 时才开编码线程（另需开着"让附近玩家听到我"、不是没开局域网的单人世界）。

```
CAPTURE
 AudioEngine 音频线程（CoreAudio 回调 / OpenAL / JavaSound 循环）
   ChainRunner.tap -> LiveCapture.onBlock   [重采样到 48k + 拷贝；零分配、无锁]
     -> PcmRing (SPSC, 16384 floats, 约 340 ms)
 RiffCraft-JamEncode 线程
   读 960 采样帧 -> OpusCodec.Encoder -> Packetizer (2 帧/包) -> Platform.network().sendToServer
   只在 LiveJam.uploadAllowed 时存在（每 tick 判定；关掉就停线程）
 主线程 (ClientHooks.sendPlayState)
   发 PlayState 前 disarm；发后 epoch+1 并 arm

RECEIVE
 主线程: LiveAudioRelay.onClientPacket -> HeardPlayersFeed.note（静音玩家也记）
   -> RemoteVoices.offer：实体 id -> 远端玩家 UUID -> 静音集合过滤 -> SpscQueue(512)
 RiffCraft-JamDecode 线程（约 5 ms 一轮），持有全部 JitterBuffer(60 ms) 与 Decoder
   只有可听的路（最多 8 路）每 20 ms：pull -> 解码/丢包补偿 -> 每路 PcmRing(8192)
   不可听的路只 push 不解码、不持有解码器；变可听时积压超过 60 ms 就清空抖动缓冲重新起播；1 s 无包则释放
 主线程 tick (LiveJam.onTick)：听者位置/朝向换成新的不可变快照；最近 8 路标为可听

PLAYBACK
 RiffCraft-JamOut 线程：独立 OpenAL 设备 + 线程本地上下文（跟随 MC 声音设备选项）
   懒打开：总线上第一次有声源（远端玩家或附属模组的声源）时开，总线空了约 30 s 后关
   每 2 ms 补 4x10 ms 缓冲队列，来自 RemoteMix.Bus.mix() -> 立体声 16 位
   Voice.read：只读环形缓冲；预填 40 ms，漂移 ±1 采样/块修正，超过 120 ms（HARD_WATER 6 帧）时淡出裁到 50 ms（TRIM_TARGET 2.5 帧）再淡入，欠载淡出
```

要点：远端声音**不进** `AudioEngine`（它由输入采集驱动，无法只输出），所以听者不需要声卡；附属模组混音入口是 `RemoteMix.addSource`（见 EXTENDING §0）。

---

## 9. Windows WASAPI 后端 / Windows audio backend

Windows 上 `auto` = WASAPI，失败退回 OpenAL（再退 JavaSound）。代码在 `audio.io.wasapi`，纯逻辑（格式协商、周期选择、模式回退、延迟估算、样本转换、哨兵）都可在 Mac 上单元测试；原生部分只能在 Windows 上实测。设计见 `docs/superpowers/specs/2026-11-30-wasapi-backend-design.md`。无新依赖：通过 Minecraft 自带的 JNA 调系统 COM（`CREDITS.md`）。

**线程**：一个专用音频线程，加入 MTA（`CoInitializeEx`），MMCSS "Pro Audio" 提权；同时等采集事件和渲染事件。

```
RiffCraft-WASAPI 线程（MTA，MMCSS Pro Audio）
  WaitForMultipleObjects([采集事件, 渲染事件])
    采集事件触发 -> 排空采集端所有包 -> 进输入环形缓冲（有 DATA_DISCONTINUITY 则 glitches+1）
    渲染事件触发 -> 取一个周期输入 -> RealtimeProcessor（效果链）-> 写渲染缓冲
  零分配、无锁、不打日志；两侧周期不同也各自及时处理（采集不会因为只等渲染事件而溢出）
  退出：停线程并 join -> Stop -> Release（不跨线程释放）-> CloseHandle -> AvRevertMmThreadCharacteristics -> CoUninitialize
```

**每侧的模式链**：采集与渲染各自走一条链 EXCLUSIVE（事件驱动，格式按设备协商：float32 / int32 / int24-in-32 / packed int24（3 字节）/ int16，44.1/48 kHz）→ SHARED_LOW（`IAudioClient3.InitializeSharedAudioStream`，周期落在引擎的 min + k·fundamental 网格上）→ SHARED（普通共享事件驱动）→ OPENAL（终点）。K 菜单的缓冲设置是下限，再吸附到合法网格。两侧的采样率必须相同。两侧都独占时先试公共周期。
**共享渲染水位**：共享模式下每次渲染唤醒只补到"一个周期 + 1.5 ms"（`min(空闲, 水位 − padding)`），开始时也只预填这么多；以前每次都补满整个缓冲，排队一直是整个引擎缓冲（真机 1056 帧，多 ~11 ms）。唤醒时 padding 已经是 0 记一次 `renderStarved` 并把水位抬高一个余量（最多到缓冲）。独占不变（缓冲就是一个周期）。
**渲染独占门**：只有输出设备不同于 Minecraft 当前的声音设备（且不是"系统默认"）才允许渲染端独占，否则渲染端用共享低延迟/共享；采集端可以独立独占。原因：独占会把设备从混音器拿走，游戏声音会没声或被抢。

**HotBinding 直接调用**：`Function.invokeInt(Object[])` 每次调用都分配（复制参数数组、装箱返回值），音频线程不能用。`HotBinding` 把一个只有 `static native`（参数全是 long/int）的类，用 JNA 的 `OPTION_SYMBOL_PROVIDER` 把方法名解析成 vtable 槽地址，走 JNI 快速路径、零分配。JNI 的 RegisterNatives 每个类进程内只绑一次，所以后来的对象先比较自己的槽地址，不同或绑定失败就走 `ComObject` 的回退路径（会分配，但不会调错函数）。每次启动日志会打印 `WASAPI hot path: client direct=… capture direct=… render direct=…`，正常都是 true。
**GetLastError 的教训**：JNA 5.14 的 `NativeLibrary` 构造函数在 Windows 上、库名是 "kernel32" 时，会自己建一个 `GetLastError` 的 `Function`（JNA 的特殊处理），而这个 `Function` 通过本库的 `SymbolProvider` 查地址。我们的 `HotBinding` 绑定把 kernel32 当宿主库，以前的 `SymbolProvider` 对不是 vtable 槽的名字一律拒绝，于是 `NativeLibrary.getInstance` 在 Windows 上必然失败，三个接口全部退回会分配的慢路径（Mac/Linux 不建这个函数，单元测试看不出来）。修法在游戏代码的 `HotBinding.VtableSymbolProvider`：表里没有的名字交给 parent（JNA 默认解析）；表里的名字总是先命中，绑定前还检查 Direct 类的每个 native 方法都在表里，所以不会误绑到同名导出。另外，CreateEvent 失败时原因里带上 `WasapiNative.getLastError()`（JNA 在调用后保存的 `Native.getLastError()`），例如 `CreateEvent failed (GetLastError=1450)`。

**崩溃哨兵**（`CrashSentinel`）：
- 流：初始化前写 `config/riffcraft-wasapi.lock`，稳定运行 5 秒后在非音频线程删除；JVM 退出钩子也会删。下次启动发现残留（先 `consumeLeftOver()`，再 `beforeInit()`）就整个禁用 WASAPI，原因显示为 crash protection，聊天栏提示一次，锁已删除，下次启动重试；K 菜单的"重试 WASAPI"也能清掉。
- 枚举：K 菜单列设备在 `RiffCraft-WASAPI-List` 线程上异步做，由 `config/riffcraft-wasapi-enum.lock` 保护（并发的输入/输出列表共用计数）；K 菜单（渲染线程）最多等 300 ms，没等到就先显示 OpenAL 的列表、枚举在后台继续；只有枚举超过 `wasapiEnumTimeoutMs`（3 秒）还没回来，锁才故意保持武装（线程可能卡在驱动里），本次游戏里不再起新的枚举。残留的枚举锁同样禁用 WASAPI。
- 所有哨兵 I/O 错误都吞掉，返回安全默认值。

**WasapiProbe 自检工具**：不需要游戏和吉他，只碰 JNA（+ slf4j-api），输出为零（处理器把每块清零，绝不出声）。用普通 `java` 在 Windows 上跑：

```
java -cp "riffcraft-neoforge-1.21.1-0.1.1.jar;jna-5.14.0.jar;slf4j-api-2.0.9.jar" dev.riffcraft.audio.io.wasapi.WasapiProbe --list-only
java -cp "..." dev.riffcraft.audio.io.wasapi.WasapiProbe --in-index 2 --out-index 3 --mc-device-index 1 --seconds 15
```

jna 和 slf4j-api 的 jar 在 `.minecraft/libraries` 里。选项：`--list-only`（只列设备，打印 `#N` 序号）、`--in-index/--out-index/--mc-device-index N`（用序号选设备；PowerShell 5.1 会弄坏非 ASCII 参数，所以别传设备名）、`--in/--out/--mc-device "<名字>"`、`--mode EXCLUSIVE|SHARED_LOW|SHARED`、`--seconds N`（默认 10）、`--block N`（默认 128）、`--sentinel-dir`。每个模式依次跑并核对所有 COM 对象/事件/MMCSS 都成对释放；退出码 0 = 全部干净。

**踩过的坑**：
1. 独占采集和渲染周期不同时，只等渲染事件会让采集溢出 → 两个事件都等，各自排空。
2. 渲染端独占会抢走游戏自己的设备 → 渲染独占门（见上）。
3. 设备拔出被当成超时，会让 WASAPI 被误判不可用、静默锁死回 OpenAL → 拔出报 `device_disconnected`，不静默换麦克风。
4. 虚拟麦克风（iVCam 之类）空闲时持续送 SILENT 包并带 `DATA_DISCONTINUITY`：这些计为 `idleDisc`（设备空闲，没有音频丢失），不算 glitch；只有持续送数据时的不连续才算。
5. 部分 USB 声卡独占只支持 24/32 位整数 → 格式协商要覆盖 int16/int24/int32/float。
6. 一次失败不能让 WASAPI 在本次会话里永久锁死 → K 菜单"重试 WASAPI"可清除失败状态。
7. vtable 序号只能逐个对 Windows SDK 头文件核实；用回调式的假 vtable 测试验证 this 指针和参数。
8. COM 在已经是 STA 的线程上会 `RPC_E_CHANGED_MODE` → 换一个新的工作线程（K 菜单枚举也一样）。
9. JNA 5.14 给名为 "kernel32" 的库自建 `GetLastError` Function，并通过我们的 `SymbolProvider` 查它 → 拒绝非 vtable 名字会让 `NativeLibrary.getInstance` 在 Windows 上失败、热路径全部退回分配路径；`HotBinding.VtableSymbolProvider` 必须把不认识的名字交给 parent（见上文"GetLastError 的教训"）。
10. 有些声卡暂停时停掉采集、恢复后采集就卡住 → 引擎记住这套设备，之后暂停时 `keepCaptureWhilePaused` 让采集一直开着（恢复时丢掉攒下的旧数据）；代价是暂停期间麦克风一直打开，Windows 的麦克风隐私指示也一直亮着。
