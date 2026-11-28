# 第 4b-1 期：吉他新模型 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 用新的模型生成器为目录里 23 个型号、71 个配色生成精细、有真实厚度、贴近原型又融入 Minecraft 的吉他模型；先做 3 种琴形给用户确认风格，再批量生成。

**Architecture:** Python 生成器分三层：①轮廓库（每种琴形的真实轮廓多边形，毫米）→ ②栅格化与合并（轮廓按 0.25 模型单位栅格化，合并成尽量少的方块，外圈做 1 层内缩倒角）→ ③部件与贴图（护板、拾音器、琴桥、旋钮、开关、琴颈、指板、琴头、弦钮、琴弦按"品牌家族 + 型号参数"摆放，漆面和日落色画在贴图上）。目录 `tools/catalog/guitars.json` 增加每个型号的部件参数；生成器读目录输出所有模型与贴图，并输出离线预览图（纯 PIL）。

**Tech Stack:** Python 3 + Pillow（无 numpy）· Minecraft 物品模型 JSON · Java（只改显示缩放）

**Spec:** `docs/superpowers/specs/2026-11-27-riffcraft-v2-design.md` §6.5、§6.4（外观依据与用户照片记录）、§6.2（尺寸：挂在身上看起来合适、要有厚度）

## Global Constraints

- 坐标：琴颈沿 +Y，整把琴长 28 模型单位（y 0～28），所有元素坐标在 −16～32 内；电吉他琴身厚 2.0 单位、木吉他琴身厚 3.6 单位、半空心 2.6、空心大琴 3.0。新模型就位后 `GuitarBodyLayer.THICKNESS` 改为 1。
- 比例换算：以真实全长（电吉他约 990 mm、木吉他约 1040 mm）映射到 28 单位，轮廓按真实毫米尺寸缩放，保证不同琴形之间相对大小真实（LP 比 Strat 短而厚、Jumbo 比 D 型宽）。
- 栅格 0.25 单位；外轮廓再做一层 0.25 内缩的倒角台阶（琴身正面边缘），LP/PRZ/Eclipse 的拱形面板用两层内缩。
- 贴图精度：每 16 模型单位 128 像素（每单位 8 像素）；平涂颜色 + 少量明暗与木纹提示；日落色、金属漆允许渐变；不做照片级木纹。
- 只有 Stage-T 用"台阶轮廓 + 双层描边"的像素风（栅格 1.0 单位，外层主色、内层第二色细描边、面板白/米色）。
- 品牌家族共用琴头形状与 logo 字体；琴头印致敬名文字，不仿原厂 logo 图形。
- 单个模型元素数 ≤ 160；UV 在 0～16；旋转角只用 −45/−22.5/0/22.5/45。
- 显示变换沿用现有：`thirdperson` 缩放 0（身上由 GuitarBodyLayer 画）、`firstperson` 中性 0.4、`gui`/`fixed`/`ground` 由生成器按琴长统一计算。
- 不做 git commit；检查点 = `python3 -m unittest discover tools` + `./run-mac.sh clean build --console=plain`。

## Review Focus

1. 很细的部位（琴角尖、V 形尖端、琴头尖）栅格化后不能出现断开的孤立方块或 1 格宽的锯齿缝（Task 2 测试：连通性）。
2. 偏置琴身、V 形、探险者这类凹多边形：栅格化不漏格、不多格（Task 2 测试：面积误差 < 3%）。
3. 同一型号不同配色只换贴图不换几何：模型元素完全相同（Task 4 测试）。
4. 空心/半空心的 f 孔、木吉他音孔在正面贴图上可见，侧面厚度正确（Task 5 预览人工检查）。
5. 物品栏图标里整把琴完整可见、不被裁切（Task 5 预览 + 游戏内检查）。

---

### Task 1: 轮廓库

**Files:** Create `tools/models/outlines.py`、`tools/models/test_outlines.py`

**Interfaces:**
- `BODIES: dict[str, list[tuple[float, float]]]`：每种琴形的琴身外轮廓（毫米，原点在琴身底部中心，+y 指向琴颈），覆盖目录里全部 `body` 值：s_type, t_type, offset_jm, offset_jg, lp, sg, es_semi, explorer, flying_v, superstrat, pr24, ecl, soloist, falcon, rick, pacifica, stage_t, d_type, jumbo, ga_cut。轮廓按真实琴的公开尺寸手工描点（每个 20～60 点，逆时针）。
- `HEADSTOCKS: dict[str, list[tuple]]`：琴头轮廓，按家族：`fendrix_s`、`fendrix_t`、`gibsen_open_book`、`superstrat_pointy`、`prz`、`esb`、`gretch`、`rick`、`yamahaa`、`mjolnyr_pixel`、`gilmoore_modern_t`、`acoustic_3x3`。
- `BODY_META[body] = {"length_mm":…, "thickness":…, "neck_joint_y_mm":…, "scale_mm":…}`。
- 目录 `guitars.json` 每个型号新增 `"headstock"`、`"pickups"`（如 `["S","S","S"]`、`["H","H"]`、`["P90","P90"]`、`["piezo"]`）、`"bridge"`（`trem`/`tele`/`tom`/`floyd`/`bigsby`/`acoustic`/`moustache`/`hardtail`）、`"controls"`（旋钮数与开关类型）、`"guard"`（护板形状 id 或 `null`）、`"inlays"`（`dots`/`blocks`/`trapezoid`/`birds`/`sharkfin`/`crown`/`vine`/`pixel`）、`"binding"`（`none`/`body`/`body_neck`/`multi`）、`"hardware"`（`chrome`/`nickel`/`gold`/`black`）。

