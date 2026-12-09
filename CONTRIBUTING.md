# 参与贡献 / Contributing

欢迎为 RiffCraft 加吉他、效果器、音箱，或做 Loop、鼓机、机械动力联动等新玩法！先读 [docs/EXTENDING.md](docs/EXTENDING.md)。
Contributions are welcome — start with [docs/EXTENDING.md](docs/EXTENDING.md).

## 环境
- JDK 21、Python 3 + Pillow。
- 结构：`common/`（游戏代码、资源、测试）+ `neoforge/` + `fabric/`。加载器无关的东西放 `common/`，只有向加载器注册/订阅的胶水才放加载器模块（经 `dev.riffcraft.platform` 接缝）。
- `./gradlew :neoforge:runClient` / `./gradlew :fabric:runClient` 启动开发版游戏；`./gradlew build` 打包，得到 `neoforge/build/libs/riffcraft-neoforge-1.21.1-<版本>.jar` 和 `fabric/build/libs/riffcraft-fabric-1.21.1-<版本>.jar`（Windows 上用 `gradlew.bat`）。
- 改动要两个加载器都能启动；加载器相关的差异写进 README 的“已知差异”。

## 规则
1. **致敬名**：品牌、型号、配色不使用真实商标；不复制原厂 logo 图形。
2. **形状来自真实照片或公开授权的矢量图**：在代码注释与 `CREDITS.md` 写明文件、作者、许可证。不接受凭印象画的轮廓。
3. **不手改生成物**（`GeneratedCatalog.java`、`assets/riffcraft/models`、`textures/**/gen`、`panels`、`data/riffcraft`）：改 `tools/` 里的生成器再重新生成。
4. **音频线程里不分配内存、不加锁、不做 I/O**。
5. **纯逻辑放在不依赖 Minecraft 的类里**，并写 JUnit 测试；生成器改动配 Python 测试。
6. 中英文语言文件都要有。

## 提交前
```bash
./gradlew :common:test
cd tools && python3 -m unittest models.test_outlines models.test_raster models.test_models models.test_pbr \
  models.test_pixfont test_gen_catalog test_gen_display test_gen_gear test_gen_data test_guitar_variants test_lang
./gradlew build
```
## 发版清单 / Release checklist
1. 改 `gradle.properties` 的 `mod_version`。两个加载器的元数据都从它生成：Fabric 的 `fabric.mod.json`（`${version}`）和 NeoForge 的 `neoforge/src/main/resources/META-INF/neoforge.mods.toml`（`version="${version}"`，由 `neoforge/build.gradle` 的 `processResources` 展开）——不要在这两个文件里手写版本号。README 里的版本号和 jar 文件名一起改。
2. 重新打包：`./gradlew clean build`。
3. 检查两个 jar（`neoforge/build/libs/riffcraft-neoforge-1.21.1-<版本>.jar`、`fabric/build/libs/riffcraft-fabric-1.21.1-<版本>.jar`）：
   - 元数据版本对：`unzip -p <jar> META-INF/neoforge.mods.toml | grep ^version`、`unzip -p <jar> fabric.mod.json | grep '"version"'`；
   - Concentus 已重定位：`unzip -l <jar> | grep io/github/jaredmdobson` 没有输出，`dev/riffcraft/shaded/concentus` 存在；
   - 许可证在：`unzip -l <jar> | grep META-INF/licenses/concentus-LICENSE.txt`。
4. 两个加载器各跑一次 `runServer` 到 `Done` 和 `runClient` 进世界。

PR 说明里写：做了什么、怎么测的、新素材来源；有界面/模型改动请附游戏内截图，有音色改动请附试听 WAV（`DemoRenderTest`）。
