# 第 4b-3 期：光影质感、第一人称、背带、展示方块 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 给模组贴图配 LabPBR 光影贴图，第一人称把吉他挂在身上，加 16 色背带和三个吉他展示方块。

**Architecture:** 贴图全部由 Python 生成器出，所以 `_n/_s` 也在生成器里按"材质图 + 高度图"一起写出（新模块 `tools/models/pbr.py`）。Java 端把 `GuitarBodyLayer` 的"身体 → 吉他"变换抽成共用类，第一人称在世界渲染阶段复用它；背带是数据组件 + 物品栏交互；展示方块共用一个方块实体和渲染器。

**Tech Stack:** Python 3 + Pillow（生成器、unittest）；Java 21、NeoForge 21.1.x、MC 1.21.1、JUnit 5。

**Spec:** `docs/superpowers/specs/2026-11-27-phase4b3-pbr-straps-stands-design.md`（执行者两份都读）

## Global Constraints

- 构建与运行一律用 `./run-mac.sh <任务> --console=plain`（设置 JDK 21 与代理）；生成器测试：`cd tools && python3 -m unittest models.test_outlines models.test_raster models.test_models models.test_pbr test_gen_catalog`。
- 项目不是 git 仓库，用户没要求提交：每个任务的"提交"步骤改成：跑完测试 + `./run-mac.sh compileJava --console=plain` 通过 + 在 `.superpowers/sdd/phase4b3/progress.md` 记一行。
- 发布用，致敬名规则不变；不复制、不改编"零雾构想"的任何文件。
- 不加合成配方；新物品只进创造模式物品栏。
- 吉他贴图 32×32、元素坐标 −16..32（`test_half_pixel_density`、`G.validate`）不变。
- LabPBR 1.3：`_n` RGBA = 法线 X、法线 Y、AO、高度；`_s` RGBA = 光滑度、F0/金属（≥230 金属）、孔隙度/SSS、自发光（255 = 不发光）。
- 用 Python 标准库 + Pillow，不装 numpy（代理下 pip 装不了）。
- 和用户交流用中文。

## Review Focus

1. **生成器全量重跑后旧贴图残留**：`gen_guitars.py` 会清空 `gen/` 目录再写；`_n/_s` 也必须被一起清理和重写，不能出现只有 `_n` 没有原图的孤儿文件。→ Task 2 的测试 `test_no_orphan_pbr_files`。
2. **背带交换时光标上有多条背带**：多于 1 条时旧背带回物品栏、放不下掉地上，不能吞掉。→ Task 4 的 `StrapSwapTest.swapWithStackReturnsOldToInventory`。
3. **展示方块被拆掉、被爆炸炸掉时吉他要掉出来**（`onRemove`），不能消失。→ Task 7 的游戏内验收第 4 条，以及 `DisplayRulesTest.dropsOnRemove`。
4. **展示柜上半格被单独拆掉**：下半格也一起拆，吉他只掉一次。→ Task 7 `DisplayRulesTest.upperHalfBreaksBoth`。
5. **第一人称拿吉他在副手、主手拿拨片**（这是标准弹奏方式）：也要走新的第一人称路径，主手的拨片也不再走原版渲染（否则拨片浮在画面里）。→ Task 3 `FirstPersonRulesTest.offhandGuitarTakesOver`。

---

### Task 1: LabPBR 贴图生成模块

**Files:**
- Create: `tools/models/pbr.py`
- Test: `tools/models/test_pbr.py`

