import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import gen_catalog  # noqa: E402
from models import guitar as G  # noqa: E402

FIRST = {"s_type", "t_type", "lp"}


def entries(bodies=None):
    for m in gen_catalog.load_catalog():
        if bodies is None or m["body"] in bodies:
            for c in m["colors"]:
                yield m, c


class ModelTest(unittest.TestCase):
    def test_first_shapes_valid(self):
        for m, c in entries(FIRST):
            model, textures = G.build(m, c)
            self.assertEqual([], G.validate(model), f"{m['id']}/{c['id']}")
            self.assertLessEqual(len(model["elements"]), G.MAX_ELEMENTS, m["id"])
            for key, img in textures.items():
                self.assertEqual(img.size[0], img.size[1], key)

    def test_colours_share_geometry(self):
        by_model = {}
        for m, c in entries(FIRST):
            model, _ = G.build(m, c)
            geom = [(e["from"], e["to"]) for e in model["elements"]]
            by_model.setdefault(m["id"], []).append(geom)
        for mid, geoms in by_model.items():
            for g in geoms[1:]:
                self.assertEqual(geoms[0], g, mid)

    def test_half_pixel_density(self):
        """美术方向：半像素 2:1 的外形与配色分块（每格 1 个可见像素），格内再细分 4×4 画淡淡的质感（用户选定方案 A）：
        贴图 128×128；琴身方块的边落在 0.5 格子上。
        例外（用户 2026-11-27 要求）：琴头每单位 4 像素——0.25 格、贴图 256×256。"""
        for m, c in entries():
            model, textures = G.build(m, c)
            for key, img in textures.items():
                self.assertEqual((256, 256) if key == "head" else (128, 128), img.size, f"{m['id']}/{key}")
            for e in model["elements"]:
                tex_ = e["faces"]["south"]["texture"]
                if tex_ in ("#body", "#head"):
                    k = 4 if tex_ == "#head" else 2          # 琴头 0.25 格、琴身 0.5 格
                    for v in (e["from"][0], e["to"][0]):
                        self.assertAlmostEqual(0.0, ((v - 0.25) * k) % 1, 6, f"{m['id']} x={v}")
                    for v in (e["from"][1], e["to"][1]):
                        self.assertAlmostEqual(0.0, (v * k) % 1, 6, f"{m['id']} y={v}")

    def test_detail_is_faint(self):
        """格内细节必须淡：同一格 4×4 内的明暗差不超过格子平均亮度的 20%（玳瑁斑块除外），否则又成了像素画。"""
        cat = {m["id"]: m for m in gen_catalog.load_catalog()}
        for mid in ("stratoblaster", "lespole_std", "telecastor", "md28"):
            m = cat[mid]
            model, textures = G.build(m, m["colors"][0])
            for key in ("body", "fretboard", "neck", "metal"):
                img = textures[key]
                px = img.load()
                W = img.width                  # 琴头贴图 256（更细的格子），其余 128
                for cy in range(0, W, 4):
                    for cx in range(0, W, 4):
                        lums = [sum(px[cx + i, cy + j][:3]) for i in range(4) for j in range(4) if px[cx + i, cy + j][3]]
                        if img.info["pbr"].mat[cy * W + cx] == "tortoise":
                            continue
                        mats = {img.info["pbr"].mat[(cy + j) * W + cx + i] for i in range(4) for j in range(4)}
                        if key == "fretboard" and mats & {"chrome", "plastic"}:
                            continue                  # 品丝、品记：刻意画在细节层上的部件（和琴头品牌字一样），不是质感细节
                        if len(lums) == 16 and sum(lums) > 0:
                            mean = sum(lums) / 16
                            self.assertLessEqual(max(lums) - min(lums), max(24, 0.2 * mean), f"{mid}/{key} cell {cx // 4},{cy // 4}")

    def _heads(self):
        for m, c in entries():
            model, tex = G.build(m, c)
            yield m, tex["head"]

    def test_brand_present_and_inside_head(self):
        """琴头印品牌名（细节层可读小字）：字都在琴头格子里，不压在弦柱上，至少 6 个像素。"""
        for m, head in self._heads():
            lay = head.info["layout"]
            self.assertGreaterEqual(len(lay["brand_px"]), 6, m["id"])
            self.assertEqual(lay["text"].lower(), m["brand"]["en_us"].lower(), m["id"])   # 品牌名完整，不截短
            inside = lay["inside"]
            for p in lay["brand_px"]:
                self.assertTrue(inside(*p), (m["id"], p))
                self.assertNotIn(p, lay["post_px"], m["id"])

    def test_brand_contrast_all_colours(self):
        """品牌字和琴头面的亮度差 ≥ 80（所有型号、所有配色）。"""
        lum = lambda c: 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]
        for m in gen_catalog.load_catalog():
            for c in m["colors"]:
                model, tex = G.build(m, c)
                lay = tex["head"].info["layout"]
                self.assertGreaterEqual(abs(lum(lay["ink"]) - lum(lay["face"])), 80, (m["id"], c["id"], lay["ink"], lay["face"]))

    def test_six_tuners(self):
        """琴头上的调音旋钮：每把吉他 6 个（单排 6 个，3+3 两边各 3 个）。"""
        for m, c in entries():
            model, tex = G.build(m, c)
            n = sum(1 for e in model["elements"] if e.get("name") == "tuner")
            self.assertEqual(n, 6, m["id"])

    def _build(self, mid, cid=None):
        m = {x["id"]: x for x in gen_catalog.load_catalog()}[mid]
        c = [x for x in m["colors"] if x["id"] == cid][0] if cid else m["colors"][0]
        return m, c, G.build(m, c)

    def test_stage_t_back_coloured(self):
        """魔捷尼尔背面和正面一样分层上色（外圈主题色），不是一整片面板色。"""
        m, c, (model, tex) = self._build("stage_t", "orange")
        cols = {tuple(p[:3]) for p in tex["body_back"].convert("RGBA").getdata() if p[3]}
        rim = tuple(c["rgb"])
        self.assertTrue(any(sum(abs(a - b) for a, b in zip(col, rim)) < 40 for col in cols))

    def test_eco_side_half_wood(self):
        """Gilmoore Modern-T Eco：侧面靠正面的一半原木色，靠背面的一半哑光黑。"""
        m, c, (model, tex) = self._build("modern_t_eco")
        side = tex["edge_u"].convert("RGB")
        T = 2.0
        front = side.getpixel((2, 20))                       # 第 0 列（正面一侧）
        back = side.getpixel((int(T * 8) - 3, 20))           # 靠背面一侧
        self.assertGreater(sum(front), 400, front)
        self.assertLess(sum(back), 150, back)

    def test_back_plate_behind_bridge(self):
        """Strat 摇把盖板、Tele 穿弦孔都在琴桥正后方（背面贴图上覆盖琴桥所在的高度）。"""
        from models import outlines as O
        for mid in ("stratoblaster", "telecastor"):
            m, c, (model, tex) = self._build(mid)
            lay = tex["body_back"].info.get("plates_y_mm")
            self.assertTrue(lay, mid)
            by = O.BODY_META[m["body"]]["bridge_y_mm"]
            self.assertTrue(any(y0 - 30 <= by <= y1 + 30 for y0, y1 in lay), (mid, lay, by))

    def test_inlay_traced_shape(self):
        """皇冠/分菱按照片描的轮廓栅格化：栅格面积与多边形面积相差 < 20%。"""
        cat = {m["id"]: m for m in gen_catalog.load_catalog()}
        for mid, name in (("sj", "crown"), ("lespole_custom", "split_diamond")):
            m = cat[mid]
            model, tex = G.build(m, m["colors"][0])
            lay = tex["head"].info["layout"]
            got = len(lay["inlay_px"])
            want = lay["inlay_area"]
            self.assertGreater(want, 0, mid)
            self.assertLess(abs(got - want) / want, 0.2, (mid, got, want))

    def test_parse_from_specs(self):
        cat = {m["id"]: m for m in gen_catalog.load_catalog()}
        self.assertEqual("SSS", G.pickup_layout(cat["stratoblaster"]))
        self.assertEqual("HH", G.pickup_layout(cat["lespole_std"]))
        self.assertEqual("HS", G.pickup_layout(cat["modern_t_eco"]))    # 从琴桥到琴颈：琴桥双线圈 + 琴颈单线圈
        self.assertEqual("maple", G.fretboard_wood(cat["telecastor"]))
        self.assertEqual("ebony", G.fretboard_wood(cat["lespole_custom"]))
        self.assertEqual("gold", G.hardware(cat["modern_t_eco"]))
        self.assertEqual("trapezoid", G.inlays(cat["lespole_std"]))


if __name__ == "__main__":
    unittest.main()
