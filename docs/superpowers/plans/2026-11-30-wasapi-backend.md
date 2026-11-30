# Windows WASAPI 低延迟后端 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Windows 上用原生 WASAPI（独占 / 低延迟共享 / 共享，失败退回 OpenAL）把吉他往返延迟从约 100 ms 降到独占 ≤ 15 ms、共享 ≤ 30 ms，且任何失败都不崩游戏。
**Architecture:** 仿照 macOS 的 CoreAudio 后端：纯逻辑（格式协商、周期选择、模式回退、采样转换、崩溃哨兵、延迟估算）放可在 Mac 测试的类；COM 绑定集中在 `audio.io.wasapi`（JNA + jna-platform，vtable 序号逐个对照 SDK 头文件）；一个 MMCSS 提权的事件驱动音频线程，以渲染事件为节拍，把输入环形缓冲 → 现有 `RealtimeProcessor` 效果链 → 渲染缓冲。
**Tech Stack:** Java 21、JNA 5.14 + jna-platform 5.14（随 Minecraft 提供，`compileOnly`）、WASAPI（mmdeviceapi / audioclient / avrt）、JUnit 5。
**Spec:** `docs/superpowers/specs/2026-11-30-wasapi-backend-design.md`

## Global Constraints
- 目标：独占 ≤ 15 ms、低延迟共享 ≤ 30 ms 往返（同一 USB 设备）。
- 不打包任何原生库；JNA/jna-platform 用 Minecraft 自带的 5.14（`compileOnly`，不 shade）。
- 音频线程零分配、不加锁、不做 I/O、不打日志（CONTRIBUTING 规则 4）。
- 任何 HRESULT 失败 → 释放已获取对象 → 退下一级（独占→低延迟共享→共享→OpenAL），日志与 K 菜单说明原因；绝不抛到游戏主线程。
- 崩溃哨兵：`config/riffcraft-wasapi.lock`，初始化前写、稳定运行 5 s 后删；启动发现残留 → 本次禁用 WASAPI 并提示。
- 只在 Windows 上启用（`auto` 在 Windows = WASAPI）；Mac/Linux 行为完全不变。
- 每个 COM 方法在代码里注明其 SDK 头文件中的 vtable 序号（含继承的 IUnknown 3 个）。
- 在 `jam-j1` 分支上提交，不推送。

## Review Focus
1. **vtable 序号错一个就崩**：每个接口一张序号表，`WasapiVtableTest` 把代码里的常量与计划附录的表逐一比对（表来自 SDK 头文件），评审逐条核。
2. **独占模式不释放**：退出、切换后端、断开时都 Stop/Release → `WasapiLifecycleTest`（用假的绑定层）断言每个 acquire 都有 release。
3. **格式协商漏掉 24-in-32 / int32 设备**：`WasapiFormatTest` 覆盖 float32、int32、int24-in-32、int24 packed、int16 × 44.1/48 kHz 的协商与双向转换（含削顶与符号）。
4. **输入输出不同步导致爆音或延迟增长**：复用 `RingRender`/`Declick`，`WasapiDuplexSimTest` 模拟采集与渲染周期不同、轻微漂移 10 分钟无增长、无硬切。
5. **崩溃后无法恢复**：`CrashSentinelTest`（残留锁 → 禁用一次 + 提示；正常运行 5 s → 删除）。

---

### Task 1: 纯逻辑（Mac 可测）
**Files:** Create `audio/io/wasapi/WasapiFormat.java`（候选格式表、`negotiate(Predicate<Format> supported)`、`toFloat`/`fromFloat` 各格式转换）、`PeriodPlan.java`（由 default/min period 与是否独占选周期、缓冲帧数、`latencyMs()`）、`ModeChain.java`（EXCLUSIVE → SHARED_LOW → SHARED → OPENAL 的回退顺序，记录每级失败原因）、`CrashSentinel.java`（锁文件读写，纯 `Path` 操作）；Tests：`WasapiFormatTest`、`PeriodPlanTest`、`ModeChainTest`、`CrashSentinelTest`。
- [ ] 先写测试（转换往返误差、24-in-32 左对齐、16 位削顶、周期选择：独占取 min period、共享取 IAudioClient3 最小、普通共享取 default；回退顺序与原因；哨兵）→ 看到失败 → 实现 → 通过 → 提交。