**Interfaces:**
- Produces:
  - `MATERIALS: dict[str, tuple[int,int,int,int]]`：材质名 → `_s` 的 RGBA。键与数值按 spec §6.1 材质表：`gloss`(215,20,0,255)、`matte`(120,20,0,255)、`wood`(140,0,8,255)、`chrome`(235,255,0,255)、`gold`(225,231,0,255)、`black_metal`(180,255,0,255)、`plastic`(170,25,0,255)、`tortoise`(190,25,0,255)、`cloth`(90,0,30,255)、`tolex`(140,0,30,255)、`led_on`(200,20,0,200)。
  - `class PbrCanvas`：和贴图同尺寸，记录每像素材质名与高度（0–255）。方法 `set(x, y, material: str, height: int = 128)`，`fill(material, height=128)`。
  - `maps(img: Image, canvas: PbrCanvas, strength: float = 1.0) -> tuple[Image, Image]`：返回 `(n_img, s_img)`，均为 RGBA、与 `img` 同尺寸。透明像素（alpha 0）在两张图里都写 (128,128,255,0)/(0,0,0,0)。
  - `flat_maps(img: Image, material: str) -> tuple[Image, Image]`：整张一种材质；高度按"不透明像素 = 128、贴图边缘一像素 = 96"出一圈倒角。

- [ ] **Step 1: 写失败的测试** `test_pbr.py`：
  - `test_flat_is_up`：全平高度 → 内部像素 `_n` 的 R、G 都在 127–129，B = 255。
  - `test_step_makes_bevel`：左半高度 64、右半 192 → 交界列的法线 R 明显偏离 128（|R−128| ≥ 20），远离交界的列 R ∈ [127,129]。
  - `test_material_values`：`set(0,0,"chrome")` 的像素 `_s` = (235,255,0,255)；`gold` 的 G = 231。
  - `test_transparent_passthrough`：alpha 0 的像素 `_s` alpha = 0。
  - `test_sizes_and_modes`：两张输出与输入同尺寸、mode == "RGBA"。
  - `test_no_noise`：同一材质、同一高度的区域内 `_n` 像素全部相同（不加噪点，spec 反目标）。
- [ ] **Step 2: 运行确认失败**：`cd tools && python3 -m unittest models.test_pbr -v` → `ModuleNotFoundError: models.pbr`。
- [ ] **Step 3: 实现 `pbr.py`**：法线用 3×3 Sobel 对高度图求梯度，`nx = -dx*strength/255`、`ny = -dy*strength/255`、`nz = 1`，归一化后映射到 0–255；AO：高度比 8 邻域最大值低 ≥ 32 的像素 B = 220，否则 255；高度写进 A。超出边界的邻域按边缘像素复制。
- [ ] **Step 4: 运行确认通过**：同上命令 → 6 个测试 OK。
- [ ] **Step 5: 记进度**（见 Global Constraints）。

### Task 2: 生成器写出 `_n/_s`（吉他 + 其他所有贴图）

**Files:**
- Modify: `tools/models/pixel.py`（每张贴图同时建一个 `PbrCanvas`）
- Modify: `tools/gen_guitars.py:26-35`（`write_texture` 同哈希名写 `_n/_s`；清理目录时连带清掉）
- Modify: `tools/gen_assets.py:48`（`save(img, rel, material="plastic")` 同时写 `_n/_s`）、`tools/gen_accessories.py`、`tools/gen_acoustic.py`（每处 `save` 按贴图实际材质传 `material`）
- Test: `tools/models/test_pbr.py`（追加）

**Interfaces:**
- Consumes: Task 1 的 `PbrCanvas`、`maps`、`flat_maps`、`MATERIALS`。
- Produces:
  - `pixel.build(m, color)` 返回值不变 `(model, tex)`；每张贴图 `tex[name]` 的 `info["pbr"]` 里挂着它的 `PbrCanvas`（PIL `Image.info` 字典），没有挂的按 `flat_maps(img, "plastic")` 处理。
  - `gen_guitars.write_texture(img) -> str`：写 `<hash>.png`、`<hash>_n.png`、`<hash>_s.png`，返回值不变。
  - `gen_assets.save(img, rel, material="plastic")`：写 `rel.png`、`rel_n.png`、`rel_s.png`。

