# RiffCraft 0.1.1

Minecraft **1.21.1** · Java 21 · **NeoForge** 与 **Fabric** 双版本 / NeoForge and Fabric builds

## 下载 / Downloads

| 文件 / File | 加载器 / Loader | 需要 / Requires |
|---|---|---|
| `riffcraft-neoforge-1.21.1-0.1.1.jar` | NeoForge 21.1.x | — |
| `riffcraft-fabric-1.21.1-0.1.1.jar` | Fabric Loader ≥ 0.16.14 | Fabric API |

## 新内容 / What's new

### 联机实时演奏声 / Live audio in multiplayer
- 别的玩家弹琴时，附近（默认 48 格内）的你能实时听到他们**处理后**的吉他声，有距离衰减和左右声像。听的人不需要声卡。
- **K** → "其他玩家"：开关、音量（0–200%）、单独屏蔽某个玩家；"让附近玩家听到我"可随时关掉（关掉后完全不编码、不上传）。
- 服主可在 `config/riffcraft-server.json` 的 `liveAudio` 里关掉或调整（`enabled`、`range` 8–48、`maxBytesPerSecond`）；每人最多同时收到最近 8 个人的声音。
- 0.1.0 与 0.1.1 可以互相加入；实时演奏声只在两边都是 0.1.1 时才有。
- 实测延迟（本机服务器、有线输出）：从你的信号链到对方耳朵约 140–150 ms（Windows），网络延迟另加。

- Nearby players (48 blocks by default) hear your **processed** guitar live, with distance falloff and panning; listeners need no audio interface.
- **K** → "Other players": on/off, volume (0–200%), per-player mute, and a "Let nearby players hear me" switch (off = nothing is encoded or sent).
- Server owners: `config/riffcraft-server.json` → `liveAudio` (`enabled`, `range` 8–48, `maxBytesPerSecond`); each player hears at most the 8 nearest.
- 0.1.0 and 0.1.1 can join each other; live audio needs 0.1.1 on both sides.

### Windows 低延迟音频（WASAPI）/ Low-latency audio on Windows
- 新的原生 WASAPI 后端（"后端：自动"默认启用）：USB 声卡 + 独占模式往返约 **22 ms**（之前 OpenAL 约 100 ms）；共享低延迟约 54 ms。
- 独占只在吉他输出设备和 Minecraft 的声音设备不同时才用，游戏声音不会被抢走。
- 独占不稳定（持续爆音）会在开播头几秒自动检测，改用共享低延迟并记住；**K** 菜单"重试 WASAPI"可清除。
- 独占采集开始时输入静音约 0.8 秒再淡入，避开声卡启动噪声。
- 崩溃保护锁文件、任何失败退回 OpenAL；设备拔出（包括电池耗尽）会显示"设备已断开"。
- 其他玩家的声音在 Windows 上也改走 WASAPI 共享模式输出（失败退回 OpenAL），输出这一段从约 80 ms 降到约 12 ms。

- New native WASAPI backend (default with "Backend: Auto"): about **22 ms** round trip with a USB interface in exclusive mode (OpenAL was ~100 ms); shared low-latency about 54 ms.
- Exclusive mode is only used when the guitar output is not Minecraft's sound device.
- Unstable exclusive drivers are detected in the first seconds and switched to shared low-latency (cleared by "Retry WASAPI").
- Exclusive capture is muted for ~0.8 s at start, then fades in.
- Crash-guard lock file; any failure falls back to OpenAL; unplugging shows "device disconnected".
- Other players' audio on Windows now plays through WASAPI shared mode too (OpenAL fallback): ~80 ms → ~12 ms for that stage.

### 木吉他箱体模拟 / Acoustic body simulation
- 木吉他按琴箱（D 型 / Jumbo / GA 缺角）加上箱体共鸣、面板共振、中频挖空、高频光泽和箱内早期反射——插电吉他弹木吉他型号也像木吉他。
- Acoustic models get a body model per shape (dreadnought / jumbo / GA cutaway): air resonance, top-plate modes, mid scoop, top sparkle and early reflections.

### 修复 / Fixes
- Windows 上 OpenAL 输出队列按设备真实混音周期定长（修复持续的"失真"/爆音）。
- 蓝牙耳机通话模式（HFP）检测与警告；无爆音的淡入淡出；输入卡住自动恢复；拔插后按设备名重新匹配。
- OpenAL output queue sized from the device's real mix period (fixes constant crackle on Windows); Bluetooth call-mode warning; click-free fades; input stall recovery; device re-matching after replug.

## 已知差异 / Known differences
- Fabric 踩钉默认键是 **G**；LED 发光需要实现 Fabric Rendering API 的渲染器（Indigo 或 Sodium 0.6+）。
- 蓝牙耳机的编码/无线延迟（常见 100–200 ms）不在 K 菜单的延迟估算里；弹琴请用有线耳机或声卡输出。
- Fabric footswitch defaults to **G**; LED glow needs a Fabric Rendering API renderer. Bluetooth headphone codec/radio delay (typically 100–200 ms) is not included in the latency estimate.

## 致谢 / Credits
Opus 编解码使用 [Concentus](https://github.com/lostromb/concentus)（BSD），许可证随 jar 附带。见 [CREDITS.md](../CREDITS.md)。
