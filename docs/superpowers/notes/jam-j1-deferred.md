# J1 联机实时演奏声：留待以后的小问题与决定（来自审查记录，2026-11-29）

## 决定（Ruling）
- Ruling: execute Tasks 2,3,5 first (no codec needed); Tasks 1,4 wait for user consent to download Concentus — cost: none.
- Task 2: Ruling: stop timeout raised 400 ms → 1000 ms so a ≤1 s network stall is not treated as a stopped stream; matches Review Focus 3 (release within 1 s) — cost: 0.6 s longer tail of CONCEAL before SILENCE.
- Task 3: Ruling: tracking via chunk-view containment accepted for J1 as a documented superset (≤~16 blocks looser; vanish mods may leak audio) — cost: hidden players audible; later Platform.trackingPlayers(Entity).
- Task 3: Ruling: "playing" gate also requires the server-side play rule (guitar in offhand + pick in mainhand, same check as string wear) — closes forged/stale PlayState — cost: none.
- Task 3: Ruling: relay gate uses client PlayRules (pick + strung guitar), which differs from string-wear's check (offhand guitar only, skips legacy) — matches what a legit client enforces — cost: legacy guitars relay without wear.
- Task 5: Ruling: Important 1 — list muted players too (last-known name cache persisted with the UUID, e.g. "uuid|name" or a parallel map) so they can be unmuted while silent — cost: small config format detail.
- Task 1: Ruling: Concentus allocates ~100 KB per encode/decode internally — accepted because codec runs on dedicated encoder/decoder threads, never the audio callback (Task 4 must keep it that way); test kept as regression guard — cost: ~4–15 MB/s young-gen garbage with 8 voices.
- Task 4: Ruling: separate OpenAL device for remote voices accepted (reviewer: safe, same as OpenAlBackend/Simple Voice Chat) — cost: remote voices on MC's device, not the interface.
- Task 4: Ruling: re-graded Minor 1 (HRTF colours the remote tone) to Important — tone fidelity is the product — disable HRTF + direct channels.
- Side declick review: Needs fixes — I1 second drop mid-crossfade clicks; I2 drift correction all-or-nothing (pitch wobble); I3 BT detection false positives (jabra, buds) + use CoreAudio transport type on mac. Ruling: re-graded Minor 2 (notice for unused configured device) and Minor 3 (K line always truncated, advice lost) to fix now — the warning is the feature. Rest deferred: OpenAL pre-queue state query race; no warning for "System default"; underrun DC hold into amp; device-side starvation (accept); non-volatile diag reads.
- Task 6: complete (commit caba7ba; docs + checklist + version fix in neoforge.mods.toml). Ruling: Task 6 (docs/validation only) reviewed as part of the final whole-branch review instead of a separate task review — cost: one review seat saved; docs issues surface in final review.
- Final: Ruling: I1 (two-player hand test) cannot be automated here (needs two humans/instruments) — stays on checklist J1-1..J1-11 and blocks the 0.1.1 tag, not the merge-ready code — cost: runtime bugs found at the user's test.

