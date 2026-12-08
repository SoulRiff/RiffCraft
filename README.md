# RiffCraft

**把你的电吉他接进 Minecraft。** 用声卡（音频接口）实时弹奏，经过效果器、箱头和箱体，在游戏世界里听到处理后的吉他声。
**Plug your real electric guitar into Minecraft** — play live through your audio interface, pedals, amps and cabinets, and hear it in the world.

NeoForge 1.21.1 / Fabric 1.21.1 · Java 21 · 版本 0.1.1 · [English](README.en.md)

## 能做什么 / Features

- **77 把吉他**（23 个型号 × 出厂配色）：电吉他与木吉他，全部是致敬名，轮廓按真实照片/公开矢量图测量；悬停看参数、按 Shift 看详细规格。
- **演奏**：左手吉他、右手拨片右键开始；第一/第三人称抱琴姿势、拨弦动画；踩钉开关效果器（NeoForge 默认 Space，Fabric 默认 G）；**K** 打开声卡设置（设备、通道、缓冲、电平表、延迟估算、"我的吉他拾音器"）。
- **12 个效果器**：过载、两种失真、法兹、压缩、合唱、相位、自动哇音、延迟、混响、降噪、调音表（静音 + 屏幕音名/指针）。
- **5 台音箱**：英式（JCM800 式）、美式干净二合一（Twin 式）、A 类二合一（AC30 式）、高增益（Rectifier 式）、厚重英式（Rockerverb 式），配 4×12 箱体；4 倍过采样的电子管模拟。
- **按型号的拾音器音色**：告诉游戏你真琴的拾音器类型，弹不同型号时声音换成那把琴的拾音器性格。
- **木吉他箱体模拟**：木吉他型号按琴箱（D 型 / Jumbo / GA 缺角）加上箱体共鸣、面板共振、高频光泽和箱内早期反射，插电弹也像木吉他。
- **真实连线**：乐器线、跳线、音箱线是会下垂的线缆实体；三种效果器板；无线接收器；断线时提示断在哪。
- **琴弦与背带**：琴需要上弦才能弹，弹久了会磨损要换；16 色背带，装上后在琴上可见。
- **展示**：三脚架、墙挂、玻璃展示柜。
- **实物面板界面**：箱头、效果器的界面就是设备本身的面板，旋钮可拖动。
- **光影**：所有贴图带 LabPBR 法线/高光图；兼容光影包与原版风 PBR 材质包。
- **联机实时演奏声**：别的玩家弹琴时，附近（默认 48 格内）的你能实时听到他们**处理后**的吉他声，有距离衰减和左右声像。听的人**不需要声卡/音频接口**，普通耳机或扬声器就行。**K** 菜单里的"其他玩家"可开关、调音量（0–200%）、单独屏蔽某个玩家，并显示声音输出状态。
  - 你弹琴时附近的玩家也能听到你。第一次在某个服务器上开始送音频时聊天栏会提示一次；不想被听到就在 **K** → "其他玩家"里关掉"让附近玩家听到我"（关掉后完全不编码、不上传）。单人世界没开局域网时不会编码上传。
  - 服主可以在 `config/riffcraft-server.json` 里关掉或调整（`liveAudio`：`enabled`、`range`、`maxBytesPerSecond`）。`range` 可设 8–48 格（超出的值按 8/48 处理：客户端的距离衰减在 48 格处归零）。每个玩家最多同时收到最近的 8 个人的声音。
  - 0.1.0 和 0.1.1 可以互相加入（NeoForge 和 Fabric 都一样）；实时演奏声只在服务器和客户端都是 0.1.1 时才有。
  - 蓝牙耳机提示：别用耳机自带的麦克风做输入，否则会切到"通话模式"，音质差、延迟高；输入用声卡或内置麦克风，耳机只当输出。游戏里检测到时 K 菜单会显示警告。
- 拨片 6 种厚度、生存模式配方与掉落。
- **开放 API（v2，两个加载器通用）**：附属模组可以加效果器、音箱、吉他，在信号链里插入处理（Loop、录音），监听输出与演奏事件——见 [docs/EXTENDING.md](docs/EXTENDING.md) §0。

## Windows 低延迟音频（WASAPI）

Windows 上默认走原生 WASAPI 后端（"后端：自动"）：用 USB 声卡且开启独占模式时，往返延迟约 **22 ms**，之前的 OpenAL 路径约 100 ms。

