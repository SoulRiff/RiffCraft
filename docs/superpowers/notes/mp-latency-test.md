# 多人实时音频端到端延迟测试（J1）

自动化测量"发送端信号链输入 → 接收端混音输出"的延迟：本机一个专用服务器 + 两个开发客户端（同一台机器、同一个时钟），
或者只用一个客户端的回环模式（给只能开一个客户端的测试机用）。全程不用点鼠标。

## 怎么跑（macOS，Fabric 开发环境）

```bash
tools/mp_latency_run.sh <输出目录> [发送端秒数=80] [给接收端的额外 -D ...]
tools/mp_latency_run.sh /tmp/mp1 85                                   # 两个客户端
tools/mp_latency_run.sh /tmp/mp2 85 -Driffcraft.test.netJitterMs=40   # 接收端模拟网络抖动
MODE=loopback tools/mp_latency_run.sh /tmp/mp3 85                     # 单客户端回环
MASTER=0 MODE=loopback tools/mp_latency_run.sh /tmp/mp4 85            # 客户端主音量 0
```

脚本做的事：

1. 用 `run-mac.sh` 编译，并通过初始化脚本 `tools/mp_latency_dump.gradle` 把 `:fabric:runClient` / `:fabric:runServer`
   的运行类路径导出来（任务本身不启动），然后停掉 Gradle 守护进程省内存；
2. 在 `run-fabric/` 里直接用 java 启动专用服务器（`online-mode=false`，EULA 已在 run-fabric/eula.txt 里为本地开发服务器同意），
   控制台输入走 FIFO；
3. 依次启动 `RcReceiver`（role=receiver）和 `RcSender`（role=sender），都用 `--quickPlayMultiplayer localhost:25565` 自动进服；
   游戏目录在 `<输出目录>/receiver`、`<输出目录>/sender`（从 run-fabric/options.txt 复制，关掉失焦暂停、音乐，视距 4，60 fps）；
4. 服务器控制台：和平难度、固定正午；给 RcSender 主手拨片 `riffcraft:pick`、副手旧版木吉他 `riffcraft:guitar_md28`
   （旧版吉他不用弦；木吉他不接线也出声，所以信号链增益不为 0、会上传），把 RcReceiver 传送到 RcSender 旁边 1 格；
5. 发送端到时间自动停止并正常退出；接收端在 6 秒没再收到咔哒后正常退出；服务器 `stop`；
6. 跑 `tools/mp_latency.py` 出结果（也写到 `<输出目录>/result.txt`）。

使用 Fabric 是因为开发服务器和 quickPlay 的流程已经在 run-fabric 里跑通过。Windows 上没有 run-mac.sh，可照着脚本的
命令自己拼（或用 Gradle 的 runServer/runClient 加 `-Driffcraft.test.*` JVM 参数，单客户端用 loopback）。

注意：接收端会真的从默认输出设备放出咔哒声（−6 dBFS、5 ms、每秒一次），音量请先调低。

## 系统属性

都只在设置了以后才起作用；不设 `riffcraft.test.role`（客户端）或 `riffcraft.test.loopback`（服务器）时，
钩子完全不加载（调用点都先判断 `TestConfig.ACTIVE` / `TestConfig.SERVER_LOOPBACK`）。

