# J3 母带唱片与唱机：实施中的决定与留待以后的事

J3 计划：`docs/superpowers/plans/2026-12-12-jam-j3-discs.md`。15 个任务逐个实现、逐个审查，最后做了一次整分支审查和修复。

## 构建者决定 13：J2 录音台迁移（1 格 → 2 × 2 整套）

J2 没发布，只有开发存档里有旧录音台。方块 id 不变：旧存档里的方块状态缺 `cell` / `playing` / `rec`，原版按默认值读成 `cell=0`（主格），方块实体和歌原样保留。方块实体 NBT 没有 `multi` 标记的就是旧录音台——载入后主格排一次 tick，把 2 × 2 的其余三格能放就补上，放不下就保持"只有主格"继续能用，并在日志里提示拆掉重放；补完写 `multi=1`。新放的录音台一开始就是 `multi=1`。

## 实施中做的决定（偏离计划或补充计划的地方）

- **preflight 裁决照单全收**：采用 preflight.md 全部预先裁决，关键几条——`SongStore` 构造器和 `ATOMIC_MOVE` 公开（F1）；`SongService.store()` 访问器（F2）；录音台闪烁用客户端同步时钟（F3）；沿用 J2 的 `setLevel` 钩子而不是 `onLoad`（F4）；三台 BER 用渲染器侧包围盒（F5）；拒绝 `..` 和路径形状的 guitarId（F8）；PLAYER 来源的 commit 永不保存（快照不可变，F11）；`LevelCells` 把未加载区块算作格子存在（F14）；`read()` 校验所有范围、失败一律包成 RiffSongException（F19）；`.riffsong` 去掉 skinTextures / profileId（隐私，F20）。代价：所属任务小幅返工。
- **`.riffsong` v1 不含 skinTextures**（Task 1）：严格读取器把它当 unknown_field 拒绝，隐私优先于宽松；颜色越界拒绝；导入时大小恰好等于上限也放行；约 17 个新错误键留给 Task 12 的语言文件。代价：发布前的小格式调整。
- **DiscStore.tracks() 返回可写 SongStore**（Task 2）：计划要求如此，推迟到 Task 8——加只读音轨来源接口，或加测试保证"下发音轨 + PLAYER commit"之后唱片目录字节不变（哈希不变）。代价：后续 bug 可能改写唱片快照。
- **无组件母带唱片当空处理**（Task 3）：创造物品栏里的 component-less 母带唱片，Task 9 / 11 / 12 要当它为空 / 无效（不能播放、不能导出），已写进各任务。代价：插入时 NPE。
- **默认标签色用 0xCE2C2C，不用原版红色染料**（Task 3b）：染色只会变暗；加了 `MasterDisc.recorderCount` 显示"等 N 人"；灰 / 黑标签在唱片上对比度低，保留为用户选的调色板。代价：小幅调色板调整。
- **标签色改存染料名而不是 RGB**（Task 3b 复审）：原来 RGB 存在物品和 `.riffsong` 里，用户还在调色，任何改动都会把已有唱片重置成红、拒绝旧导出——趁 v1 未发布改成存染料名。
- **预览渲染器用纯 Python + PIL 重写**（Task 4）：这台 Mac 没有 numpy，装它要下载；API 不变。代价：预览变慢。
- **取景框朝北、拆分测试重写成 −4..12**（Task 4）：观众右侧 = −x，与 J2 几何一致、无镜像。
- **isSibling 让斜对角格也排主格检查**（Task 4）：满足"拆任一部分移除整套"。
- **进世界检查推迟到 Task 15 冒烟**（Task 4）：当时没有开发存档。代价：客户端崩溃留到后面才发现。
- **水流冲垮整套桌子 / 部件模型限定命名空间 / hasChunkAt 守护**（Task 4 复审）：一桶水就能冲垮整套桌子（玩家白建）→ 改；部件模型原来从所有 mod 的 `models/part` 收集（整合包里被烤两遍）→ 限定 riffcraft 命名空间（addon API 以后可加入）；斜对角格排进未加载区块的 tick 会记错误 → 加 hasChunkAt 守护。
- **迁移走服务器 TickTask**（Task 5）：`setLevel` 对区块 tick 容器来说太早；`MultiblockBlock` 上加 `filled` / `keptLone` 基础钩子；`oldPaletteDefaultsToMain` 用反射解冻注册表做测试（脆弱，仅测试用）。
- **监听音箱取真实近场监听音箱的公开规格**（Task 5）：`MM_PER_UNIT=419/16`。
- **灯 / 电平表的性能修复并入美术轮**（Task 6）：M1（pushLamps 在 sink 成功前就记值 → 灯卡住）、M2（PartLayout.get 每帧分配）、M3（每台录音台每帧约 198 次 LED 调用 + RandomSource 分配）并进美术门后的修整轮；便宜、玩家可见（卡灯 / 掉帧）。
- **状态可见性：灯箱 + 音箱灯两个方案都上**（Task 6 美术门）：用户没在两个方案里选，构建者拍板——桌后中竖一根短杆灯箱（REC 红 / PLAY 绿两个亮字，预备拍 REC 闪、上传时琥珀边），加音箱电源灯跟状态走（蓝待机、绿播放、红录音、预备拍红闪、琥珀上传）；电平表改成 33 颗 LED 逐颗平滑填充。代价：多一轮美术。
- **创造模式不消耗空白唱片**（Task 7）：原版惯例；刻录被拒时静默（客户端按键压暗）接受；底排收窄到 Task 13。