- 输出要独占，必须在 K 菜单里把声卡**明确选为"输出"**（选"默认"不会独占）。独占模式只在**吉他输出设备和 Minecraft 的声音设备不是同一个**时才会用，所以游戏自己的声音不会被抢走，也不会被静音；两者相同时输出自动改用共享低延迟（约 10 ms 周期）。K 菜单可以随时关掉独占。
- 推荐：有线声卡 + 耳机；游戏声音输出到另一个设备（选项 → 音乐和声音 → 输出设备）；声卡的直接监听（Direct Monitor）关掉；不要用蓝牙耳机自带的麦克风。
- 崩溃保护：初始化 WASAPI 前会写一个锁文件（`config/riffcraft-wasapi.lock`），稳定运行几秒后删除。如果上次在 WASAPI 里崩溃，这次启动会自动改用 OpenAL，并在聊天栏提示一次。
- 任何一步失败都会退回 OpenAL，不会崩游戏。K 菜单里有**重试 WASAPI**按钮：换了设备或拔插之后点一下即可，不用重启。
- 独占不稳定（持续爆音）会在开始演奏后的头几秒自动检测到：这个设备自动改用共享低延迟并记住，K 菜单的**重试 WASAPI**会清掉这条记录；独占采集刚开始时输入静音约 0.8 秒（避开声卡启动瞬间的噪声），之后淡入。

## 构建与运行 / Build

```bash
./gradlew :neoforge:runClient   # 开发版游戏（NeoForge）
./gradlew :fabric:runClient     # 开发版游戏（Fabric）
./gradlew build                 # 产出两个加载器的 jar，放进 .minecraft/mods：
#   neoforge/build/libs/riffcraft-neoforge-1.21.1-0.1.1.jar
#   fabric/build/libs/riffcraft-fabric-1.21.1-0.1.1.jar
```
- **NeoForge**：NeoForge 1.21.1。**Fabric**：Fabric Loader 0.16.14 以上，只需要 Fabric API。
- 结构：`common/`（全部游戏代码与资源）+ `neoforge/` + `fabric/`，见 [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) §0。
- 设置保存在 `config/riffcraft-client.json`；旧版的 `riffcraft-client.toml` 会在第一次启动时迁移一次（原文件保留不动）。
- macOS 第一次读取声卡会请求麦克风权限（系统设置 → 隐私与安全性 → 麦克风）。

### Fabric 上的已知差异
- 踩钉默认键是 **G**（Fabric 没有按键冲突上下文）。把它改绑成 Space 会让跳跃或踩钉失效，因为一个键只有一个映射生效。
- LED 和宝石灯通过 Fabric Rendering API 发光：需要实现该 API 的渲染器（原版自带的 Indigo，或 Sodium 0.6+）。
- 展示方块在 Fabric 上不做视锥剔除（距离限制照旧）。

### 光影
- NeoForge：Sodium + Iris 的 NeoForge 版 + 任意 LabPBR 光影包。
- Fabric：Sodium 0.6+ + Iris（Sodium 0.6+ 自带 Fabric Rendering API，LED 发光不需要 Indium）。

资源（模型、贴图、语言、配方）由 `tools/` 下的 Python 生成器产出（Python 3 + Pillow）：见 [docs/EXTENDING.md](docs/EXTENDING.md)。

## 文档 / Docs

| 文档 | 内容 |
|---|---|
| [docs/EXTENDING.md](docs/EXTENDING.md) | 扩展接口：加吉他、效果器、音箱、新设备；Loop / 鼓机 / 机械动力联动怎么接 |
| [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) | 技术架构、音频引擎、移植到其他版本/加载器的清单、踩过的坑 |
| [CONTRIBUTING.md](CONTRIBUTING.md) | 参与贡献的规则与测试命令 |
| [CREDITS.md](CREDITS.md) | 素材来源与许可证 |
| `docs/superpowers/` | 各期设计文档与实施计划 |

## 许可证 / License

[MIT](LICENSE)。例外：琴头轮廓数据中来自 CC BY-SA 素材的部分按 CC BY-SA 发布，见 [CREDITS.md](CREDITS.md)。
MIT, except headstock outline data derived from CC BY-SA sources (see CREDITS.md), which stays CC BY-SA.

联机音频内置 Concentus（Opus 的纯 Java 移植，BSD-3 风格许可），见 [CREDITS.md](CREDITS.md)。
