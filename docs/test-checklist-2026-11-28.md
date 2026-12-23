# RiffCraft 试玩清单（2026-11-28）

覆盖 11-27 做完、还没在游戏里确认的内容。每项后面写"预期"，不一致就按 F2 截图并记下编号。
jar：`build/libs/riffcraft-0.1.0.jar`（11-27 17:30 版）。Mac 上开 `./run-mac.sh runClient`，PC 上把 jar 放进 mods。

**已确认、不用再测**：第 5 期界面（Mac 上看过）、Crownwell 新音色（试听文件）、配方全部能加载（日志：1441 个，无报错）。

---

## A. 生存模式（建议开一个新的生存世界）

- [ ] **A1 合成书里能找到配方**：搜 Stratoblaster / Crownwell / Tortix / 背带 / 效果器板。预期：都有配方，材料全是原版物品。
- [ ] **A2 造一把琴**：第一排 铁粒 / 空 / 线；第二排 空 / 木棍 / 空；第三排 桦木板 / 红石 / 桦木板 → Stratoblaster 日落色。
- [ ] **A3 换配色**：Stratoblaster + 红色染料 → Fiesta Red。预期：变成红色款。（已知：换色会丢掉背带，要重新装）
- [ ] **A4 造效果器**：石头按钮 / 铁锭 + 绿色染料 + 铁锭 / 铁锭 + 红石 + 铁锭 → Verdant 过载。
- [ ] **A5 造音箱和箱体**：黑羊毛×3 / 玻璃板 + 金锭 + 玻璃板 / 橡木板 + 红石 + 橡木板 → Crownwell 箱头；黑羊毛 + 金粒 + 黑羊毛 / 音符盒×3 / 橡木板×3 → Crownwell 箱体。
- [ ] **A6 拨片**：橙色染料 + 燧石 → 4 片 0.60 mm。
- [ ] **A7 挖掉落**（生存模式）：音箱、箱体、二合一、接收器、墙挂架。预期：各掉 1 个自己。
- [ ] **A8 两格高展示方块**：三脚架、展示柜，**分别挖上半格和下半格**（生存）。预期：都只掉 1 个；里面的吉他也掉出来。（11-27 修：挖上半格以前不掉）
- [ ] **A8b 三脚架物品栏图标**：完整显示在格子里（以前偏下、脚被切掉）。
- [ ] **A9 效果器板**：生存挖 → 掉板子 + 上面所有效果器；创造挖 → 只掉效果器，不掉板子。

## B. 新琴头（每单位 4 像素，按真实轮廓重描）

看手持、地上、展示架上的样子：
- [ ] **B1 Les Pole / SJ / ES-353**（Gibsen 开书琴头）：上宽下窄，顶部中间有凹口，3+3 弦钮。
- [ ] **B2 RX / JEMM**（Ibanex 尖头）与 **B3 Soloest**（Jaxon 尖头，现在和 Ibanex 不同）：6 个单排弦钮在低音侧，尖角指向高音侧上方。
- [ ] **B4 Custom 24（PRZ）、Eclipse（ESB）、Rick 33（Rickenbaker）**：形状对照实物。
- [ ] **B5 D-28（Marlowe）**：上宽下窄的方形琴头，靠上弦枕处内收。
- [ ] **B6 所有单排琴头**：6 个弦钮间距一致、都在琴头上；琴头上的品牌名完整可读、不压在弦柱上。
- [ ] **B7 Stage-T**：台阶琴头形状没有变（只是格子变细）。

- [ ] **B8 弦钮排成一条直线**：单排琴头 6 个弦柱/弦钮等距、沿直线斜向上（不再跟着琴头边缘的台阶走）。
- [ ] **B9 品牌字位置**：单排琴头的字在弦柱另一侧那片琴面的中间；3+3 琴头的字在中线、靠上。
- [ ] **B10 Gilmoore Modern-T 琴头**：按你的照片描（长"喉部"、第一个弦钮离上弦枕约 4 cm、弦钮斜线、顶端向高音侧上方勾）。对照实物看形状。
- [ ] **B11 品丝**：品丝是凸出指板的金属条（有体积，侧面能看到），越往琴身越密；品数和型号一致（Strat 21、RX 24、木吉他 20；Les Pole 指板末端按照片量的，显示到第 20 品）。光影下应有金属反光。
- [ ] **B12 品记居中**：圆点/梯形/鸟形/鲨鱼鳍都在两根品丝正中间；12 品两个点。

## B'. 琴弦（新）

- [ ] **S1 合成琴弦**：6 个铁粒（随便摆）→ 吉他琴弦。图标：一圈圈银色钢弦。
- [ ] **S2 合成出来的吉他没上弦**：物品栏图标没有弦、琴头边翘着一截断弦（上了弦的有一道银弦）；悬停"没上弦"；左手拿它、右手拿拨片右键 → 提示"还没上弦"，不能弹。
- [ ] **S3 上弦（两种）**：一手琴弦一手吉他右键；或物品栏里拿着琴弦右键点吉他。预期：小标记消失，悬停"琴弦：100%"，琴上能看到 6 根弦（琴颈到琴桥、上弦枕到各弦钮）。
- [ ] **S4 状态同步**：同一把琴在物品栏、手上、地上（掉落物）、三脚架/墙挂/展示柜上，**有弦/无弦一致**。
- [ ] **S5 磨损**：弹一会儿后物品栏出现耐久条（绿→红），悬停百分比下降；不出声时不掉。（满弦约 1 小时演奏，测试时可只看是否在掉）
- [ ] **S6 换弦**：没磨完时再上一套新弦 → 回到 100%。
- [ ] **S7 磨断**：（可选，要弹满 1 小时）磨完后提示"琴弦磨断了"、自动停止演奏、琴变回没上弦。
- [ ] **S8 创造物品栏里的吉他**：自带满弦。

## B''. 背带显示（新）

- [ ] **T1 装上背带的琴**：低音侧露出一段背带弧（颜色 = 背带颜色），两端扣在琴尾和上琴角的背带钉上；物品栏、手上、展示方块上都能看到。
- [ ] **T2 背在身上演奏时**：只有身上那条背带，琴旁边没有多出一条。
- [ ] **T3 换颜色**：16 色背带换着装，颜色跟着变。