| 属性 | 用在 | 含义 |
|---|---|---|
| `riffcraft.test.role` | 客户端 | `sender` / `receiver` / `loopback`（一个客户端既发又收） |
| `riffcraft.test.clickHz` | 发送端 | 每秒几次咔哒，默认 1 |
| `riffcraft.test.clickMs` / `clickFreq` / `clickDbfs` | 发送端 | 咔哒 5 ms、2000 Hz、−6 dBFS |
| `riffcraft.test.durationSec` | 客户端 | 进世界后多少秒打汇总，默认 0（不限） |
| `riffcraft.test.quit` | 客户端 | 到时间后正常退出，默认 true |
| `riffcraft.test.idleQuitSec` | 接收端 | 收到过咔哒后这么多秒没再收到就汇总并退出，默认 0（不用） |
| `riffcraft.test.desk` | 发送端 / loopback | `true` = J2 录音台冒烟（`DeskSmoke`）：右键 8 格内的录音台；没有音轨就录一轨，有音轨就等投影出现；打 `[rc-test] desk ok …`、截图后退出。用法：服务器控制台 `op` 玩家、给拨片和木吉他、`setblock` 一台录音台；跑两次客户端（录音 → 重进世界看投影） |
| `riffcraft.test.shots` | 发送端 / loopback | `true` = J3 界面截图冒烟（`ScreenShots`）：用夹具状态打开录音台（空闲 / 自己在录 / 别人在录 / 未接吉他 / "更多"抽屉）和刻录机（导出 / 导入有问题 / 上传中）界面，GUI 缩放 2、3 各拍一张，共 16 张 `screenshots/ui-<名字>-gui<k>.png`，打 `[rc-test] shots ok 16` 后退出。一键脚本：`tools/ui_shots_run.sh <输出目录>`（服务器 + 一个客户端，截图复制到 docs/preview/） |
| `riffcraft.test.onsetThreshold` | 接收端 | 起音阈值（线性），默认 0.05 ≈ −26 dBFS |
| `riffcraft.test.netDelayMs` / `netJitterMs` | 接收端 | 下行包人为延迟 + 均匀抖动 0..jitter（在调度线程里等，再交回主线程） |
| `riffcraft.test.loopback=true` | 服务器 | LiveAudioRelay 也把发送者自己的音频发回给他（默认排除发送者） |

## 钩子做了什么

- 发送端（`dev.riffcraft.test.TestHooks` + `SyntheticClickBackend`）：引擎换成合成后端，不打开任何声卡（没有输入设备也行），
  按 128 帧 / 48 kHz 的实时节拍交出"静音 + 咔哒"，本地监听丢弃；手里有拨片 + 吉他后自动 `ClientAudio.toggle()` 开始演奏；
  "让附近玩家听到我"关着就打开（它的"首次使用确认"只是一条聊天提示，没有要点的对话框）。
  咔哒进入信号链（readBlock 返回）时记 `[rc-test] tx n=<序号> t=<微秒>`。
- 发送端不依赖设备和后端：设置里选的是 auto / WASAPI / CoreAudio / OpenAL / Java Sound、输入设备是什么（比如 Windows 上的
  虚拟摄像头麦克风）都一样，合成后端直接顶替采集（`AudioEngine.setBackendOverride`，WASAPI / CoreAudio 路径都被跳过）。
  不需要预置 `config/riffcraft-client.json`。主音量为 0 时木吉他的链路增益也是 0，平时会上传静音；钩子下
  `LiveCapture.setForceSend(true)` 照常上传。
- 接收端：起音检测挂在 `RemoteMix.Bus` 的 `SourceTap` 上——每路解码后的原始单声道 PCM，在距离衰减和听者增益
  （主音量 × 唱片机音量 × 其他玩家音量）之前，增益为 0、混音被跳过时也照样调用，所以和音量设置无关。
  时间按 `RemoteMixOutput` 正要把这一块交给 OpenAL 的时刻算（先静 ≥ 50 ms，再越过阈值；上升沿最多 5 ms；不应期 300 ms），记 `[rc-test] rx from=<玩家> t=<微秒> jb=<ms> ring=<ms> out=<ms>`：
  - `jb`：那一路抖动缓冲的深度（解码线程每 20 ms 发布一次）；
  - `ring`：那一路解码后 PCM 环里还剩的样本（÷48 = ms）；
  - `out`：这一块前面排着的 OpenAL 队列 − 当前块已播放的部分 + 设备延迟（`AL_SOFT_source_latency`），即"交给 OpenAL → 出声"的估计。
  `t` 已经加上了起音在块内的偏移。