- [ ] **Step 1: 写失败的测试**（追加到 `test_pbr.py`）：
  - `test_every_generated_texture_has_pbr`：跑 `gen_guitars.generate()` 后，`textures/item/guitar/gen/` 下每个不以 `_n.png/_s.png` 结尾的 png 都有同名 `_n`、`_s`，尺寸相同。
  - `test_no_orphan_pbr_files`：每个 `_n.png/_s.png` 都有对应原图。
  - `test_guitar_materials`：Strat 默认配色的琴身贴图里，琴身像素 `_s` R = 215（亮光漆），护板像素 R = 170（塑料）；Modern-T Eco 琴身像素 R = 120（哑光，目录写了 matte）；金色五金零件贴图 G = 231。
  - `test_bevel_on_guard_edge`：Strat 琴身贴图护板边缘像素的 `_n` R 或 G 偏离 128 ≥ 10。
  - `test_asset_textures_have_pbr`：跑 `gen_assets`、`gen_accessories`、`gen_acoustic` 的主函数后，`src/main/resources/assets/riffcraft/textures/` 下所有原图（排除 `_n/_s`、`gui/`）都有 `_n/_s`。
- [ ] **Step 2: 运行确认失败**。
- [ ] **Step 3: 在 `pixel.py` 里给每张贴图建 `PbrCanvas` 并填材质与高度**。高度规则（spec §6.1）：琴身 128，护板 160，琴身外圈（`rim`）96，音孔/f 孔 40，木纹暗列 120；五金小部件中间 160、外圈 128；拾音器磁极 190；指板 128、品位标记 160。材质：琴身按目录 `matte`/`satin` → `matte`，否则 `gloss`；原木侧边、指板、琴颈、木吉他面板 → `wood`；护板 → 玳瑁用 `tortoise`，否则 `plastic`；五金按 `G.hardware(m)`：chrome/nickel → `chrome`、gold → `gold`、black → `black_metal`；黄铜弦鞍 → `gold`；拾音器罩、旋钮 → `plastic`（金色/镀铬罩跟五金）。
- [ ] **Step 4: 改 `write_texture` 与三个资源生成器的 `save`**。`gen_assets` 里按函数指定材质：`tex_chrome`/`tex_brushed` → `chrome`，`tex_tolex` → `tolex`，`tex_grille_brit` → `cloth`，`tex_knob_cap` → `plastic`，`tex_led(on=True)` → `led_on`，其余 `plastic`；`gen_accessories` 的线材 → `plastic`、插头 → `chrome`。
- [ ] **Step 5: 全量重跑生成器并运行测试**：`cd tools && python3 gen_guitars.py && python3 gen_assets.py && python3 gen_accessories.py && python3 gen_acoustic.py && python3 -m unittest models.test_outlines models.test_raster models.test_models models.test_pbr test_gen_catalog` → 全部 OK。
- [ ] **Step 6: 打包给用户在 PC 上看光影**：`./run-mac.sh build --console=plain`，把 `build/libs/` 下的 jar 路径告诉用户（PC 上需 NeoForge 1.21.1 + Iris NeoForge 版 + LabPBR 光影包 + 零雾构想）。等用户截图反馈后再按反馈微调 `MATERIALS` / 高度值。
- [ ] **Step 7: 记进度**。

### Task 3: 第一人称吉他挂在身上

**Files:**
- Create: `src/main/java/dev/riffcraft/client/render/GuitarPose.java`（共用变换）
- Create: `src/main/java/dev/riffcraft/client/render/FirstPersonGuitar.java`（事件处理）
- Create: `src/main/java/dev/riffcraft/client/play/FirstPersonRules.java`（纯逻辑，可测）
- Modify: `src/main/java/dev/riffcraft/client/render/GuitarBodyLayer.java`（改用 `GuitarPose`）
- Modify: `src/main/java/dev/riffcraft/client/ClientEvents.java`（注册事件）
- Modify: `tools/models/guitar.py:676-687`（`firstperson_*` 改成与 `hidden` 相同）
- Test: `src/test/java/dev/riffcraft/client/play/FirstPersonRulesTest.java`

