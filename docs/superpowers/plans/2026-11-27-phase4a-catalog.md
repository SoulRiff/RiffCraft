# 第 4a 期：品牌目录 + 配色 + 悬停/Shift 介绍 + 创造模式分类 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 用一份目录文件定义所有吉他型号（致敬名）和真实出厂配色，自动注册成物品；每个物品有"品牌 型号 · 配色"的名字、金色一句话特点、按住 Shift 的详细参数；创造模式 RiffCraft 标签页按分类分段并带标题栏。

**Architecture:** 目录是 `tools/catalog/guitars.json`（唯一数据源）。生成器 `tools/gen_catalog.py` 读它，生成 `catalog/GeneratedCatalog.java`（纯数据）、中英文语言条目、以及每个物品的占位模型（按琴型继承现有模型，4b 再换成新模型）。Java 端 `Catalog` 按生成的数据注册物品；吉他物品带 `guitar_spec` 数据组件（为以后制琴预留）。悬停文字由纯类 `SpecLines` 生成。创造模式分段用 `ScreenEvent` 在物品列表里插入整行空位并在空行上画标题。

**Tech Stack:** Java 21 · NeoForge 21.1.77 · Python 3 + Pillow（生成器）· JUnit 5

**Spec:** `docs/superpowers/specs/2026-11-27-riffcraft-v2-design.md` §6.4、§6.6（创造模式分类）、§7.1、§7.3

**本期不做（4b/4c）：** 新模型（本期先借用现有模型）、新效果器的 DSP 与音箱音色、效果器和音箱的致敬名改名（它们和 DSP/模型一起在 4c/4b 改）。

## Global Constraints

- 发布用：品牌名和型号名都写致敬名，不出现真实商标；配色名不用他人商标；参数写真实事实（木材、拾音器、琴桥、控制）。
- Stage-T 恰好 5 种配色：橙、黑白、末影紫、泡泡粉、复古红白。
- 必须收录用户的琴：Gilmoore Modern-T Eco（哑光黑 + 金色五金）。
- 物品 id 只用小写字母、数字、下划线：`guitar_<型号id>_<配色id>`。
- 所有文字 `zh_cn` + `en_us`；不做 git commit，检查点 = `./run-mac.sh clean build --console=plain`。
- 纯逻辑类放 `dev.riffcraft.catalog`，不得 import `net.minecraft.*`。

## Review Focus

1. 目录里两个型号或两个配色生成了同一个物品 id → 生成器报错退出，而不是悄悄覆盖（Task 1 测试）。
2. 旧存档里的 `guitar_st`/`guitar_md28` 等旧 id → 旧物品保留注册并在悬停里提示"旧版"，不崩溃不丢失（Task 2）。
3. 不按 Shift 时只显示简短信息，按住 Shift 才显示完整参数；语言缺少某个条目时显示键名而不是崩溃（Task 3 测试）。
4. 创造模式切换标签页、搜索、翻页时分段插入的空行不会重复插入、不会把物品挤丢（Task 4 手测）。
5. 物品栏里点击标题空行不会拿到物品或报错（Task 4 手测）。

---

## 目录内容（Task 1 的数据，写进 `tools/catalog/guitars.json`）

每个型号：`id`、`brand`（中/英）、`model`（中/英）、`kind`（electric/acoustic）、`body`（琴型模板：s_type, t_type, offset_jm, offset_jg, lp, sg, es_semi, explorer, flying_v, superstrat, pr24, ecl, soloist, falcon, rick, pacifica, stage_t, d_type, jumbo, ga_cut）、`tagline`（中/英一句话）、`specs`（body/top/neck/fretboard/pickups/bridge/controls/hardware，中英各一）、`colors`（`id`、中/英名、主色 RGB、可选第二色/护板色）。

