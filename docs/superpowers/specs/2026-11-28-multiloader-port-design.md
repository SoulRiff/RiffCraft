# 多加载器 / 多版本适配设计

日期：2026-11-28 · 状态：用户已确认（2026-11-28 "确认，写计划"）
目标版本（用户定）：**Minecraft 1.21.1**（NeoForge + Fabric）与 **26.3**（NeoForge + Fabric）。之后再做造琴系统（`2026-11-28-luthier-design.md`），写在共用代码里。

## 1. 意图
同一个模组同时发布在 NeoForge 与 Fabric、1.21.1 与 26.3 上（CurseForge / Modrinth / GitHub），玩法、存档行为、界面一致；以后加内容（造琴）只写一次。

## 2. 方案（构建者决定，已告知用户）
| 选用 | 放弃 | 原因 |
|---|---|---|
| **每个 MC 版本一个 git 分支**（`main` = 1.21.1，`mc/26.3`），分支内 **Architectury 结构**：`common`（共用）+ `neoforge` + `fabric` | 一棵代码树用预处理器同时支持多版本（Stonecutter 一类） | 1.21.1 → 26.3 的界面（立即模式 → 提取式）和世界渲染（MultiBufferSource → submit 管线）几乎重写，塞进一棵树会满是版本条件注释 |
| 自己写一层很薄的"平台接口"（`RiffPlatform`，每个加载器一份实现） | 依赖 Architectury API 运行库 | 玩家不用多装一个前置模组 |
| | 每个加载器一个独立项目 | 重复最多，一个 bug 修四遍 |

纯逻辑（DSP、信号图、规则、面板解析、API 接口）放 `common`，两个分支保持一致（改动在两个分支间合并）。

## 3. 第一步：1.21.1 双加载器（P1）
- 把现在的单 NeoForge 项目拆成 `common/neoforge/fabric`；NeoForge 版行为**完全不变**（现有测试全过、jar 行为一致），Fabric 版功能对齐。
- 加载器相关的点（`docs/ARCHITECTURE-AND-PORTING.md` §4 那张表逐项落实）：注册、数据组件、网络包、菜单、设置文件、按键、HUD、渲染层与方块实体渲染器、物品属性/染色/图标装饰、创造标签分段、玩家 tick 与事件、`enumextensions` 手臂姿势（Fabric 用 mixin）、`IClientItemExtensions` 第一人称抱琴（Fabric 用 mixin）。
- 模型里的 `neoforge_data` 发光：Fabric 1.21.1 没有等价字段 → 用 Fabric 渲染 API 的发光材质或在渲染器里全亮度画；做不到时 LED 只在光影下发光（写进已知差异）。
- 公开 API（`dev.riffcraft.api`）两边一致；事件在 Fabric 用 Fabric 的 `Event` 实现，接口名不变。
- 构建：Architectury Loom + Gradle；产物 `riffcraft-neoforge-1.21.1-x.jar`、`riffcraft-fabric-1.21.1-x.jar`（含 common 的完整 jar）。

## 4. 第二步：26.3（P2，`mc/26.3` 分支）
基线（来自版本矩阵，动手前按官方源重新核对）：Java **25**、Gradle ≥ 9.1、Architectury Loom 1.17.x、资源包格式 **97** / 数据包格式 **121**、Fabric Loader 0.19.5 + Fabric API 0.161.0+26.3、NeoForge **26.3 仅有 beta**、无混淆（mojmap，不重映射）、LWJGL 3.4.3（构建期固定 3.4.1）。
已知要重做的部分（具体差异用 `javap` 对照 26.3 jar 推导，并对照 NeoForge 26.1→26.3 迁移指南）：
- 界面：`GuiGraphics` → `GuiGraphicsExtractor`（所有界面、面板、HUD、创造标签分段）。
- 世界渲染：线缆、背带、展示架、效果器板渲染 → submit 管线。
- 改名/改接口：`ResourceLocation`→`Identifier`、方块实体存读 `ValueInput/ValueOutput`、物品属性 → `assets/<ns>/items/*.json`（条件/选择）+ 染色源（背带染色）、按键码 GLFW → SDL、`Properties.setId`。
- 数据包 JSON：配方原料写法、掉落表字段名等 26.x 变化 → 生成器按版本输出。
- 音频：确认 26.3 的 LWJGL 仍带 OpenAL、JNA 仍在（声卡后端依赖它们）。
- 26.3 存档格式与 1.21.1 不同 → 不保证旧存档升级（新世界）。

## 5. 生成器
`tools/` 增加"目标版本"开关：模型/物品定义/配方/掉落表/包格式按 1.21.1 或 26.3 输出；贴图与轮廓数据共用。

## 6. 约束与风险
- 需要下载：JDK 25、新版 Gradle、各加载器依赖（每次下载前说明并征得同意）。
- NeoForge 26.3 只有 beta：发布时标注 beta。
- 机械动力 / AE2 在 26.3 可能还没有版本 → 造琴联动全部做成"装了才生效"。
- 不在本期：1.20.1、其他版本。

## 7. 验收（每个加载器 × 每个版本）
全部单元测试通过；干净编译；专用服务器启动到 `Done` 无 RiffCraft 错误；客户端启动到主界面、进世界无紫黑贴图、配方加载无报错；手测清单（弹奏、连线、效果器、面板、琴弦/背带）。