**Interfaces:**
- Produces:
  - `GuitarPose.applyBodyToGuitar(PoseStack pose, boolean playing)`：从"已经 `body.translateAndRotate` 之后的模型空间"到"吉他物品渲染空间"的变换（即现 `GuitarBodyLayer.render` 中 `translate(-0.16,0.70,-0.24)` 到 `scale(...)` 那一段，数值不变）。
  - `GuitarPose.guitarStack(Player p) -> ItemStack`：副手优先、其次主手的吉他，没有返回 `ItemStack.EMPTY`（从 `GuitarBodyLayer` 搬出）。
  - `FirstPersonRules.takeOver(boolean firstPerson, boolean mainIsGuitar, boolean offIsGuitar) -> boolean`：第一人称且任一手是吉他 → true。
  - `FirstPersonGuitar`：`@SubscribeEvent onRenderHand(RenderHandEvent)` 在 `takeOver` 时取消（两只手都取消，含主手拨片）；`@SubscribeEvent onRenderLevel(RenderLevelStageEvent)` 在 `Stage.AFTER_ENTITIES` 时：以本地玩家插值位置（相对相机）、插值后的 `yBodyRot`，复现 `LivingEntityRenderer`/`PlayerModel` 把身体放到世界里的变换（缩放 −1、平移 1.501 等，与原版一致），设置玩家模型姿势（`GuitarArmPoses` 的手臂角度），画左右手臂（玩家皮肤、`RenderType.entityTranslucent(skin)`）和吉他（`GuitarPose.applyBodyToGuitar` + `renderStatic(..., ItemDisplayContext.NONE, ...)`）。
- Consumes: 现有 `GuitarArmPoses.isPlaying(player)` 和手臂姿势设置。

- [ ] **Step 1: 写失败的测试** `FirstPersonRulesTest`：`offhandGuitarTakesOver`（firstPerson=true, main=false, off=true → true）、`mainGuitarTakesOver`、`thirdPersonNever`（firstPerson=false → false）、`noGuitarNever`。
- [ ] **Step 2: 运行确认失败**：`./run-mac.sh test --tests '*FirstPersonRulesTest' --console=plain` → 编译失败（类不存在）。
- [ ] **Step 3: 实现 `FirstPersonRules`、`GuitarPose`，并让 `GuitarBodyLayer` 改用 `GuitarPose`**（第三人称外观不变）。
- [ ] **Step 4: 实现 `FirstPersonGuitar` 并在 `ClientEvents` 注册**；`guitar.py` 的 `firstperson_*` 改为隐藏，重跑 `gen_guitars.py`。
- [ ] **Step 5: 运行测试 + 编译**：`./run-mac.sh test --console=plain` → 全部通过；`./run-mac.sh compileJava --console=plain` → BUILD SUCCESSFUL。
- [ ] **Step 6: 游戏内验收**（`./run-mac.sh runClient`，让用户看）：拿吉他（副手吉他 + 主手拨片）第一人称低头能看到琴、双手；演奏时也看得见；平视不挡准星；F5 三种视角都正确；第三人称外观与改动前一致。
- [ ] **Step 7: 记进度**。

### Task 4: 背带物品与数据组件（含生成资源）

**Files:**
- Create: `src/main/java/dev/riffcraft/item/StrapItem.java`
- Create: `src/main/java/dev/riffcraft/item/StrapSwap.java`（纯逻辑）
- Modify: `src/main/java/dev/riffcraft/ModRegistry.java`（组件 `STRAP`、16 个 `strap_<color>` 物品）
- Modify: `src/main/java/dev/riffcraft/item/GuitarItem.java`（`overrideStackedOnOther`、`overrideOtherStackedOnMe`、悬停提示一行）
- Modify: `src/main/java/dev/riffcraft/client/CreativeSections.java`（背带放在吉他分区之后，配件分区内）
- Create: `tools/gen_straps.py`（16 张 16×16 图标 + `_n/_s` + 物品模型 + 中英文语言条目）
- Test: `src/test/java/dev/riffcraft/item/StrapSwapTest.java`

