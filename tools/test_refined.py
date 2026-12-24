"""精修试点（吉他、效果器、箱头 + 箱体、接收器）的约束：光影贴图齐全、元素数量、按材质分开的光滑度、发光、线材插口位置。"""
import functools
import json
import math
import os
import sys
import unittest

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_catalog  # noqa: E402
from models import luthier  # noqa: E402

A = os.path.join(HERE, "..", "common/src/main/resources/assets/riffcraft")
SUFFIX = ("", "_strap", "_strung", "_strung_strap")
COLOURS = {m["id"]: [c["id"] for c in m["colors"] if luthier.has(m, c)] for m in gen_catalog.load_catalog() if m["id"] in luthier.SPECS}
SAMPLES = {"telecastor": "butterscotch", "modern_t_eco": "matte_black_gold", "jazzmeister": "candy_apple_red",
           "jagwire": "lake_placid_blue", "stage_t": "orange",         # 新琴身的样品：每个型号先只做一个配色
           "lespole_std": "cherry_burst", "lespole_custom": "ebony", "eclipse": "candy_apple_red", "sj": "heritage_cherry",
           "custom24": "emerald", "flyingvee": "cherry", "exploder": "natural",
           "es353": "cherry", "whitefalkon": "white", "rick33": "fireglo", "md28": "natural", "gj200": "vintage_burst", "t814ce": "natural"}
SET_NECK = {"lespole_std": "nickel", "lespole_custom": "gold", "eclipse": "chrome", "sj": "chrome"}      # 胶合琴颈的四把：五金电镀照目录
NEW_SHAPES = {"custom24": "nickel", "flyingvee": "chrome", "exploder": "chrome"}     # 提琴式拱面 + 摇把；V 形、折线形平板
HOLLOW = {"es353": "nickel", "whitefalkon": "gold", "rick33": "chrome"}            # 空心 / 半空心电吉他：f 孔或猫眼孔
FLATTOP = {"md28": "nickel", "gj200": "gold", "t814ce": "gold"}                      # 木吉他：音孔、贴面琴桥
IDS = [f"item/guitar_{m}_{c}" for m, cs in COLOURS.items() for c in cs]
GUITAR = [i + s for i in IDS for s in SUFFIX]
PEDALS = ["item/pedal_echolane_dl", "item/pedal_verdant_od"]
BLOCKS = ["block/amp_head_brit", "block/cabinet_brit_412", "block/wireless_receiver"]
LIMIT = {g: 220 for g in GUITAR}


def load(rel):
    with open(os.path.join(A, "models", rel + ".json"), encoding="utf-8") as f:
        return json.load(f)


@functools.lru_cache(maxsize=None)
def tex(ref, suf=""):
    return Image.open(os.path.join(A, "textures", ref.split(":")[1] + suf + ".png")).convert("RGBA")


def pixels(rel, name, suf):
    """名字为 name 的零件各面用到的贴图像素。"""
    m, out = load(rel), []
    for e in m["elements"]:
        if e.get("name") == name:
            for f in e["faces"].values():
                ref = m["textures"][f["texture"][1:]]
                im = tex(ref, suf)
                u = [int(round(v * (im.height if i % 2 else im.width) / 16)) for i, v in enumerate(f["uv"])]     # 大图不一定是正方形
                box = (min(u[0], u[2]), min(u[1], u[3]), max(u[0], u[2], min(u[0], u[2]) + 1), max(u[1], u[3], min(u[1], u[3]) + 1))
                out += list(im.crop(box).getdata())
    return out


