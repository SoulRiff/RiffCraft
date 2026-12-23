# RiffCraft 0.2.0

Minecraft **1.21.1** · Java 21 · **NeoForge** 与 **Fabric** 双版本 / NeoForge and Fabric builds

一起录歌、刻成唱片、分享出去；全部模型和界面重做；第一次用有向导带路。
Record songs together, burn them to discs and share them; every model and screen redone; a wizard for first-time setup.

## 下载 / Downloads

| 文件 / File | 加载器 / Loader | 需要 / Requires |
|---|---|---|
| `riffcraft-neoforge-1.21.1-0.2.0.jar` | NeoForge 21.1.x | — |
| `riffcraft-fabric-1.21.1-0.2.0.jar` | Fabric Loader ≥ 0.16.14 | Fabric API |

> **升级前**：先备份存档。0.2.0 加了新的方块和物品，**服务器和所有玩家都要一起更新**。
> **Before you update**: back up your worlds. 0.2.0 adds new blocks and items, so **the server and every player need to update together**.

## 新内容 / What's new

### 四轨录音台 / Four-track recording desk
- 大家围着一台录音台录一首 loop 歌，每人一轨。用线或无线把信号接进录音台，点"新建音轨"，走到 32 格内任意位置右键开弹：先一小节预备拍，再录一整轮。
- 每条音轨会在你录音的地方留下一个**投影乐手**：你的皮肤、你当时的琴、当时的动作，跟着声音一起重放。
- 每轨静音 / 独奏 / 音量，投影可以挪动和转向；歌跟世界一起保存，能导出立体声 WAV，也能用红石控制播放。
- 录音延迟自动测量并补偿。录音请用有线耳机，蓝牙耳机的延迟系统不报告，录出来会偏晚。
- **监听音箱**：在录音台左右各摆一只，回放就从音箱里分左右声道出来。

- Gather around one desk and record a loop song, one track each. Get your signal in by cable or wireless, press "New track", walk anywhere within 32 blocks and right-click to play: one bar of count-in, then one full loop.
- Every track leaves a **projected player** where you stood, with your skin, your guitar and your moves, replayed in sync with the sound.
- Mute, solo and volume per track; projections can be moved and turned. Songs are saved with the world, export to stereo WAV, and can be started by redstone.
- Recording latency is measured and compensated. Use wired headphones: Bluetooth latency isn't reported by the system, so those takes land late.
- **Monitor speakers**: put one on each side of the desk for stereo playback.

### 唱片、唱机、刻录机 / Discs, record player, disc burner
- 用一张空白唱片把录音台里的歌刻成**母带唱片**，之后再改录音台也不影响它。
- **唱机**循环播放唱片，投影乐手一起出现；谁都能用，红石能控制。
- **刻录机**把唱片导出成 `.riffsong` 文件，也能导入朋友分享的文件，还能给唱片选标签颜色。服主可以关掉导入，或限制冷却和每日次数。

- Burn a desk song onto a **Master Disc** from a blank; later desk edits leave the disc unchanged.
- The **record player** loops it, projected players included. Anyone can use it, and redstone works.
- The **disc burner** exports a disc as a `.riffsong` file, imports files friends share, and sets the label colour. Server owners can turn imports off or limit them (cooldown, daily cap).

### 新手上路 / Getting started
- 第一次按 **K** 打开 5 页设置向导：选输入设备、弹几下、听一听、看延迟、完成。随时可以跳过，之后也能重跑。
- 按 **L** 看 RiffCraft 进度标签页，从第一把吉他一路带到放一张唱片。生存配方进世界就在配方书里解锁。

- The first **K** opens a 5-page setup wizard: input device, signal, listening, latency, done. Skip it any time, rerun it later.
- Press **L** for the RiffCraft advancement tab, from your first guitar to playing a disc. Survival recipes are unlocked in the recipe book when you enter a world.

### 模型与界面 / Models and screens
- 吉他、效果器、音箱、琴架、线材全部精修，琴头、旋钮、琴码这些细节都重做；贴图带 LabPBR 材质，指示灯会发光。
- 箱头和效果器的界面换成新画的设备前面板，旋钮直接拖。
- 物品栏图标重画；没上弦的琴会画出断掉的弦。第一人称拿琴和弹琴的姿势也重新摆过。

- Guitars, pedals, amps, stands and cables all refined, down to headstocks, knobs and bridges, with LabPBR materials and glowing lights.
- Amp and pedal screens are redrawn hardware front panels with knobs you drag.
- New inventory icons (an unstrung guitar shows its broken strings), and new first-person poses for holding and playing.

### 附属模组 API / Addon API
- 新增 `RiffCraftApi.currentSongs()`、`TRACK_RECORDED` 和 `SONG_PLAYBACK` 事件；[EXTENDING.md](EXTENDING.md) 写了 `.riffsong` 格式。
- Added `RiffCraftApi.currentSongs()` and the `TRACK_RECORDED` and `SONG_PLAYBACK` events; the `.riffsong` format is documented in [EXTENDING.md](EXTENDING.md).

## 修复 / Fixes
- 调低游戏音量不再让附近玩家听到的你也变小声。
- Windows：独占期间把默认播放设备切到吉他用的声卡，吉他会自动让出独占，游戏声音随后恢复（以前会一直没声音）。
- 窗口太矮时 K 菜单可以滚动；改过按键后，提示里显示的是你改的键。

- Turning the game volume down no longer makes you quieter for nearby players.
- Windows: making the guitar's interface the default playback device while it is held exclusively now releases exclusive mode and brings game sound back (it used to stay silent).
- The K menu scrolls in short windows, and key hints show your own key bindings.

## 已知差异 / Known limits
- 刻过的唱片都会在世界目录里留一份录音，目前不会自动清理。
- Fabric 踩钉默认键是 **G**；LED 发光需要实现 Fabric Rendering API 的渲染器（Indigo 或 Sodium 0.6+）。
- 用过 0.2.0 早期测试版的存档：大尺寸录音设备多出来的格子会消失，歌和唱片保留，每台旧的整套录音台会一次性掉落 2 只监听音箱。

- Every burned disc keeps its recording in the world folder, and old ones are not cleaned up yet.
- Fabric footswitch defaults to **G**; LED glow needs a Fabric Rendering API renderer (Indigo or Sodium 0.6+).
- Worlds from early 0.2.0 test builds: the extra cells of the larger devices vanish, songs and discs stay, and each old full-size desk drops 2 monitor speakers once.

## 致谢 / Credits
Opus 编解码使用 [Concentus](https://github.com/lostromb/concentus)（BSD），许可证随 jar 附带。见 [CREDITS.md](../CREDITS.md)。
Opus encoding uses [Concentus](https://github.com/lostromb/concentus) (BSD); its licence ships in the jar. See [CREDITS.md](../CREDITS.md).
