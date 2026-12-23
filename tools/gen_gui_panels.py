#!/usr/bin/env python3
"""
操作界面的实物底图：把精修模型按正视角渲染成 1:1 像素图（一像素 = 一个贴图像素），界面和方块永远是同一件东西。
- 效果器从正上方看，箱头、一体音箱从操作面板那一侧看；带法线、光滑度、金属、自发光的光照，和模型贴图同一套数据。
- 旋钮从模型里拆出来，绕自己的轴转 FRAMES 个角度各渲染一张（高光留在左上，不跟着转），界面按读数选一张。
- 效果器有"关""开"两版（灯珠、灯圈、调音窗的自发光不同）。
输出 textures/gui/panels/<id>.png，并在 panels/<id>.txt 末尾加两行（没有这两行的面板走老画法，附属模组不受影响）：
  gui <贴图 id> <贴图宽> <贴图高> <底图宽> <底图高> <crop 原点在底图里的 x> <y> <开灯版的 x（没有写 -1）>
  frames <x> <y> <每格边长> <每行几格> <总数> <密度>
旋钮帧的像素密度是底图的两倍（KNOB_DENSITY）：转到斜角时指针仍然是一条干净的线。
由 gen_gear.main() 最后调用（读它写好的模型和面板）。
"""
import json
import math
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import preview as PV  # noqa: E402
import preview_lit as PL  # noqa: E402
from models import gear as Gr  # noqa: E402

PX = Gr.PX
FRAMES = 41                       # −135°…+135°，每格 6.75°
COLS = 14
KNOB_DENSITY = 2
UP, NORTH = (0, 1, 0), (0, 0, -1)
KNOB_NAMES = ("knob", "knob_part")
# 视平面坐标：右 = −x（观众看），上 = +z（俯视）或 +y（正视）。frame =（左, 下, 右, 上），crop = 面板 crop 左上角的视平面坐标
PEDAL_VIEW = {"dir": UP, "frame": (-12.75, 0.5, -3.25, 15.0), "crop": (-12.0, 14.5)}
AMP_VIEWS = {
    "amp_head_brit": {"dir": NORTH, "frame": (-16.25, 0.0, 0.25, 9.5), "crop": (-15.5, 7.0)},
    "amp_head_recto": {"dir": NORTH, "frame": (-16.25, 0.0, 0.25, 9.5), "crop": (-15.5, 7.0)},
    "amp_head_rockvault": {"dir": NORTH, "frame": (-16.25, 0.0, 0.25, 9.5), "crop": (-15.5, 7.0)},
    "amp_combo_twin": {"dir": NORTH, "frame": (-16.25, 6.5, 0.25, 14.5), "crop": (-16.0, 13.0)},
    "amp_combo_ac": {"dir": UP, "frame": (-16.25, 4.0, 0.25, 12.0), "crop": (-16.0, 11.5)},
}


def _load(ref):
    with open(os.path.join(Gr.ASSETS, "models", ref + ".json"), encoding="utf-8") as f:
        return json.load(f)


def _ident(p):
    return p


def _plane(p, up):
    """模型坐标 → 视平面坐标。"""
    return (-p[0], p[2] if up == UP else p[1])


def _spin(center, up, deg):
    """绕穿过 center 的视线轴，在画面上顺时针转 deg 度。"""
    a = math.radians(deg)
    c, s = math.cos(a), math.sin(a)

    def t(p):
        u, v = _plane(p, up)
        du, dv = u - center[0], v - center[1]
        u, v = center[0] + du * c + dv * s, center[1] - du * s + dv * c
        return (-u, p[1], v) if up == UP else (-u, v, p[2])
    return t


def _shot(model, view):
    return PL.render(PL.faces(model, _ident), view["dir"], ss=1, px_per_unit=PX, frame=view["frame"])


def _knob_shot(model, view, frame, transform):
    """旋钮一帧：四倍超采样缩到两倍密度，轮廓收成不透明或全透明（界面里没有半透明的毛边）。"""
    im = PL.render(PL.faces(model, transform), view["dir"], ss=4, px_per_unit=PX * KNOB_DENSITY, frame=frame)
    im.putalpha(im.getchannel("A").point(lambda a: 255 if a >= 128 else 0))
    return im


