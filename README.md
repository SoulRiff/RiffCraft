# RiffCraft

**把你的真吉他接进 Minecraft。** 插上声卡就能实时弹奏：信号经过游戏里的效果器、箱头和箱体，在世界里传出处理好的吉他声；联机时附近的朋友也能实时听到。

[![Release](https://img.shields.io/github/v/release/SoulRiff/RiffCraft?label=%E4%B8%8B%E8%BD%BD)](https://github.com/SoulRiff/RiffCraft/releases/latest)
![Minecraft 1.21.1](https://img.shields.io/badge/Minecraft-1.21.1-62B47A)
![NeoForge | Fabric](https://img.shields.io/badge/loader-NeoForge%20%7C%20Fabric-informational)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

中文 · [English](README.en.md)

| 箱头 + 4×12 箱体 | 效果器板 | 吉他 |
|:---:|:---:|:---:|
| ![全堆音箱](docs/preview/full_stack.png) | ![效果器板](docs/preview/pedalboard.png) | ![吉他](docs/acoustic_preview.png) |

---

## 快速上手

1. 从 [Releases](https://github.com/SoulRiff/RiffCraft/releases/latest) 下载对应加载器的 jar，放进 `.minecraft/mods`：
   | 文件 | 加载器 | 另外需要 |
   |---|---|---|
   | `riffcraft-neoforge-1.21.1-<版本>.jar` | NeoForge 1.21.1 | — |
   | `riffcraft-fabric-1.21.1-<版本>.jar` | Fabric Loader ≥ 0.16.14 | Fabric API |
2. 吉他接上声卡（音频接口），进游戏按 **K**：选输入设备和通道，看电平表有没有跳。
3. **副手拿吉他、主手拿拨片，右键开始弹。** 把吉他接到效果器、箱头上，声音就从音箱里出来了。

> 需要准备：一把吉他 + 电脑能识别的输入（声卡最好）。耳机比音箱好，避免回授。
> 为了不出双重声音：关掉声卡的直接监听（Direct Monitor），不要再开外部箱体模拟 / IR，送干净的 DI 信号。
> macOS 第一次读取声卡会请求麦克风权限；Windows 要打开"允许桌面应用访问麦克风"。

## 内容

**乐器**
- **77 把吉他**（23 个型号 × 出厂配色），电吉他和木吉他都有。品牌和型号全是致敬名，轮廓按真实照片和开放授权的矢量图测量。悬停看简介，按住 Shift 看完整规格。
- 第一 / 第三人称抱琴姿势和扫弦动画；6 种厚度的拨片。
- **琴弦会磨损**：琴要上弦才能弹，弹久了要换弦。**16 色背带**，装上后在琴上看得见。
- **按型号的拾音器音色**：在 K 菜单告诉游戏你真琴的拾音器类型，换着弹不同型号时，声音会换成那把琴拾音器的性格。
- **木吉他箱体模拟**：木吉他型号按琴箱形状（D 型 / Jumbo / GA 缺角）加上箱体共鸣、面板共振、高频光泽和箱内反射，插电的电吉他也能弹出木吉他味。

**效果器与音箱**
- **12 个效果器**：过载、两种失真、法兹、压缩、合唱、相位、自动哇音、延迟、混响、降噪、调音表（静音并在屏幕上显示音名）。用踩钉键开关（NeoForge 默认 Space，Fabric 默认 G）。
- **5 台音箱**：英式（JCM800 式）、美式干净二合一（Twin 式）、A 类二合一（AC30 式）、高增益（Rectifier 式）、厚重英式（Rockerverb 式），配 4×12 箱体。电子管模拟 4 倍过采样，破音不发"数码味"。
- **实物面板界面**：箱头和效果器的界面就是设备的前面板，旋钮直接拖。

**连线与摆设**
- 乐器线、跳线、音箱线都是会自然下垂的线缆；三种尺寸的效果器板；无线接收器；断线时会告诉你断在哪一段。
- 三脚琴架、墙挂、玻璃展示柜。
- 生存模式配方与掉落。

**画面**
- 所有贴图带 LabPBR 法线 / 高光图，兼容光影包和原版风 PBR 材质包。

**联机与扩展**
- **联机实时演奏声**：别人弹琴，附近的你实时听到他处理后的吉他声（见下文）。
- **四轨录音台**：大家一起录 loop 歌，每人一轨，每轨留下一个跟着声音演奏的投影乐手（见下文）。
- **开放 API（v2，两个加载器通用）**：附属模组可以加效果器、音箱、吉他，在信号链里插入处理（Loop、录音），监听输出和演奏事件。见 [docs/EXTENDING.md](docs/EXTENDING.md) §0。

## 联机实时演奏

- 别的玩家弹琴时，附近（默认 48 格内）的你能实时听到他**处理后**的吉他声，有距离衰减和左右声像。**听的人不需要声卡**，普通耳机或扬声器就行。
- **K** → "其他玩家"：总开关、音量（0–200%）、单独屏蔽某个玩家，并显示声音输出状态。
- **隐私**：你弹琴时附近的人也能听到你。第一次在某个服务器上送出声音时聊天栏会提示一次；关掉"让附近玩家听到我"之后完全不编码、不上传。单人世界没开局域网时不会上传。
- **服主**：在 `config/riffcraft-server.json` 的 `liveAudio` 里关掉或调整（`enabled`、`range` 8–48 格、`maxBytesPerSecond`）。每个玩家最多同时收到最近 8 个人的声音。
- **版本**：0.1.0 和 0.1.1 可以互相加入；实时演奏声要两边都是 0.1.1。
- **蓝牙耳机**：别用耳机自带的麦克风当输入，否则会切到"通话模式"，音质差、延迟高。K 菜单检测到时会提示。

## 四轨录音台

大家围着一台录音台一起录一首 loop 歌，每人一轨。每条音轨会留下一个"投影乐手"，跟着声音把那次演奏重放一遍。

- **放一台**：配方是黑色混凝土 + 红石 + 音符盒 + 铁锭。右键打开面板，面板就是录音机的前面板。
- **组乐队**：放的人是队长，可以把附近 16 格内的玩家加成乐队成员（OP 2 级视同队长）。其他人只能听和看。
- **定节奏**：BPM（40–240）、小节数（1–32，只做 4/4）、节拍器开关。录下第一条后速度和长度锁定，想改只能"清空全部"。
- **录音**：手持吉他、在录音台 16 格内、处于弹奏状态，按"录音"：先一小节预备拍，然后录一整轮 loop。一次只能一个人录，每人录自己的一轨；节拍器和已有音轨只在你耳机里，不会录进去。走开、停止弹奏或断线，这一条作废。
- **投影乐手**：每条音轨在录音者站的位置留下一个半透明的投影，用录音者的皮肤，抱着他当时那把琴，重放当时的动作；声音从投影的位置传出。录音时的延迟会自动测量并补偿：吉他的输入延迟，加上节拍器所走输出设备的延迟，所以踩在拍上的音回放时也在拍上。**录音请用有线耳机**：蓝牙耳机的输出延迟（100–250 ms）系统不报告，没法补偿，用它录的音轨会整体偏晚。
- **混音**：每轨静音 / 独奏 / 音量。成员只能调自己音轨的音量、删自己的音轨；队长可以删任何音轨、清空、管理成员、改歌名。
- **导出 WAV**：把一轮混成立体声 WAV，存到 `<游戏目录>/riffcraft/exports/`，聊天栏里点文件名就能打开。
- **红石**：有红石信号就播放，信号断了就停（不受权限限制）。
- **跟世界一起保存**：歌存在世界目录里（`data/riffcraft/songs/`），重进世界或服务器重启后歌、音轨、投影和成员都还在。拆掉录音台时歌默认还保留 7 天。
- **服主**：上限在 `config/riffcraft-server.json` 的 `songs` 里调（`maxTracks` 每首轨数，默认 8；`maxTrackSeconds` 每轨秒数，默认 60；`maxBytesPerSong` 每首总大小，默认 4 MB；`orphanDays` 拆掉后保留天数，默认 7）。

## Windows 低延迟音频（WASAPI）

Windows 默认走原生 WASAPI（"后端：自动"）。USB 声卡 + 独占模式的往返延迟约 **22 ms**，旧的 OpenAL 路径约 100 ms。

- **想要独占**：在 K 菜单把声卡**明确选为"输出"**（选"默认"不会独占）。只有吉他的输出设备和 Minecraft 的声音设备**不是同一个**时才独占，游戏声音不会被抢走；两者相同时自动改用共享低延迟（约 10 ms 周期）。
- **推荐搭配**：有线声卡 + 耳机；游戏声音输出到另一个设备（选项 → 音乐和声音 → 输出设备）。
- **出问题不会崩游戏**：任何一步失败都退回 OpenAL。换了设备或拔插后，点 K 菜单的**重试 WASAPI**就行，不用重启。
- 独占持续爆音会在开弹头几秒自动发现，这个设备改用共享低延迟并记住（"重试 WASAPI"会清掉记录）。独占采集刚开始时输入静音约 0.8 秒再淡入，避开声卡启动噪声。
- 崩溃保护：如果上次在 WASAPI 里崩溃（锁文件 `config/riffcraft-wasapi.lock`），这次自动改用 OpenAL 并提示一次。

## 常见问题

| 现象 | 怎么办 |
|---|---|
| 电平表不动 | K 菜单检查输入设备和通道；macOS / Windows 的麦克风权限是否打开 |
| 听到两遍声音 / 有回音 | 关掉声卡的直接监听；不要同时开外部箱体模拟 |
| 延迟大 | Windows 上用有线声卡并选为"输出"走独占；别用蓝牙耳机；K 菜单能看到延迟估算 |
| 持续爆音 | K 菜单调大缓冲；Windows 上会自动改用共享低延迟，或点"重试 WASAPI" |
| 投影乐手的声音早了或晚了 | 录音时自动测量并补偿吉他的输入延迟和节拍器所走输出设备的延迟；用蓝牙耳机录的会偏晚（蓝牙输出延迟 100–250 ms 不报告），换有线耳机重录；换了设备或缓冲后也重录这一条 |
| 联机听不到别人 | 两边都要 0.1.1；检查 K → "其他玩家"开关、音量和距离；服主是否关了 `liveAudio` |

## 光影与 Fabric 说明

- **光影**：NeoForge 用 Sodium + Iris 的 NeoForge 版；Fabric 用 Sodium 0.6+ 和 Iris（Sodium 0.6+ 自带 Fabric Rendering API，LED 发光不需要 Indium）。配任意 LabPBR 光影包。
- **Fabric 的差异**：
  - 踩钉默认键是 **G**（Fabric 没有按键冲突上下文）。改成 Space 会让跳跃或踩钉之一失效。
  - LED 和宝石灯靠 Fabric Rendering API 发光，需要原版自带的 Indigo 或 Sodium 0.6+。
  - 展示方块在 Fabric 上不做视锥剔除（距离限制照旧）。

## 从源码构建

```bash
./gradlew :neoforge:runClient   # 开发版游戏（NeoForge）
./gradlew :fabric:runClient     # 开发版游戏（Fabric）
./gradlew build                 # 两个加载器的 jar：neoforge/build/libs/、fabric/build/libs/
```

- Java 21。结构：`common/`（全部游戏代码和资源）+ `neoforge/` + `fabric/`，见 [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) §0。
- 模型、贴图、语言文件、配方由 `tools/` 下的 Python 生成器产出（Python 3 + Pillow），不手画。
- 设置保存在 `config/riffcraft-client.json`；旧版的 `riffcraft-client.toml` 会在第一次启动时迁移一次（原文件保留）。

## 文档

| 文档 | 内容 |
|---|---|
| [docs/EXTENDING.md](docs/EXTENDING.md) | 扩展接口：加吉他、效果器、音箱、新设备；Loop / 鼓机 / 机械动力联动怎么接 |
| [docs/ARCHITECTURE-AND-PORTING.md](docs/ARCHITECTURE-AND-PORTING.md) | 技术架构、音频引擎、移植到其他版本 / 加载器的清单、踩过的坑 |
| [CONTRIBUTING.md](CONTRIBUTING.md) | 参与贡献的规则和测试命令 |
| [CREDITS.md](CREDITS.md) | 素材来源和许可证 |
| `docs/superpowers/` | 各期设计文档和实施计划 |

## 许可证

[MIT](LICENSE)。例外：琴头轮廓数据里来自 CC BY-SA 素材的部分按 CC BY-SA 发布，见 [CREDITS.md](CREDITS.md)。
联机音频内置 Concentus（Opus 的纯 Java 移植，BSD-3 风格许可）。

作者：Kai（SoulRiff）。欢迎提 Issue 和 PR。
