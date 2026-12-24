#!/usr/bin/env python3
"""
投影乐手脚下的淡光圈贴图（textures/misc/projection_ring.png）。
白色、只有 alpha 有形状（颜色在渲染时按音轨吉他颜色染）：半径约 0.8 处一圈柔和的环，环内一点点很淡的底光，
边缘完全透明。克制的"投影"标记，不是全息科幻风。光效贴图不是材质，不写 LabPBR 的 _n/_s。
用法：python3 tools/gen_projection.py
"""
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_assets as G  # noqa: E402
from PIL import Image  # noqa: E402

SIZE = 64
RING_R = 0.80      # 环的半径（相对半宽）
RING_SIGMA = 0.075  # 环的柔和程度
INNER = 0.18       # 环内底光的强度（相对环峰值）


def ring_alpha(r):
    """r：到中心的距离 / 半宽。返回 0～1。"""
    ring = math.exp(-((r - RING_R) ** 2) / (2 * RING_SIGMA ** 2))
    inner = INNER * max(0.0, 1.0 - r / RING_R) ** 0.5 if r < RING_R else 0.0
    edge = max(0.0, min(1.0, (1.0 - r) / 0.08))   # 贴图边缘前淡到 0，不出方形硬边
    return max(ring, inner) * edge


def make():
    img = Image.new("RGBA", (SIZE, SIZE))
    px = img.load()
    c = (SIZE - 1) / 2.0
    for y in range(SIZE):
        for x in range(SIZE):
            r = math.hypot(x - c, y - c) / (SIZE / 2.0)
            px[x, y] = (255, 255, 255, int(round(255 * ring_alpha(r))))
    return img


def main():
    path = os.path.join(G.TEX, "misc", "projection_ring.png")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    make().save(path)
    print("wrote", path)


if __name__ == "__main__":
    main()
