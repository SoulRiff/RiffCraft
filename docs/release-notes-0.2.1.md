# RiffCraft 0.2.1

Minecraft **1.21.1** · Java 21 · **NeoForge** 与 **Fabric** 双版本 / NeoForge and Fabric builds

重写了音色引擎；读取声卡或麦克风之前先问你，联机时默认不把你的声音发给别人。
A rewritten tone engine; the game asks before it reads your audio interface or microphone, and no longer shares your playing by default.

## 下载 / Downloads

| 文件 / File | 加载器 / Loader | 需要 / Requires |
|---|---|---|
| `riffcraft-neoforge-1.21.1-0.2.1.jar` | NeoForge 21.1.x | — |
| `riffcraft-fabric-1.21.1-0.2.1.jar` | Fabric Loader ≥ 0.16.14 | Fabric API |

## 升级后会不一样的地方 / What changes when you update

- **原来调好的旋钮，听起来会和 0.2.0 不一样**，可能要重新调一下。
- **联机时别人默认听不到你**。以前开着的也会变成关：旧配置分不清是你自己选的还是默认值。想让附近的人听到，按 **K** 打开"让附近玩家听到我"。
- **第一次弹琴会先问你**要不要启用音频输入，老玩家也会问一次。

- **Knob settings you dialled in on 0.2.0 will sound different**, so you may need to adjust them.
- **Other players can't hear you by default.** This also applies if it was on before, because old config files don't show whether you chose it. To let nearby players listen, press **K** and turn on "Let nearby players hear me".
- **The first time you play, the game asks** whether to turn on audio input. Existing players are asked once too.

## 音色 / Tones

- 过载、失真、RAT 式、Muff 式踏板和五台音箱按电路仿真，箱体改用脉冲响应；混响、延迟、合唱、压缩也重做了。
- 失真下潜更深，中低频不发糊，拨弦颗粒更清楚。

- Drive pedals and the five amps are modelled from their circuits, cabinets use impulse responses, and the reverb, delay, chorus and compressor are new.
- Distortion goes deeper without the muddy low mids, with clearer pick attack.

## 隐私 / Privacy

- 点"启用音频输入"之前，不会打开任何采集设备，进世界时也不会在后台预热。
- 设备在采集时，屏幕左下角一直显示橙色的小麦克风，测试输入和设置向导里也有。
- 发布的 jar 里去掉了开发测试用的类和诊断工具。

- No capture device is opened until you click "Turn on audio input", not even in the background when you enter a world.
- A small orange microphone stays in the bottom-left corner while a device is capturing, including during the input test and the setup wizard.
- Development test classes and the diagnostic tool are no longer in the released jars.