**Interfaces:**
- Produces:
  - `ModRegistry.STRAP : DeferredHolder<DataComponentType<?>, DataComponentType<DyeColor>>`，id `riffcraft:strap`，`persistent(DyeColor.CODEC)`、`networkSynchronized(DyeColor.STREAM_CODEC)`。
  - `ModRegistry.STRAPS : Map<DyeColor, DeferredItem<StrapItem>>`，物品 id `strap_<DyeColor.getSerializedName()>`。
  - `StrapSwap.Result swap(DyeColor current /*nullable*/, DyeColor cursor /*nullable*/, int cursorCount)`，`record Result(DyeColor newGuitarStrap, DyeColor toCursor, int cursorCountAfter, DyeColor toInventory, boolean changed)`。规则：光标有背带 → 装上，`cursorCountAfter = cursorCount-1`；原来有背带时：`cursorCount == 1` → `toCursor = current`，否则 `toInventory = current`；光标为空且吉他有背带 → `toCursor = current`、吉他变无；其它 → `changed = false`。
  - 语言键：`item.riffcraft.strap_<color>` = "背带 · 白色" / "Strap · White"…；`tooltip.riffcraft.strap` = "背带：%s" / "Strap: %s"。
- [ ] **Step 1: 写失败的测试** `StrapSwapTest`：`attachToBare`（null, RED, 1 → newGuitarStrap RED, cursorCountAfter 0, toCursor null）、`swapSingleGoesToCursor`（BLUE, RED, 1 → RED, toCursor BLUE）、`swapWithStackReturnsOldToInventory`（BLUE, RED, 5 → RED, cursorCountAfter 4, toInventory BLUE, toCursor null）、`detachToEmptyCursor`（BLUE, null, 0 → newGuitarStrap null, toCursor BLUE）、`nothingToDo`（null, null, 0 → changed false）。
- [ ] **Step 2: 运行确认失败**：`./run-mac.sh test --tests '*StrapSwapTest' --console=plain`。
- [ ] **Step 3: 实现 `StrapSwap`、组件、物品注册、`GuitarItem` 两个覆写**（`toInventory` 用 `player.getInventory().add`，失败则 `player.drop`；放入/取出播 `SoundEvents.BUNDLE_INSERT` / `BUNDLE_REMOVE_ONE`）。
- [ ] **Step 4: 写 `gen_straps.py` 并运行**：图标是卷起的带子像素图，用该颜色羊毛主色（`DyeColor` 的 `getTextureDiffuseColor`，在脚本里写成 16 个 RGB 常量）上色，材质 `cloth`；输出到 `textures/item/strap/<color>.png` 及 `_n/_s`、`models/item/strap_<color>.json`、语言条目合并进 `lang/zh_cn.json`、`en_us.json`。
- [ ] **Step 5: 运行全部测试 + 编译** → 通过。
- [ ] **Step 6: 记进度**。

### Task 5: 背带渲染（第一、第三人称）

**Files:**
- Modify: `tools/models/outlines.py`（`BODY_META[*]["strap_pins_mm"] = ((x_tail, y_tail), (x_horn, y_horn))`，每个琴身一组）
- Modify: `tools/gen_catalog.py:65-82`（`GuitarEntry` 新增 `float[] strapPins`，模型单位，顺序 tailX, tailY, hornX, hornY）
- Modify: `src/main/java/dev/riffcraft/catalog/GuitarEntry.java`（新增字段）
- Create: `src/main/java/dev/riffcraft/client/render/StrapRenderer.java`
- Modify: `GuitarBodyLayer.java`、`FirstPersonGuitar.java`（画完吉他后调用 `StrapRenderer`）
- Test: `tools/test_gen_catalog.py`（追加）

