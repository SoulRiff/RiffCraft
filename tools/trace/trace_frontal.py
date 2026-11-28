#!/usr/bin/env python3
"""正面照片的琴头逐行描边：每行取"包含中线的那段琴头颜色"的左右端点。用法见 __main__。"""
import sys
from PIL import Image, ImageOps


def trace(path, is_head, cx, y_top, y_nut, step=4):
    im = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
    px = im.load()
    W = im.width
    rows = []
    for y in range(y_top, y_nut + 1, step):
        if not is_head(px[cx, y]):
            continue
        l = cx
        while l > 0 and (is_head(px[l - 1, y]) or is_head(px[max(0, l - 4), y])):
            l -= 1
        r = cx
        while r < W - 1 and (is_head(px[r + 1, y]) or is_head(px[min(W - 1, r + 4), y])):
            r += 1
        rows.append((y, l, r))
    return rows


if __name__ == "__main__":
    path = sys.argv[1]
    brown = lambda c: c[0] > c[1] + 12 and c[0] > c[2] + 8 and c[0] < 200     # 玫瑰木琴头面：偏红棕；草是绿，弦钮是灰白
    # D-28（原图 1958×2251，小图 783 宽 → ×2.5）：中线 x≈930，琴头顶 y≈240，上弦枕 y≈1955
    rows = trace(path, brown, 930, 230, 1960, step=10)
    for r in rows:
        print(*r)
