# 新手指南 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让看视频下载的新玩家 5 分钟内听到自己的吉他：K 菜单首次设置向导 + 原版进度页里的 RiffCraft 进度（含配方书解锁）。

**Architecture:**
- 服务端：一个自定义进度触发器 `riffcraft:milestone`（条件只有 `id`），由服务端事件点和一个新的 C2S 包 `Milestone` 触发。进度、标签、语言都是数据文件，根进度的配方列表由 `tools/` 生成器写出。
- 客户端：一个纯逻辑状态机 `SetupWizard`，加上一个界面 `SetupWizardScreen`。由 `ClientConfig.SETUP_WIZARD_DONE` 决定按 K 时打开向导还是完整设置页。

**Tech Stack:** Java 21，Minecraft 1.21.1，Architectury 多加载器（NeoForge 21.1.77 / Fabric API 0.116.18），JUnit 5，Python 3 生成器。

**Spec:** `docs/superpowers/specs/2026-12-18-new-player-guide-design.md`

## Global Constraints

- 共享代码放在 `common/src/main/java/dev/riffcraft`，加载器相关的代码只放在 `neoforge/`、`fabric/`。新资源放在 `common/src/main/resources`。
- 代码注释用中文。公开文件里只出现 "Kai (SoulRiff)"，不出现真实品牌名。
- 不改现有网络包的格式。`Milestone` 是新增的 C2S 包。
- 新增文本键同时写 `zh_cn.json` 和 `en_us.json`。进度说明控制在 40 个汉字 / 80 个英文字符以内。
- 向导界面在 GUI 缩放 1–4、窗口 640×360 下都不能重叠或出界，内容放不下时用已有的 `ScrollState` 滚动，风格沿用 K 菜单。
- 新增界面要在游戏内截图，经用户确认后再提交（界面关卡）。
- 只实现 1.21.1。26.3 只在 `docs/ARCHITECTURE-AND-PORTING.md` 的对照表里记一行。
- 构建：`./run-mac.sh <tasks> --console=plain -x :neoforge:downloadAssets`。
- 提交作者用 `-c user.name="Kai (SoulRiff)" -c user.email="325268922+Bocchi-1006@users.noreply.github.com"`，提交信息末尾加 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。

## Review Focus

1. **老玩家升级后不被拦**：已有 `config/riffcraft-client.json` 但里面没有 `setupWizardDone` 字段的玩家，按 K 直接进完整设置页，拿吉他时也不提示。测试：Task 4 `legacyConfigCountsAsDone`。
2. **伪造或刷屏的 `Milestone` 包**：未知 id、每秒大量发包、手里没拿吉他时发包，都直接忽略，不完成进度，也不报错。测试：Task 2 `unknownIdIgnored`、`floodLimitedToTwoPerSecond`、`requiresGuitarInOffhand`。
3. **没有任何输入设备的电脑**（或设备列表为空）：向导仍能翻页、跳过和完成，不崩溃。测试：Task 5 `noDevicesStillCompletes`。
4. **新增配方后忘了更新根进度**：测试失败并指出缺了哪个配方。测试：Task 3 `rootRewardsListEveryRecipe`。
5. **向导布局在 GUI 缩放 4、窗口 640×360 下不重叠、不出界**。测试：Task 5 `wizardFitsAllScales`。

---

### Task 1: `riffcraft:milestone` 触发器与注册

**Files:**
- Create：`common/src/main/java/dev/riffcraft/guide/MilestoneTrigger.java`
- Create：`common/src/main/java/dev/riffcraft/guide/GuideTriggers.java`
- Modify：
  - `platform/RegistryHelper.java`：新增 `trigger` 方法。
  - `neoforge/.../NeoForgeRegistryHelper.java`：用 `DeferredRegister` 注册 `Registries.TRIGGER_TYPE`，并在 `bind` 里 register。
  - `fabric/.../FabricRegistryHelper.java`：`Registry.register(BuiltInRegistries.TRIGGER_TYPES, …)`。
  - 公共注册入口：调用 `GuideTriggers.init()`。
  - `docs/ARCHITECTURE-AND-PORTING.md` §4 对照表加一行"进度触发器注册"。
- Test：`common/src/test/java/dev/riffcraft/guide/MilestoneTriggerTest.java`