## C. 新配色

- [ ] **C1** White Falkon 复古白、D-28 琥珀色、J-200 乌木黑 / 酒红、T814ce 科纳边缘渐变 / 深色边缘渐变：创造物品栏里有、模型颜色对。

## D. 拨片

- [ ] **D1** 6 种厚度颜色：0.50 红 / 0.60 橙 / 0.73 黄 / 0.88 绿 / 1.00 蓝 / 1.14 紫；贴图上印着厚度，悬停有"厚度 X mm"。
- [ ] **D2** 用 0.50 和 1.14 各弹一下：厚的拨弦动作明显大一些。
- [ ] **D3** 旧存档里的"拨片"还能用（按 0.60）。

## E. 音箱与效果器（声音可以先听 `audio-demos/`，这里只测游戏里的用法）

- [ ] **E1 二合一不接箱体也出声**：Twinline、Voxley 单独放、接线就能响。
- [ ] **E2 Mesquite 箱头 + Mesquite 412**、**Rockvault 箱头**：叠放或用音箱线接箱体都能响。
- [ ] **E3 插口位置**：箱头 / Twinline 的乐器线接在正面面板**左侧**插孔上；Voxley 接在顶部面板左端。
- [ ] **E4 叠放 + 音箱线接同一台箱体**：界面显示 1 台，不是 2 台。
- [ ] **E5 调音表**：打开时静音 + 屏幕中上方显示音名和指针；关掉恢复出声。
- [ ] **E6 降噪效果器 Quietus**：停弹后底噪被切掉。
- [ ] **E7 K 菜单"我的吉他拾音器"**：选"双线圈"（你的 Modern-T），拿 Modern-T 弹 = 原声；换 Stratoblaster = 更亮更薄；换 Les Pole = 不变（同为双线圈）。
- [ ] **E8 K 菜单电平表**：峰值白线停留约 1.5 秒，蓝线是降噪门限，悬停有说明。

## F. 小问题修复复查

- [ ] **F1** 插着线走动/转身：吉他那头的线不抖。
- [ ] **F2** 大效果器板（10 格）刚放下就打开：格子数对、不错位。
- [ ] **F3** 旁观者模式 / 副手没拿吉他时按空格踩钉：不切换效果器。

## G. PC + 光影（零雾构想 + LabPBR 光影包）

- [ ] **G1** 新设备（Twinline、Voxley、Mesquite、Rockvault、新效果器、拨片）有质感：亮面反光、哑光不反光、指示灯/宝石灯发光。
- [ ] **G2** 新琴头在光影下没有破面、没有紫黑贴图。

---

## 需要你决定 / 提供的（琴头照片）

已经按真实轮廓的：S/T/偏置/Flying V/Explorer（照片）、Gibsen/Ibanex/Jaxon/PRZ/ESB/Rickenbaker（Commons 矢量轮廓）、D-28（照片）。
还是旧形状，需要正面照片：