def _knob_elements(model, view, center):
    """属于这只旋钮的元素：名字对、离中心不到半个旋钮间距（指针偏在一边，不能只取正中的）。
    正中必须有旋钮帽，否则就是面板坐标和模型对不上：转起来会绕圈，直接报错。"""
    out, centred = [], False
    for e in model["elements"]:
        if e.get("name") in KNOB_NAMES:
            m = _plane([(a + b) / 2 for a, b in zip(e["from"], e["to"])], view["dir"])
            off = math.hypot(m[0] - center[0], m[1] - center[1])
            centred |= off < 0.1
            if off < 0.75:
                out.append(e)
    return out if centred else []


def _lines(dev):
    path = os.path.join(Gr.ASSETS, "panels", dev + ".txt")
    with open(path, encoding="utf-8") as f:
        return path, [ln for ln in f.read().split("\n") if ln and not ln.startswith(("gui ", "frames "))]


def panel(dev, view, off, on=None):
    """off / on：模型 ref；on 为空表示只有一版。"""
    path, lines = _lines(dev)
    cu, cv = view["crop"]
    models = [_load(off)] + ([_load(on)] if on else [])
    still = [_shot({**m, "elements": [e for e in m["elements"] if e.get("name") not in KNOB_NAMES]}, view) for m in models]
    w, h = still[0].size
    crop = next(ln.split() for ln in lines if ln.startswith("crop "))
    ox, oy = (cu - view["frame"][0]) * PX - int(crop[1]), (view["frame"][3] - cv) * PX - int(crop[2])
    knobs = [ln.split() for ln in lines if ln.startswith("knob ")]
    strip = None
    if knobs:
        u, v = float(knobs[0][1]), float(knobs[0][2])
        c = (view["frame"][0] + (u + ox) / PX, view["frame"][3] - (v + oy) / PX)
        els = _knob_elements(models[0], view, c)
        if not els:
            raise ValueError(f"{dev}: no knob elements at {c}")
        r = max(math.hypot(q[0] - c[0], q[1] - c[1]) for e in els for d in ("up", "north")
                for q in [_plane(PV.rot_point(p, e.get("rotation")), view["dir"]) for p in PV.face_corners(d, e["from"], e["to"])])
        half = math.ceil(r * PX + 0.25)
        fr = (c[0] - half / PX, c[1] - half / PX, c[0] + half / PX, c[1] + half / PX)
        only = {**models[0], "elements": els}
        cells = [_knob_shot(only, view, fr, _spin(c, view["dir"], -135 + 270 * n / (FRAMES - 1))) for n in range(FRAMES)]
        side = cells[0].width
        strip = Image.new("RGBA", (side * COLS, side * math.ceil(FRAMES / COLS)), (0, 0, 0, 0))
        for n, im in enumerate(cells):
            strip.paste(im, (n % COLS * side, n // COLS * side))
    W = max(w * len(still), strip.width if strip else 0)
    H = h + (strip.height if strip else 0)
    sheet = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    for k, im in enumerate(still):
        sheet.paste(im, (k * w, 0))
    if strip:
        sheet.paste(strip, (0, h))
    d = os.path.join(Gr.ASSETS, "textures", "gui", "panels")
    os.makedirs(d, exist_ok=True)
    sheet.save(os.path.join(d, dev + ".png"))
    lines.append(f"gui {Gr.MOD}:gui/panels/{dev} {W} {H} {w} {h} {ox:g} {oy:g} {w if on else -1}")
    if strip:
        lines.append(f"frames 0 {h} {side} {COLS} {FRAMES} {KNOB_DENSITY}")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    return sheet


def _job(a):
    panel(*a)
    return a[0]


def jobs():
    import gen_gear as GG
    out = [(p["id"], PEDAL_VIEW, "item/" + p["id"], "item/" + p["id"] + "_on") for p in GG.PEDALS]
    return out + [(k, v, "block/" + k) for k, v in AMP_VIEWS.items()]


def main():
    from multiprocessing import get_context
    PV.ASSETS = os.path.dirname(Gr.ASSETS)
    with get_context("fork").Pool(4) as p:
        return p.map(_job, jobs(), chunksize=1)


if __name__ == "__main__":
    print(*main())
