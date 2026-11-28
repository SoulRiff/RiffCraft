"""
轮廓栅格化与方块合并（模型单位）。格子 (cx, cy) 覆盖 [cx*CELL, (cx+1)*CELL) × [cy*CELL, (cy+1)*CELL)。
"""

CELL = 0.25


def _inside(poly, x, y):
    inside = False
    n = len(poly)
    j = n - 1
    for i in range(n):
        xi, yi = poly[i]
        xj, yj = poly[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            inside = not inside
        j = i
    return inside


def rasterize(poly, cell=CELL):
    """格子中心在多边形内即计入。"""
    xs = [p[0] for p in poly]
    ys = [p[1] for p in poly]
    cx0, cx1 = int(min(xs) // cell) - 1, int(max(xs) // cell) + 1
    cy0, cy1 = int(min(ys) // cell) - 1, int(max(ys) // cell) + 1
    out = set()
    for cy in range(cy0, cy1 + 1):
        y = (cy + 0.5) * cell
        for cx in range(cx0, cx1 + 1):
            if _inside(poly, (cx + 0.5) * cell, y):
                out.add((cx, cy))
    return out


def merge(cells, cell=CELL):
    """先按行合并成水平条，再把上下相邻、左右完全对齐的条合并。返回 (x0, y0, x1, y1) 模型单位矩形。"""
    rows = {}
    for cx, cy in cells:
        rows.setdefault(cy, []).append(cx)
    runs = []   # (cy, cx_start, cx_end_exclusive)
    for cy in sorted(rows):
        xs = sorted(rows[cy])
        start = prev = xs[0]
        for x in xs[1:]:
            if x != prev + 1:
                runs.append((cy, start, prev + 1))
                start = x
            prev = x
        runs.append((cy, start, prev + 1))
    # 竖向合并：同样左右边界的连续行
    open_boxes = {}   # (x0, x1) -> [cy_start, cy_end_exclusive]
    boxes = []
    for cy in sorted(rows):
        current = {(a, b) for (r, a, b) in runs if r == cy}
        for key in list(open_boxes):
            if key not in current or open_boxes[key][1] != cy:
                y0, y1 = open_boxes.pop(key)
                boxes.append((key[0], y0, key[1], y1))
        for key in current:
            if key in open_boxes:
                open_boxes[key][1] = cy + 1
            else:
                open_boxes[key] = [cy, cy + 1]
    for key, (y0, y1) in open_boxes.items():
        boxes.append((key[0], y0, key[1], y1))
    return sorted((x0 * cell, y0 * cell, x1 * cell, y1 * cell) for x0, y0, x1, y1 in boxes)


def inset(cells, n=1):
    """向内收缩 n 格：去掉 4 邻域里有空位的格子，重复 n 次。"""
    cur = set(cells)
    for _ in range(n):
        cur = {(x, y) for (x, y) in cur
               if (x + 1, y) in cur and (x - 1, y) in cur and (x, y + 1) in cur and (x, y - 1) in cur}
    return cur


def islands(cells):
    seen, count = set(), 0
    for c in cells:
        if c in seen:
            continue
        count += 1
        stack = [c]
        seen.add(c)
        while stack:
            x, y = stack.pop()
            for d in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nb = (x + d[0], y + d[1])
                if nb in cells and nb not in seen:
                    seen.add(nb)
                    stack.append(nb)
    return count
