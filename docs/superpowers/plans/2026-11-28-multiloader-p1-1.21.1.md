# 多加载器 P1：1.21.1 NeoForge + Fabric 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 RiffCraft 从单一 NeoForge 项目改成 Architectury 结构（`common` + `neoforge` + `fabric`），NeoForge 版行为不变，Fabric 版功能对齐，同一次构建产出两个 1.21.1 jar。
**Architecture:** 先在现有单模块里把 16 个直接用 NeoForge API 的文件改成"共用代码 + 平台接口"（`dev.riffcraft.platform`，NeoForge 实现），每步保持 NeoForge 版测试全绿；再拆成三个 Gradle 模块；最后写 Fabric 实现（Fabric API + 少量 mixin）。不引入 Architectury API 运行库。
**Tech Stack:** Java 21、Gradle（随 Architectury Loom 要求）、Architectury Loom、NeoForge 21.1.x、Fabric Loader 0.16.x + Fabric API（1.21.1）、JUnit 5、Python 3 + Pillow。
**Spec:** `docs/superpowers/specs/2026-11-28-multiloader-port-design.md`（P2 = 26.3 另写计划，P1 完成后用 `javap` 推导差异再写）

## Global Constraints
- 目标 MC **1.21.1**；NeoForge 现有版本 **21.1.77**；Java **21**。
- 玩家**不需要额外前置模组**（不依赖 Architectury API；Fabric 版只依赖 Fabric API）。
- NeoForge 版行为与存档**不变**：物品/方块/组件 id 不变，现有 143 个 Java 测试 + Python 测试全过。
- 公开 API 包名 `dev.riffcraft.api` 不变；事件改为不依赖加载器的实现，`RiffCraftApi.API_VERSION` 升到 **2**，文档同步。
- 每次下载工具/依赖前向用户说明并征得同意；需要接受 Minecraft EULA（专用服务器启动测试）时先问用户。
- 只在分支 `multiloader` 上提交；不推送，除非用户要求。

## Review Focus
1. **NeoForge 行为回归**：拆分后 NeoForge jar 与拆分前对同一操作结果一致（弹奏、连线、效果器面板、琴弦磨损、背带显示）——每个任务结束跑全部单元测试 + NeoForge 客户端启动日志无 RiffCraft 错误。
2. **Fabric 上默认按键冲突**：Fabric 没有"按键冲突上下文"，空格既跳跃又踩钉会互相覆盖 → Fabric 版踩钉不能占用空格（见 Task 6），测试 `FootswitchKeyTest` 固定默认键不等于跳跃键。
3. **网络包在两个加载器上的编号/编解码一致**：同一份 `StreamCodec`，`PayloadRoundTripTest` 对每个包做编码→解码往返。
4. **设置文件迁移**：NeoForge 旧的 `riffcraft-client.toml` 设置在换成 JSON 后不丢（首次启动读旧 toml 的值）→ `ConfigMigrationTest`。
5. **效果器板库存**：`ItemStackHandler` 换成原版容器后，旧存档里板上的效果器还在 → `BoardInventoryCodecTest`（读旧 NBT 格式）。

---

### Task 0: 分支与基线
- [ ] `git checkout -b multiloader`；记录基线：`./gradlew test`（143 个通过）、Python 全部测试通过、`./gradlew build` 产物大小。写进 `.superpowers/sdd/multiloader-p1/progress.md`。

### Task 1: 平台接口骨架 + 注册（仍是单模块 NeoForge）
**Files:** Create `platform/Platform.java`、`platform/Reg.java`（`interface Reg<T> extends Supplier<T> { ResourceLocation id(); }`）、`platform/RegistryHelper.java`、`platform/neoforge/NeoForgePlatform.java`；Modify `ModRegistry.java`、`item/CatalogItems.java`、`RiffCraft.java`。
**Interfaces（Produces）:**
- `Platform.get()` → 当前加载器实现（`ServiceLoader` 加载，`META-INF/services/dev.riffcraft.platform.Platform`）。
- `Platform`: `RegistryHelper registry()`、`boolean isClient()`、`Path configDir()`、`boolean isModLoaded(String id)`。
- `RegistryHelper`: `<T extends Block> Reg<T> block(String id, Supplier<T>)`、`<T extends Item> Reg<T> item(String, Supplier<T>)`、`Reg<BlockItem> blockItem(String, Reg<? extends Block>)`、`<T> Reg<DataComponentType<T>> component(String, UnaryOperator<DataComponentType.Builder<T>>)`、`<T extends BlockEntity> Reg<BlockEntityType<T>> blockEntity(String, Supplier<BlockEntityType<T>>)`、`<T extends Entity> Reg<EntityType<T>> entity(...)`、`Reg<CreativeModeTab> tab(String, Supplier<CreativeModeTab>)`、`<M extends AbstractContainerMenu> Reg<MenuType<M>> menuWithPos(String, MenuWithPosFactory<M>)`（`(id, inv, pos, slotsHint)`）。
- `ModRegistry` 字段类型从 `DeferredBlock/DeferredItem/DeferredHolder` 改为 `Reg<...>`；调用处 `.get()` 不变。
- [ ] 测试：现有测试全过（行为不变）；新 `RegTest`：`Reg` 的 `id()` 与注册名一致（纯逻辑假实现）。
- [ ] `./gradlew test build` 通过；`runClient` 启动日志无 RiffCraft 错误（创造物品栏物品齐全）。

