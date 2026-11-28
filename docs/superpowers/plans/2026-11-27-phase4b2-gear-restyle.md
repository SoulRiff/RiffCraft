# 第 4b-2 期：现有设备统一新风格 + 吉他品牌名 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把现有效果器、箱头、箱体、效果器板、线材、无线接收器换成吉他同款风格（半像素外形 + 格内 4×4 淡质感 + LabPBR），品牌/型号名清楚可读；吉他琴头印可读的品牌名。

**Architecture:** 新增像素字体模块（在 128 像素细节层上盖字）和设备生成模块 `tools/models/gear.py`，复用 `pixel` 的格子绘制、`detail.refine`、`pbr`。新生成器 `tools/gen_gear.py` 覆盖写出现有 id 的模型与贴图；Java 不改（保持外形包络、旋钮/插孔位置不变）。

**Tech Stack:** Python 3 + Pillow（unittest）；Java 21 / NeoForge 1.21.1（只构建验证）。

**Spec:** `docs/superpowers/specs/2026-11-27-phase4b2-gear-restyle-design.md`

## Global Constraints
- 构建：`./run-mac.sh build --console=plain`；生成器测试：`cd tools && python3 -m unittest models.test_outlines models.test_raster models.test_models models.test_pbr test_gen_catalog test_gen_display test_gen_gear models.test_pixfont`。
- 不是 git 仓库：每个任务结束 = 测试通过 + 构建通过 + 在 `.superpowers/sdd/phase4b2/progress.md` 记一行。
- 物品/方块 id 不变；方块模型元素坐标在 0..16；物品模型可超出。
- 效果器外形包络不超过旧模型：x 3.6–12.4、z 1.5–14.9、y 0–5.6；旋钮中心沿用 `gen_assets.KNOB_POS`，插孔沿用旧位置（东侧输入 x≈12.4、西侧输出 x≈3.6，z 10–11.2），否则 `JackPicker.forPedal` 点不中。
- 所有新贴图：格子层 2 像素/单位，细节层 ×4（`detail.F`），带 `_n/_s`；格内细节够淡（与 `test_detail_is_faint` 同一判据）。
- 文字只用内置像素字体（不依赖系统字体）。不用原厂商标图形，品牌/型号写致敬名。

## Review Focus
1. **琴头太短放不下品牌名**：字要自动缩到琴头内（必要时只写前几个字母），不能画出琴头外或盖到弦钮上 → Task 2 `test_brand_inside_head`。
2. **效果器开/关两态模型不一致**（只有 LED 不同）→ Task 3 `test_on_off_differ_only_in_led`。
3. **箱头/箱体模型超出一格**（旧模型 x −0.35..16.35）→ Task 4 `test_amp_models_inside_block`。
4. **生成器重跑后旧贴图引用残留**（模型指向已删除的贴图）→ Task 5 `test_all_texture_refs_exist`。
5. **黑字印在深色设备上看不清** → Task 1 `test_auto_ink_contrast`。

---

### Task 1: 像素字体与盖字

**Files:** Create `tools/models/pixfont.py`；Test `tools/models/test_pixfont.py`

**Interfaces — Produces:**
- `GLYPHS: dict[str, list[str]]`：A–Z、a–z、0–9、`-` `.` `'` 空格，每字 5 行，宽 1–4（小写高 5、无下伸部）。
- `text_width(text, scale=1) -> int`（字间 1 像素）。
- `stamp(img, text, x, y, rgb, scale=1, vertical=False, canvas=None, material="plastic", height=150)`：在 RGBA 图上盖字（`vertical=True` 时沿 +V 方向从下往上写，字头朝左）；同时把这些像素在 `PbrCanvas` 里设成给定材质/高度（丝印微凸）。
- `ink_for(bg_rgb) -> rgb`：深底给奶白 (240,236,226)，浅底给近黑 (24,22,20)。
- `fit(text, max_px, scale=1) -> str`：放不下时截短。

- [ ] Step 1 写失败测试：`test_all_glyphs_five_rows`、`test_text_width`（"AB" = 宽A+1+宽B）、`test_stamp_pixels_inside_box`、`test_vertical_stamp`（竖排后占用的宽 = 5）、`test_auto_ink_contrast`（`ink_for((20,20,20))` 亮、`ink_for((230,230,230))` 暗）、`test_fit_truncates`。
- [ ] Step 2 运行确认失败；Step 3 实现；Step 4 运行通过；Step 5 记进度。

### Task 2: 吉他琴头品牌名

**Files:** Modify `tools/models/pixel.py`（`paint_head` 去掉 logo 竖线/横条记号，保留型号镶嵌与弦柱；`build` 末尾 refine 之后在 `head` 贴图上盖品牌名）；Test `tools/models/test_models.py`

