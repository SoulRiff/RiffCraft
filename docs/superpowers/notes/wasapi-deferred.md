# WASAPI 后端：审查决定与留待以后（2026-12-08 汇总）

实测（Windows 11 + JAM BUDDY II）：两端独占 3 ms 周期、往返约 22 ms、真实丢帧 0、热路径 direct=true（probe2）。待测：probe3（共享填充上限、采集淡入）、真吉他游戏内实测（清单 W 节）。

## 决定（Ruling）
- Prior: Windows OpenAL fix wave 79f96e8 (stall/unplug/learner/capture-only reopen) — not separately re-reviewed; Ruling: fold into the WASAPI final review since OpenAL stays the fallback — cost: a missed regression in the fallback path surfaces later.
- Pre-flight: T1 pure logic → consumed by T2/T3; T2 bindings → T3; T3 backend → T4 UI; T5 docs. Ruling: Windows-native code can only be compiled + unit-tested on Mac; real verification is the user's Windows test (checklist W) — cost: native bugs found by the user.
- Task 1: review Needs fixes — C1 IAudioClient3 grid is min+k·fund; I2 exclusive retry uses GetBufferSize frames + round-to-nearest hns; I3 consumeLeftOver; I4 disarm on close; I5 markHealthy no I/O after healthy. Ruling: both exclusive and shared-low honour requestedBlock (K-menu buffer) as a floor, then snap to the valid grid — consistent behaviour; cost: user's buffer setting can raise latency (intended). Re-graded Minor 6 (channelMask), 7 (shared uses mix rate / S_FALSE unsupported), 8 (channel validate) to fix now — Task 3 depends on them.
- Task 3: Ruling (C1+I2): wait on BOTH events (WaitForMultipleObjects); drain capture on its event, render on render event, same thread; when both sides exclusive also try a common period first — removes the period-equality requirement — cost: slightly more complex loop.
- Task 3: Ruling (I1): per-side mode. Render exclusive only when the output device differs from Minecraft's current sound device (and not "system default"); otherwise render uses shared-low/shared. Capture may be exclusive independently (its rate must equal the render stream rate). — protects game audio — cost: per-side chain complexity; same-device users get shared-low render latency.
- Ruling: run the first Windows hardware test now (before Task 4 UI) to validate the native layer early — cost: UI polish lands after.
- Task 5: complete (42f7a27, docs). Ruling: no separate review for docs-only Task 5; covered by final review.
- Final review: Needs small fixes. Fix wave: I1 minecraftDevice in wasapiKey; I2 ARCHITECTURE GetLastError cause; I3 checklist W1/W7/W8; I4 README explicit output for exclusive; I5 Ruling: cap shared-mode render fill at ~1 period + margin (target shared-low ≤ 30 ms; measure via padMin/padMax) rather than relax the spec; plus eMultimedia role for default comparison, categorize order (in-use/not-allowed first), doc minors 3–5, reopenCapture returns false when no device, keepCaptureWhilePaused doc note.
- Final: Ruling: declined items (maxAbsIn 0.98, direct=true on Windows, underrun breakdown, voice-chat mic capture exclusive) go to the user's Windows test / probe2 results — cost: found later.
- Final: Ruling: shared-low projected ~56 ms (spec ≤30) accepted for 0.1.1 — exclusive (~22 ms measured) is the advertised path; ring-backlog reduction (~13 ms) deferred — cost: shared users get ~55–60 ms.

## 留待以后
- Task 1: minor (deferred): latency estimate ignores engine buffering (label as estimate); extra test gaps listed in review.
- Task 1: minor (deferred): sharedLow with max<min; exclusive() uses ceil vs retry round (≤1 hns); parameterized round-trip test; no guards for rate<=0.
- Task 2: minor (deferred): test callbacks write through unguarded pointers (JVM crash on regression); capture out-pointer range-only check; EXCLUSIVE Initialize + GetCurrentSharedModeEnginePeriod not arg-tested; readMixFormatAndFree catches RuntimeException only. CARRY TO Windows test: confirm Native.getLastError non-zero after a failing call.
- Task 4: minor (deferred): hidden Retry focusable; idle hint while parked; sleep-based test.
- Task 4: minor (deferred): en "Channel: %s" also on Mac; double layout compute; 5-line warning compact overflow; 240/280 heights overflow (pre-existing); idle hint while parked.
- Final: minor (deferred): shared fill target never decays; shared sim lacks wake jitter; stale park when MC follows system default and Windows default changes; FORMAT vs rate label for no-common-rate; misplaced javadoc; probe JSON lacks renderStarved/renderTarget; healthy HINT ignores realGlitches; GetLastError unverified on Windows.