### Task 2: 网络包、设置、效果器板库存（仍是单模块）
**Files:** Create `platform/Network.java`、`platform/neoforge/NeoForgeNetwork.java`、`config/RiffConfig.java`（JSON，字段同现在的 `ClientConfig`，`get()/set()/save()` 接口保持）；Modify `net/ModNetwork.java`、`client/screen/AmpScreen.java`、`client/screen/PedalScreen.java`、`ClientConfig.java`、`block/PedalboardBlockEntity.java`、`menu/PedalboardMenu.java`。
**Interfaces:**
- `Network`: `<P extends CustomPacketPayload> void toServer(Type<P>, StreamCodec<? super RegistryFriendlyByteBuf,P>, BiConsumer<P, ServerPlayer>)`、`toClient(...)`、`void sendToServer(CustomPacketPayload)`、`void sendToTracking(Entity, CustomPacketPayload)`；处理函数在主线程执行（实现负责切线程）。
- 效果器板库存：`SimpleContainer`（原版）+ 原版 `Slot` 子类；存档格式兼容旧的 `ItemStackHandler` NBT（`Items` 列表 + `Size`）。
- 设置：`config/riffcraft-client.json`；首次启动若存在旧 `riffcraft-client.toml`，读出值迁移。
- [ ] 测试：`PayloadRoundTripTest`（每个包编码→解码相等，纯 `StreamCodec` + 假 buffer）、`ConfigMigrationTest`、`BoardInventoryCodecTest`。
- [ ] `./gradlew test build` 通过；手测清单：调箱头旋钮、效果器面板、踩钉、K 菜单设置保存后重启仍在。

### Task 3: 事件与客户端钩子去加载器化（仍是单模块）
**Files:** Create `platform/ClientHooks.java`（共用：`onClientTick()`、`onLogin()`、`onLogout()`、`registerRenderers(RendererSink)`、`registerItemProperties(PropertySink)`、`itemColor(stack,tint)`、`decorate(GuiGraphics,Font,ItemStack,x,y)`、`renderTunerHud(GuiGraphics,DeltaTracker)`、`creativeBefore/AfterRender(screen,…)`）、`platform/CommonHooks.java`（`onPlayerTick(Player)`、`onPlayerLogout(Player)`）、`api/event/RiffEvents.java`（自带的简单事件：`STRING_WEAR`、`PLAY_STATE`，回调接口 + `register`）；Modify `client/ClientEvents.java`（只剩 NeoForge 事件 → 调 hooks，之后移到 neoforge 模块）、`client/CreativeSections.java`、`net/StringWear.java`、`api/event/*`、`item/GuitarItem.java`（`Platform.get().isClient()`）。
**Interfaces:** API 事件 v2：类名 `GuitarStringWearEvent`（`player()`、`guitar()`、`getAmount()/setAmount(int)`、`setCanceled(boolean)`）与 `GuitarPlayStateEvent`（`player()`、`playing()`、`level()`）保留，但改成不继承 NeoForge 类的普通对象；监听方式统一为 `RiffEvents.STRING_WEAR.register(Consumer<GuitarStringWearEvent>)`、`RiffEvents.PLAY_STATE.register(Consumer<GuitarPlayStateEvent>)`，两个加载器一样；`RiffCraftApi.API_VERSION = 2`，EXTENDING 写明 v1→v2 的迁移（只是换注册方式）。
- [ ] 测试：`RiffEventsTest`（注册多个监听、取消、改量；顺序）；`AddonApiTest` 改用新事件。
- [ ] `./gradlew test build` 通过；NeoForge 客户端手测：HUD、创造标签分段、物品栏没上弦标记、背带染色、琴弦磨损。

### Task 4: 手臂姿势与第一人称（仍是单模块）
**Files:** Modify `client/render/GuitarArmPoses.java`：把姿势计算抽成共用静态方法 `applyFret(ModelPart, LivingEntity, HumanoidArm)`、`applyStrum(...)`、`firstPersonGuitar(PoseStack, LocalPlayer, HumanoidArm, ItemStack) -> boolean`、`firstPersonPick(...)`；NeoForge 的 `IArmPoseTransformer`/`IClientItemExtensions` 只做转发。
- [ ] 测试：现有 `StrumAnimatorTest` 等全过；NeoForge 第一/第三人称手测不变。