## 留待以后
- Task 2: minor (deferred): length>frame.length AIOOBE; public mutable counters; catch-up hysteresis docs; single far-ahead outlier resets buffer (~1 s loss); alloc test lacks isThreadAllocatedMemorySupported check.
- Task 2: minor (deferred): wrapped-restart ≥64 across 65535→0 untested; gap 63 non-resync boundary untested; far-behind restart ≈1–2 s blackout (Task 4 should send a stream-reset flag); jitterNanos not reset on rebase; tautological assert.
- Task 3: minor (deferred): O(n²) candidate lookup; VarInt non-DecoderException; optional canSend gating; ServerConfig test static state; FQNs in ModNetwork.
- Task 3: minor (deferred): drops before first admit not counted; 50 ms bucket granularity may admit 63 pps; pin 240+32 B @25 pps and 4096-min behaviour in tests.
- Task 5: minor (deferred): slider writes config per drag event; no 60 s pruning test; feed drops sender whose entity isn't loaded; import order/FQN style.
- Task 5: minor (deferred): ConfigMigrationTest lacks uuid|name cases; cap may hide silent muted rows; one-tick stale Unmute label; 290 px threshold heuristic.
- Task 1: minor (deferred): no fuzz test of valid-decode-after-garbage; 60 ms TOC frames untested; conceal may return <960.
- Task 4: minor (deferred): output streams silence with no sources (power); HEAR_OTHERS off still decodes / stale fragment; encoder state not reset per stream; one trailing packet after PlayState(false); output doesn't follow MC device change; decoder join-timeout double consumer; J2 option to mix into interface output.
- Task 4: minor (deferred): no fade on output close/reopen; stale GAVE_UP race on device change during fatal path; reason "(null)" + raw English exception text; K-menu status line may overlap "+N more" by 1 px; no fake-driven RemoteMixOutput test.
- Task 4: minor (deferred): refused-start status stays OFF (show RETRYING "previous device still closing"); set retiring before join; stop() may block main thread ≤1 s on hung close.
- Side declick: minor (deferred): deadband may exceed underrun slack with tiny input blocks; 0.5 samples/block cap per block; double drop blends phase-unrelated content; CoreAudio transport query error reads as not-BT; loose fallback tokens ("beats", "ag audio"); stale BT cache while K open; long K line may overflow at tiny widths; probe numbers report-only.
- Task 6: minor (deferred): neoforge.mods.toml version hard-coded (template it from gradle); NeoForge runClient early window needs earlyWindowControl=false when no monitor.
- Final: minor (deferred): JamOut close after 30 s idle may hitch main thread ≤1 s; stopEncoder ≤500 ms hitch; HEAR_OTHERS off still decodes 8 voices; O(L²) indexOf; stopped sender counts toward cap for 1 s; "unknown" server key shared; config only at login; stale root build/libs/riffcraft-0.1.0.jar.

## 联机实时声延迟实测（2026-12-08，tools/mp_latency）
Mac 本机 Fabric，零网络延迟：链路输入 → 混音交出 中位 121–143 ms，到扬声器约 180–215 ms。
分解（两客户端）：抖动缓冲 ~60 + 每路 PCM 环 ~50（含起播 40）+ 输出队列/设备 ~62 + 凑帧/两帧一包/编解码 ~50。
设计（spec §36–39）本就不追求实时合奏（合奏靠 loop），所以这不是缺陷；但若以后想让"听附近玩家"更跟手，
可压缩的地方：PCM 环起播 40 → 20、RemoteMixOutput 输出队列 4×10 → 按设备实际周期（同 OutputQueuePolicy）、
一包一帧（20 ms，代价是包数翻倍）。改前先用 mp_latency 的 netJitterMs 场景确认不增加丢失。

### Windows 实测（2026-12-09，单客户端回环，有线 AG275，mp-test4）
远端输出改走 WASAPI 共享模式后：out 80 → 11.5 ms，到扬声器中位 201–206 → 137–149 ms，starves 0、ringStretch/jbDup/underruns 0。
两处估算口径不同是有意的：open 行 = 上界（max(流延迟, 周期) + 填充目标），每条 rx 的 out = 当时实际排在前面的 padding + max(流延迟, 周期)。
蓝牙设备（WH-1000XM5）会标 bluetooth=true，编码/无线延迟（100–200 ms）不在估算里。
剩下的大头：抖动缓冲 ~60（设计值）+ "rest"（凑帧、两帧一包 40 ms、编解码、网络）36–57 ms，轮间波动主要来自包相位。
一包一帧（约省 20 ms、包数翻倍）：用户 2026-12-09 决定保持两帧一包，不改。

### Windows 真吉他联机实测（2026-12-10，0.1.1 / mp-test4，三客户端同机约 9 分钟）
- Beacon→Listener：丢包 2.6%（多数在三端刚进服加载时），mix 中位 142.2、到扬声器中位约 154 ms；Listener 全程 underruns/ringSqueeze/ringStretch/jbDup 0，WASAPI 远端输出 starves 0。
- 真吉他端（JAM BUDDY 独占 3 ms 周期，往返估算 18 ms）：前 4 分钟 glitches 1、underruns 7，之后不再增加；无断开。
- 发现：测试中把 Windows 默认播放设备改成正被吉他独占的 JAM BUDDY 时，Minecraft 自己报 Invalid device 关掉声音，远端 WASAPI 打开得到 AUDCLNT_E_DEVICE_IN_USE，退回 OpenAL 后进入退避重试。修复见 fix/exclusive-default-device。
- 音色、爆音等听感要用户自己判断，测试端听不到。
