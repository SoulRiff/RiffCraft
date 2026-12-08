# 木吉他琴箱音色 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 木吉他型号不再像"电吉他干声"：在拾音器换声之后加一级参数化琴箱模型（三种箱型），并渲染 A/B 试听 WAV 供用户听评迭代。
**Architecture:** 纯 DSP 类 `audio/dsp/AcousticBody`（无 MC 依赖、零分配），由 `ChainConfig.bodyType` 驱动，在 `ChainRunner` 里紧跟 `PickupVoicer`；箱型来自目录 `GuitarEntry.body()`（`d_type` / `jumbo` / `ga_cut`），电吉他为 null 不处理。
**Tech Stack:** Java 21、现有 `Biquad`、JUnit 5、`DemoRenderTest`（RIFF_DEMO=1）。
**Spec:** `docs/superpowers/specs/2026-11-30-acoustic-body-design.md`（用户选定方案 A）

## Global Constraints
- 只对木吉他型号生效；电吉他、所有效果器/音箱链路行为不变（现有测试与试听基线不变）。
- 音频线程零分配、不加锁（CONTRIBUTING 规则 4）；不增加可感知延迟（早期反射用短延迟线混入，干声直通、不整体延后）。
- 三种箱型性格：D 型（d_type）低频厚、Jumbo 更宽更响、GA（ga_cut）均衡清晰。
- 增益中性：琴箱级前后响度（RMS）差 ≤ ±1.5 dB，不让输出电平跳变；不削波（无非线性除轻压缩）。
- 采样率无关：44.1/48/96 kHz 都正确（滤波器按采样率设计）。

## Review Focus
1. **电吉他被误处理**：`ChainRunnerTest` 断言 bodyType 为 null 时输出与改动前逐样本相同。
2. **滤波器在 96 kHz/44.1 kHz 失真或不稳**：`AcousticBodyTest` 对三种采样率扫频，共振峰位置误差 < 10%、无 NaN/发散。
3. **响度跳变**：`AcousticBodyTest` 用粉噪与吉他样本测前后 RMS 差在 ±1.5 dB 内。
4. **分配**：`AcousticBodyTest` 用 ThreadMXBean 断言处理路径零分配。
5. **切换琴时爆音**：换箱型/从电吉他换到木吉他时状态复位 + 短淡入，`AcousticBodyTest` 断言最大样本跳变阈值。

---

### Task 1: AcousticBody DSP
**Files:** Create `audio/dsp/AcousticBody.java`（`enum Type { D_TYPE, JUMBO, GA_CUT; static Type fromBody(String) }`、`AcousticBody(float sr)`、`setType(Type)`、`process(float[] buf, int n)`、`reset()`），Test `audio/dsp/AcousticBodyTest.java`。
**链（每型参数表写在类里，注释说明出处/取向）：** 高通约 70 Hz → 箱体空气共振峰（D ≈ 95 Hz/+5 dB、Jumbo ≈ 88 Hz/+5.5 dB 更宽 Q、GA ≈ 105 Hz/+3.5 dB）→ 面板共振（≈ 200 Hz 与 ≈ 400 Hz 两个温和峰）→ 去"电吉他鼻音"（≈ 800–1 kHz 中频轻挖）→ 高频光泽搁架（≈ 6–8 kHz +3~5 dB，GA 最亮）→ 轻压缩（快起音、比例 ≈ 2:1）→ 早期反射（3~4 个 2–9 ms 抽头，湿 10–15%，预分配环形缓冲）→ 输出增益补偿（使 RMS 中性）。
- [ ] 先写测试（共振峰位置与相对电平按型号、三种采样率、RMS 中性、零分配、换型无爆音、null 不处理）→ 看到失败 → 实现 → 通过 → 提交。

### Task 2: 接入信号链
**Files:** Modify `audio/ChainConfig.java`（加 `AcousticBody.Type bodyType`，带默认 null 的构造与 `withBody(...)`）、`audio/ChainRunner.java`（PickupVoicer 之后、PRE_PEDALS 之前调用，bodyType 为 null 时完全跳过）、`client/ClientAudio.java`（由手上 `GuitarItem` 的 `entry().body()` / `isAcoustic()` 得到 Type；旧版木吉他无 entry 时用 D_TYPE）；Test：`ChainRunnerTest`（null 时逐样本不变；有型时经过琴箱）、`ClientAudio` 的纯映射测试（body 字符串 → Type）。
- [ ] 测试先行 → 实现 → 全部测试通过 → 提交。

### Task 3: 试听 WAV 与文档
**Files:** Modify `common/src/test/.../DemoRenderTest.java`（新增一组：同一段扫弦/分解和弦 DI 分别过"现在的木吉他（仅压电换声）""D 型""Jumbo""GA"，输出到 `audio-demos/acoustic/`，并写入 stats：响度、频谱重心、100 Hz/200 Hz/400 Hz/1 kHz/6 kHz 频带能量）；若存在 `audio-demos/my_di.wav` 也渲染一份；README 中英"木吉他"一句、`docs/EXTENDING.md` 说明 `body` 字段如何选箱型。
- [ ] `RIFF_DEMO=1 ./run-mac.sh :common:test --tests '*DemoRenderTest' --rerun` 生成 WAV；把文件清单与 stats 写进报告；提交（WAV 不入库，`audio-demos/` 已 gitignore）。