### Task 5: 拆成三个模块（common / neoforge / fabric 空壳）
**Files:** 新 `settings.gradle`（include common, neoforge, fabric）、根 `build.gradle`（Architectury Loom、`architectury-plugin`，版本在动手时从官方 maven 解析并记录到 `gradle.properties`）、`common/build.gradle`、`neoforge/build.gradle`、`fabric/build.gradle`；移动：`src/main/java/**` → `common/src/main/java/**`，除 `platform/neoforge/**`、`client/ClientEvents.java`（NeoForge 版）、`RiffCraft.java`（NeoForge 入口）→ `neoforge/src/main/java/**`；`src/main/resources/assets|data` → `common/src/main/resources`；`META-INF/neoforge.mods.toml`、`enumextensions.json` → `neoforge/src/main/resources`；`src/test/**` → `common/src/test/**`。
- 生成器：`tools/` 里所有默认输出路径改为 `common/src/main/resources`（`RIFF_RESOURCES` 默认值）；`gen_catalog` 的 Java 输出改到 `common/src/main/java/...`。
- 产物命名：`riffcraft-neoforge-1.21.1-<版本>.jar`、`riffcraft-fabric-1.21.1-<版本>.jar`（shadow/合并后的完整 jar）。
- [ ] 测试：`./gradlew :common:test` 143+ 全过；Python 全过（生成到新路径、`git diff` 无资源变化）；`./gradlew :neoforge:build` 的 jar 与 Task 0 基线**文件清单一致**（除 jar 名）；NeoForge `runClient` 启动无错误。
- [ ] `fabric` 模块此时只有空入口，能编译。

### Task 6: Fabric 实现
**Files:** `fabric/src/main/java/dev/riffcraft/fabric/`：`RiffCraftFabric implements ModInitializer`、`RiffCraftFabricClient implements ClientModInitializer`、`FabricPlatform`（注册：立即 `Registry.register`；菜单：`ExtendedScreenHandlerType` 带位置+槽位数）、`FabricNetwork`（`PayloadTypeRegistry` + `ServerPlayNetworking/ClientPlayNetworking`）、客户端钩子挂到 Fabric API（`ClientTickEvents`、`ClientPlayConnectionEvents`、`BlockEntityRenderers`/`EntityRendererRegistry`、`LivingEntityFeatureRendererRegistrationCallback`、`KeyBindingHelper`、`HudRenderCallback`、`ModelPredicateProviderRegistry`、`ColorProviderRegistry.ITEM`、`ScreenEvents`、`ServerTickEvents`/`ServerPlayConnectionEvents`）；mixins（`riffcraft.mixins.json`，client）：`HumanoidModelMixin`（setupAnim 尾部套姿势）、`ItemInHandRendererMixin`（第一人称抱琴/拨片变换）、`GuiGraphicsMixin`（`renderItemDecorations` 画没上弦标记）；`fabric.mod.json`（依赖 `fabric-api`、`minecraft ~1.21.1`、`java >=21`）。
- 已知差异（写进 README 与 EXTENDING）：
  - 踩钉：Fabric 没有按键冲突上下文 → 默认键改为 **G**（可在按键设置里改）。`FootswitchKeyTest` 固定"Fabric 默认键 ≠ 跳跃键"。
  - LED/宝石灯不开光影时的发光（`neoforge_data`）：Fabric 1.21.1 用 Fabric Rendering API 发光材质实现；若 Indigo 不支持则只在光影下发光，并在已知差异里写明。
- [ ] 测试：`FootswitchKeyTest`；`./gradlew build` 两个 jar；Fabric `runClient` 启动到主界面、进创造世界：物品齐全无紫黑、配方加载无错、弹奏/连线/面板/HUD/背带/琴弦手测。

### Task 7: 验证矩阵、文档、发布产物
- [ ] 两个加载器 × 客户端启动 + 进世界日志扫描（RiffCraft 相关 `ERROR|WARN|Exception|Missing` 为 0）；专用服务器启动到 `Done`（需用户同意接受 EULA，否则跳过并说明）。
- [ ] 更新 `README.md`/`README.en.md`（两个加载器的安装说明、已知差异）、`docs/EXTENDING.md`（API v2 事件、平台接口）、`docs/ARCHITECTURE-AND-PORTING.md`（新结构）、`CONTRIBUTING.md`（构建命令）。
- [ ] 全部测试 + 构建通过后，按计划中的提交步骤在 `multiloader` 分支提交；最终整体审查。