**Interfaces — Consumes:** Task 1 `stamp`、`text_width`、`fit`、`ink_for`；`G.HEAD_STYLE[brand]`（`orient`、`logo`）。
- 位置：`along`/`pixel`（Fendrix、Gilmoore 等）→ 竖排，起点在最上一个弦钮之上、沿琴头中线略偏右；`across`（Gibsen 等）→ 横排，顶部往下第 2 格行起，居中。颜色 = `HEAD_STYLE` 的 logo 色，缺省 `ink_for(头面色)`。
- **照片先行（用户要求）**：皇冠、分菱镶嵌与品牌字风格先从维基共享实物照片扫描：在内置浏览器里抠出镶嵌轮廓（按琴头宽度定比例），存为毫米多边形 `G.INLAY_MM[name]`，在细节层（每格 4×4）上栅格化，奶白/珍珠色带 `plastic` 微凸；品牌字从照片量风格特征（倾斜、笔画粗细、字高/琴头宽比例、是否连笔），在 `pixfont` 里做对应的致敬字体变体（`script`：斜体细笔连笔感；`block`：直立粗笔），**不描原厂字形**（商标）。
- [ ] Step 1 失败测试：`test_inlay_traced_shape`（皇冠/分菱的栅格化面积与照片多边形面积相差 < 20%）、`test_brand_inside_head`（每个型号：head 贴图里品牌字色像素都落在琴头格子范围内，且不在弦柱格上）、`test_brand_present`（字色像素数 ≥ 6）。
- [ ] Step 2–5 同上（含全量 `gen_guitars.py` 重跑）。

### Task 3: 设备模块 + 效果器

**Files:** Create `tools/models/gear.py`、`tools/gen_gear.py`、`tools/test_gen_gear.py`

**Interfaces — Produces:**
- `gear.Face`：一张面的格子画法（`cells_w, cells_h, paint(i, j) -> (rgb, material, height)`）→ `gear.texture(face) -> Image`（格子层绘制 + `detail.refine`，带 `info["pbr"]`）。
- `gear.box(x0,y0,z0,x1,y1,z1, faces: dict[str, str])`：坐标吸附到 0.5。
- `gear.write_model(rel, elements, textures: dict[str, Image])`：贴图按内容+材质哈希写到 `textures/item/gear/gen/`（同 `write_texture` 规则，含 `_n/_s`），写模型 JSON。
- `gen_gear.pedal(p, on: bool)`：Boss 式（`round`）与 TS 式（`pad`）两种外壳；顶面：外壳色（喷漆金属 `gloss`）、品牌+型号名（Task 1，可读）、旋钮小记号、LED、开关；侧面插孔；底部橡胶。旋钮位置 `KNOB_POS`，包络见 Global Constraints。
- [ ] Step 1 失败测试：`test_pedal_envelope`、`test_knobs_at_old_positions`、`test_jacks_at_old_positions`、`test_on_off_differ_only_in_led`、`test_pedal_name_readable`（顶面贴图里墨色像素 ≥ 40）、`test_textures_have_pbr`。
- [ ] Step 2–5（`python3 gen_gear.py` 写出 `pedal_*` 与 `pedal_*_on` 物品模型）。

### Task 4: 箱头与箱体

**Files:** Modify `tools/gen_gear.py`、`tools/test_gen_gear.py`
- 箱头（JCM800 式）：黑皮面（`tolex`）+ 奶白滚边、金色面板（拉丝 `gold`）上 6 个旋钮小记号 + 可读品牌名、开关与指示灯（`led_on`）、顶部提手、四角护角；正面朝北，元素在 0..16。
- 箱体（1960 式 4×12）：黑皮面、编织面网（`cloth`）、奶白滚边、品牌名牌、四角护角、侧提手；0..16。
- [ ] Step 1 失败测试：`test_amp_models_inside_block`、`test_amp_brand_readable`、`test_amp_textures_have_pbr`；Step 2–5。

### Task 5: 效果器板、线材、无线接收器、收尾

**Files:** Modify `tools/gen_gear.py`、`tools/test_gen_gear.py`
- 效果器板：铝框（拉丝 `chrome`）+ 黑魔术贴面（`cloth`）+ 橡胶脚，尺寸沿用旧模型包络。
- 线材物品（乐器线 3m/6m、跳线、音箱线）、插头（镀铬）、无线接收器（黑色拉丝外壳 + 绿色 LED）。
- [ ] Step 1 失败测试：`test_all_texture_refs_exist`（所有 riffcraft 模型引用的贴图都存在）、`test_board_inside_block`；Step 2–5。
- [ ] Step 6 全量重跑全部生成器 + 全部测试 + 构建；出预览总览图；打包 jar 给用户在 PC 上看。
