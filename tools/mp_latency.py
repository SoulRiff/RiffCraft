#!/usr/bin/env python3
"""多人实时音频端到端延迟分析（只用标准库）。

用法：
    python3 tools/mp_latency.py <发送端日志> <接收端日志> [--skip-first 秒] [--window-ms 1000]
    python3 tools/mp_latency.py <回环日志>        # loopback 角色：一个日志里既有 tx 又有 rx
    python3 tools/mp_latency.py --selftest

日志是两个开发客户端的 logs/latest.log（或 stdout 重定向的文件），由测试钩子写出：
    [rc-test] tx n=<seq> t=<epochMicros> click=<i>
    [rc-test] rx from=<player> t=<epochMicros> jb=<ms> ring=<ms> out=<ms>
两边的 t 是同一台机器上的同一个系统墙钟（微秒），可以直接相减。

配对：按时间顺序，每个 tx 配它之后 window 内的第一个还没配过的 rx；没配上的 tx 算丢失。
输出：
  e2e(mix)      = rx.t - tx.t           发送端信号链输入 -> 接收端把混好的块交给 OpenAL
  e2e(speaker)  = e2e(mix) + out        再加上排在它前面的 OpenAL 队列 + 设备延迟（估计）
  分解：抖动缓冲深度 jb、接收端每路 PCM 环 ring、输出 out，
        剩余 = e2e(mix) - jb - ring = 采集/凑帧/编码/网络（含服务器转发、主线程交接）/解码轮询
"""
import argparse
import re
import sys

TX_RE = re.compile(r"\[rc-test\] tx n=(\d+) t=(\d+)")
RX_RE = re.compile(r"\[rc-test\] rx from=(\S+) t=(\d+) jb=(-?\d+) ring=(-?[\d.]+) out=(-?[\d.]+)")


def parse(lines):
    """返回 (tx 列表 [(seq, t)], rx 列表 [dict])，都按 t 排序。"""
    tx, rx = [], []
    for line in lines:
        m = TX_RE.search(line)
        if m:
            tx.append((int(m.group(1)), int(m.group(2))))
            continue
        m = RX_RE.search(line)
        if m:
            rx.append({"from": m.group(1), "t": int(m.group(2)), "jb": float(m.group(3)),
                       "ring": float(m.group(4)), "out": float(m.group(5))})
    tx.sort(key=lambda e: e[1])
    rx.sort(key=lambda e: e["t"])
    return tx, rx


def pair(tx, rx, window_us=1_000_000):
    """每个 tx 配之后 window 内第一个没用过的 rx。返回 (pairs [(tx, rx)], lost [tx], unmatched_rx 数)。"""
    pairs, lost = [], []
    j = 0
    used = 0
    for e in tx:
        t = e[1]
        while j < len(rx) and rx[j]["t"] < t:
            j += 1          # 早于这个 tx 的 rx：属于更早的咔哒或误触发，跳过
        if j < len(rx) and rx[j]["t"] - t <= window_us:
            pairs.append((e, rx[j]))
            j += 1
            used += 1
        else:
            lost.append(e)
    return pairs, lost, len(rx) - used


def percentile(sorted_vals, p):
    """线性插值分位数（p 取 0..100）。"""
    if not sorted_vals:
        return float("nan")
    if len(sorted_vals) == 1:
        return sorted_vals[0]
    k = (len(sorted_vals) - 1) * p / 100.0
    lo = int(k)
    hi = min(lo + 1, len(sorted_vals) - 1)
    return sorted_vals[lo] + (sorted_vals[hi] - sorted_vals[lo]) * (k - lo)


def stats(vals):
    s = sorted(vals)
    return {"n": len(s), "min": s[0] if s else float("nan"), "median": percentile(s, 50),
            "p95": percentile(s, 95), "max": s[-1] if s else float("nan")}


def analyze(tx, rx, skip_first_s=0.0, window_ms=1000.0):
    if skip_first_s > 0 and tx:
        t0 = tx[0][1] + int(skip_first_s * 1e6)
        tx = [e for e in tx if e[1] >= t0]
    pairs, lost, extra = pair(tx, rx, int(window_ms * 1000))
    mix = [(r["t"] - e[1]) / 1000.0 for e, r in pairs]
    spk = [m + r["out"] for m, (e, r) in zip(mix, pairs)]
    jb = [r["jb"] for e, r in pairs if r["jb"] >= 0]
    ring = [r["ring"] for e, r in pairs if r["ring"] >= 0]
    out = [r["out"] for e, r in pairs]
    rest = [m - max(r["jb"], 0) - max(r["ring"], 0) for m, (e, r) in zip(mix, pairs)]
    return {
        "tx": len(tx), "rx": len(rx), "paired": len(pairs), "lost": len(lost), "extra_rx": extra,
        "lost_pct": 100.0 * len(lost) / len(tx) if tx else float("nan"),
        "lost_seqs": [e[0] for e in lost],
        "e2e_mix": stats(mix), "e2e_speaker": stats(spk),
        "jb": stats(jb), "ring": stats(ring), "out": stats(out), "rest": stats(rest),
    }