**Interfaces:**
- Produces：
  - `<T extends CriterionTrigger<?>> Reg<T> trigger(String id, Supplier<T> factory)`（`RegistryHelper`）
  - `MilestoneTrigger extends SimpleCriterionTrigger<MilestoneTrigger.Instance>`，方法 `void trigger(ServerPlayer p, String id)`
  - `record Instance(Optional<ContextAwarePredicate> player, String id)`，CODEC 字段为 `player`（可选）和 `id`（必填）
  - `GuideTriggers.MILESTONE`（`Reg<MilestoneTrigger>`），id 为 `riffcraft:milestone`

- [ ] **Step 1: 写失败的测试**
  - `instanceCodecRoundTrip`：`{"id":"first_note"}` 解码后 `id()` 是 `"first_note"`；再编码、再解码，结果相等。
  - `instanceMatchesOnlySameId`：`new Instance(Optional.empty(), "a").matches("a")` 为 true，`matches("b")` 为 false。
  - `missingIdRejected`：`{}` 解码失败。
- [ ] **Step 2: 运行 `:common:test --tests '*MilestoneTriggerTest'`，确认失败（编译失败或断言失败）。**
- [ ] **Step 3: 按 Interfaces 实现上面的类型和方法，并在两个加载器注册。**
- [ ] **Step 4: 运行 `:common:test :neoforge:compileJava :fabric:compileJava`，全部通过。**
- [ ] **Step 5: 提交** `"guide task 1: riffcraft:milestone advancement trigger"`。

### Task 2: milestone 的来源（服务端事件点 + `Milestone` 包）

**Files:**
- Create：
  - `common/src/main/java/dev/riffcraft/guide/Milestones.java`（发放入口和 id 常量）
  - `common/src/main/java/dev/riffcraft/guide/MilestoneGate.java`（纯逻辑：白名单、限速、手持）
- Modify：
  - `net/ModNetwork.java`：新增 `record Milestone(String id)`，C2S，`TYPE` 为 `riffcraft:milestone`，`ByteBufCodecs.stringUtf8(32)`。在 `handlePlayState` 里，`playing && level > 0` 时调用 `Milestones.grant(p, FIRST_NOTE)`。
  - `jam/song/SongService.java`：
    - 发出 `TRACK_RECORDED` 处，用 UUID 从服务器取在线的录音者，发放 `track_recorded`。
    - `ADD_MEMBER` 成功（`commit` 返回 null）后，取在线的 `c.target()`，发放 `band_member`。
  - `jam/disc/DiscService.java`：刻录和导入的网络处理里，结果为成功之后，给操作者发放 `disc_burned`。
  - `block/RecordPlayerBlock.java`：`useItemOn` 得到 `Use.INSERTED` 后，给玩家发放 `disc_played`。
- Test：`common/src/test/java/dev/riffcraft/guide/MilestoneGateTest.java`

**Interfaces:**
- Consumes：Task 1 的 `GuideTriggers.MILESTONE.get().trigger(p, id)`，以及 `LiveAudioRelay.heldOk(ServerPlayer)`。
- Produces：
  - `Milestones` 常量：`FIRST_NOTE="first_note"`、`AMP_CONNECTED="amp_connected"`、`PEDAL_IN_CHAIN="pedal_in_chain"`、`TRACK_RECORDED="track_recorded"`、`DISC_BURNED="disc_burned"`、`DISC_PLAYED="disc_played"`、`BAND_MEMBER="band_member"`
  - `static void grant(ServerPlayer p, String id)`
  - `MilestoneGate`：`Set<String> CLIENT_IDS = {AMP_CONNECTED, PEDAL_IN_CHAIN}`，方法 `boolean accept(UUID player, String id, boolean holdingGuitar, long nowMs)`，每个玩家 `RateLimiter(2, 1000)`，方法 `void forget(UUID)` 在玩家登出时调用
  - `ModNetwork.Milestone(String id)` 的处理：`MilestoneGate.accept(…, LiveAudioRelay.heldOk(p), now)` 通过后调用 `Milestones.grant`

