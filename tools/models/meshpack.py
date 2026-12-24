"""
模型收尾：剔除永远看不见的面、把零散贴图拼成少数几张。两步都不改变外观。

  cull(els, solids)  一个面的外侧整块都贴在别的不透明盒子里 → 删掉这个面（精确判断，不是采样）
  pack(els, tex, groups)  每组贴图只取用到的那一块，拼进尽量小的正方形；同组内容相同的吉他自动共用一张（按内容哈希写盘）
"""
import math

from PIL import Image

AX = {"west": (0, 0), "east": (0, 1), "down": (1, 0), "up": (1, 1), "north": (2, 0), "south": (2, 1)}      # 面 → (轴, 0 小端 / 1 大端)
THIN = {"strings", "strap_face", "fret", "strap"}     # 镂空贴片：不能当遮挡物
EPS = 1e-4


def _solid(e):
    return "rotation" not in e and e.get("name") not in THIN and all(b - a > EPS for a, b in zip(e["from"], e["to"]))


def _hidden(e, d, solids):
    ax, end = AX[d]
    plane = (e["to"] if end else e["from"])[ax] + (EPS if end else -EPS)
    p, q = [a for a in range(3) if a != ax]
    u0, u1, v0, v1 = e["from"][p], e["to"][p], e["from"][q], e["to"][q]
    near = [(s["from"][p], s["to"][p], s["from"][q], s["to"][q]) for s in solids if s is not e
            and s["from"][ax] < plane < s["to"][ax] and s["from"][p] < u1 and s["to"][p] > u0 and s["from"][q] < v1 and s["to"][q] > v0]
    if not near:
        return False
    us = sorted({u0, u1} | {v for n in near for v in n[:2] if u0 < v < u1})
    vs = sorted({v0, v1} | {v for n in near for v in n[2:] if v0 < v < v1})
    for a, b in zip(us, us[1:]):
        for c, f in zip(vs, vs[1:]):
            if b - a < 2 * EPS or f - c < 2 * EPS:
                continue
            x, y = (a + b) / 2, (c + f) / 2
            if not any(n[0] < x < n[1] and n[2] < y < n[3] for n in near):
                return False
    return True


def cull(els, extra=()):
    """删掉 els 里被完全挡住的面，六个面都没了的元素也删掉。extra：另外一批只当遮挡物的元素。"""
    solids = [e for e in list(els) + list(extra) if _solid(e)]
    out = []
    for e in els:
        if "rotation" not in e:
            e = dict(e, faces={d: f for d, f in e["faces"].items() if not _hidden(e, d, solids)})
        if e["faces"]:
            out.append(e)
    return out


class Sheet:
    """拼好的一张大图：与 Surf 一样有 images()，可以直接交给 surface.write。"""

    def __init__(self, size, parts):
        self.size, self.parts = size, parts                          # size：(宽, 高)；parts：[(Surf, 源矩形, 目标左上角)]

    def images(self):
        out = [Image.new("RGBA", self.size, c) for c in ((0, 0, 0, 0), (128, 128, 255, 255), (0, 0, 0, 0))]
        for surf, box, at in self.parts:
            for o, im in zip(out, surf.images()):
                o.paste(im.crop(box), at)
        return out


GAP = 2


def _place(rects, W, H):
    """rects：[(键, 宽, 高)]，从高到矮放在"最靠上、最靠左"的空位；放不下的返回在第二个结果里。"""
    done, rest = {}, []
    for k, w, h in sorted(rects, key=lambda r: (-r[2], -r[1], r[0])):
        xs = sorted({0} | {x + a + GAP for x, y, a, b in done.values()})
        ys = sorted({0} | {y + b + GAP for x, y, a, b in done.values()})
        spot = next(((x, y) for y in ys for x in xs if x + w <= W and y + h <= H
                     and all(x + w + GAP <= X or X + a + GAP <= x or y + h + GAP <= Y or Y + b + GAP <= y for X, Y, a, b in done.values())), None)
        if spot is None:
            rest.append((k, w, h))
        else:
            done[k] = spot + (w, h)
    return done, rest


TIGHT = sorted(((w, h) for w in range(16, 257, 16) for h in range(16, 257, 16)), key=lambda q: (q[0] * q[1], abs(q[0] - q[1]), q))
OVER = sorted(((w, h) for w in range(16, 257, 16) for h in range(272, 321, 16)), key=lambda q: (q[0] * q[1], q))      # 比 256 还长的琴身
SQUARE = [(n, n) for n in (32, 64, 128, 256)]


def pack(els, tex, groups, tight=False):
    """tight：大图的宽、高各取 16 的倍数里面积最小的（16 的倍数不会降低方块图集的 mipmap 级数），解码后省显存；否则取 2 的幂正方形。
    groups：[(新贴图键, [旧键…])]。返回新的 {键: Sheet}，并改写 els 里各面的贴图与 uv。"""
    used = {}
    for e in els:
        for f in e["faces"].values():
            k = f["texture"][1:]
            n = tex[k].w / 16
            u = [v * n for v in f["uv"]]
            b = used.get(k, (1e9, 1e9, 0, 0))
            used[k] = (min(b[0], u[0], u[2]), min(b[1], u[1], u[3]), max(b[2], u[0], u[2]), max(b[3], u[1], u[3]))
    box = {k: (math.floor(b[0] + 1e-3), math.floor(b[1] + 1e-3), math.ceil(b[2] - 1e-3), math.ceil(b[3] - 1e-3)) for k, b in used.items()}
    missing = set(used) - {k for _, ks in groups for k in ks}
    if missing:
        raise ValueError(f"贴图没有分组：{sorted(missing)}")
    sheets, where = {}, {}
    for name, keys in groups:
        rects = [(k, box[k][2] - box[k][0], box[k][3] - box[k][1]) for k in keys if k in box]
        n = 0
        while rects:
            top = max(max(w, h) for _, w, h in rects)
            for size in TIGHT if tight and top <= 256 else OVER if tight else SQUARE:
                done, rest = _place(rects, *size)
                if not rest:
                    break
            if not done:
                raise ValueError(f"{name}: 放不下 {rects}")
            key = name if n == 0 else f"{name}{n + 1}"
            sheets[key] = Sheet(size, [(tex[k], box[k], done[k][:2]) for k in sorted(done)])
            for k in done:
                where[k] = (key, size, done[k][0] - box[k][0], done[k][1] - box[k][1])
            rects, n = rest, n + 1
    for e in els:
        for f in e["faces"].values():
            k = f["texture"][1:]
            key, size, dx, dy = where[k]
            n = tex[k].w / 16
            u = f["uv"]
            f["texture"] = "#" + key
            f["uv"] = [round((v * n + (dy if i % 2 else dx)) * 16 / size[i % 2], 6) for i, v in enumerate(u)]
    return sheets