class Refined(unittest.TestCase):
    ALL = GUITAR + PEDALS + [p + "_on" for p in PEDALS] + BLOCKS

    def test_every_texture_has_pbr_maps_with_variation(self):
        for rel in self.ALL:
            for key, ref in load(rel)["textures"].items():
                if ref.startswith("#"):
                    continue
                c, n, s = tex(ref), tex(ref, "_n"), tex(ref, "_s")
                self.assertTrue(c.size == n.size == s.size, (rel, key))
                live = [q for q, p in zip(s.getdata(), c.getdata()) if p[3] == 255]
                self.assertTrue(all(0 < q[0] for q in live), (rel, key))

    def test_element_budget(self):
        for rel in self.ALL:
            self.assertLessEqual(len(load(rel)["elements"]), LIMIT.get(rel, 120), rel)

    def test_guitar_scope_and_face_budget(self):
        """目录里 23 个型号的 77 把全部用精修做法；不带背带的面数（决定游戏里的帧率）在 1000 以内。"""
        self.assertEqual(len(IDS), 77)
        self.assertEqual({m: luthier.SPECS[m]["sample"] for m in SAMPLES}, SAMPLES)
        for i in IDS:
            for s in ("", "_strung"):
                self.assertLess(sum(len(e["faces"]) for e in load(i + s)["elements"]), 1000, i + s)

    def test_colours_share_everything_but_paint(self):
        """同型号各配色：几何完全一样；琴颈、指板、五金、背带的贴图是同一批文件。"""
        for m, cs in COLOURS.items():
            ms = [load(f"item/guitar_{m}_{c}_strung_strap") for c in cs]
            for c, x in zip(cs[1:], ms[1:]):
                self.assertEqual([(e["from"], e["to"]) for e in x["elements"]], [(e["from"], e["to"]) for e in ms[0]["elements"]], m)
                if set(luthier.VARIANTS.get(m, {}).get(c, {})) - {"finish", "burst"}:      # 连塑料件也换了颜色的配色（白琴配黑护板、黑盖板）
                    continue
                for k in ("shared",) if m in FLATTOP else ("shared", "shared2"):          # 木吉他的音孔花饰里有一圈露出面板，跟着漆色走
                    self.assertEqual(x["textures"][k], ms[0]["textures"][k], (m, k))
            self.assertEqual(len({x["textures"]["body"] for x in ms}), len(cs), m)

    def test_models_are_not_recolours(self):
        geo = {m: tuple(sorted((tuple(e["from"]), tuple(e["to"])) for e in load(f"item/guitar_{m}_{cs[0]}")["elements"])) for m, cs in COLOURS.items()}
        self.assertEqual(len(set(geo.values())), len(COLOURS))
        names = {m: {e.get("name") for e in load(f"item/guitar_{m}_{cs[0]}")["elements"]} for m, cs in COLOURS.items()}
        for m in ("rx", "jemm", "soloest"):
            self.assertTrue({"fine_tuners", "nut_clamp"} <= names[m], m)
            self.assertNotIn("guard", names[m])
        self.assertIn("heel", names["soloest"])                       # 贯穿琴颈：没有螺丝板
        self.assertNotIn("neckplate", names["soloest"])

    def test_paint_matches_catalogue(self):
        """单色漆的主色 = 目录颜色（黑漆允许抬一点点）。"""
        for m in gen_catalog.load_catalog():
            for c in m["colors"]:
                if c["id"] in COLOURS.get(m["id"], ()) and not c.get("second"):
                    px = [p[:3] for p in tex(load(f"item/guitar_{m['id']}_{c['id']}")["textures"]["body"]).getdata() if p[3]]
                    top = max(set(px), key=px.count)
                    self.assertLessEqual(max(abs(a - b) for a, b in zip(top, c["rgb"])), 6, (m["id"], c["id"], top))

    def test_faces_use_painted_pixels(self):
        """每个面的 uv 都落在画过的像素上（不会露出透明洞）；弦、背带、品丝、尾件、弯的那根摇把、音孔花饰是故意镂空的贴片，不查。"""
        for rel in self.ALL:
            m = load(rel)
            for e in m["elements"]:
                if e.get("name") in ("strings", "strap", "fret", "tailpiece", "rosette") or "strap" in (e.get("name") or "") or (e.get("name"), "falkon" in rel) == ("arm", True):
                    continue
                for d, f in e["faces"].items():
                    im = tex(m["textures"][f["texture"][1:]])
                    u = f["uv"]
                    x, y = (min((u[0] + u[2]) / 32 * im.width, im.width - 1), min((u[1] + u[3]) / 32 * im.height, im.height - 1))
                    self.assertEqual(im.getpixel((int(x), int(y)))[3], 255, (rel, e.get("name"), d))

    def test_variants_name_real_colours(self):
        """VARIANTS 里写的型号、配色都在目录里，写到的键都是规格里有的。"""
        cat = {m["id"]: {c["id"] for c in m["colors"]} for m in gen_catalog.load_catalog()}
        for m, vs in luthier.VARIANTS.items():
            self.assertLessEqual(set(vs), cat[m], m)
            for c, v in vs.items():
                self.assertLessEqual(set(v), set(luthier.SPECS[m]), (m, c))
                self.assertNotEqual(c, luthier.SPECS[m]["sample"], m)

    def test_sample_texture_memory(self):
        """贴图解码后和第一批一样大（4 张 256² 上下）；宽高是 16 的倍数，不降低图集的 mipmap 级数。"""
        for m, c in [(m, c) for m in SAMPLES for c in COLOURS[m]]:
            sizes = [tex(r).size for r in set(load(f"item/guitar_{m}_{c}_strung_strap")["textures"].values()) if not r.startswith("#")]
            self.assertLessEqual(sum(w * h for w, h in sizes), 4.05 * 256 * 256, (m, c))
            self.assertTrue(all(w % 16 == h % 16 == 0 for w, h in sizes), (m, sizes))

    def test_sample_contours(self):
        """平板琴身没有切角（V 形、折线形只有棱上的圆角，画在法线里）；像素描边那把只有外圈一级台阶；拱面琴正面至少四级、背面平（薄的那把有腹部切角）；其余正反面都有切角。
        空心琴正面有拱（ES 四级，另两把两级），木吉他只有面板和音孔底两层，背面都是平的（Rick 有一圈圆边）。"""
        want = {("es353", "south"): 4, ("whitefalkon", "south"): 2, ("rick33", "south"): 2, ("rick33", "north"): 2, **{(m, "south"): 2 for m in FLATTOP}}
        def levels(m, side):
            es = [e for e in load(f"item/guitar_{m}_{SAMPLES[m]}")["elements"] if e.get("name") is None and side in e["faces"]]
            return sorted({e["to"][2] if side == "south" else e["from"][2] for e in es})
        for m in SAMPLES:
            for side in ("south", "north"):
                n = len(levels(m, side))
                if m in HOLLOW or m in FLATTOP:
                    self.assertEqual(n, want.get((m, side), 1), (m, side, levels(m, side)))
                    continue
                flat = m in ("telecastor", "flyingvee", "exploder") or (m in ("lespole_std", "lespole_custom", "custom24") and side == "north")
                self.assertTrue(n == 1 if flat else n == 2 if m == "stage_t" else n >= 3 if m == "sj" or (m, side) == ("eclipse", "north") else n >= 4, (m, side, levels(m, side)))

    def test_sample_materials(self):
        """哑光漆不反光，亮光漆反光；金色五金的 F0 是 LabPBR 的金（231），铬件 255。"""
        def mode(rel, name, ch):
            v = [p[ch] for p in pixels(rel, name, "_s") if p[0]]
            return max(set(v), key=v.count)
        eco, tele = "item/guitar_modern_t_eco_matte_black_gold", "item/guitar_telecastor_butterscotch"
        self.assertLess(mode(eco, None, 0), 90)
        self.assertGreater(mode(tele, None, 0), 200)
        for n in ("plate", "saddle", "knob", "tuner_btn", "neckplate"):
            self.assertEqual(mode(eco, n, 1), 231, n)
        for n in ("plate", "bridge_wall", "neckplate"):
            self.assertEqual(mode(tele, n, 1), 255, n)

    def test_sample_parts(self):
        """各型号该有的零件都在。"""
        want = {"telecastor": {"bridge_wall": 3, "saddle": 3, "knob": 2, "switch": 1}, "modern_t_eco": {"saddle": 6, "knob": 2, "switch": 1},
                "jazzmeister": {"wheel": 2, "saddle": 6, "arm": 1, "tailbar": 1, "knob": 2}, "jagwire": {"wheel": 2, "pickup_claw": 2, "arm": 1, "switch": 4, "plate_face": 2},
                "stage_t": {"gem": 2, "saddle": 3, "knob": 2, "switch": 1}}
        tom = {"saddle": 6, "stopbar": 2, "stud": 4, "thumbwheel": 4, "tuner_housing": 6, "tuner_post": 6, "truss_cover": 1, "washer": 1, "switch": 1, "strap_pin": 2}
        want.update({"lespole_std": {**tom, "knob": 4, "pickup_ring": 2, "guard": 1, "guard_bracket": 2, "jack_plate": 1, "heel": 3},
                     "lespole_custom": {**tom, "knob": 4, "pickup_ring": 2, "guard": 1, "guard_bracket": 2, "jack_plate": 1, "volute": 1},
                     "eclipse": {**tom, "knob": 3, "pickup_ring": 0, "pickup_tab": 2, "guard": 0, "jack_plate": 1, "heel": 4},
                     "sj": {**tom, "knob": 4, "pickup_ring": 2, "guard": 1, "guard_bracket": 0, "jack": 1}})
        openp = {"saddle": 6, "pickup": 2, "pickup_ring": 2, "tuner_housing": 6, "tuner_post": 6, "truss_cover": 1, "strap_pin": 2, "heel": 3, "switch": 1}
        want.update({"custom24": {**openp, "trem": 1, "trem_wall": 3, "arm": 1, "arm_tip": 1, "knob": 2, "switch_slot": 1, "jack_plate": 1, "guard": 0, "stopbar": 0},
                     "flyingvee": {**openp, "tom": 2, "stopbar": 2, "knob": 3, "guard": 1, "jack": 1},
                     "exploder": {**openp, "tom": 2, "stopbar": 2, "knob": 3, "guard": 1, "jack_plate": 1}})
        hum = {"pickup": 2, "pickup_ring": 2, "tuner_housing": 6, "tuner_post": 6, "truss_cover": 1, "strap_pin": 2, "heel": 3, "guard": 1}
        flat = {"bridge": 2, "saddle": 3, "bridge_pin": 6, "rosette": 1, "heel_cap": 1, "heel": 5, "strap_pin": 1, "guard": 1, "pickup": 0, "switch": 0, "knob": 0}
        want.update({"es353": {**hum, "tom": 2, "saddle": 6, "stopbar": 2, "knob": 4, "switch": 1, "jack": 1, "guard_bracket": 2},
                     "whitefalkon": {**hum, "bridge": 1, "saddle": 6, "tailpiece": 2, "arm": 1, "knob": 3, "switch": 2, "jack_plate": 1},
                     "rick33": {**hum, "guard": 2, "bridge_cover": 1, "tailpiece": 2, "knob": 5, "switch": 1, "jack_plate": 1},
                     "md28": {**flat, "truss_cover": 0, "preamp_knob": 0}, "gj200": {**flat, "truss_cover": 1, "preamp_knob": 0},
                     "t814ce": {**flat, "truss_cover": 1, "preamp_knob": 3}})
        for m, parts in want.items():
            names = [e.get("name") for e in load(f"item/guitar_{m}_{SAMPLES[m]}")["elements"]]
            for n, k in parts.items():
                self.assertEqual(names.count(n), k, (m, n))
            self.assertEqual((names.count("tuner"), names.count("nut")), (6, 1), m)

    def test_sample_knobs_read_round(self):
        """旋钮和拨杆帽是像素圆：没有转 45° 的方块（正面会成八角星），四角都空着，顶面至少五级明暗。"""
        for m, c in SAMPLES.items():
            if m in FLATTOP:                                          # 木吉他正面没有旋钮
                continue
            rel = f"item/guitar_{m}_{c}"
            es = [e for e in load(rel)["elements"] if e.get("name") in ("knob", "knob_part")]
            self.assertTrue(all("rotation" not in e for e in es), m)
            for k in (e for e in es if e["name"] == "knob"):
                cx, cy = ((k["from"][i] + k["to"][i]) / 2 for i in (0, 1))
                mine = [e for e in es if abs((e["from"][0] + e["to"][0]) / 2 - cx) < 0.01 and abs((e["from"][1] + e["to"][1]) / 2 - cy) < 0.01]
                r = max(e["to"][0] for e in mine) - cx
                self.assertAlmostEqual(r, max(e["to"][1] for e in mine) - cy, 3)
                self.assertFalse(any(e["to"][0] > cx + r * 0.85 and e["to"][1] > cy + r * 0.85 for e in mine), m)
            self.assertGreaterEqual(len({p[:3] for p in pixels(rel, "knob", "")}), 5, m)

    def front(self, rel, name, zmax=99):
        """名字为 name 的零件正面画到世界坐标：{(x, y) 以 1/16 单位计: 颜色}，只取不透明的像素。"""
        m, out = load(rel), {}
        for e in m["elements"]:
            f = e["faces"].get("south")
            if e.get("name") != name or not f or "rotation" in e or e["from"][1] < 22.5 or e["from"][2] > zmax:
                continue
            im = tex(m["textures"][f["texture"][1:]])
            u, v = f["uv"][0] * im.width / 16, f["uv"][1] * im.height / 16
            for a in range(round((e["to"][0] - e["from"][0]) * 16)):
                for b in range(round((e["to"][1] - e["from"][1]) * 16)):
                    q = im.getpixel((min(im.width - 1, int(u + a + 0.5)), min(im.height - 1, int(v + b + 0.5))))
                    if q[3]:
                        out[(round(e["from"][0] * 16) + a, round(e["to"][1] * 16) - 1 - b)] = q[:3]
        return out

    def test_sample_logos_are_clear(self):
        """字标不碰琴弦和弦树。"""
        for m, ink in (("telecastor", lambda c: sum(c) < 180), ("modern_t_eco", lambda c: min(c) > 150)):
            rel = f"item/guitar_{m}_{SAMPLES[m]}_strung"
            word = {p for p, c in self.front(rel, "head").items() if ink(c)}
            self.assertGreater(len(word), 50, m)
            self.assertFalse(word & set(self.front(rel, "strings", 9.2)), m)
            for e in load(rel)["elements"]:
                if e.get("name") == "string_tree":
                    self.assertFalse(any(e["from"][0] * 16 - 1 <= x <= e["to"][0] * 16 + 1 and e["from"][1] * 16 - 1 <= y <= e["to"][1] * 16 + 1 for x, y in word), m)

    def test_flowing_headstock(self):
        """流线琴头的高音侧：先鼓肚、再收腰、最后外撇到尖；弦枕后面露一条原木。"""
        px = self.front("item/guitar_modern_t_eco_matte_black_gold", "head")
        lo, hi = min(p[1] for p in px), max(p[1] for p in px)
        edge = [max(p[0] for p in px if p[1] == y) for y in range(lo, hi + 1)]
        n = len(edge)
        belly, waist, tip = max(edge[n // 4:n * 6 // 10]), min(edge[n // 2:n * 9 // 10]), max(edge[n * 9 // 10:])
        self.assertGreaterEqual(belly - waist, 6)
        self.assertGreaterEqual(tip - waist, 6)
        row = [c for (x, y), c in px.items() if y == lo + 4]
        self.assertTrue(all(c[0] > c[2] + 30 for c in row))                               # 原木
        self.assertTrue(all(max(c) < 60 for (x, y), c in px.items() if y == lo + 8))     # 黑色面板

    def test_materials_differ(self):
        """皮面、面网、金属、滚花各有各的光滑度：同一件里不会一片平。"""
        med = lambda v: sorted(v)[len(v) // 2]
        corner = med([p[0] for p in pixels("block/cabinet_brit_412", "corner", "_s")])
        frame = med([p[0] for p in pixels("block/cabinet_brit_412", "frame", "_s")])
        cloth = med([p[0] for p in pixels("block/cabinet_brit_412", "front", "_s") if p[2] == 34])      # 面网孔隙度 34
        self.assertLess(cloth, frame)
        self.assertLess(frame, corner)
        self.assertTrue(any(p[1] == 255 for p in pixels("item/pedal_echolane_dl", "switch_nut", "_s")))

    def test_black_rim_has_no_outline(self):
        """正面深色漆只有两种平涂的颜色（黑圈、暗红圈），没有描边用的细线颜色：棱线只看法线和几何。"""
        px = [c[:3] for c in tex(load("item/guitar_stratoblaster_sunburst3")["textures"]["body"]).getdata() if c[3] and sum(c[:3]) < 150]
        n = {c: px.count(c) for c in set(px)}
        self.assertLessEqual(len(n), 2, n)
        self.assertTrue(all(v > 1000 for v in n.values()), n)

    def test_tolex_is_near_black_with_relief(self):
        for rel in ("block/cabinet_brit_412", "block/amp_head_brit"):
            side = load(rel)["textures"]["side"]
            px = [c for c, s in zip(tex(side).getdata(), tex(side, "_s").getdata()) if c[3] and s[2] == 24]     # 皮面孔隙度 24
            lum = sorted(sum(c[:3]) / 3 for c in px)
            self.assertLess(lum[len(lum) // 2], 32, rel)
            self.assertLess(lum[int(len(lum) * 0.95)] - lum[int(len(lum) * 0.05)], 16, rel)
            self.assertGreater(len(set(n[:2] for n in tex(side, "_n").getdata())), 8, rel)

    def test_led_emission(self):
        em = lambda rel, n: [p[3] for p in pixels(rel, n, "_s")]
        for p in PEDALS:
            self.assertTrue(all(v == 255 for v in em(p, "led")), p)                    # 255 = 不发光
            self.assertTrue(any(200 <= v < 255 for v in em(p + "_on", "led")), p)
        for rel, n in (("block/amp_head_brit", "jewel"), ("block/wireless_receiver", "led"), ("block/wireless_receiver", "display")):
            self.assertTrue(any(200 <= v < 255 for v in em(rel, n)), rel)

    def test_cable_ends_meet_jacks(self):
        """Java 里线插的位置（jackPosition）在插孔零件上。"""
        def hit(rel, x, y, z, tol):
            return any(e["from"][0] <= x <= e["to"][0] and e["from"][1] <= y <= e["to"][1] and e["from"][2] - tol <= z <= e["to"][2] + tol
                       for e in load(rel)["elements"] if "jack" in (e.get("name") or ""))
        self.assertTrue(hit("block/amp_head_brit", 14.496, 1.5, 4.32, 0.4))
        self.assertTrue(hit("block/amp_head_brit", 8, 3, 12.8, 0.8))
        self.assertTrue(hit("block/cabinet_brit_412", 8, 8, 14.72, 0.4))
        self.assertTrue(hit("block/wireless_receiver", 8, 1.5, 5.12, 0.3))


class SetNeck(unittest.TestCase):
    """胶合琴颈一类：拱面 / 斜边、包边、调音桥 + 尾件、3+3 后倾琴头。"""

    @staticmethod
    def build(m):
        entry = next(x for x in gen_catalog.load_catalog() if x["id"] == m)
        return entry, luthier.Body(entry, luthier.SPECS[m])

    def test_carved_top_only_falls_towards_the_rim(self):
        """拱面从平台到外缘只往下走，外缘一圈等高（包边在同一层），没有比四邻都高或都低的单格。"""
        for m in ("lespole_std", "lespole_custom", "eclipse"):
            _, b = self.build(m)
            f = b.arches["front"][0]
            self.assertEqual({b.fd[c] for c in b.rim - b.pocket}, {f["drop"]}, m)
            for c, v in b.fd.items():
                if c in b.rim or c in b.pocket:
                    continue
                around = [b.fd.get((c[0] + a, c[1] + d), v) for a, d in ((1, 0), (-1, 0), (0, 1), (0, -1))]
                self.assertFalse(min(around) > v or max(around) < v, (m, c))
            for j in {c[1] for c in b.cells if c[1] * luthier.C * luthier.U < 330}:      # 每一行：先升后降
                row = [-b.fd[(i, j)] for i in range(b.rows[j][0], b.rows[j][1] + 1)]
                k = row.index(max(row))
                self.assertEqual(row, sorted(row[:k]) + sorted(row[k:], reverse=True), (m, j))

    def test_bevels_are_wide_on_both_faces(self):
        """双尖角那把：两面的琴角、下琴身都有斜边，中线上是平的。"""
        _, b = self.build("sj")
        for lev in (b.fd, b.bd):
            for side in (-1, 1):
                self.assertGreater(sum(v > 0 for (i, _), v in lev.items() if (luthier.cx0(i) - 8) * side > 0), 100)
            self.assertTrue(all(v == 0 for (i, j), v in lev.items() if abs(luthier.cx0(i) - 7.875) < 0.8 and 40 < luthier.cy0(j) * luthier.U < 380))

    def test_binding_is_an_even_band(self):
        """包边：正面最外两像素是奶油色 / 象牙色，整圈都有（琴颈槽口除外）。"""
        for m in ("lespole_std", "lespole_custom", "eclipse"):
            entry, b = self.build(m)
            color = next(c for c in entry["colors"] if c["id"] == SAMPLES[m])
            s = luthier.S.Surf(256, ppu=16)
            top = luthier.SPECS[m]["binding"]["top"]
            luthier.SN.bind_face(s, b, "front", top)
            for c in b.rim - b.pocket:
                self.assertIsNotNone(s.rgb[(b.py(luthier.cy0(c[1]) + 0.03) - 1) * 256 + b.px("front", luthier.cx0(c[0]) + 0.03) + 1] or s.rgb[b.py(luthier.cy0(c[1]) + 0.03) * 256 + b.px("front", luthier.cx0(c[0]) + 0.03)]
                                     or s.rgb[(b.py(luthier.cy0(c[1]) + 0.03) - 3) * 256 + b.px("front", luthier.cx0(c[0]) + 0.03) + 3], (m, c))
            used = {p[:3] for p in tex(load(f"item/guitar_{m}_{color['id']}")["textures"]["body"]).getdata() if p[3]}
            self.assertTrue(any(min(p) > 140 for p in used), m)

    def test_headstock_is_mirrored_and_tilted(self):
        """3+3 琴头：外形、弦柱、弦钮左右镜像；除了弦枕全部往后转 22.5°；轮廓没有一像素的来回。"""
        for m in SET_NECK:
            o = luthier.SPECS[m]["head"]
            cells = luthier.SN.head_cells(o)
            self.assertEqual(cells, {(-1 - u, v) for u, v in cells}, m)
            half, _ = luthier.SN.head_shape(o)
            turns = [b - a for a, b in zip(half, half[1:]) if b != a]
            self.assertLessEqual(sum(x * y < 0 for x, y in zip(turns, turns[1:])), 2, (m, half))
            es = [e for e in load(f"item/guitar_{m}_{SAMPLES[m]}")["elements"] if (e.get("name") or "").startswith(("head", "tuner", "truss", "volute"))]
            self.assertTrue(all(e["rotation"]["angle"] == -22.5 and e["rotation"]["axis"] == "x" for e in es), m)
            for n in ("tuner", "tuner_btn", "tuner_post", "tuner_housing"):
                box = {(round(e["from"][0], 3), round(e["to"][0], 3), e["from"][1], e["to"][1]) for e in es if e["name"] == n}
                self.assertEqual(box, {(round(16 - b, 3), round(16 - a, 3), c, d) for a, b, c, d in box}, (m, n))

    def test_head_graphics_clear_strings_and_posts(self):
        """字标和小镶嵌在弦、弦柱之间的空处：弦贴片上的不透明像素转回琴头平面后，和字不重叠。"""
        SN = luthier.SN
        for m in SET_NECK:
            o = luthier.SPECS[m]["head"]
            H = max(v for _, v in SN.head_cells(o)) + 1
            word = SN.WORDS[o["word"]["text"]]
            low = round(o["word"]["mm"] / SN.U * 16) - len(word) // 2 - 1
            self.assertGreater(low, max(y for _, y in o["posts"]) / SN.U * 16 + 3, m)       # 弦到最上面一对弦柱为止
            self.assertLess(low + len(word), H, m)
            if o.get("emblem"):
                rows = SN.EMBLEMS[o["emblem"]["shape"]]
                self.assertTrue(all(r == r[::-1] for r in rows), m)
                e = next(e for e in load(f"item/guitar_{m}_{SAMPLES[m]}_strung")["elements"] if e.get("name") == "strings" and "rotation" in e)
                f = e["faces"]["south"]
                im = tex(load(f"item/guitar_{m}_{SAMPLES[m]}_strung")["textures"][f["texture"][1:]])
                u, v = f["uv"][0] * im.width / 16, f["uv"][1] * im.height / 16
                w, h = round((e["to"][0] - e["from"][0]) * 16), round((e["to"][1] - e["from"][1]) * 16)
                far = max(y for _, y in o["posts"]) / SN.U * 16
                mid = o["emblem"]["mm"] / SN.U * 16
                for r_, row in enumerate(rows):
                    up = mid + len(rows) // 2 - r_
                    b = round(far - up)                              # 从最上面的弦柱往下数第几行
                    k = [abs(q - len(row) // 2) for q, ch in enumerate(row) if ch == "#"]
                    for a in range(w // 2 - max(k) - 1, w // 2 + max(k) + 1):
                        if 0 <= b < h:
                            self.assertEqual(im.getpixel((int(u + a), int(v + b)))[3], 0, (m, r_, a))

    def test_plating(self):
        """电镀：镍、铬的 F0 是 255，金是 231；罩子、琴桥、尾件、弦钮盒一致。黑色有源拾音器不是金属。"""
        def mode(m, name, ch):
            v = [p[ch] for p in pixels(f"item/guitar_{m}_{SAMPLES[m]}", name, "_s") if p[0]]
            return max(set(v), key=v.count)
        for m, hw in SET_NECK.items():
            for n in ("tom", "stopbar", "tuner_housing") + (("pickup",) if m != "eclipse" else ()):
                self.assertEqual(mode(m, n, 1), 231 if hw == "gold" else 255, (m, n))
            self.assertGreater(mode(m, None, 0), 220, m)                # 亮光漆
        self.assertLess(mode("eclipse", "pickup", 1), 20)

    def test_parts_sit_on_the_arch(self):
        """旋钮、垫圈、拾音器框都接触到琴身：底不高于脚下最低的一级，顶高出脚下最高的一级。"""
        for m in SET_NECK:
            _, b = self.build(m)
            for e in load(f"item/guitar_{m}_{SAMPLES[m]}")["elements"]:
                if e.get("name") in ("knob_part", "pickup_ring", "pickup_tab") and e["from"][2] < b.z1 - 0.01 + 0.02:
                    hi, lo = b.top(e["from"][0] + 0.1, e["from"][1] + 0.1, e["to"][0] - 0.1, e["to"][1] - 0.1)
                    if e["name"] != "knob_part":
                        self.assertLessEqual(e["from"][2], lo + 1e-3, (m, e["name"]))
                    self.assertGreater(e["to"][2], hi - 1e-3, (m, e["name"]))


class NewShapes(unittest.TestCase):
    """提琴式拱面一把、V 形和折线形平板各一把。"""
    build = staticmethod(SetNeck.build)

    @staticmethod
    def rel(m):
        return f"item/guitar_{m}_{SAMPLES[m]}"

    def test_scooped_cutaway(self):
        """高音侧缺角的面板往下挖：外缘比别处低，低音侧没有；往里只升不降，没有单格坑；枫木边每一级都有自己的一份侧面贴图。"""
        _, b = self.build("custom24")
        base = b.arches["front"][0]["drop"]
        low = {c for c in b.rim if b.fd[c] > base}
        self.assertGreater(len(low), 10)
        self.assertTrue(all(luthier.cx0(i) > 8 for i, _ in low))
        self.assertEqual(sorted(b.dips), sorted({b.fd[c] for c in low}))
        self.assertTrue(all(v >= base for v in (b.fd[c] for c in b.rim - b.pocket)))
        for c, v in b.fd.items():
            if c not in b.rim and c not in b.pocket:
                around = [b.fd.get((c[0] + a, c[1] + d), v) for a, d in ((1, 0), (-1, 0), (0, 1), (0, -1))]
                self.assertFalse(min(around) > v or max(around) < v, c)

    def test_maple_edge_between_top_and_back(self):
        """侧面从前往后：枫木边 → 红木；没有透明的缝。"""
        _, b = self.build("custom24")
        color = next(c for c in self.build("custom24")[0]["colors"] if c["id"] == "emerald")
        eu, _ = b.paint_edges(luthier.SN.finish(b, color, "front"))
        n = -(-round(b.T * 16 * 100) // 100)
        for v, k in [(b.arches["front"][0]["drop"], 0)] + sorted(b.dips.items()):
            a = round(v * 16) + 64 * k
            row = [eu.rgb[40 * eu.w + x] for x in range(a, 64 * k + n)]
            self.assertTrue(all(row), k)
            self.assertTrue(all(min(q) > 120 for q in row[:3]), row[:3])
            self.assertTrue(all(q[0] < 140 and q[2] < 70 for q in row[4:]), row[4:])

    def test_birds_are_ten_different_shapes(self):
        """十只小鸟都不一样，越往琴身越小，都放得进自己那一格品，连成一片。"""
        SN = luthier.SN
        frets = [3, 5, 7, 9, 12, 15, 17, 19, 21, 24]
        self.assertEqual(sorted(SN.BIRDS), frets)
        self.assertEqual(len({tuple(r) for r in SN.BIRDS.values()}), 10)
        size = [max(map(len, SN.BIRDS[n])) for n in frets]
        self.assertEqual(size, sorted(size, reverse=True))
        for n, rows in SN.BIRDS.items():
            px = {(q, r) for r, row in enumerate(rows) for q, ch in enumerate(row) if ch == "#"}
            seen, todo = set(), [min(px)]
            while todo:
                p = todo.pop()
                if p in seen:
                    continue
                seen.add(p)
                todo += [(p[0] + a, p[1] + d) for a in (-1, 0, 1) for d in (-1, 0, 1) if (p[0] + a, p[1] + d) in px]
            self.assertEqual(seen, px, n)

    def test_heads(self):
        """全部后倾 22.5°。V 形那把左右镜像；拱面那把除了顶边左右镜像、低音侧尖角更高；单排那把弦钮全在低音侧、沿一条直线等距。"""
        SN = luthier.SN
        for m in NEW_SHAPES:
            es = [e for e in load(self.rel(m))["elements"] if (e.get("name") or "").startswith(("head", "tuner", "truss"))]
            self.assertTrue(all(e["rotation"]["angle"] == -22.5 and e["rotation"]["axis"] == "x" for e in es), m)
        vee, dc, stick = (SN.head_cells(luthier.SPECS[m]["head"]) for m in ("flyingvee", "custom24", "exploder"))
        self.assertEqual(vee, {(-1 - u, v) for u, v in vee})
        low = 62                                                      # 顶边从这一行往上开始不对称
        self.assertEqual({c for c in dc if c[1] < low}, {(-1 - u, v) for u, v in dc if v < low})
        left, right = max(v for u, v in dc if u < 0), max(v for u, v in dc if u >= 0)
        self.assertTrue(1 <= left - right <= 5, (left, right))
        self.assertLess(max(v for u, v in dc if u == 0), right - 3)  # 中间凹下去
        posts = luthier.SPECS["exploder"]["head"]["posts"]
        self.assertEqual(len({(b[0] - a[0], b[1] - a[1]) for a, b in zip(posts, posts[1:])}), 1)
        self.assertTrue(all((x, y) in stick for x, y in posts))
        rows = sorted({v for _, v in stick})
        treble = [max(u for u, v in stick if v == r) for r in rows]
        k = treble.index(max(treble))
        self.assertEqual(treble[:k], sorted(treble[:k]))             # 高音侧从弦枕一路甩出去，不回头
        steps = [b - a for a, b in zip(treble[:k], treble[1:k])]
        self.assertGreater(sum(steps[-20:]), sum(steps[:20]))         # 内凹：越靠近尖端越平

    def test_inline_strings_stay_on_the_head(self):
        """单排琴头：每一像素的弦都压在琴头面上，也不碰尖端的小图案。"""
        m = "exploder"
        o = luthier.SPECS[m]["head"]
        cells = luthier.SN.head_cells(o)
        d = load(self.rel(m) + "_strung")
        e = next(e for e in d["elements"] if e.get("name") == "strings" and "rotation" in e)
        f = e["faces"]["south"]
        im = tex(d["textures"][f["texture"][1:]])
        u, v = f["uv"][0] * im.width / 16, f["uv"][1] * im.height / 16
        w, h = round((e["to"][0] - e["from"][0]) * 16), round((e["to"][1] - e["from"][1]) * 16)
        top = max(y for _, y in o["posts"])
        rows = luthier.SN.EMBLEMS[o["emblem"]["shape"]]
        ax, ay = o["emblem"]["at"]
        mark = {(ax + q - len(r) // 2, ay + len(rows) // 2 - i) for i, r in enumerate(rows) for q, ch in enumerate(r) if ch == "#"}
        self.assertTrue(mark <= cells)
        for a in range(w):
            for b in range(h):
                if im.getpixel((int(u + a), int(v + b)))[3]:
                    at = (a - w // 2, top - b)
                    if at[1] >= 0:
                        self.assertIn(at, cells)
                    self.assertNotIn(at, mark)

    def test_guard_carries_the_hardware(self):
        """装在护板上的零件底面不低于护板面；护板外沿有一圈深色夹层。"""
        for m in ("flyingvee", "exploder"):
            es = load(self.rel(m))["elements"]
            top = max(e["to"][2] for e in es if e.get("name") == "guard")
            edge = [e for e in es if e.get("name") == "guard_edge"]
            self.assertTrue(edge, m)
            self.assertTrue(all(e["to"][2] >= top for e in es if e.get("name") in ("knob", "switch", "pickup")), m)
            px = [p[:3] for p in tex(load(self.rel(m))["textures"]["guard"]).getdata() if p[3]]
            self.assertTrue(any(max(p) < 80 for p in px) and max(set(px), key=px.count)[0] > 215, m)

    def test_knob_layouts(self):
        """V 形那把三只旋钮排成三角；折线形那把三只在一条斜线上。"""
        def at(m):
            return [((e["from"][0] + e["to"][0]) / 2 - 8, (e["from"][1] + e["to"][1]) / 2) for e in load(self.rel(m))["elements"] if e.get("name") == "knob"]
        cross = lambda a, b, c: abs((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])) / 2
        self.assertGreater(cross(*at("flyingvee")), 0.5)
        self.assertLess(cross(*at("exploder")), 0.12)

    def test_plating_and_lacquer(self):
        def mode(m, name, ch):
            v = [p[ch] for p in pixels(self.rel(m), name, "_s") if p[0]]
            return max(set(v), key=v.count)
        for m in NEW_SHAPES:
            for n in ("tuner_housing", "trem" if m == "custom24" else "tom"):
                self.assertEqual(mode(m, n, 1), 255, (m, n))
            self.assertGreater(mode(m, None, 0), 220, m)                # 亮光漆
            fb = [p[0] for p in pixels(self.rel(m), "fretboard", "_s") if p[0]]
            self.assertGreater(sum(v < 130 for v in fb), len(fb) * 0.4, m)      # 指板不上漆；其余是包边和品记
            self.assertLess(mode(m, "pickup", 1), 20, m)                # 敞开的黑线圈
        self.assertGreater(mode("exploder", "head", 0), 220)

    def test_natural_grain_runs_along_the_body(self):
        """原木色：竖着相邻的像素大多同色，横着相邻的换色多得多；中间有一道合缝。"""
        im = tex(load(self.rel("exploder"))["textures"]["body"])
        same = lambda dx, dy: sum(im.getpixel((x, y))[:3] == im.getpixel((x + dx, y + dy))[:3] for x in range(60, 150) for y in range(170, 230))
        self.assertGreater(same(0, 1), same(1, 0) * 1.2)
        _, b = self.build("exploder")
        for face, key, at in (("front", "body", 8.03), ("back", "body_back", 7.97)):      # 正反两面都在正中
            im, x = tex(load(self.rel("exploder"))["textures"][key]), b.px(face, at)
            seam = {im.getpixel((x, y))[:3] for y in range(195, 225)}
            self.assertEqual(len(seam), 1, face)
            self.assertLess(sum(max(seam)), min(sum(im.getpixel((x + d, y))[:3]) for d in (*range(-9, 0), *range(1, 10)) for y in range(195, 225)), face)

    def test_flame_is_figured_not_smooth(self):
        """虎纹：颜色只有几档，沿琴长明暗交替。"""
        im = tex(load(self.rel("custom24"))["textures"]["body2"])
        col = [im.getpixel((60, y)) for y in range(20, 190)]
        col = [sum(c[:3]) for c in col if c[3]]
        self.assertGreater(sum(a != b for a, b in zip(col, col[1:])), 25)
        self.assertLess(len(set(col)), 24)


class HollowBodies(unittest.TestCase):
    """空心电吉他三把、木吉他三把。"""
    build = staticmethod(SetNeck.build)
    rel = staticmethod(NewShapes.rel)

    def front(self, m, x, y):
        """琴身正面 (x, y)（毫米）处的颜色。"""
        _, b = self.build(m)
        X, Y = 8 + x / luthier.U, y / luthier.U
        for e in load(self.rel(m))["elements"]:
            f = e["faces"].get("south")
            if e.get("name") is None and f and e["from"][0] <= X < e["to"][0] and e["from"][1] <= Y < e["to"][1] and e["to"][2] >= max(b.z1 - 0.8, 0):
                im = tex(load(self.rel(m))["textures"][f["texture"][1:]])
                u, v = f["uv"][0] * im.width / 16 + (X - e["from"][0]) * 16, f["uv"][1] * im.height / 16 + (e["to"][1] - Y) * 16
                return im.getpixel((int(u), int(v)))
        return None

    def test_no_see_through_slivers(self):
        """琴身每个面用到的贴图像素（含厚度不是整数像素时最后那一丝）都不透明。"""
        for m in SAMPLES:
            d = load(self.rel(m))
            for e in d["elements"]:
                if e.get("name") is not None:
                    continue
                for side, f in e["faces"].items():
                    im = tex(d["textures"][f["texture"][1:]])
                    u = [v * (im.height if i % 2 else im.width) / 16 for i, v in enumerate(f["uv"])]
                    lo = [int(min(u[i], u[i + 2]) + 0.02) for i in (0, 1)]
                    hi = [max(lo[i] + 1, math.ceil(max(u[i], u[i + 2]) - 0.02)) for i in (0, 1)]
                    self.assertGreater(im.crop((*lo, *hi)).getchannel("A").getextrema()[0], 0, (m, side, e["from"], e["to"]))

    def test_sound_holes_are_real(self):
        """音孔真的挖下去：孔里的底面比面板低一大截，花饰是圆的、贴着面板。"""
        for m in FLATTOP:
            _, b = self.build(m)
            es = load(self.rel(m))["elements"]
            floor = min(e["to"][2] for e in es if e.get("name") is None and "south" in e["faces"])
            self.assertGreater(b.z1 - floor, b.T * 0.8, m)
            r = next(e for e in es if e.get("name") == "rosette")
            self.assertAlmostEqual(r["to"][0] - r["from"][0], r["to"][1] - r["from"][1], 5)
            self.assertLess(r["to"][2] - b.z1, 0.02)
            o = luthier.SPECS[m]["soundhole"]
            self.assertAlmostEqual((r["from"][1] + r["to"][1]) / 2 * luthier.U, o["at"][1], delta=3)
            self.assertIsNone(self.front(m, 0, o["at"][1]), m)       # 圆心处面板是空的

    def test_f_holes_are_mirrored_and_dark(self):
        """f 孔左右各一只、里面是黑的；Rick 只有低音侧一只猫眼孔。"""
        for m, pts, both in (("es353", (-107, 225), True), ("whitefalkon", (-100, 226), True), ("rick33", (-105, 215), False)):
            self.assertLess(max(self.front(m, *pts)[:3]), 60, m)
            other = self.front(m, -pts[0], pts[1])
            self.assertEqual(max(other[:3]) < 60, both, (m, other))
        for m in ("es353", "whitefalkon"):
            (a, box), (b, box2) = luthier.SPECS[m]["fholes"]
            self.assertEqual((box[0], box[2]), (-box2[2], -box2[0]), m)
            self.assertTrue(all(a(x, y) == b(-x, y) for x in range(-160, -50, 4) for y in range(140, 316, 4)), m)

    def test_flat_top_bridge(self):
        """六根弦钉排成一行、左右对称，都压在琴桥上；弦枕（鞍）在弦钉前面。"""
        for m in FLATTOP:
            es = load(self.rel(m))["elements"]
            pins = sorted((e for e in es if e.get("name") == "bridge_pin"), key=lambda e: e["from"][0])
            xs = [(e["from"][0] + e["to"][0]) / 2 for e in pins]
            cx = sum(xs) / 6
            self.assertTrue(all(abs(a + b - 2 * cx) < 0.13 for a, b in zip(xs, xs[::-1])), (m, xs))
            wood = [e for e in es if e.get("name") in ("bridge", "bridge_side")]
            for e in pins:
                x, y = (e["from"][0] + e["to"][0]) / 2, (e["from"][1] + e["to"][1]) / 2
                self.assertTrue(any(w["from"][0] <= x <= w["to"][0] and w["from"][1] <= y <= w["to"][1] for w in wood), (m, x, y))
            self.assertLess(max(e["to"][1] for e in pins), min(e["from"][1] for e in es if e.get("name") == "saddle") + 0.02, m)

    def test_guards_stay_inside_the_body(self):
        """护板不伸出琴身，也不碰外缘的包边。"""
        for m in (*HOLLOW, *FLATTOP):
            _, b = self.build(m)
            inside = b.cells - (b.rim if luthier.SPECS[m]["binding"] else set())
            for x, y in luthier.SPECS[m]["guard_part"]["mm"]:
                c = (int((8 + x / luthier.U - luthier.X.GX) // luthier.C), int(y / luthier.U // luthier.C))
                near = {(c[0] + a, c[1] + d) for a in (-1, 0) for d in (-1, 0)} | {c}
                self.assertTrue(near & inside, (m, x, y))

    def test_rick_head_waves_and_carries_a_long_cover(self):
        """波浪琴头：高音侧更高；白色长盖板从弦枕附近一直到顶，弦柱两侧错开。"""
        o = luthier.SPECS["rick33"]["head"]
        cells = luthier.SN.head_cells(o)
        left, right = max(v for u, v in cells if u < 0), max(v for u, v in cells if u >= 0)
        self.assertGreater(right - max(v for u, v in cells if u == min(a for a, _ in cells) + 2), 6)
        self.assertGreater(right, left)
        cover = next(e for e in load(self.rel("rick33"))["elements"] if e.get("name") == "truss_cover")
        self.assertGreater(cover["to"][1] - cover["from"][1], (right / 16) * 0.75)
        self.assertNotEqual(o["posts"], o["posts_treble"])

    def test_plating(self):
        def mode(m, name, ch):
            v = [p[ch] for p in pixels(self.rel(m), name, "_s") if p[0]]
            return max(set(v), key=v.count)
        for m, hw in {**HOLLOW, **FLATTOP}.items():
            self.assertEqual(mode(m, "tuner_housing", 1), 231 if hw == "gold" else 255, m)
            self.assertGreater(mode(m, None, 0), 190, m)              # 亮光漆

    def test_acoustics_have_wood_backs(self):
        """木吉他背面是另一种木头：比面板深，正中有一条镶线。"""
        for m in FLATTOP:
            _, b = self.build(m)
            d = load(self.rel(m))
            im = tex(d["textures"]["body_back"])
            tone = lambda im: sorted(sum(p[:3]) for p in im.getdata() if p[3])
            back, top = tone(im), tone(tex(d["textures"]["body"]))
            if m != "gj200":                                          # 那把背侧是枫木，面板四周又是深色日落
                self.assertLess(back[len(back) // 2], top[len(top) // 2] - 100, m)
            self.assertIsNotNone(luthier.SPECS[m]["back_strip"], m)


class PixelHead(unittest.TestCase):
    def test_stage_t_headstock_keeps_its_steps(self):
        """像素琴头：左边 6 段、右边凸—凹—凸 6 段，每级 5–6 像素，不许再被抹平成三级。"""
        rows = {}
        for e in load("item/guitar_stage_t_orange")["elements"]:
            if e.get("name") == "head":
                for k in range(round(e["from"][1] * 16), round(e["to"][1] * 16)):
                    a, b = rows.get(k, (99, -99))
                    rows[k] = (min(a, e["from"][0]), max(b, e["to"][0]))
        for side in (0, 1):
            xs = [rows[k][side] for k in sorted(rows)]
            jumps = [abs(b - a) for a, b in zip(xs, xs[1:]) if a != b]
            self.assertEqual(len(jumps), 5, xs)
            self.assertTrue(all(0.3 < j < 0.38 for j in jumps), jumps)


if __name__ == "__main__":
    unittest.main()