def fmt_row(name, s):
    return f"{name:<34} {s['n']:>5} {s['min']:>8.1f} {s['median']:>8.1f} {s['p95']:>8.1f} {s['max']:>8.1f}"


def report(r):
    lines = [
        f"tx={r['tx']}  rx={r['rx']}  paired={r['paired']}  lost={r['lost']} ({r['lost_pct']:.1f}%)  unmatched rx={r['extra_rx']}",
    ]
    if r["lost_seqs"]:
        shown = r["lost_seqs"][:20]
        lines.append("lost tx seqs: " + ", ".join(map(str, shown)) + (" ..." if len(r["lost_seqs"]) > 20 else ""))
    lines += [
        "",
        f"{'(ms)':<34} {'n':>5} {'min':>8} {'median':>8} {'p95':>8} {'max':>8}",
        fmt_row("e2e chain-in -> mix handoff", r["e2e_mix"]),
        fmt_row("e2e chain-in -> speaker (est.)", r["e2e_speaker"]),
        "",
        "breakdown (median, ms):",
        f"  jitter buffer depth (jb)            {r['jb']['median']:8.1f}",
        f"  per-voice PCM ring (ring)           {r['ring']['median']:8.1f}",
        f"  output queue + device (out, est.)   {r['out']['median']:8.1f}",
        f"  remainder: capture+encode+network+decode  {r['rest']['median']:8.1f}"
        f"   (= e2e(mix) - jb - ring, per click)",
    ]
    return "\n".join(lines)


def read(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return f.readlines()


def selftest():
    tx_log = [f"[x] [rc-test] tx n={i} t={1_000_000 + i * 1_000_000} click={i}" for i in range(10)]
    rx_log = []
    for i in range(10):
        if i == 3:
            continue                                   # 丢一个
        rx_log.append(f"[y] [rc-test] rx from=RcSender t={1_000_000 + i * 1_000_000 + 150_000 + i * 1000} "
                      f"jb=60 ring=40.00 out=25.00")
    rx_log.append("[y] [rc-test] rx from=RcSender t=500000 jb=0 ring=0.00 out=0.00")   # 早于所有 tx：不配
    tx, rx = parse(tx_log + ["noise"])
    _, rx = parse(rx_log)
    r = analyze(tx, rx)
    assert r["tx"] == 10 and r["paired"] == 9 and r["lost"] == 1 and r["lost_seqs"] == [3], r
    assert r["extra_rx"] == 1, r
    assert abs(r["e2e_mix"]["min"] - 150.0) < 1e-9 and abs(r["e2e_mix"]["max"] - 159.0) < 1e-9, r
    assert abs(r["e2e_speaker"]["median"] - (r["e2e_mix"]["median"] + 25.0)) < 1e-9
    assert abs(r["rest"]["median"] - (r["e2e_mix"]["median"] - 100.0)) < 1e-9
    # 窗口外不配
    p, lost, _ = pair([(0, 0)], [{"t": 1_500_000, "jb": 0, "ring": 0, "out": 0}], 1_000_000)
    assert not p and len(lost) == 1
    # skip-first
    r2 = analyze(tx, rx, skip_first_s=5)
    assert r2["tx"] == 5 and r2["lost"] == 0, r2
    assert percentile([1, 2, 3, 4], 50) == 2.5
    # 回环：一个日志里 tx 与 rx 交错
    tx1, rx1 = parse(tx_log + rx_log)
    assert len(tx1) == 10 and len(rx1) == 10 and analyze(tx1, rx1)["paired"] == 9
    print("selftest ok")
    return 0


def main(argv):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("sender_log", nargs="?")
    ap.add_argument("receiver_log", nargs="?")
    ap.add_argument("--skip-first", type=float, default=0.0, help="忽略开头这么多秒的 tx（起播阶段）")
    ap.add_argument("--window-ms", type=float, default=1000.0, help="tx 之后多久内的 rx 算配上（默认 1000）")
    ap.add_argument("--selftest", action="store_true")
    a = ap.parse_args(argv)
    if a.selftest:
        return selftest()
    if not a.sender_log:
        ap.error("need sender_log [receiver_log]")
    tx, rx = parse(read(a.sender_log))
    if a.receiver_log:          # 两个客户端：tx 只看发送端日志，rx 只看接收端日志
        _, rx = parse(read(a.receiver_log))
    if not tx:
        print("no tx lines found in sender log", file=sys.stderr)
        return 1
    print(report(analyze(tx, rx, a.skip_first, a.window_ms)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