## 留待以后（按任务分组）

### Task 1（`.riffsong` 读取）
- Gson 会接受 `1.0` 这种小数填进整数字段；录音者名只有格式码时变成空名、共用派生的 UUID；opus 段的 `file_too_large` 错误键走不到；兜底 catch 不接住 `Error`（已由 I1 修复覆盖）。

### Task 2（唱片存储）
- `delete` 删任意唱片（公开方法）；round-trip 测试只查了部分 TrackMeta 字段；没有"唱片音轨被篡改后 toRiffSong / 导入失败不留东西"的测试；`importSong` 在垂直朝向时会漏出 IAE（仅当调用方跳过 read）；rename 前没有 fsync；刻录沿用录音台的音轨 id、导入重新生成；不是线程安全的；`song.json` 缺失时 load 抛异常；刻录接受 0 轨（Task 7 已挡 ≥1）。

### Task 3（物品与贴图）
- STREAM_CODEC 没查 bpm / bars / trackCount 范围（只影响显示；唱机读快照不读物品）；构造器把录音者截到 8 个但 CODEC 拒绝 >8，空名会漏过 codec；没测 F26 CreativeSections 映射；没有 stream-codec 边界 / 无 JukeboxPlayable 的测试；python 测试把唱片贴图写进真实资源树；master_disc 放在 LEGACY 组。

### Task 3b（标签色）
- 空的 burnedBy 同时表示"导入"和"未知"，`of(DiscSnapshot)` 重载是个坑（Task 7 删掉）；recorderCount 越界拒绝组件而 labelColor 回退；Python / Java 颜色表没交叉核对；烧录日期固定 ISO、不看语言环境；MasterDiscItem.tint 没测；python 生成器重写受控的 label_colors.json；旧 RGB 整数会变红（v1 未发布）；bad_label_color 参数是原始字符串（受 128 KiB JSON 限制）；bad_label_color 语言键交给 Tasks 11–13；credits 不在 SongState → Task 13。

### Task 4（多方块）
- 孤立的 /setblock 格子会留到邻居更新（原版床行为）；90 / 270 朝向拆分没测；preview.py 需要 Pillow ≥10.3、32 位深；每个格子都报 hasBlockEntity（写进类注释）；addon 部件模型不再从自己的命名空间收集（addon-API 任务）；格子对怪物 / 寻路是实心的（对家具无妨）。
- **F14 限度**：未加载区块按"格子存在"处理，所以别的格子在主格区块未加载时消失后，主格区块之后加载时不会再回头检查整套——可能留下残缺。