| 琴头 | 情况 | 候选（未下载，需你同意） |
|---|---|---|
| **Gilmoore Modern-T**（你的琴） | 需要你自己的琴头正面照 | —— 请告诉我照片位置或直接发我 |
| **Gretch**（White Falkon） | Commons 有候选 | ① [Gretsch G6136SLBP Black Phoenix 琴头](https://commons.wikimedia.org/wiki/File:Gretsch_G6136SLBP_Brian_Setzer_Black_Phoenix_-_headstock_with_logo_(2018-01-10_12.39.47_by_Martin_Hesketh).jpg)（6.2 MB，CC BY 2.0）② [Tennessean c.1972 琴头](https://commons.wikimedia.org/wiki/File:Gretsch_Tennessean_Chet_Atkins_c.1972_(SN_121013)_headstock.jpg)（4.9 MB，CC BY 2.0）③ [G5420T 琴头](https://commons.wikimedia.org/wiki/File:2015_Gretsch_G5420T_Electromatic_-_Orange_Stain_(SN_KS16113183_Made_In_Korea)_-_headstock_with_logos_(2017-03-11_11.30.22_by_Freebird).jpg)（4.2 MB，CC BY-SA 2.0）。是否正面要下载后才能确认 |
| **Pacifico** | 已下载的那张太斜，不能用 | [Yamaha PAC1511MS head](https://commons.wikimedia.org/wiki/File:Yamaha_PAC1511MS_head.jpg)（76 KB，CC BY 2.0，分辨率低、角度未知） |
| **J-200**（GJ200） | Commons 没有正面琴头照 | 只有 J-50 的琴头照（不同型号）；或你提供图片/链接 |
| **Taylor**（T814ce） | Commons 没有琴头照 | 需要你提供图片/链接 |

---

## M. 多加载器游戏内检查（NeoForge 与 Fabric 各做一遍）

覆盖 multiloader 分支。命令行验证只到"两个加载器都进得了标题界面、日志无 RiffCraft 报错"，下面这些需要人在游戏里看。
jar：`neoforge/build/libs/riffcraft-neoforge-1.21.1-0.1.1.jar`、`fabric/build/libs/riffcraft-fabric-1.21.1-0.1.1.jar`；或 `./gradlew :neoforge:runClient` / `:fabric:runClient`。
每项写两个框：NF = NeoForge，FB = Fabric。

- [ ] **M1 创造标签页、物品、贴图**：标签页存在；物品都有贴图，没有紫黑格。 NF [ ] FB [ ]
- [ ] **M2 配方加载**：合成书里能搜到吉他/效果器/箱头，造一把试试。 NF [ ] FB [ ]
- [ ] **M3 演奏**：副手吉他 + 主手拨片右键，有声音；第一/第三人称手臂姿势正确，蹲下、攻击挥臂时姿势不乱。 NF [ ] FB [ ]
- [ ] **M4 踩钉**：NeoForge 用 Space；Fabric 用 G（改绑成 Space 会让跳跃或踩钉失效，属已知差异）。 NF [ ] FB [ ]
- [ ] **M5 K 设置**：改设置，退出重进后还在（`config/riffcraft-client.json`）；放一个旧的 `riffcraft-client.toml` 再启动，设置被迁移且 toml 原文件不变。 NF [ ] FB [ ]
- [ ] **M6 插线**：线材插进插口、断开、提示断在哪；右键方块插线在 Fabric 上同样可用。 NF [ ] FB [ ]
- [ ] **M7 箱头/效果器界面**：面板和旋钮显示正确、可拖动，设置保存。 NF [ ] FB [ ]
- [ ] **M8 效果器板**：界面能开、能放取效果器；老存档里板子上的效果器还在。 NF [ ] FB [ ]
- [ ] **M9 调音表 HUD**：开调音效果器后屏幕上显示音名和指针。 NF [ ] FB [ ]
- [ ] **M10 琴弦磨损与换弦**：弹久了磨损，换弦后恢复；没上弦的吉他图标翘着断弦、没有银弦。 NF [ ] FB [ ]
- [ ] **M11 背带颜色**：16 色背带装上后颜色正确，在琴上可见。 NF [ ] FB [ ]
- [ ] **M12 展示方块**：三脚架、墙挂、展示柜里放吉他；很高的吉他在屏幕边缘不会突然消失（Fabric 不做视锥剔除）。 NF [ ] FB [ ]
- [ ] **M13 LED 发光（不开光影）**：方块和音箱物品上的 LED/宝石灯发光。Fabric 需要实现 Fabric Rendering API 的渲染器（原版 Indigo，或 Sodium 0.6+）。 NF [ ] FB [ ]
- [ ] **M14 创造标签页分段标题**：吉他、效果器、音箱等分段标题显示、位置不错。 NF [ ] FB [ ]
- [ ] **M15 专用服务器**：`runServer`（或把 jar 放进服务端 mods）能启动到 `Done`，客户端能连上。需要接受 EULA。 NF [ ] FB [ ]
  - 2026-11-29：开发服务器启动到 `Done` 已在本机验证（NeoForge 1.4 s、Fabric 4.7 s，日志无 RiffCraft/mixin 错误）；客户端连 `localhost` 也已验证（两个加载器都能进服、停留 40 s 以上不掉线，两边日志无 RiffCraft 错误）。联机下的弹奏/插线/面板同步仍需人工测。

---

## J1. 联机实时演奏声 / Live audio

需要两个客户端（两台电脑，或同一台电脑开两个客户端连局域网/本机服务器）。A 弹琴，B 听。NF = NeoForge，FB = Fabric。服务器设置在 `config/riffcraft-server.json`。
Needs two clients (two computers, or two clients on one machine against a LAN/local server). A plays, B listens.

- [ ] **J1-1 听得到、随距离变小**：A 弹琴，B 站在 10 格外能听到处理后的吉他声，声音有左右方位；B 走远越来越小，48 格以外完全听不到。 A plays, B hears from 10 blocks; fades with distance; silent at 48+. NF [ ] FB [ ]
- [ ] **J1-2 5 分钟不断续**：A 连续弹 5 分钟，B 一直听，没有断续、爆音、越来越延迟或越来越卡。 5 minutes with no dropouts or growing lag. NF [ ] FB [ ]
- [ ] **J1-3 下线即停**：A 弹的时候直接退出游戏（或断网），B 的声音 1 秒内停止，没有残留。 A logs off and B's sound stops within 1 s. NF [ ] FB [ ]
- [ ] **J1-4 屏蔽/取消屏蔽**：K → 其他玩家，把 A 加入屏蔽，B 听不到 A；取消后又能听到。A 没在弹时，列表里仍然能看到 A（静音/没弹的玩家也在列表里）。 Mute and unmute; silent players are still listed. NF [ ] FB [ ]
- [ ] **J1-5 音量滑块与开关**：音量 0–200% 实际改变响度（0% 无声，200% 更大不爆）；"听其他玩家"关掉后立刻无声，再打开恢复，不卡顿。 Volume slider and hear-others toggle. NF [ ] FB [ ]
- [ ] **J1-6 听者没有音频接口**：B 不接声卡、不选输入设备（只有普通耳机/扬声器），仍然能听到 A。 A listener with no audio interface still hears. NF [ ] FB [ ]
- [ ] **J1-7 中途换声音设备**：B 在游戏里把 MC 的声音设备（选项 → 音乐和声音 → 输出设备）换成另一个，其他玩家的声音在几秒内跟过去，不崩溃；换回也正常。 Change the MC sound device mid-session. NF [ ] FB [ ]
- [ ] **J1-8 服务器关闭此功能**：服务器 `config/riffcraft-server.json` 里 `liveAudio.enabled` 设为 false 并重启，B 听不到 A；A 自己弹琴不受影响。再改回 true 恢复。可顺便试 `range`（如 16）和 `maxBytesPerSecond`。 Server config disabled. NF [ ] FB [ ]
- [ ] **J1-9 蓝牙警告**：用蓝牙耳机的麦克风做输入（通话模式）时，K 菜单显示蓝牙通话模式警告行，悬停有说明；换成声卡/内置麦克风后警告消失。 Bluetooth warning line on a BT headset. NF [ ] FB [ ]
- [ ] **J1-10 有线无爆音**：有线声卡 + 耳机，开 B 听 A 的同时 A、B 都在跑动/加载区块/开着光影，本地吉他声和远端声都没有咔哒声。 No clicks on a wired setup under load. NF [ ] FB [ ]
- [ ] **J1-11 K 菜单布局**：GUI 缩放 1、2、3、自动下，"其他玩家"分组的按钮（含"让附近玩家听到我"）、滑块、玩家列表、状态行都不重叠、不被截断、都能点到。 K menu layout at small GUI scales. NF [ ] FB [ ]
- [ ] **J1-12 0.1.0 客户端进 0.1.1 服务器**：A 用 0.1.0 的 jar 进 0.1.1 服务器（同一加载器），能正常进服、正常玩（不被踢、没有"缺少频道"之类的提示）；A 听不到别人的实时演奏声，B（0.1.1）也听不到 A，但 A 弹琴的姿势/状态 B 照样看得到。 0.1.0 client joins a 0.1.1 server: connects fine, no live audio either way. NF [ ] FB [ ]
- [ ] **J1-13 0.1.1 客户端进 0.1.0 服务器**：B 用 0.1.1 进 0.1.0 服务器，能正常进服、正常弹琴；K → 其他玩家 的状态行显示"空闲"，日志里没有实时音频发包或报错（客户端不编码、不上传）。 0.1.1 client joins a 0.1.0 server: connects fine, nothing is encoded or sent. NF [ ] FB [ ]
- [ ] **J1-14 让附近玩家听到我**：A 第一次在这个服务器上开始弹，聊天栏出现一次"附近的玩家能听到你的演奏……"；停了再弹、重进服务器都不再出现，换一个服务器会再出现一次。A 在 K → 其他玩家 关掉"让附近玩家听到我"后，B 立刻听不到 A，A 本地照常；再打开（不用停弹）B 又能听到。 One-time notice per server; the share toggle works mid-play. NF [ ] FB [ ]
- [ ] **J1-15 单人世界不花力气**：单人世界（没开局域网）弹琴时没有 RiffCraft-JamEncode 线程（可用 `jstack`/F3 看 CPU），K 菜单状态行显示"空闲"；对局域网开放后再弹，编码线程出现。 Solo singleplayer runs no encoder until opened to LAN. NF [ ] FB [ ]
- [ ] **J1-16 输出懒打开**：附近没人弹时状态行是"空闲"；A 开始弹后几秒内变成"正常"；A 停下约 30 秒后回到"空闲"。 JamOut opens on the first voice and closes ~30 s after the last. NF [ ] FB [ ]
- [ ] **J1-17 本地音量不影响别人**：A 把 K 菜单的"输出音量"拉到 0（自己听不到），B 照样听得到 A。 A's local output volume at 0 doesn't silence what B hears. NF [ ] FB [ ]

---

## J2. 四轨录音台 / Recording desk

每项都先在单人世界做一遍（S），再用两个客户端做一遍（2C：两台电脑，或同一台电脑开两个客户端连局域网 / 本机专用服务器）。A 是队长（放录音台的人），B 是乐队成员，C 是不在乐队里的第三人（没有第三个客户端时，B 被移出乐队后充当 C）。服务器设置在 `config/riffcraft-server.json` 的 `songs`。NF = NeoForge，FB = Fabric。
Do each item once in singleplayer (S) and once with two clients (2C). A is the leader (placed the desk), B a band member, C an outsider (if there is no third client, remove B from the band and use B as C).

**录音与对齐 / Recording and timing**
- [ ] **J2-1 两机导出 WAV 起点一致（§10）**：A、B 各录一轨（都对着节拍器在每小节第 1 拍上扫一下弦）。两台机器都等音轨下载完，各自按"导出 WAV"；把两份 WAV 放进同一个音频编辑器（如 Audacity）对齐文件开头，比较同一个起音的位置：误差 < 20 ms。S 下只做"导出 → 起音在第 1 拍上"。 Two machines export the same song; the same onset lands < 20 ms apart. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-2 录音落在网格上（OpenAL）**：OpenAL 后端，对着节拍器在每拍上弹短促的闷音，录一轨后导出 WAV：起音落在拍点上（120 BPM 时每拍 0.5 s），误差 ±5 ms 以内，不是整体晚了一个往返延迟。 OpenAL: record against the metronome, export, onsets sit on the beat. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-3 录音落在网格上（WASAPI，仅 Windows）**：同 J2-2，换 WASAPI 独占 / 共享低延迟各录一次。 Same on WASAPI exclusive and shared. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-4 预备拍第一下听得到**：节拍器打开，按"录音"：预备拍的第一下（重拍）清楚听得到，不会被吞掉；一共 4 下后才开始录。 The first count-in click is audible. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-5 一次只一个人录**：A 在录（预备拍或录音中）时，B 的"录音"键压暗；A 录完上传后 B 能接着录。 One recorder at a time. 2C [ ] NF [ ] FB [ ]
- [ ] **J2-6 录音作废**：分别在录音中 ① 走出录音台 16 格；② 停止弹奏（收起吉他）；③ 直接退出游戏 / 断网。三种情况这一条都作废、不留音轨，状态行回到空闲，另一个人马上能录。 A take is discarded on leaving range, stopping playing, or disconnecting. S [ ]（①②） 2C [ ] NF [ ] FB [ ]

**投影乐手 / Projected players**
- [ ] **J2-7 皮肤与手臂**：投影穿着录音者的皮肤（纤细手臂的皮肤也是细手臂），没有自定义皮肤时是默认皮肤。 Projection wears the recorder's skin, slim arms included. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-8 吉他外观**：投影抱的是录音时那把琴（型号、配色、背带颜色、有没有上弦都对），姿势和扫弦动作跟真人一样。 The projection holds the same guitar, colour and strap. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-9 半透明**：投影约 70% 不透明，身体和**吉他**都是半透明（NeoForge 上特别看吉他有没有变成不透明），从前后左右看都没有奇怪的穿插或缺面。 Body and guitar are translucent (check the guitar on NeoForge). S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-10 脚下光圈、走路、名字**：脚下有一圈淡光圈（颜色跟着吉他走，不刺眼）；录音时走动过的，投影重放时腿在迈步；头顶显示录音者名字。投影没有碰撞，打不到。 Foot ring, walking legs, name tag; no collision, can't be hit. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-11 声画同步**：站在投影旁边，扫弦动作和声音对得上；声音从投影的位置传出（转身时左右声像跟着变，走远变小）。 Strums and sound line up; sound comes from the projection. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-12 Sodium + Iris**：装 Sodium + Iris（NeoForge 用 NeoForge 版）并开一个光影包，录音台、投影、光圈都正常显示，不崩溃、日志没有 mixin 报错。 Sodium + Iris smoke test. S [ ] NF [ ] FB [ ]

**面板与权限 / Panel and permissions**
- [ ] **J2-13 权限压暗**：A（队长）面板上所有控件都能用；B（成员）的设置（BPM、小节、节拍器）、清空、成员管理、改歌名压暗，只能调 / 删自己的音轨，别人音轨的音量推子和删除键压暗，静音 / 独奏都能按；C（外人）除导出外全部压暗。服务器端也拒绝（B、C 绕不过去）。 Leader / member / outsider greying. 2C [ ] NF [ ] FB [ ]
- [ ] **J2-14 成员管理**：A 用"添加成员"只看到 16 格内的玩家，加 B 后 B 的面板马上变成成员权限；移除后变回外人。 Adding and removing members. 2C [ ] NF [ ] FB [ ]
- [ ] **J2-15 锁定与清空**：有第一条音轨后 BPM / 小节压暗；队长"清空全部"（有确认框）后又能改。 Tempo and length lock after the first track; Clear All unlocks. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-16 导出链接**：导出完成后聊天栏出现文件名，点一下能打开这个 WAV（Mac 用默认播放器，Windows 同理）；文件在 `<游戏目录>/riffcraft/exports/`。 The export chat link opens the file. S [ ] 2C [ ] NF [ ] FB [ ]

**播放与保存 / Playback and saving**
- [ ] **J2-17 红石播放**：给录音台接拉杆：拉下开始播放，拉回停止；C（外人）拉也行。 Redstone plays and stops the song, for anyone. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-18 两人听到的一致**：歌在放时 B 后进入 64 格范围，下载完后跟 A 听到的在同一个位置（一起数拍子对得上）；放 10 分钟后仍然对得上，没有跳变。 Late joiners land in sync; still aligned after 10 minutes. 2C [ ] NF [ ] FB [ ]
- [ ] **J2-19 重进世界 / 重启服务器**：录 1–2 轨后退出世界再进（2C：重启专用服务器）：歌、音轨、投影、成员都还在；退出前在放的歌重进后接着放；退出时正在录的那一条丢掉。 World reload keeps songs, projections and members. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-20 拆掉录音台**：拆掉后投影消失、声音停止；世界目录 `data/riffcraft/songs/orphaned/` 里能看到这首歌。 Breaking the desk moves the song to orphaned/. S [ ] 2C [ ] NF [ ] FB [ ]
- [ ] **J2-21 上限**：把 `songs.maxTracks` 改成 2 并重启，录满 2 轨后"录音"键压暗，悬停说明原因。 Server limits apply. S [ ] 2C [ ] NF [ ] FB [ ]

---

## J3. 母带唱片、唱机与刻录机 / Discs, record player & burner

每项都要在单人世界加两个客户端下做（两台电脑，或同一台电脑开两个客户端连局域网 / 本机专用服务器），NeoForge 与 Fabric 各勾一次。A 是队长（放录音台的人），B 是乐队成员，C 是不在乐队里的第三人（没有第三个客户端时，B 被移出乐队后充当 C）。服务器设置在 `config/riffcraft-server.json` 的 `discs`。NF = NeoForge，FB = Fabric。

**刻录与唱片 / Burning and discs**
- [ ] **J3-1 刻录快照不变**：录至少一轨后刻录成母带唱片，再改录音台（改名、加轨、删轨、改 BPM）；放进唱机的那张唱片内容不变。悬停四行（歌名、BPM、轨数、录音者）正确；歌名为空时显示"未命名"。 NF [ ] FB [ ]
- [ ] **J3-2 谁能刻录**：成员（B）在至少 1 条音轨、没人在录、背包有空白唱片时能刻录；外人（C）不能。背包满时唱片掉在玩家脚下。 NF [ ] FB [ ]

**多方块 / Multiblock set**
- [ ] **J3-3 四个朝向放置**：录音台主机、唱机、刻录机（2 格宽）各朝东 / 南 / 西 / 北放一次，格子位置对，正面朝放置者。 NF [ ] FB [ ]
- [ ] **J3-4 占格放不下**：某一格被占时整体放不下、物品不扣。 NF [ ] FB [ ]
- [ ] **J3-5 拆任一格**（刻录机两格）：拆任意一格整体消失，生存模式掉 1 个物品，创造模式不掉。 NF [ ] FB [ ]
- [ ] **J3-6 TNT / 爆炸**：TNT 炸掉一格后整体消失、最多掉 1 个物品；不留没有主格的"幽灵格"。 NF [ ] FB [ ]
- [ ] **J3-7 活塞推不动**：活塞不能推动三台设备的任一方块。 NF [ ] FB [ ]

**旧录音台迁移 / Desk migration**
- [ ] **J3-8 旧存档迁移**：见下面 S 段（旧的大录音台 / 高唱机 / 2×2 刻录机载入后只留新形状，歌和唱片都在）。 NF [ ] FB [ ]

**比例 / Scale（§18）**
- [ ] **J3-9 比例不跳**：录音台、唱机、刻录机和效果器、箱头摆在一起比例协调；4 轨机和 J2 时一样大；监听音箱放在录音台两侧。 NF [ ] FB [ ]

**录音台界面 / Desk UI（§18）**
- [ ] **J3-10 输入状态灯**：拔掉声卡或不拿吉他时输入灯灰、录音键不可按、提示去 K 菜单选输入设备；接上后灯绿、能录。 NF [ ] FB [ ]
- [ ] **J3-11 "更多"抽屉**：成员管理、改歌名、清空、导出 WAV、刻录只在"更多"抽屉里；删除音轨要点两次（确认）。 NF [ ] FB [ ]
- [ ] **J3-12 布局**：GUI 缩放 1–4、窗口缩到 640×360 都不重叠、不出界、都能点到。 NF [ ] FB [ ]

**状态与动画 / States & animation**
- [ ] **J3-13 夜里不开光影**：录音台 PLAY / REC 灯、唱机电源灯、刻录机进度灯在暗处亮；预备拍时 REC 按拍闪、上传时琥珀灯闪；播放时磁带轴转、电平表跟着声音跳；两台客户端看到的唱盘角度和闪灯节奏一致。 NF [ ] FB [ ]

**唱机 / Record player**
- [ ] **J3-14 朝向与投影**：唱机朝四个方向各放一次，投影乐手的站位和朝向都对（按录音时布局绕竖轴旋转，站在地面上）。 NF [ ] FB [ ]
- [ ] **J3-15 唱盘转速与唱臂**：唱盘 33⅓ 转/分（数 30 秒转 16–17 圈）；唱臂放上、抬起有过渡动画。 NF [ ] FB [ ]
- [ ] **J3-16 最多 2 个出声 + 红石**：唱机和录音台挨着时最多 2 个来源出声；红石控制唱机播放 / 停止（谁都能拉）。 NF [ ] FB [ ]

**导入导出 / Import & export**
- [ ] **J3-17 跨加载器互通**：在 NeoForge 上导出 `.riffsong`，在 Fabric 单人和另一台服务器上导入，皮肤和琴的外观都正确；导入 / 导出时刻纹头移动、进度灯逐颗亮。 NF [ ] FB [ ]
- [ ] **J3-18 限制提示**：关闭导入、冷却中、达到每日上限时，界面都有相应提示（不能导入）。 NF [ ] FB [ ]
- [ ] **J3-19 恶意文件被拒**：用十六进制编辑器把版本号改成 2 再导入，被拒并提示原因；不扣空白唱片。 NF [ ] FB [ ]
- [ ] **J3-20 找不到快照**：把唱片带到别的世界放进唱机，动作栏提示找不到，唱片留在手上。 NF [ ] FB [ ]

**光影 / Shaders**
- [ ] **J3-21 Sodium + Iris**：各加载器对应版本开一个光影包，三台设备的静态模型、发光灯、BER 部件（磁带轴、电平表、唱盘、唱臂、刻纹头）都正常显示，不闪烁、不错位，日志没有 mixin 报错；关掉光影再看一次发光灯。 NF [ ] FB [ ]

**早前任务推迟到 J3 的冒烟 / Deferred smoke**
- [ ] **J3-22 夜里拍 F2 截图**：夜里给录音台整套（含灯箱、音箱灯）拍 F2 截图，状态一眼看得出（截图随任务一起交）。 NF [ ] FB [ ]
- [ ] **J3-23 红石点亮 PLAY 灯**：给录音台接拉杆播放，PLAY 灯亮、磁带轴转；拉回停止、灯灭。 NF [ ] FB [ ]
- [ ] **J3-24 字牌 / 标签远处不 z-fight**：走远看录音台的字牌和唱片标签，不闪烁、不重叠（z-fight）。 NF [ ] FB [ ]
- [ ] **J3-25 Sodium 区块边界**：主格画的部件跨出格子，Sodium 下区块边界不出现闪烁 / 消失（section-border pop）。 NF [ ] FB [ ]
- [ ] **J3-26 唱机区块加载失败后灯灭**：唱机区块加载失败后电源灯熄灭，不一直亮着（lamp-off after failed chunk load）。 NF [ ] FB [ ]
- [ ] **J3-27 唱机 TNT / 重启 / 插入取出**：TNT 炸唱机 → 整体消失、最多掉 1 个；重启世界后唱机状态（在放 / 停止）恢复；插入 / 取出唱片正常，创造模式不复制唱片。 NF [ ] FB [ ]
- [ ] **J3-28 setblock 斜对角 / 主格**：`/setblock` 放一个录音台主格 → 自动长成整套；`/setblock` 把斜对角格换成别的方块 → 整套消失、掉 1 个物品。 NF [ ] FB [ ]
- [ ] **J3-29 （已由 S 段取代）** 旧的 2×2 录音台不再保留半张桌子，见 S4。
- [ ] **J3-30 （已由 S 段取代）** 旧家具格子直接消失，不伤邻居，见 S4。
- [ ] **J3-31 runServer**：两个加载器的专用服务器都能启动到 Done，客户端能连上。 NF [ ] FB [ ]

---

## R. 自由站位录音 / Free-position recording

先放一台录音台、一把吉他、一个箱头、一个二合一、一个接收器。NeoForge 与 Fabric 各做一遍。R-2、R-5、R-6 需要两个客户端。

- [ ] **R-1 有线接入**：箱头 SPEAKER_OUT 用音箱线接录音台 SPEAKER_IN；二合一新 OUT 口用乐器线接录音台 IN；吉他直接插录音台 IN（干声：没有箱头模拟、没有声像）。三种都能让"新建音轨"变可点。**另外核对**：录音台模型上各插孔位置对不对、二合一 OUT 孔位置对不对（尚未在游戏里确认过）。 NF [ ] FB [ ]
- [ ] **R-2 无线接入**：吉他经接收器 → 效果器 / 箱头 → 录音台能接入；**手持吉他潜行右键录音台**直接配对能接入（普通右键仍是打开面板）。 NF [ ] FB [ ]
- [ ] **R-3 二合一 → 录音台链**：二合一 OUT 接录音台，声音从录音台出来、二合一喇叭不响（尚未验证）。 NF [ ] FB [ ]
- [ ] **R-4 新建音轨 → 绿点 → 走开录音**：没接入时"新建音轨"是灰的（**看起来要变暗**，状态行提示先接信号）；接入后点"新建音轨"，按钮变"取消"，左下角出现绿点；走开 20 格右键开弹 → 红闪预备拍 → 红点录音 → 灰点上传 → 投影站在录音的位置。 NF [ ] FB [ ]
- [ ] **R-5 两人同时绿点**：两人各有预留位，同一台录音台；一人开录，另一人变黄；录完变回绿。 NF [ ] FB [ ]
- [ ] **R-6 录音中作废**：录音中拔线、或走出 32 格、或点"取消"→ 这一条作废、回绿，歌里没有半条音轨。 NF [ ] FB [ ]
- [ ] **R-7 客户端强关**：录音中强关客户端，5 秒后服务器作废这一条（别人看到录音台空闲）；重进后预留位已被丢（下线即丢）。 NF [ ] FB [ ]
- [ ] **R-8 录音台挪 / 转投影**：点音轨名选中，← → ↑ ↓ 每下 0.5 格、方向按"站在录音台前面对它"的视角；⟲ ⟳ 每下 15°，**投影肉眼可见在转**（尚未验证）；偏移到 34 格上限不再动；成员只能动自己的，队长全部。刻唱片后新站位跟着走。 NF [ ] FB [ ]
- [ ] **R-9 唱机面板**：空手右键唱机（没唱片也能开）；面板里有曲名、音轨数和列表、方向键，调站位后投影变了；"恢复原样"去掉覆盖；"取出唱片"弹出唱片；换唱片后覆盖清空；拆掉唱机覆盖也没了。 NF [ ] FB [ ]
- [ ] **R-10 声音从录音台出来**：链终点是录音台时声音从录音台出来、箱体 / 二合一不响。 NF [ ] FB [ ]
- [ ] **R-11 进度与导入限制**：第一次有效接入服务器发放 milestone `desk_connected`（进度树没有对应节点，只能用 `/advancement` 或附属进度观察）；旧版本导入偏移大于 18 格的 `.riffsong` 被拒绝。 NF [ ] FB [ ]

---

## W. Windows WASAPI（仅 Windows）

在 Windows 10/11 上测。准备：一块 USB 声卡（输入输出同一块）、耳机、吉他；K 菜单里把这块声卡**明确选为输入和输出**（输出选"默认"不会独占）；游戏声音（选项 → 音乐和声音 → 输出设备）设成另一个设备（电脑扬声器或另一块声卡）；声卡直接监听关掉。日志在 `logs/latest.log`，搜 `WASAPI`。NF = NeoForge，FB = Fabric。
参考（JAM BUDDY II，Windows 11）：独占两侧周期 3 ms（144 帧），往返约 22 ms，glitches 0；共享低延迟改前约 65 ms、共享改前约 72 ms（共享渲染以前每次补满整个缓冲）；限制共享渲染水位（一个周期 + 1.5 ms）之后，估算共享低延迟约 56 ms、共享约 61 ms（待真机确认）；以前的 OpenAL 约 100 ms。

- [ ] **W1 启动日志**：K 菜单里把声卡明确选为输出（不是"默认"），开始演奏后日志里有 `WASAPI started: capture=exclusive render=exclusive …`，`WASAPI hot path: … direct=true`，估算往返（est. round trip）小于 25 ms；K 菜单显示"WASAPI 独占 · … ms 周期 · 往返约 … ms"。 NF [ ] FB [ ]
- [ ] **W2 十分钟稳定**：连续弹 10 分钟，每分钟的电平日志里 `glitches=0`，看探针或日志里的欠载分项：稳态下 renderWantsMore / afterLateWake 应接近 0，开始时的 gatePriming 是正常的；没有越来越慢，没有爆音。 NF [ ] FB [ ]
- [ ] **W3 游戏声音不受影响**：弹琴时游戏自己的声音（音乐、脚步、方块声）继续从它自己的设备正常播放。 NF [ ] FB [ ]
- [ ] **W4 演奏中拔掉声卡**：K 菜单状态显示"设备已断开"（`device_disconnected`），不会悄悄换成别的麦克风；插回后能重新选择并恢复。 NF [ ] FB [ ]
- [ ] **W5 Discord/浏览器同卡共享**：Discord 或浏览器（播放视频）使用同一块声卡的共享模式，同时弹琴；两边都正常，没有爆音。 NF [ ] FB [ ]
- [ ] **W6 独占开关**：K 菜单"独占模式"关闭后，日志/状态变成共享低延迟（延迟变高）；其他程序能同时使用这块声卡；再开回独占，延迟回到 W1 的水平。 NF [ ] FB [ ]
- [ ] **W7 失败后重试**：先让它失败（例如另一个程序独占着这块声卡），K 菜单显示"WASAPI 未启用，已改用 OpenAL · 原因"；排除原因后点"重试 WASAPI"，不重启就回到 WASAPI。 NF [ ] FB [ ]
- [ ] **W8 崩溃哨兵**：开始演奏后 5 秒内用任务管理器强制结束 javaw（5 秒后锁文件已经删掉，测不到）；`config/riffcraft-wasapi.lock` 残留；再启动游戏，聊天栏提示"上次启动时 Windows 低延迟音频出错……"，本次走 OpenAL，锁文件被删；K 菜单点重试可恢复。正常退出游戏后 `config/` 里没有 `riffcraft-wasapi.lock` 和 `riffcraft-wasapi-enum.lock`。 NF [ ] FB [ ]
- [ ] **W9 K 菜单布局**：GUI 缩放 2、3、4 和自动下，WASAPI 状态行、独占开关、重试按钮、其余设置都不重叠、不被截断、都能点到。 NF [ ] FB [ ]
- [ ] **W10 切换后端**：后端 自动 → openal → wasapi 来回切；每次切换后能弹、有声、状态行与日志的模式正确；切回 wasapi 时没有残留的独占占用（其他程序仍能用这块声卡）。 NF [ ] FB [ ]
- [ ] **W11 开流静音**：独占模式进游戏、切到电吉他后，前约 0.8 秒没有声音，之后淡入，没有"噗"声；共享模式没有这段静音。 NF [ ] FB [ ]
- [ ] **W12 看门狗不误判**：JAM BUDDY 独占模式下，进出世界 5 次，每次都保持独占（状态行约 22 ms），从不弹出"独占不稳定，已切到共享"的提示；`config/riffcraft-wasapi-exclusive.lockout` 不存在。 NF [ ] FB [ ]
- [ ] **W13 掉线提示**：弹琴时拔掉 JAM BUDDY 的 USB（或等电池耗尽），状态显示"设备已断开"，而不是"卡住"；重新插上后点「重试 WASAPI」能恢复。 NF [ ] FB [ ]

## A'. 木吉他琴箱（新）
- [x] **A'1 试听**：已选加强版（h1–h3）作为游戏默认（2026-12-08）。a1–a3 含蓄版留作对照。
- [ ] **A'2 游戏内**：拿 D 型 / Jumbo / GA 三把木吉他各弹一段，听得出琴箱共鸣（加强版：低频会"嗡"、中频挖空、高频更亮）和不同箱型的差异；切换吉他时没有咔哒声；电吉他音色不变。 NF [ ] FB [ ]
- [ ] **A'3 联机**：另一位玩家听到的木吉他也带琴箱音色（不会叠两遍）。


### 怎么看日志 / How to read the log

| 日志（搜 `WASAPI`） | 正常值 |
|---|---|
| `WASAPI started: capture=… render=…` | 两侧都是 `exclusive`（输出设备与游戏声音设备不同时）；`period=144 frames (3.00 ms)`；`buffer=144/144`；格式 INT16 或设备支持的格式，48000 |
| `est. round trip=` | 独占 约 22 ms（小于 25 即通过）；共享低延迟 约 56；共享 约 61（限制共享渲染水位后的估算） |
| `WASAPI hot path: … direct=true` | `client`、`capture`、`render` 三个都是 true（false 只是更多分配，不是错误） |
| `mode=exclusive/exclusive period=… glitches= underruns= drops=` | `glitches=0`；`underruns` 稳态不涨（开始时几个 gatePriming 正常），共享模式 `renderStarved=0`；`drops`、`drift` 很小且不持续增长 |
| `WASAPI: could not join MMCSS` | 不应出现；出现说明线程是普通优先级 |
| 回退原因（`WASAPI not in use` / `disabled: previous run crashed`） | 正常使用时不应出现；出现就按 W7/W8 查原因 |

注意：iVCam 之类的虚拟麦克风在空闲时会持续送 SILENT 包并带 DATA_DISCONTINUITY；这些计为 `idleDisc`（设备空闲，没有音频丢失），不算 glitch。

---

## N. 新手指南 / First-run guide

每项单人世界做一遍（N-8 需要两个客户端）。NeoForge 与 Fabric 各勾一次。NF = NeoForge，FB = Fabric。

- [ ] **N-1 新配置拿吉他提示按 K**：删掉（或改名）`config/riffcraft-client.json` 后进游戏，副手拿吉他、还没按过 K 时会提示按 K；按 K 进入 5 页设置向导（选输入设备 → 检查信号 → 听一听 → 延迟 → 完成）。 NF [ ] FB [ ]
- [ ] **N-2 旧配置直接进设置页**：保留旧版 `config/riffcraft-client.json`（已有配置、没有 `setupWizardDone`）进游戏，拿吉他不出提示，按 K 直接进普通设置页。 NF [ ] FB [ ]
- [ ] **N-3 随时能跳过、不卡页**：任何一页点"跳过，进入完整设置"都直接进 K 菜单；不弹琴也能一路点"下一步"到完成。之后再按 K 不再弹向导。 NF [ ] FB [ ]
- [ ] **N-4 没有输入设备也能完成**：向导里拔掉声卡（或电脑没有输入设备）时页面有提示，不卡住，能一路跳过 / 完成。 NF [ ] FB [ ]
- [ ] **N-5 矮窗口能点到"设置向导"**：K 菜单标题栏的"设置向导"按钮在窗口很矮（需要滚动）时也能看见、能点到；GUI 缩放 1–4 各试一次。 NF [ ] FB [ ]
- [ ] **N-6 配方书里有吉他和拨片**：新建世界进入后打开配方书，能看到吉他和拨片的配方（RiffCraft 配方全部解锁）。 NF [ ] FB [ ]
- [ ] **N-7 9 个进度按顺序完成**：在 RiffCraft 标签页按顺序完成 9 个进度（RiffCraft → 第一把吉他 → 第一声 → 插电 → 踩下去 → 第一轨 → 母带 → 正在播放，加上乐队）；除根进度 RiffCraft 外每个都弹进度提示，聊天栏没有全服公告。 NF [ ] FB [ ]
- [ ] **N-8 两个客户端组乐队**：两个客户端，A 邀请 B 进乐队；被邀请的 B 拿到"乐队"进度。 NF [ ] FB [ ]
- [ ] **N-9 重跑向导后设置保留**：在 K 菜单点"设置向导"重跑一遍（改选或跳过），完成后原有设置（输入 / 输出设备、音量等）都还在。 NF [ ] FB [ ]

## S. 设备改版 / Device redesign（唱机 1 格、刻录机 2×1、录音台 1 格主机 + 监听音箱）
- [ ] **S1 放音箱配对**：在录音台左右各隔 1 格放一只监听音箱，两只指示灯都亮；只放一只则那只亮、另一侧无；录音台正前方 / 正后方 / 正上方的音箱不配对（灯不亮）。 NF [ ] FB [ ]
- [ ] **S2 回放出声**：两只都配好，播放时声音从两只音箱出来，站位偏左的投影偏左声道、偏右的偏右（4 格满声像）；拆掉一只后无咔哒声，退回从投影出声。 NF [ ] FB [ ]
- [ ] **S3 两台主机抢音箱**：两台录音台挨得近、共用中间一只音箱：音箱只配给较近的那台，另一台退回从投影出声。 NF [ ] FB [ ]
- [ ] **S4 老存档迁移**：打开改版前的存档：旧的 2×2 录音台、2 高唱机、2×2 刻录机多出的格子消失且不掉落物品；歌、唱片、刻录内容都在；每台旧的整套录音台一次性掉 2 只监听音箱，再载入不重复掉。 NF [ ] FB [ ]
- [ ] **S5 录音者远处跟弹**：连好录音台的玩家站在 20 格外准备 / 预备拍 / 录音，听到的音箱伴奏不随距离变小、和节拍对齐；旁观的别人仍按距离衰减。 NF [ ] FB [ ]
- [ ] **S6 唱机不变**：唱机仍从投影位置出声（旁边有音箱也一样），放唱片、取唱片、红石起停都正常。 NF [ ] FB [ ]
- [ ] **S7 插口位置**：乐器线 / 音箱线接录音台时，线头落在 4 轨机背面（机身后板外），不插进后面的灯箱杆里；两个插口左右分开。 NF [ ] FB [ ]
- [ ] **S8 两只音箱同时没了**：播放时用 TNT 或 /fill 一次拆掉两只音箱：声音马上回到投影，不再从空位置出来。 NF [ ] FB [ ]
- [ ] **S9 跨区块边界的老录音台**：老存档里骑在区块边界上的 2×2 录音台 / 刻录机，从主格那一侧走近：没有残留的隐形格子，旁边能正常放音箱，补偿的 2 只音箱还在地上。 NF [ ] FB [ ]