| 型号 id | 品牌 型号 | 致敬对象（只写在代码注释里，不进游戏文字） | 配色 |
|---|---|---|---|
| stratoblaster | Fendrix Stratoblaster | 经典三单线圈 S 型 | 三色日落、奥林匹克白、嘉年华红、黑、冲浪绿 |
| telecastor | Fendrix Telecastor | 经典 T 型 | 奶油金、黑、三色日落、糖果苹果红 |
| jazzmeister | Fendrix Jazzmeister | 偏置琴身 JM | 冲浪绿、三色日落、糖果苹果红、奥林匹克白 |
| jagwire | Fendrix Jagwire | 偏置琴身 JG | 湖水蓝、三色日落、黑、冲浪绿 |
| lespole_std | Gibsen Les Pole Standard | 单切 LP 标准 | 樱桃日落、蜂蜜日落、烟草日落、金顶 |
| lespole_custom | Gibsen Les Pole Custom | 单切 LP 豪华 | 乌木黑、阿尔卑斯白、酒红 |
| sj | Gibsen SJ | 双角 SG | 传承樱桃红、乌木黑、极地白 |
| es353 | Gibsen ES-353 | 半空心 | 复古日落、樱桃红、原木 |
| exploder | Gibsen Exploder | 探险者 | 原木、乌木黑、极地白 |
| flyingvee | Gibsen Flying Vee | 飞 V | 樱桃红、乌木黑、极地白 |
| rx | Ibanex RX | 超级 S 型 | 黑、宝石蓝、珍珠白 |
| jemm | Ibanex JEMM | 带提手的超级 S 型 | 白、紫、翡翠绿 |
| custom24 | PRZ Custom 24 | 双切 24 品 | 翡翠绿、紫丁香、火焰红、木炭日落 |
| eclipse | ESB Eclipse | 单切现代 | 黑、糖果苹果红、金顶 |
| soloest | Jaxon Soloest | 尖头超级 S | 黑、雪白、冰川蓝 |
| whitefalkon | Gretch White Falkon | 空心大琴 | 白、黑 |
| rick33 | Rickenbaker 33 | 弯角半空心 | 火光日落、喷射黑、枫木原色 |
| pacifico | Yamahaa Pacifico | 平价 HSS 超级 S | 音速蓝、黑、原木 |
| stage_t | Mjolnyr 8-Bit Stage-T | 像素风 T 型 | 橙、黑白、末影紫、泡泡粉、复古红白 |
| modern_t_eco | Gilmoore Modern-T Eco | 用户的琴（现代 T 型） | 哑光黑金 |
| md28 | Marlowe MD-28 | D 型民谣 | 原木、日落 |
| gj200 | Gibsen GJ-200 Jumbo | 大号 Jumbo | 复古日落、原木 |
| t814ce | Talon T-814ce | 大音乐厅缺角电箱 | 原木 |

合计 23 个型号、约 70 个物品。各型号的 `specs` 与 `tagline` 由实施者按真实原型的公开参数写（不写真实品牌名），例如 Telecastor：琴身 白蜡木、琴颈 枫木、指板 枫木、拾音器 两个单线圈、琴桥 三鞍座镀铬琴桥、控制 一音量一音色三挡开关、五金 镀铬。Gilmoore Modern-T Eco 按设计文档 §6.4 记录的用户照片。

---

### Task 1: 目录文件 + 目录生成器

**Files:** Create `tools/catalog/guitars.json`、`tools/gen_catalog.py`、`tools/test_gen_catalog.py`；生成物 `src/main/java/dev/riffcraft/catalog/GeneratedCatalog.java`、语言条目、`models/item/guitar_*_*.json`

**Interfaces:**
- Produces（生成的 Java，纯数据）：
  ```java
  public record GuitarEntry(String itemId, String modelId, boolean acoustic, String body, int[] colors) {}
  public final class GeneratedCatalog { public static final List<GuitarEntry> GUITARS = List.of(...); }
  ```
  `colors` = 主色、第二色、护板色（RGB 打包成 int，供 4b 模型和悬停色块用）。
- 生成器函数：`load_catalog(path) -> list`、`item_ids(catalog) -> list[str]`（重复 id 时 `raise ValueError("duplicate item id: ...")`）、`lang_entries(catalog, lang) -> dict`（键：`item.riffcraft.<itemId>` = "品牌 型号 · 配色"；`tooltip.riffcraft.<modelId>.tagline`；`tooltip.riffcraft.<modelId>.spec.<field>`）、`write_all()`。
- 占位模型：`{"parent": "riffcraft:item/<模板>"}`，电吉他模板 `guitar_st`，木吉他按 body 用 `guitar_md28`/`guitar_gj200`/`guitar_t814ce`。

- [ ] **Step 1: 失败的测试**（`python3 -m unittest tools/test_gen_catalog.py`）：
  - `item_ids` 对一个两型号、各两配色的小目录返回 4 个 id，格式 `guitar_<model>_<color>`。
  - 两个配色同 id → `ValueError`，信息包含重复的 id。
  - `lang_entries(cat, "zh_cn")["item.riffcraft.guitar_telecastor_black"] == "Fendrix Telecastor · 黑"`。
  - 真实目录：型号数 == 23，`stage_t` 恰好 5 种配色，存在 `guitar_modern_t_eco_matte_black_gold`，所有文字里不出现 `Fender|Gibson|Ibanez|PRS|ESP|Jackson|Gretsch|Rickenbacker|Yamaha|Martin|Taylor|Mojolnir|Gilmore`（大小写不敏感，整词）。
- [ ] **Step 2:** 运行，预期失败。**Step 3:** 写 `guitars.json` 与生成器。**Step 4:** 运行，预期通过。
- [ ] **Step 5:** 运行生成器，`./run-mac.sh compileJava --console=plain` 通过。