- [ ] **Step 1: 写失败的测试**
  - `unknownIdIgnored`：`accept(u, "disc_burned", true, 0)` 和 `accept(u, "xyz", true, 0)` 都为 false，因为服务端判定的 id 不接受客户端上报。
  - `requiresGuitarInOffhand`：`accept(u, "amp_connected", false, 0)` 为 false。
  - `floodLimitedToTwoPerSecond`：同一毫秒内连续调用 5 次，只有前 2 次为 true；1001 ms 后再次为 true。
  - `forgetClearsLimiter`：`forget(u)` 之后，新的一秒内又能通过 2 次。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现 `MilestoneGate`、`Milestones`、`Milestone` 包，以及 5 个服务端事件点。** 登出清理接到已有的玩家登出钩子上，与 `PLAY_STATE_LIMIT` 等现有清理放在一起。
- [ ] **Step 4: 运行 `:common:test :neoforge:compileJava :fabric:compileJava`，全部通过。**
- [ ] **Step 5: 提交** `"guide task 2: milestone sources and C2S packet"`。

### Task 3: 进度、吉他标签、配方列表生成器、语言

**Files:**
- Create：
  - `tools/guide/advancements.py`：扫描 `common/src/main/resources/data/riffcraft/recipe/*.json`，写出 `advancement/guide/root.json` 的 `rewards.recipes`（按 id 排序），以及其余 8 个进度文件。
  - `tools/guide/test_advancements.py`
  - `common/src/main/resources/data/riffcraft/advancement/guide/{root,first_guitar,first_note,plugged_in,pedal,first_track,first_disc,on_air,band}.json`（由生成器写出）
  - `common/src/main/resources/data/riffcraft/tags/item/guitars.json`
- Modify：`assets/riffcraft/lang/zh_cn.json`、`en_us.json`，新增键 `advancements.riffcraft.guide.<name>.title` 和 `.description`。
- Test：`common/src/test/java/dev/riffcraft/guide/GuideDataTest.java`

**进度树**（标题和说明以设计 §4.2 为准，措辞最后交用户过目）：
- `root`：`minecraft:tick`，`show_toast:false`，`announce_to_chat:false`，图标为一把吉他，背景 `minecraft:textures/block/dark_oak_planks.png`。
- `first_guitar`：`minecraft:inventory_changed`，`items:[{items:"#riffcraft:guitars"}]`。
- 其余 7 个都用 `riffcraft:milestone`，条件是对应的 `id`。
- 父子关系：root→first_guitar→first_note→plugged_in→first_track→first_disc→on_air；pedal 的父节点是 plugged_in，band 的父节点是 first_track。
- 这些进度都不发全服聊天公告（`announce_to_chat:false`），只弹提示。

**Interfaces:**
- Consumes：Task 1 的触发器 id `riffcraft:milestone`；Task 2 的 milestone 常量。

- [ ] **Step 1: 写失败的测试**
  - `rootRewardsListEveryRecipe`（Java）：读取 root.json 的 `rewards.recipes`，与 recipe 目录下的文件名集合（加上 `riffcraft:` 前缀）比较，必须完全相等；不相等时，失败信息列出多出和缺少的项。
  - `guitarTagCoversEveryGuitarItem`：`BuiltInRegistries.ITEM` 中命名空间为 riffcraft、且是 `GuitarItem` 的物品，都必须出现在 `guitars.json` 的 values 里。用测试里已有的注册引导方式，参考 `testsupport`。
  - `everyAdvancementHasLangKeys`：9 个进度的 title 和 description 键，在 zh_cn 和 en_us 里都存在，description 不超过上面的长度限制。
  - `parentsFormSpecTree`：读取 9 个文件，parent 关系与上面列出的一致。
  - `test_generator_is_idempotent`（Python）：运行生成器两次，文件字节不变。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 写生成器、标签和语言，运行生成器得到进度文件。**
- [ ] **Step 4: 运行 `:common:test` 和 `python3 -m unittest discover tools`，全部通过。**
- [ ] **Step 5: 提交** `"guide task 3: advancements, guitar tag, recipe unlocks"`。

### Task 4: 客户端：向导完成标志、拿吉他提示、客户端 milestone 上报