- 开始时各打一行 `[rc-test] backend=...`：发送端是引擎实际后端（合成）及其延迟估计、主音量；接收端是远程混音的输出——
  它总是走独立的 OpenAL Soft 设备（共享模式：Windows 上是 OpenAL Soft 的 WASAPI 共享后端，macOS 上是 CoreAudio），
  附第一块的输出延迟估计。本地引擎的 WASAPI 不在回环路径上；输出端延迟已经包含在每条 rx 的 `out` 里。
- loopback 角色：两边都做；客户端不再把"自己"当成非玩家丢掉（`LiveJam.resolvePlayer` 只在这个钩子下放行自己）。
- 音频线程（引擎线程、RiffCraft-JamOut）只往预分配的 `EventRing` 写原始类型；格式化和日志 I/O 在 RiffCraft-TestLog 线程。
- 时钟（`TestClock`）：类初始化时用 `Instant.now()`（JDK 21 / macOS = CLOCK_REALTIME，微秒精度）取锚点，之后用
  `System.nanoTime()` 往前推。两个 JVM 都对着同一个系统墙钟，误差 ≈ 取锚的 1 µs 量化 + 单调钟漂移（ppm 级），远小于 1 ms。

## 怎么看结果

```
python3 tools/mp_latency.py <发送端 latest.log> <接收端 latest.log> [--skip-first 秒]
python3 tools/mp_latency.py <回环 latest.log>
python3 tools/mp_latency.py --selftest
```

每个 tx 配它之后 1 s 内第一个没用过的 rx；没配上的 = 丢失（流刚开始的第一个咔哒通常会丢：抖动缓冲还在起播）。

- `e2e chain-in -> mix handoff` = rx − tx：信号链输入到接收端把那一块交给 OpenAL；
- `e2e chain-in -> speaker (est.)` = 再加 `out`；
- 分解（中位数）：`jb`、`ring`、`out`，剩下的 `remainder` = e2e(mix) − jb − ring，包括：
  采集环凑满一帧（20 ms 帧，0～20 ms）、两帧一包（再等一帧，约 20 ms）、编码线程 5 ms 轮询、发包、服务器主线程转发、
  接收端网络线程 → 主线程交接（按帧率）、解码线程 5 ms 轮询。

接收端每 10 秒还会打一行 `[rc-test] diag`：混音峰值和每路计数
（underruns / ringSqueeze / ringStretch / trims / jbResets / jbDropped / jbLate / jbDup）：
- `ringSqueeze` / `ringStretch`：**样本级**的 PCM 环水位纠正（读的那一刻环里 > HIGH_WATER 就两个样本合一、< LOW_WATER 就插一个插值样本），
  每次 1 个样本，和网络包无关。起播相位让锯齿谷底低于 LOW_WATER 时，`ringStretch` 会一次性涨到差额（≤ 960，常见正好 480 = 一块）
  然后不动——正常；一直涨才是时钟漂移/解码跟不上。（旧名 `drops` / `dups`，Windows R2 的 "dups=480" 就是这个。）
- `jbDup`：同一帧真的收到了两次（抖动缓冲去重，只播一次）；`jbLate`：已经播过/太晚的帧。
用来判断是缓冲太深（ringSqueeze 一直涨）还是欠载（underruns、ringStretch 一直涨）。

## 已知情况

- 开发环境的专用服务器在 `stop` 存完档后进程不退出：有两个启动时就建好的非守护线程池（pool-1 / pool-2，各 8 个线程，
  不是 RiffCraft 的代码，看起来是开发环境的运行时转换器）。脚本等 60 秒后会把线程转储写到 `server-jstack.txt` 再结束它；
  存档已经完成，不影响结果。
- 每次流开始的第一个咔哒通常会"丢"：抖动缓冲还在攒到目标深度（60 ms），起播前的帧不播。分析时可用 `--skip-first 2`。
