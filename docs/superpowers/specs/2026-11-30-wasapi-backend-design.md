# Windows 原生低延迟音频后端（WASAPI）设计

日期：2026-11-30 · 状态：用户已确认（"开始做吧，一定要做好，毕竟 Windows 是大部分 MC 玩家的选择"）
版本：随 0.1.1 一起（Windows 实测是 0.1.1 发布的前提）

## 1. 意图
Windows 是大多数玩家的平台。现在 Windows 只能走 OpenAL Soft / Java Sound：用户实测 JAM BUDDY II 往返约 100 ms（OpenAL 采集一批 ~20 ms + 我们的输出排队 ~24 ms + OpenAL 共享模式设备缓冲 50 ms），弹琴完全不可用。Mac 上我们有直接调用 CoreAudio 的后端（约 10 ms）。Windows 需要同等级别的原生后端。

## 2. 目标 / 非目标 / 反目标
- **目标**：Windows 10/11 上，同一块 USB 声卡（输入+输出）往返延迟 **独占模式 ≤ 15 ms、低延迟共享模式 ≤ 30 ms**（以 K 菜单延迟估算 + 用户耳朵为准）；长时间演奏无爆音/无累积延迟；任何失败都安全退回 OpenAL，不崩游戏。
- **非目标**：ASIO（Steinberg SDK 许可不适合开源发布）；多声道路由；Windows 7/8。
- **反目标**：原生调用写错导致游戏崩溃且玩家无法恢复；独占模式抢走声卡后不释放；比 OpenAL 更差的稳定性。

## 3. 方案（用户已选：做原生 WASAPI 后端）
| 选用 | 放弃 | 原因 |
|---|---|---|
| **JNA + jna-platform 直接调 WASAPI（COM）**：IMMDeviceEnumerator → IMMDevice → IAudioClient / IAudioClient3 → IAudioCaptureClient / IAudioRenderClient；事件驱动 | 只调 OpenAL 参数 | 共享模式设备缓冲是硬下限，最多省十几 ms |
| | ASIO | 许可证、需要厂商驱动 |
| | 自带原生 DLL | 违反"不打包平台原生库"；JNA 与 jna-platform 已随 Minecraft 提供（5.14） |

## 4. 设计要点
- **模式优先级**：① 独占 + 事件驱动（最小设备周期，格式按设备支持协商：float32 / int32 / int24-in-32 / int16，44.1/48 kHz）→ ② 共享低延迟（IAudioClient3.InitializeSharedAudioStream，取引擎支持的最小周期）→ ③ 普通共享事件驱动 → ④ 退回 OpenAL（现有）。K 菜单显示实际模式、周期与延迟估算；"独占模式"可开关（独占时其他程序不能同时用这块声卡，界面说明）。
- **线程**：一个专用音频线程，用 MMCSS（avrt.dll AvSetMmThreadCharacteristics "Pro Audio"）提权；**以输出事件驱动**：每个周期 WaitForSingleObject(渲染事件) → 读出采集端可用的所有包进环形缓冲 → 取一个周期的输入 → 交给现有 `RealtimeProcessor`（效果链）→ 写入渲染缓冲。不用 JNA 回调。音频线程内零分配、不加锁、不打日志（沿用规则 4）。
- **输入输出同一设备优先**；不同设备时沿用现有 `RingRender`/`Declick`（漂移校正、无咔哒）。
- **安全**：
  - 所有 COM 调用检查 HRESULT；任何失败 → 释放已获取的接口 → 退回下一级模式/OpenAL，并在 K 菜单与日志说明原因。
  - **崩溃哨兵**：初始化前写 `config/riffcraft-wasapi.lock`，成功跑满 5 秒后删除；若启动时发现残留的锁文件（上次在 WASAPI 初始化/运行中崩溃），本次自动禁用 WASAPI 并提示玩家。
  - 设备拔出（AUDCLNT_E_DEVICE_INVALIDATED）→ 与现有"设备断开"一致的处理。
  - 停止/退出时必定 Stop + Release + CloseHandle + AvRevertMmThreadCharacteristics。
- **COM 接口定义**：vtable 序号逐个按 Windows SDK 头文件（mmdeviceapi.h、audioclient.h）核对并在代码注释写明；放在一个只做绑定的包里（`audio.io.wasapi`），纯逻辑（格式协商、周期选择、模式回退、延迟估算、采样格式转换）全部抽成可在 Mac 上单元测试的类。
- **后端选择**：Windows 上 `auto` = WASAPI（失败退回 OpenAL）；仍可在 K 菜单手动选 openal / javasound。

## 5. 验证
- Mac 上：纯逻辑单元测试（格式协商表、周期选择、回退顺序、int16/24/32/float 转换、哨兵逻辑、延迟估算）。
- Windows（用户实测，脚本化步骤写进清单）：独占/共享两种模式下延迟、长时间稳定、拔插、与 Discord/浏览器同时占用、崩溃哨兵、切换后端。
- 日志：启动时一行写明模式、格式、设备周期、缓冲帧数、估算往返延迟；每秒/每分钟的输入电平行附带 underrun/glitch 计数。

## 6. 交给实现者决定
JNA COM 绑定的具体写法（jna-platform 的 `Unknown`/`COMUtils` 或自写 vtable 调用）、格式协商的优先顺序细节、MMCSS 任务名、K 菜单的具体布局。

## 7. 风险
- 我们只能在 Mac 上编译和跑纯逻辑测试，原生部分只能由用户在 Windows 实测；vtable 序号错误会导致崩溃 → 由崩溃哨兵 + 逐项核对 + 审查兜底。
- 部分 USB 声卡独占模式只支持 24/32 位整数 → 格式协商必须覆盖。