**Files:**
- Modify：
  - `config/RiffConfig.java`：新增 `boolean loadedFromLegacyFile(String section, String key)`。加载时如果 json 文件已存在、但没有这个键，返回 true。
  - `ClientConfig.java`：新增 `SETUP_WIZARD_DONE = bool("guide", "setupWizardDone", false)`，以及 `static boolean wizardDone()`，返回 `SETUP_WIZARD_DONE.get() || loadedFromLegacyFile("guide","setupWizardDone")`。
  - `client/ClientAudio.java`：在 `tick()` 里加入：
    - **拿吉他提示**：每次启动游戏最多一次，副手拿着吉他且 `!wizardDone()` 时，在动作栏显示 `riffcraft.guide.press_k`。
    - **客户端 milestone**：`build()` 解析出的信号链到达箱头，且正在弹、`localLevel() > 0` 时，发送 `Milestone(AMP_CONNECTED)`；信号链里有效果器时，再发送 `Milestone(PEDAL_IN_CHAIN)`。每个 id 在每次进入世界时最多发一次，退出世界时清空。
  - 语言文件：键 `riffcraft.guide.press_k`。
- Create：`common/src/main/java/dev/riffcraft/guide/ClientGuideState.java`（纯逻辑：已提示过、已上报过的 id）
- Test：
  - `common/src/test/java/dev/riffcraft/config/RiffConfigLegacyTest.java`
  - `common/src/test/java/dev/riffcraft/guide/ClientGuideStateTest.java`

**Interfaces:**
- Consumes：Task 2 的 `ModNetwork.Milestone`、`Milestones` 常量。
- Produces：
  - `ClientConfig.wizardDone()`、`ClientConfig.SETUP_WIZARD_DONE`
  - `ClientGuideState`：`boolean shouldHint(boolean offhandGuitar, boolean wizardDone)`，`boolean shouldReport(String id)`（同一个 id 第二次调用返回 false），`void resetWorld()`

- [ ] **Step 1: 写失败的测试**
  - `legacyConfigCountsAsDone`：在临时目录写入一个没有 guide 段的 `riffcraft-client.json`，`reload` 后 `wizardDone()` 为 true。
  - `freshConfigNotDone`：空目录（文件不存在），`reload` 后 `wizardDone()` 为 false，并且新写出的文件里有 `setupWizardDone:false`。所以第二次启动时 `loadedFromLegacyFile` 为 false，玩家仍然要走向导。
  - `hintOncePerLaunch`：`shouldHint(true,false)` 第一次为 true，第二次为 false；`shouldHint(true,true)` 为 false。
  - `reportOncePerWorld`：`shouldReport("amp_connected")` 依次返回 true、false；`resetWorld()` 之后再次返回 true。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行 `:common:test :neoforge:compileJava :fabric:compileJava`，全部通过。**
- [ ] **Step 5: 提交** `"guide task 4: wizard flag, hold-guitar hint, client milestones"`。

### Task 5: 首次设置向导界面（界面关卡）

**Files:**
- Create：
  - `common/src/main/java/dev/riffcraft/guide/SetupWizard.java`（纯逻辑状态机）
  - `common/src/main/java/dev/riffcraft/client/screen/SetupWizardScreen.java`
  - `common/src/main/java/dev/riffcraft/client/screen/SetupWizardLayout.java`（纯布局计算，参照 `AudioScreenLayout`）
- Modify：
  - `platform/ClientHooks.java`：按 K 时，如果 `!ClientConfig.wizardDone()`，打开 `SetupWizardScreen`，否则打开 `AudioSettingsScreen`。
  - `client/screen/AudioSettingsScreen.java`：加一个"重新运行设置向导"按钮。
  - 语言文件：向导的全部文字。
  - 截图冒烟测试 `ScreenShots`：加入向导 5 页，各拍 gui2 和 gui3。
- Test：
  - `common/src/test/java/dev/riffcraft/guide/SetupWizardTest.java`
  - `common/src/test/java/dev/riffcraft/client/screen/SetupWizardLayoutTest.java`

**Interfaces:**
- Consumes：
  - Task 4 的 `ClientConfig.SETUP_WIZARD_DONE`
  - K 菜单现有的设备、声道、缓冲按钮逻辑和电平表绘制（抽出来复用，不要复制）
  - `ENGINE.inputPeak()`、`ENGINE.latency().totalMs()`、`BluetoothCallMode`