**Interfaces:**
- Consumes: Task 3 `GuitarPose.applyBodyToGuitar`；Task 4 `ModRegistry.STRAP`。
- Produces: `StrapRenderer.render(PoseStack poseInBodySpace, MultiBufferSource buffers, int light, ItemStack guitar)`：吉他没有背带直接返回；否则从 `GuitarItem.entry().strapPins()` 取两个钉的位置（经 `GuitarPose.applyBodyToGuitar` 变换到身体空间），画一条 1 像素厚、1.5 像素宽的带子：琴尾钉 → 玩家右后腰 → 背后斜向上 → 左肩顶 → 胸前 → 琴颈根钉，各段贴着玩家模型表面外 0.5 像素；贴图取方块图集里的 `minecraft:block/<color>_wool` 精灵，`RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS)`。
- [ ] **Step 1: 写失败的测试**（`test_gen_catalog.py`）：`test_strap_pins_present`：每个琴身的 `BODY_META` 都有 `strap_pins_mm`，两点都在该琴身轮廓内或边上 3 mm 内；`test_java_has_strap_pins`：生成的 `GeneratedCatalog.java` 每行 `new GuitarEntry(` 含 `new float[]{` 且 4 个数。
- [ ] **Step 2: 运行确认失败**。
- [ ] **Step 3: 在 `outlines.py` 填各琴身背带钉位置**（按琴形照片目测：琴尾钉在琴尾中线附近，另一个在低音侧上角尖端或琴颈根背面；木吉他在琴尾与琴颈根），改 `gen_catalog.py` 与 `GuitarEntry`，重跑 `gen_catalog.py`。
- [ ] **Step 4: 实现 `StrapRenderer` 并接到两个渲染处**。
- [ ] **Step 5: 测试 + 编译 + 游戏内验收**：16 色各装一次，第一、第三人称都显示在正确位置，不穿进身体；没背带的吉他不画。
- [ ] **Step 6: 记进度**。

### Task 6: 展示方块的生成资源

**Files:**
- Create: `tools/gen_display.py`（三个方块的方块模型、方块状态、物品模型、语言条目）
- Test: `tools/test_gen_display.py`

**Interfaces:**
- Produces（Task 7 用到的资源 id）：
  - 方块 id：`guitar_stand`、`guitar_wall_hanger`、`guitar_display_case`；展示柜方块状态属性 `facing`（4 向）与 `half`（`lower`/`upper`），模型 `block/guitar_display_case_lower`、`_upper`；架子、墙挂属性 `facing`。
  - 模型贴图只引用原版：`minecraft:block/black_concrete`（金属管）、`minecraft:block/black_wool`（软垫）、`minecraft:block/dark_oak_planks`（木头）、`minecraft:block/glass`（玻璃）。展示柜模型 `render_type` = `minecraft:cutout`。
  - 语言：`block.riffcraft.guitar_stand` = "吉他三脚架" / "Guitar Stand"；`guitar_wall_hanger` = "吉他墙挂" / "Guitar Wall Hanger"；`guitar_display_case` = "吉他展示柜" / "Guitar Display Case"。
- [ ] **Step 1: 写失败的测试** `test_gen_display.py`：`test_models_exist`（6 个模型文件 + 3 个方块状态存在）、`test_only_vanilla_textures`（模型里所有贴图都以 `minecraft:block/` 开头）、`test_element_ranges`（坐标在 −16..32）、`test_case_has_two_halves`（方块状态覆盖 4 向 × 2 半）。
- [ ] **Step 2: 运行确认失败**。
- [ ] **Step 3: 写 `gen_display.py`**：半像素风格的造型（spec §6.4）：三脚架 = 三条腿 + 琴尾托（带软垫）+ 立杆到约 26 单位高的琴颈卡口（软垫）；墙挂 = 贴墙木底座（6×8×2 单位）+ 两根带软垫的叉；展示柜 = 下半：木底座 2 单位 + 木背板 + 三面玻璃 + 木框立柱；上半：玻璃 + 木框 + 木顶。运行它。
- [ ] **Step 4: 运行测试** → 通过。
- [ ] **Step 5: 记进度**。

