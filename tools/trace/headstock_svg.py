#!/usr/bin/env python3
"""把 Commons "Guitar headstock outlines"（GreyCat，CC BY-SA 3.0）里的单路径 SVG 转成琴头轮廓（毫米，上弦枕中点为原点，y 向琴头尖）。
用法：python3 -I tools/trace/headstock_svg.py <svg> [<svg> ...]
只用正则读 path 的 d 属性（不解析 XML），只支持 M/L/C/Z（大小写）。"""
import math
import re
import sys

NUT_MM = 42.0


def path_points(d, per_curve=12):
    toks = re.findall(r"[MLCZmlcz]|-?\d*\.?\d+(?:e-?\d+)?", d)
    pts, cur, start, cmd, i = [], (0.0, 0.0), None, None, 0
    nums = lambda k: [float(t) for t in toks[i:i + k]]
    while i < len(toks):
        t = toks[i]
        if t.isalpha():
            cmd = t
            i += 1
            if cmd in "Zz":
                if start:
                    pts.append(start)
                continue
            continue
        rel = cmd.islower()
        if cmd in "Mm" or cmd in "Ll":
            x, y = nums(2); i += 2
            if rel:
                x, y = cur[0] + x, cur[1] + y
            cur = (x, y)
            if cmd in "Mm":
                start = cur
                cmd = "l" if rel else "L"          # 之后的坐标对按直线处理
            pts.append(cur)
        elif cmd in "Cc":
            a = nums(6); i += 6
            if rel:
                a = [a[k] + cur[k % 2] for k in range(6)]
            p0, p1, p2, p3 = cur, (a[0], a[1]), (a[2], a[3]), (a[4], a[5])
            for s in range(1, per_curve + 1):
                u = s / per_curve
                x = (1-u)**3*p0[0] + 3*(1-u)**2*u*p1[0] + 3*(1-u)*u*u*p2[0] + u**3*p3[0]
                y = (1-u)**3*p0[1] + 3*(1-u)**2*u*p1[1] + 3*(1-u)*u*u*p2[1] + u**3*p3[1]
                pts.append((x, y))
            cur = p3
        else:
            raise ValueError("unsupported " + cmd)
    return pts


def rdp(pts, eps):
    if len(pts) < 3:
        return pts
    (x0, y0), (x1, y1) = pts[0], pts[-1]
    L = math.hypot(x1 - x0, y1 - y0) or 1e-9
    dmax, idx = 0, 0
    for k in range(1, len(pts) - 1):
        d = abs((x1 - x0) * (y0 - pts[k][1]) - (x0 - pts[k][0]) * (y1 - y0)) / L
        if d > dmax:
            dmax, idx = d, k
    if dmax <= eps:
        return [pts[0], pts[-1]]
    return rdp(pts[:idx + 1], eps)[:-1] + rdp(pts[idx:], eps)


def outline_mm(svg_text):
    d = re.search(r'\sd="([^"]+)"', svg_text).group(1)
    pts = path_points(d)
    # 上弦枕：y 最大（最靠下）的两点之间那条近水平线
    ymax = max(p[1] for p in pts)
    low = [p for p in pts if p[1] > ymax - 6]
    xl, xr = min(p[0] for p in low), max(p[0] for p in low)
    s = NUT_MM / (xr - xl)
    cx = (xl + xr) / 2
    mm = [((x - cx) * s, (ymax - y) * s) for x, y in pts]
    # 去掉重复点，从上弦枕右端开始逆时针（与 outlines 里其他琴头一致），去掉上弦枕那段中间点
    out = []
    for p in mm:
        if not out or math.hypot(p[0] - out[-1][0], p[1] - out[-1][1]) > 0.2:
            out.append(p)
    # 闭合环：从起点最远的那个点切成两段分别化简
    far = max(range(len(out)), key=lambda k: math.hypot(out[k][0] - out[0][0], out[k][1] - out[0][1]))
    simp = rdp(out[:far + 1], 0.6)[:-1] + rdp(out[far:] + [out[0]], 0.6)[:-1]
    simp = [(round(x), round(y)) for x, y in simp]
    return simp, (xr - xl), s


if __name__ == "__main__":
    for f in sys.argv[1:]:
        with open(f, encoding="utf-8") as fh:
            poly, nut_svg, s = outline_mm(fh.read())
        xs, ys = [p[0] for p in poly], [p[1] for p in poly]
        print(f"# {f.split('/')[-1]}: nut {nut_svg:.0f} svg px → 42 mm; length {max(ys)} mm, x {min(xs)}..{max(xs)} mm, {len(poly)} pts")
        print(poly)
