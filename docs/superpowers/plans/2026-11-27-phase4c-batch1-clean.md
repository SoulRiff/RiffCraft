# 第 4c 期第 1 批：美式干净二合一 + 压缩 + 合唱 + 调音表 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans. Steps use checkbox (`- [ ]`) syntax.

**Goal:** 新增 Twinline 二合一音箱（CLEAN_US 音色）与压缩、合唱、调音表三个效果器，模型与音色一起交付。
**Architecture:** `AmpVoicing` 切换 `AmpSim` 参数；`ComboAmpBlock` 复用箱头方块实体；新效果器加进 `PedalType`；调音结果经 `TunerReadout`（volatile）给 HUD。模型由 `tools/gen_gear.py` 生成。
**Tech Stack:** Java 21 / NeoForge 1.21.1 / JUnit 5；Python + Pillow。
**Spec:** `docs/superpowers/specs/2026-11-27-phase4c-batch1-clean-design.md`

## Global Constraints
- 构建/测试：`./run-mac.sh test --console=plain`、`./run-mac.sh build --console=plain`；生成器：`cd tools && python3 gen_gear.py && python3 -m unittest test_gen_gear ...`（全套同 4b-2）。
- 非 git：每任务 = 测试 + 构建通过 + 记 `.superpowers/sdd/phase4c1/progress.md`。
- 音频线程不分配、不加锁；致敬名；方块模型 0..16。

## Review Focus
1. 调音表打开时必须完全静音（不能漏声）→ `TunerTest.mutesWhenOn`。
2. 合唱 mix=0 时直通、无延迟 → `ChorusTest.dryWhenMixZero`。
3. 压缩器对小信号不能爆音（补偿上限）→ `CompressorTest.quietSignalBounded`。
4. 旧存档的箱头没有音色类型字段 → 缺省 BRIT → `AmpVoicingTest.defaultsToBrit`。
5. 二合一不接箱体也出声 → `ComboRules.cabinetsFor(isCombo, linked)` 测试。

### Task 1: DSP — 压缩、合唱、调音检测、音色类型
Files: `audio/dsp/Compressor.java`、`Chorus.java`、`PitchDetector.java`、`Tuner.java`、`AmpVoicing.java`，改 `AmpSim.java`；测试 `src/test/java/dev/riffcraft/audio/dsp/*Test.java`。
- `Compressor(float sr)`：params {sustain, attack, level}。
- `Chorus(float sr)`：params {rate, depth, mix}；预分配 50 ms 环形缓冲。
- `PitchDetector.detect(float[] buf, int n, float sr) -> float`（Hz，未检测到返回 0）；`Notes.name(float hz) -> String`、`Notes.cents(float hz) -> float`。
- `Tuner(float sr)`：process 把 buf 清零并累积 2048 样本做检测，结果写 `TunerReadout.hz`（volatile）。
- `AmpVoicing { BRIT, CLEAN_US }`；`AmpSim.setVoicing(AmpVoicing)`。
- 测试：压缩降峰与补偿、小信号上限；合唱 mix=0 直通、mix>0 改变信号；检测 110/220/440 Hz 正弦误差 < 3 音分、名称 A2/A3/A4；调音开时输出全 0；两种音色对同一输入输出不同、BRIT 为缺省。

### Task 2: 效果器注册 + 调音 HUD
Files: `item/PedalType.java`（COMPRESSOR、CHORUS、TUNER，调音 0 旋钮）、`ModRegistry`（若按 PedalType 自动注册则只加语言）、`client/render/TunerHud.java`（`RegisterGuiLayersEvent`，链中有打开的调音表时显示音名 + 音分指针）、语言条目。
- 测试：`PedalTypeTest`（新类型旋钮数、缺省值、itemId）。

### Task 3: 二合一音箱方块
Files: `block/ComboAmpBlock.java`（继承/复用 `AmpHeadBlock` 的交互与 JackHost，节点 AMP）、`AmpHeadBlockEntity`（存 `voicing`，缺省 BRIT；二合一放置时设 CLEAN_US）、`ChainConfig`（+`ampVoicing`）、`ClientAudio`（传入音色、二合一时箱体数 = max(1, 外接)）、`AmpScreen`（按音色显示旋钮名：混响代替临场感）、`ModRegistry`、`CreativeSections`（音箱分区）、`block/ComboRules.java`。
- 测试：`ComboRulesTest.cabinetsFor`、`AmpVoicingTest.defaultsToBrit`。

### Task 4: 模型
Files: `tools/gen_gear.py`（3 个效果器 + 二合一音箱 + 方块状态/物品模型/语言）、`tools/test_gen_gear.py`。
- 压缩：红色、圆形开关；合唱：淡蓝；调音表：黑色铰链踏板 + 顶部显示窗（深色窗 + 绿色指针条）。
- 二合一（Twin 式）：黑皮面、银色面网（带细闪的 `cloth`）、顶部黑色控制面板 + 镀铬旋钮刻度 + 可读 "Fendrix" 与 "TWINLINE REVERB"、提手、护角、脚；元素 0..16。
- 测试：新效果器包络/旋钮/插孔沿用；调音表无旋钮；二合一在一格内、品牌可读、有 _n/_s。
- 最后：全量生成 + 全部测试 + 打包 jar。