### Task 7: 展示方块的方块、方块实体与渲染

**Files:**
- Create: `src/main/java/dev/riffcraft/block/GuitarDisplayBlockEntity.java`
- Create: `src/main/java/dev/riffcraft/block/GuitarStandBlock.java`、`GuitarWallHangerBlock.java`、`GuitarDisplayCaseBlock.java`
- Create: `src/main/java/dev/riffcraft/block/DisplayRules.java`（纯逻辑）
- Create: `src/main/java/dev/riffcraft/client/render/GuitarDisplayRenderer.java`
- Modify: `ModRegistry.java`（三个方块、方块物品、`GUITAR_DISPLAY_BE`）、`ClientEvents.java`（注册渲染器）、`CreativeSections.java`（配件分区）
- Test: `src/test/java/dev/riffcraft/block/DisplayRulesTest.java`

**Interfaces:**
- Consumes: Task 6 的方块状态与模型；`GuitarBodyLayer.SCALE`（0.9）。
- Produces:
  - `GuitarDisplayBlockEntity`：字段 `ItemStack guitar`；`getGuitar()`、`setGuitar(ItemStack)`（`setChanged` + `level.sendBlockUpdated`）；存档键 `"guitar"`；`getUpdateTag`/`getUpdatePacket` 同步到客户端。
  - `DisplayRules.Action decide(boolean hasGuitar, boolean handIsGuitar, boolean handEmpty)`：`enum Action { PLACE, TAKE, NONE }`（空且手拿吉他 → PLACE；有琴且空手 → TAKE；其余 NONE）。
  - `DisplayRules.boolean dropOnRemove(boolean sameBlockAfter)`：方块真的变成别的方块时 true。
  - `DisplayRules.BlockPosOffset otherHalf(boolean upper)`：上半返回 −1，下半返回 +1（展示柜两半联动）。
  - 渲染：`GuitarDisplayRenderer` 按 `facing` 旋转，吉他缩放 `GuitarBodyLayer.SCALE`；架子与展示柜：琴颈朝上、正面朝外，琴尾坐在托上；墙挂：琴头朝上挂在叉上、琴身垂下。展示柜只在下半格的方块实体渲染。
- [ ] **Step 1: 写失败的测试** `DisplayRulesTest`：`placeWhenEmpty`、`takeWhenFull`、`noneWhenFullAndHoldingGuitar`、`noneWhenEmptyAndEmptyHand`、`dropsOnRemove`（sameBlockAfter=false → true；true → false）、`upperHalfBreaksBoth`（`otherHalf(true)` = −1、`otherHalf(false)` = +1）。
- [ ] **Step 2: 运行确认失败**。
- [ ] **Step 3: 实现 `DisplayRules`、方块实体、三个方块**：交互走 `useItemOn`/`useWithoutItem`（1.21.1 方块交互 API）；拆除在 `onRemove` 里 `Containers.dropItemStack`；展示柜像门一样放置时检查上方可替换、`playerWillDestroy` 时把另一半也拆掉（只掉一次吉他）；墙挂 `canSurvive` 要求背后是坚固面。
- [ ] **Step 4: 实现渲染器、注册、创造模式物品栏**。
- [ ] **Step 5: 测试 + 编译 + 游戏内验收**：三个方块能放能取；拆掉、炸掉都掉出吉他；展示柜拆上半或下半都只掉一次；重进存档还在；显示的是正确的型号与配色；墙挂只能挂在墙上。
- [ ] **Step 6: 打包给用户在 PC 上看光影**（同 Task 2 Step 6），并记进度。