- [ ] **Step 1: 失败的测试**：每个目录里出现的 `body` 和 `headstock` 都在库里；每个轮廓是简单多边形（不自交）且点数 ≥ 12；各琴形面积相对 Strat 的比例在合理范围（LP 0.85～1.0、Jumbo > D 型 > GA、Flying V < Strat）。
- [ ] **Step 2:** 运行预期失败 → **Step 3:** 描轮廓、补目录字段 → **Step 4:** 通过。

### Task 2: 栅格化与合并

**Files:** Create `tools/models/raster.py`、`tools/models/test_raster.py`

**Interfaces:**
- `rasterize(poly_units, cell=0.25) -> set[(int,int)]`：格子中心在多边形内即计入。
- `merge(cells) -> list[(x0,y0,x1,y1)]`：先按行合并成水平条，再把上下宽度完全相同的条合并；返回模型单位矩形。
- `inset(cells, n=1) -> set`：向内收缩 n 格（倒角层用）。
- `islands(cells) -> int`：4 连通块数。

- [ ] **Step 1: 失败的测试**：正方形 4×4 单位 → 1 个矩形；L 形 → 2 个矩形；任意琴形 `islands == 1`；Strat/偏置/V/探险者面积误差 < 3%；`merge` 结果矩形互不重叠且面积和等于格子数 × 0.0625；Strat 琴身合并后矩形数 ≤ 60。
- [ ] **Step 2～4:** 失败 → 实现 → 通过。

### Task 3: 部件与贴图（先做 S 型、T 型、LP 型三种）

**Files:** Create `tools/models/parts.py`、`tools/models/paint.py`、`tools/gen_guitars.py`、`tools/models/test_models.py`

**Interfaces:**
- `build_guitar(model_entry, color) -> (elements, textures)`：琴身（栅格合并 + 倒角层）、护板（薄层，按 `guard` 形状栅格化）、拾音器（S/H/P90 尺寸不同，带极柱贴图）、琴桥（按 `bridge`）、旋钮与开关（按 `controls`）、输出插孔、背带钉、琴颈（带琴跟）、指板（品丝与 `inlays` 画在贴图上）、上弦枕、琴头（按 `headstock`，正面印品牌名）、弦钮（按家族排列，`hardware` 决定颜色）、琴弦平面。
- `paint_body(color, finish, size_px) -> Image`：纯色 / 日落（中心色→第二色）/ 金属漆（细噪点高光）/ 透明木纹（木色 + 淡纹理），包边按 `binding` 画在侧面贴图。
- `write_model(item_id, elements, textures)`：同时生成 `display`（gui 缩放按琴长统一，使整把琴完整显示）。
- 验证函数 `validate(model_json) -> list[str]`（坐标、UV、旋转角、元素数、贴图键都存在）。

- [ ] **Step 1: 失败的测试**：`validate` 对生成的 S/T/LP 模型返回空列表；同一型号不同配色的 `elements` 完全相同（只有 textures 不同）；元素数 ≤ 160。
- [ ] **Step 2～4:** 失败 → 实现（只覆盖 s_type、t_type、lp 三种）→ 通过。
- [ ] **Step 5:** 纯 PIL 预览渲染（正面 + 斜 3/4 视角，按元素深度排序绘制可见面），输出 `docs/preview/guitars_style.png`，用 SendUserFile 发给用户。
- [ ] **Step 6: 用户确认风格**（停下来等用户意见；按意见调整后再继续 Task 4）。

### Task 4: 批量生成全部型号

**Files:** Modify `tools/models/parts.py`、`tools/models/paint.py`、`tools/gen_guitars.py`、`tools/gen_catalog.py`（不再写占位模型）

- [ ] **Step 1: 失败的测试**：目录里 71 个物品都有生成的模型且 `validate` 为空；同型号不同配色几何一致；Stage-T 使用 1.0 栅格和双层描边；Modern-T Eco 为哑光黑 + 金色五金 + 烤枫木指板 + HS 拾音器。
- [ ] **Step 2～4:** 失败 → 实现其余琴形与家族琴头（偏置、SG、半空心、探险者、V、超级 S、PRZ、Eclipse、Soloist、空心大琴、Rick、Pacifica、Stage-T、D 型、Jumbo、GA 缺角）→ 通过。
- [ ] **Step 5:** 生成按品牌分组的预览总表 `docs/preview/guitars_all.png`。

### Task 5: 接入游戏

**Files:** Modify `client/render/GuitarBodyLayer.java`（`THICKNESS = 1`，必要时微调 `SCALE` 与位置）、`client/render/GuitarArmPoses.java`（第一人称偏移按新尺寸微调）

- [ ] **Step 1:** `./run-mac.sh clean build --console=plain` 通过；`runClient` 日志无缺失模型/贴图。
- [ ] **Step 2: 用户游戏内检查**：物品栏图标、手持第三人称（厚度、比例）、第一人称；按反馈微调。

### Task 6: 交付

- [ ] 全部测试通过；审阅者审查；把预览总表发给用户。