- Produces：
  - `enum Page { INPUT, SIGNAL, LISTEN, LATENCY, DONE }`
  - `SetupWizard`：
    - `Page page()`、`void next()`、`void back()`、`void skip()`（跳过，直接视为完成）
    - `boolean finished()`
    - `void onLevel(float peak, float gate, long nowMs)`：峰值高于噪声门线并持续 500 ms 后，`signalSeen()` 为 true
    - `boolean showSilentHelp(long nowMs)`：进入 SIGNAL 页 10 s 后仍没有信号时为 true
    - `void answerEcho(boolean heardTwice)`、`boolean showEchoHelp()`
    - `enum Os { MAC, WINDOWS, OTHER }`，`String silentHelpKey(Os os)`
  - 页面切换不受任何条件限制。`back()` 保留之前的状态。`finished()` 为 true 时，界面写入 `SETUP_WIZARD_DONE=true` 并保存。

- [ ] **Step 1: 写失败的测试**
  - `nextWalksAllPages`：从 INPUT 开始，连续调用 4 次 `next()` 到达 DONE；再调用 `next()`，`finished()` 为 true。
  - `skipFinishesFromAnyPage`：在每一页调用 `skip()`，`finished()` 都为 true。
  - `signalNeedsHalfSecond`：`onLevel(0.5,0.1,0)` 后 `onLevel(0.5,0.1,499)`，此时 `signalSeen()` 为 false；`onLevel(0.5,0.1,500)` 后为 true。中途低于门线会重新计时。
  - `silentHelpAfterTenSeconds`：进入 SIGNAL 页的时刻为 t0，`showSilentHelp(t0+9999)` 为 false，`showSilentHelp(t0+10000)` 为 true；已经有信号时为 false。
  - `silentHelpKeyPerOs`：MAC、WINDOWS、OTHER 三个返回值各不相同，并且这三个键在两个语言文件里都存在。
  - `echoAnswerOnlyShowsHelp`：`answerEcho(true)` 后 `showEchoHelp()` 为 true；状态机里没有任何会改设置的输出。
  - `noDevicesStillCompletes`：设备列表为空时（界面那一侧由布局测试覆盖），状态机照样能走到 finished。界面构造时传入空列表不抛异常，用布局函数验证。
  - `wizardFitsAllScales`：`SetupWizardLayout` 在 GUI 缩放 1–4、窗口 {640×360, 854×480, 1280×720, 1920×1080} 下，每一页的控件互不相交、都在屏幕内（可滚动区域按内容高度计算）。
- [ ] **Step 2: 运行，确认失败。**
- [ ] **Step 3: 实现状态机、布局、界面和 K 键路由。** 从 `AudioSettingsScreen` 抽出可复用的设备按钮和电平表，不要复制。
- [ ] **Step 4: 运行 `:common:test :neoforge:compileJava :fabric:compileJava`，全部通过。**
- [ ] **Step 5: 提交代码**（截图不要提交）`"guide task 5: setup wizard screen"`。
- [ ] **Step 6: 界面关卡（停）**：运行 `tools/ui_shots_run.sh`，把向导 5 页的 gui3 截图交给控制者，等用户确认后，再提交截图（`docs/preview/ui-wizard-*.png`）。

### Task 6: 文档、测试清单、构建与冒烟

**Files:**
- Modify：
  - `README.md` / `README.en.md`：在"快速上手"里提到"第一次按 K 会有设置向导、按 L 看进度"。
  - `docs/test-checklist-2026-11-28.md`：新增"新手指南"一节。
  - `docs/EXTENDING.md`：说明附属模组可以给 `#riffcraft:guitars` 标签追加吉他，也可以在自己的进度里使用 `riffcraft:milestone`。

- [ ] **Step 1: 写测试清单项。** NeoForge、Fabric 各勾一次：
  - 新建配置时，拿吉他会提示，按 K 进入向导。
  - 旧配置不会进入向导。
  - 向导每一页都能跳过；拔掉声卡时会出现提示。
  - 进入世界后，配方书里能看到吉他。
  - 9 个进度按顺序完成，且只弹提示、不发全服聊天。
  - 两个客户端加入乐队，被加入的人拿到"乐队"。
- [ ] **Step 2: 构建与冒烟。**
  - `./run-mac.sh clean build` 通过；`python3 -m unittest discover tools` 通过。
  - 两个加载器的 `runServer` 都开到 Done，日志里没有 `advancement`、`Couldn't load` 或 `Unknown criterion` 报错。
- [ ] **Step 3: 提交** `"guide task 6: docs, checklist, build"`。