### Task 2: 按目录注册吉他物品 + `guitar_spec` 组件

**Files:** Create `catalog/Catalog.java`；Modify `ModRegistry.java`、`item/GuitarItem.java`

**Interfaces:**
- Consumes: Task 1 `GeneratedCatalog.GUITARS`
- Produces:
  - `record GuitarSpec(String modelId, String colorId)`（`catalog` 包，纯）+ Minecraft 侧 codec；数据组件 `guitar_spec`，物品注册时作为默认组件。
  - `Catalog.GUITAR_ITEMS : Map<String, DeferredItem<GuitarItem>>`（按目录顺序）。
  - `GuitarItem(Properties, GuitarEntry)`；`isAcoustic()` 取自目录。
  - 旧 id（`guitar_st`、`guitar_md28`、`guitar_gj200`、`guitar_t814ce`）保留注册为"旧版"物品（悬停第一行灰字"旧版物品"），不放进创造物品栏。
- [ ] **Step 1:** 实现；`./run-mac.sh clean build --console=plain` 通过；`runClient` 日志无缺失模型/语言警告。

### Task 3: 悬停与 Shift 详细介绍

**Files:** Create `catalog/SpecLines.java`；Modify `item/GuitarItem.java`、lang 生成；Test `catalog/SpecLinesTest.java`

**Interfaces:**
- `static List<Line> SpecLines.lines(String modelId, boolean shift)`，`record Line(String key, Style style)`，`enum Style { GOLD, GRAY, DARK_GRAY }`：
  - 不按 Shift：`tooltip.riffcraft.<model>.tagline`（GOLD）、`tooltip.riffcraft.hold_shift`（DARK_GRAY）。
  - 按 Shift：tagline（GOLD）+ 8 行 `tooltip.riffcraft.<model>.spec.<field>`（GRAY，顺序 body/top/neck/fretboard/pickups/bridge/controls/hardware，目录里没有的字段跳过）。
- `GuitarItem.appendHoverText`：先 `SpecLines`，再无线配对状态与操作提示（现有）。Shift 用 `Screen.hasShiftDown()`（客户端）。
- [ ] **Step 1: 失败的测试**：`lines("telecastor", false)` 为 2 行且第 1 行 GOLD；`lines("telecastor", true)` 首行 tagline、其余全部以 `tooltip.riffcraft.telecastor.spec.` 开头且顺序正确；缺 top 字段的型号（Telecastor 没有单独面板）不输出 top 行。
- [ ] **Step 2～4:** 失败 → 实现 → 通过。

### Task 4: 创造模式物品栏分类

**Files:** Create `catalog/SectionLayout.java`（纯）、`client/CreativeSections.java`；Test `catalog/SectionLayoutTest.java`；Modify `ModRegistry.java`（物品栏内容按分类顺序）、lang

**Interfaces:**
- 分类顺序与标题键：`section.riffcraft.electric`（电吉他，按品牌分组）、`section.riffcraft.acoustic`（木吉他）、`section.riffcraft.pedals`（效果器）、`section.riffcraft.boards`（效果器板）、`section.riffcraft.amps`（音箱）、`section.riffcraft.accessories`（连接线与配件）。
- 纯逻辑 `static List<Integer> SectionLayout.layout(List<Integer> sectionSizes, int columns)`：返回每个格子是"标题行占位(-1)/物品序号/行尾空位(-2)"的序列——每个分类先占一整行标题，再放物品，最后补齐到整行（放 `catalog` 包，可测）。
- `CreativeSections`（客户端）：`ScreenEvent.Init.Post` 与每帧 `ScreenEvent.Render.Pre` 检查当前是否 RiffCraft 标签页且物品列表尚未处理（用列表长度 + 首个元素标记判断），按 `layout` 重排 `ItemPickerMenu.items`（插入 `ItemStack.EMPTY`），并记下标题行行号；`ScreenEvent.Render.Post` 在可见的标题行上画分类名（深色底条 + 白字），滚动偏移按菜单当前显示的首行计算。
- [ ] **Step 1: 失败的测试** `SectionLayoutTest`：`layout([3, 10], 9)` → 第 0～8 格为 -1，第 9～11 格为物品 0～2，第 12～17 格为 -2，第 18～26 格为 -1，随后 10 个物品，再补 8 个 -2；总长度是 9 的倍数。
- [ ] **Step 2～4:** 失败 → 实现 → 通过。
- [ ] **Step 5:** 实现客户端部分；手测切换标签页、翻页、搜索、点击标题空行。

### Task 5: 交付

- [ ] `./run-mac.sh clean build --console=plain` 全部测试通过；`runClient` 日志无 RiffCraft 错误、无缺失语言条目。
- [ ] 请用户看：物品栏分段与标题、70 个吉他物品的名字与配色、悬停与 Shift 介绍（新模型在 4b）。