### Task 5（录音台迁移）
- 主格区块未加载时拆另一格会跳过主格掉落（跨区块边界）；完整的旧录音台在某一格未加载时每次检查都走 filled（无害）；M3–M6 见 task-5-report.md（M3 即上面的 F14 限度说明）。

### Task 6（状态与动画）
- 停止 → 播放后电平峰值残留一帧；没有 render() / neighborChanged 测试（Task 15 冒烟：红石 → PLAY 灯）；PartLayout 缓存从部件注册清掉而不是重载监听器；灯的 FULL_BRIGHT 挖洞在 Iris 下不是 shader 自发光；`*_off` 和 `*_on` 可能 z-fight（游戏里查）；PBR 测试弱（每个面一个发光像素、没查无光下的值 / 无自发光、没测无光字牌、材质只查了杆）；点亮字牌在面前 0.05 单位，远处 z-fight（Task 15 冒烟）；主格画的部件跨出格子，Sodium 区块边界弹出（Task 15 冒烟）；持续写灯失败只在 debug 记日志；字牌文字在法线贴图里丢失立体感；J2 4 轨机窗户不是 shader 自发光（问过用户）。

### Task 7（刻录）
- 刻录键没有客户端去抖；客户端重复数空白唱片；回滚删除失败会留下孤儿快照；失败的刻录也算冷却；冷却拒绝是静默的。

### Task 8（共享播放源）
- 录音台盖过过期唱机时孤儿不对称；isReadOnly 没用上；测试缺口：弹出 → 音轨请求、换唱片、两个玩家一张唱片。

### Task 9（唱机）
- reloadRestoresPlayingFlag 半空；onRemove / useItemOn / setLevel 没接线测试（Task 15 冒烟：TNT、重启、插入 / 取出）；区块加载注册失败不重试 → 灯可能一直亮着；创造模式插入 + 取出复制唱片；parked map 无界；discs(DiscStore) 为测试公开；useItem 参数是 const。

### Task 10（唱机动画）
- 录音台 + 唱片同歌重复下载（按音轨 id 键控）；创造测试直接调 helper；渲染器门控没测；projections() 每轨每帧分配。

### Task 11（刻录机）
- BER Quaternionf 分配（和录音台 / 投影一样）；forget() 重登时重置冷却；导出在主线程构建；tick HashMap 分配；SafeFiles 唯一名竞态；writing 标志是 boolean；区块双重克隆；服务器拒绝不进屏幕状态；burnerNearby 每个标签色包扫约 (2R+3)^3 个已加载方块（限速 4/s）。

### Task 12（导入）
- M2 测试缺口、M3 静默掉块、M5 每账号磁盘、M6 startedAt 清理、M7 UI 线程解析。

### Task 13（界面）
- 额外 credits 字段并进备注；没有 SET_CREDITS 限速 / 太远测试；DiscBurnerScreen 生成不是易失的。

## 整分支审查留下的小问题

- 客户端拒收超过 8 MiB 的导出文件，而服务器的 `maxBytesPerSong` 最高可设到 64 MiB：默认 4 MiB 不受影响，但调高上限的服务器上大唱片导不出来，服务器仍会把整个文件发完。调高上限之前应让客户端上限跟着服务器走。
- 导出请求的动作栏回复前没有限速。
- 导出没有像导入那样的全服内存上限。
- 导入开始请求被限速时没有回复，客户端要等 30 秒才放弃。
- `ImportQuota.startedAt` 从不清理（每个玩家一条，量很小）。
- 4 个账号同时占住全服 4 个导入名额，就能让别人暂时导入不了：这是为防慢速攻击设的上限，接受这个代价，每个导入最多 120 秒。
