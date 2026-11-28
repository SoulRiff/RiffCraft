# 第 4c 期第 3 批设计：高增益箱头 + 4×12 + RAT 式失真 + Big Muff 式法兹 + 降噪

日期：2026-11-27 · 状态：用户已确认（"你先继续"；批次内容在第 1 批设计 §1 已定）

## 目标
1. **高增益箱头** `amp_head_recto`（致敬 Mesa Dual Rectifier，名为 "Mesquite Dual Rectron 100"）+ **箱体** `cabinet_recto_412`（致敬 Mesa 4×12 Oversized）。
   - 新音色 `AmpVoicing.HIGH_GAIN`：输入高通约 100 Hz（低频紧）、前级增益很高（多一级削波）、中频凹陷约 750 Hz、功放偏硬；闭背大箱体：低频共鸣强（约 90 Hz）、高频约 5 kHz 截止。
   - 面板与英式箱头相同：增益、低音、中音、高音、临场感、总音量。
   - 外观：黑皮面；箱头上部黑色面网 + 镀铬品牌字，下部镀铬菱纹面板（diamond plate）+ 黑色旋钮 + 黑色型号字；箱体黑色面网 + 镀铬名牌 + 黑色金属护角。
   - 插口、形状与英式箱头一致（复用 `AmpHeadBlock`/`CabinetBlock`，按构造参数给音色）。
2. **RAT 式失真** `pedal_gnawer_ds`（"Gnawer GR-1"，黑色、白字、圆形开关）：旋钮 dist / filter / volume；运放式高增益（指数 2–2000 倍）+ 硬削波，filter 越大越暗（低通 18 kHz→600 Hz）。
3. **Big Muff 式法兹** `pedal_grizzly_fz`（"Grizzly GZ-2"，银白色、红字、圆形开关）：旋钮 sustain / tone / volume；两级串联削波 + 经典中频凹陷音色（低通/高通按 tone 混合）。
4. **降噪** `pedal_quietus_ng`（"Quietus NG-2"，白色、深色字、圆形开关）：旋钮 threshold / decay / range；包络检测 + 迟滞，开门约 1 ms、关门 20–500 ms，关门时衰减 range（0–100%）。

## 约束
同前两批：致敬名、音频线程不分配、方块模型 0..16、旧存档不变（英式箱头仍是 BRIT）。

## 验收
DSP 测试（失真：dist 越大谐波越多、filter 变暗、有界；法兹：高 sustain 时波峰因数低、tone 改变音色、有界；降噪：小信号被压到 1−range、大信号基本直通、信号停止后按 decay 关门；HIGH_GAIN 比 BRIT 更饱和且输出不同）；生成器测试；全套测试 + jar。
