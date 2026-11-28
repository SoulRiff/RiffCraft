#!/usr/bin/env python3
"""用户照片（斜拍）的 Gilmore 琴头 → 正面轮廓（毫米，上弦枕中点为原点）。
透视校正：沿弦柱直线用 6 个弦柱拟合一维射影（间距按 24 mm）；垂直方向用当地比例 × 一个压缩系数；
压缩系数和琴头相对弦柱线的角度由上弦枕（42 mm）解出。用法：python3 -I tools/trace/rectify_gilmore.py <照片>"""
import math
import sys
from PIL import Image

POSTS = [(1335, 325), (1202, 486), (1062, 654), (915, 836), (761, 1025), (593, 1221)]   # 从琴头尖到上弦枕
NUT_L, NUT_R = (312, 1631), (777, 1812)
PITCH = 24.0
NUT_MM = 42.0


def solve3(A, b):
    M = [row[:] + [v] for row, v in zip(A, b)]
    for i in range(3):
        p = max(range(i, 3), key=lambda r: abs(M[r][i]))
        M[i], M[p] = M[p], M[i]
        for r in range(3):
            if r != i:
                f = M[r][i] / M[i][i]
                M[r] = [a - f * c for a, c in zip(M[r], M[i])]
    return [M[i][3] / M[i][i] for i in range(3)]


def _gold(c):
    """金色弦柱也算琴头面的一部分（连通用）。"""
    return c[0] > 120 and c[2] < 110 and c[0] - c[2] > 60


def main(path):
    P6 = POSTS[-1]
    ux, uy = POSTS[0][0] - P6[0], POSTS[0][1] - P6[1]
    L = math.hypot(ux, uy)
    u = (ux / L, uy / L)
    nrm = (-u[1], u[0])
    t = [(p[0] - P6[0]) * u[0] + (p[1] - P6[1]) * u[1] for p in POSTS]
    s = [(5 - k) * PITCH for k in range(6)]
    # s(c t + 1) = a t + b  →  a t + b − c t s = s
    rows = [[ti, 1.0, -ti * si] for ti, si in zip(t, s)]
    AtA = [[sum(r[i] * r[j] for r in rows) for j in range(3)] for i in range(3)]
    Atb = [sum(r[i] * si for r, si in zip(rows, s)) for i in range(3)]
    a, b, c = solve3(AtA, Atb)
    f = lambda tt: (a * tt + b) / (c * tt + 1)
    dfdt = lambda tt: (a - b * c) / (c * tt + 1) ** 2
    res = [round(f(ti) - si, 2) for ti, si in zip(t, s)]
    print("# post fit residual mm:", res)

    def post_frame(p):
        tt = (p[0] - P6[0]) * u[0] + (p[1] - P6[1]) * u[1]
        nn = (p[0] - P6[0]) * nrm[0] + (p[1] - P6[1]) * nrm[1]
        return f(tt), nn * dfdt(tt)

    sL, nL = post_frame(NUT_L)
    sR, nR = post_frame(NUT_R)
    ds, dn = sR - sL, nR - nL
    k2 = (NUT_MM ** 2 - ds ** 2) / (dn ** 2)
    if k2 <= 0:
        raise SystemExit(f"nut shorter than {NUT_MM} mm along post line: ds={ds:.1f}")
    k = math.sqrt(k2)
    print(f"# perpendicular compression k = {k:.3f}")
    M = ((sL + sR) / 2, k * (nL + nR) / 2)
    e1 = (ds / NUT_MM, k * dn / NUT_MM)
    e2 = (-e1[1], e1[0])
    p1 = post_frame(POSTS[0])
    if (p1[0] - M[0]) * e2[0] + (k * p1[1] - M[1]) * e2[1] < 0:
        e2 = (-e2[0], -e2[1])

    def real(p):
        a_, b_ = post_frame(p)
        q = (a_ - M[0], k * b_ - M[1])
        return q[0] * e1[0] + q[1] * e1[1], q[0] * e2[0] + q[1] * e2[1]

    print("# posts mm:", [tuple(round(v, 1) for v in real(p)) for p in POSTS])
    im = Image.open(path).convert("RGB")
    px = im.load()
    W, H = im.size
    face = lambda c: sum(c) < 270 and c[2] >= c[0] - 6        # 深蓝黑琴头面（侧面原木偏红棕，不算）
    # 只要和琴头面连通的那一片（墙上的影子被侧面原木隔开，不连通）；弦、弦柱、字是面上的"洞"，按行取最左最右时不影响
    st = 2
    seed = (900, 950)
    ok = lambda x, y: 0 <= x < W and 0 <= y < H and (face(px[x, y]) or _gold(px[x, y]))
    seen = {seed}
    stack = [seed]
    while stack:
        x, y = stack.pop()
        for d in (st, 2 * st, 3 * st):            # 可以跳过 ≤6 像素宽的细线（琴弦），跳不过侧面原木和背景
            for dx, dy in ((d, 0), (-d, 0), (0, d), (0, -d)):
                q = (x + dx, y + dy)
                if q not in seen and ok(*q):
                    seen.add(q)
                    stack.append(q)
    rows_ = {}
    for (x, y) in seen:
        if True:
            if face(px[x, y]):
                X, Y = real((x, y))
                if 0 <= Y <= 260 and -80 <= X <= 120:
                    r = rows_.setdefault(int(Y), [X, X])
                    r[0] = min(r[0], X)
                    r[1] = max(r[1], X)
    ys = sorted(rows_)
    print("# rows", len(ys), "y range", ys[0], ys[-1])
    for y in ys[::6]:
        print(y, round(rows_[y][0]), round(rows_[y][1]))
    return rows_


if __name__ == "__main__":
    main(sys.argv[1])