### Task 2: COM 绑定层
**Files:** Create `audio/io/wasapi/WasapiNative.java`（Ole32 CoInitializeEx/CoCreateInstance、Kernel32 CreateEvent/WaitForSingleObject/CloseHandle、Avrt AvSetMmThreadCharacteristics/AvRevert…）、`ComObject.java`（按 vtable 序号调用、Release）、接口包装 `MMDeviceEnumerator`、`MMDevice`、`PropertyStore`（PKEY_Device_FriendlyName）、`AudioClient`（含 IAudioClient3 的 GetSharedModeEnginePeriod / InitializeSharedAudioStream，QueryInterface 失败则不可用）、`AudioCaptureClient`、`AudioRenderClient`；常量类 `WasapiIds`（CLSID/IID/错误码/标志）。Test：`WasapiVtableTest`（常量对照附录表）、`WasapiIdsTest`（GUID 字符串解析正确）。
- [ ] 序号表先写进测试（来自附录）→ 实现绑定 → 测试通过；Mac 上只编译，不调用。
- [ ] 每个方法注释：`// IAudioClient::Initialize — vtable 3`（举例；以附录为准）。

### Task 3: WasapiBackend + 引擎接入
**Files:** Create `audio/io/wasapi/WasapiBackend.java`（打开：枚举 → 按名字匹配（复用 `DeviceNames`）→ 按 `ModeChain` 逐级尝试初始化 → 建事件 → Start；音频线程：MMCSS → 循环等渲染事件 → 拉取采集包进 `FloatRing` → `RingRender` 取一块 → `RealtimeProcessor` → 转格式写渲染缓冲；`stop/close` 释放全部）、Modify `AudioEngine`（Windows 上 `auto`/`wasapi` 走 WASAPI，失败退回 OpenAL，仿照 `runCoreAudio` 的接入方式；设备列表；`latency()`；断开/卡住语义与现有一致）、`CrashSentinel` 接入；Tests：`WasapiLifecycleTest`、`WasapiDuplexSimTest`（假绑定层/假事件时钟）。
- [ ] 测试先行（acquire/release 成对、AUDCLNT_E_DEVICE_INVALIDATED → 断开、10 分钟漂移模拟无增长无硬切、哨兵生效）→ 实现 → 全部测试 + 构建通过 → 提交。

### Task 4: K 菜单与提示
**Files:** Modify `AudioSettingsScreen`（后端选项加 WASAPI；"独占模式"开关与说明："独占时其他程序不能同时用这块声卡"；显示实际模式/周期/估算往返延迟）、`ClientConfig`（`audio.wasapiExclusive`，默认开）、语言生成器（中英）；哨兵触发时的一次性提示。Test：`ConfigMigrationTest` 新字段默认值；Python `test_lang`。
- [ ] 实现、测试、提交。

### Task 5: 文档、Windows 测试清单、打包
- [ ] README 中英（Windows 推荐用 WASAPI 独占；关掉声卡直接监听）、`docs/ARCHITECTURE-AND-PORTING.md`（WASAPI 后端一节，含线程图与回退链）、`CREDITS`（无新依赖，注明使用 Minecraft 自带 JNA）。
- [ ] 测试清单新一节 **W. Windows WASAPI**：独占/共享两模式各测延迟（K 菜单数值 + 耳感）、10 分钟稳定、拔插、同时开 Discord/浏览器、关掉独占后其他程序能用、强制崩溃后的哨兵提示、切回 OpenAL。
- [ ] 全部测试 + 构建；两个 jar 复制到 `build/test-0.1.1/`；最终整体审查。

## 附录：vtable 序号（实现者须对照 Windows SDK 头文件逐条核实后写入 `WasapiVtableTest`）
IUnknown：QueryInterface 0、AddRef 1、Release 2。
其余接口的方法序号由实现者从 `mmdeviceapi.h`、`audioclient.h`、`propsys.h` 的接口声明顺序推出（IUnknown 之后从 3 开始，IAudioClient3 继承 IAudioClient2 继承 IAudioClient），在提交说明里列出来源行。
