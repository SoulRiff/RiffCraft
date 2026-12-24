import os
import sys
import unittest

from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from models import pbr  # noqa: E402


def solid(w=8, h=8, rgba=(200, 100, 50, 255)):
    return Image.new("RGBA", (w, h), rgba)


class PbrModuleTest(unittest.TestCase):
    def test_flat_is_up(self):
        img = solid()
        cv = pbr.PbrCanvas(img.size)
        cv.fill("gloss", 128)
        n, _ = pbr.maps(img, cv)
        r, g, b, a = n.getpixel((4, 4))
        self.assertTrue(127 <= r <= 129 and 127 <= g <= 129, (r, g))
        self.assertEqual(b, 255)
        self.assertEqual(a, 255)        # LabPBR：255 = 表面不下陷（POM）

    def test_height_is_always_the_surface(self):
        """视差（POM）按 alpha 往里凹：高低差和透明像素都不能写进去，否则琴弦、唱片标签会被拉成墙。"""
        img = solid(8, 8)
        img.putpixel((2, 2), (0, 0, 0, 0))
        cv = pbr.PbrCanvas(img.size)
        for y in range(8):
            for x in range(8):
                cv.set(x, y, "gloss", 64 if x < 4 else 192)
        n, _ = pbr.maps(img, cv)
        self.assertEqual(n.getchannel("A").getextrema(), (255, 255))

    def test_step_makes_bevel(self):
        img = solid(8, 8)
        cv = pbr.PbrCanvas(img.size)
        for y in range(8):
            for x in range(8):
                cv.set(x, y, "gloss", 64 if x < 4 else 192)
        n, _ = pbr.maps(img, cv)
        self.assertGreaterEqual(abs(n.getpixel((4, 4))[0] - 128), 20)
        self.assertTrue(127 <= n.getpixel((0, 4))[0] <= 129)
        self.assertTrue(127 <= n.getpixel((7, 4))[0] <= 129)

    def test_material_values(self):
        img = solid(2, 1)
        cv = pbr.PbrCanvas(img.size)
        cv.set(0, 0, "chrome")
        cv.set(1, 0, "gold")
        _, s = pbr.maps(img, cv)
        self.assertEqual(s.getpixel((0, 0)), (235, 255, 0, 255))
        self.assertEqual(s.getpixel((1, 0))[1], 231)

    def test_transparent_passthrough(self):
        img = solid(2, 2, (0, 0, 0, 0))
        cv = pbr.PbrCanvas(img.size)
        cv.fill("gloss")
        n, s = pbr.maps(img, cv)
        self.assertEqual(s.getpixel((0, 0))[3], 0)
        self.assertEqual(n.getpixel((0, 0))[3], 255)     # 高度：透明处也是表面

    def test_sizes_and_modes(self):
        img = solid(5, 3)
        n, s = pbr.flat_maps(img, "plastic")
        self.assertEqual((n.size, s.size), ((5, 3), (5, 3)))
        self.assertEqual((n.mode, s.mode), ("RGBA", "RGBA"))

    def test_no_noise(self):
        img = solid(16, 16)
        cv = pbr.PbrCanvas(img.size)
        cv.fill("wood", 128)
        n, _ = pbr.maps(img, cv)
        self.assertEqual(len({n.getpixel((x, y)) for x in range(16) for y in range(16)}), 1)


HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft", "textures")
GEN = os.path.join(ASSETS, "item", "guitar", "gen")


def _originals(root, skip=("gui",)):
    out = []
    for d, _, files in os.walk(root):
        if any(os.sep + k + os.sep in d + os.sep for k in skip):
            continue
        out += [os.path.join(d, f) for f in files if f.endswith(".png") and not f.endswith(("_n.png", "_s.png"))]
    return out


class GeneratedPbrTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        sys.path.insert(0, HERE)
        import gen_guitars
        import gen_pbr_assets
        gen_guitars.generate()
        cls.before = cls._maps()
        gen_pbr_assets.main()
        cls.after = cls._maps()

    @staticmethod
    def _maps():
        """吉他 / 设备生成目录以外的所有 _n/_s：路径 → 内容。"""
        out = {}
        for d, _, files in os.walk(ASSETS):
            if os.sep + "gen" not in d:
                for f in files:
                    if f.endswith(("_n.png", "_s.png")):
                        with open(os.path.join(d, f), "rb") as fh:
                            out[os.path.relpath(os.path.join(d, f), ASSETS)] = fh.read()
        return out

    def test_generic_pass_changes_nothing(self):
        """通用脚本只补没人管的贴图：重跑一遍，任何光影图都不该变（精修过的不能被盖平），也不该多出文件。"""
        self.assertEqual(sorted(self.before), sorted(self.after))
        self.assertEqual([k for k in self.before if self.before[k] != self.after[k]], [])

    def test_every_generated_texture_has_pbr(self):
        for p in _originals(GEN):
            for suf in ("_n.png", "_s.png"):
                q = p[:-4] + suf
                self.assertTrue(os.path.exists(q), q)
                self.assertEqual(Image.open(q).size, Image.open(p).size)

    def test_no_orphan_pbr_files(self):
        for d, _, files in os.walk(ASSETS):
            for f in files:
                if f.endswith(("_n.png", "_s.png")):
                    self.assertTrue(os.path.exists(os.path.join(d, f[:-6] + ".png")), f)

    def _tex(self, mid, cid, key):
        from models import guitar as G
        import gen_catalog
        m = {x["id"]: x for x in gen_catalog.load_catalog()}[mid]
        c = [x for x in m["colors"] if x["id"] == cid][0] if cid else m["colors"][0]
        model, tex = G.build(m, c)
        img = tex[key]
        return img, pbr.maps(img, img.info["pbr"])

    def test_guitar_materials(self):
        img, (n, s) = self._tex("stratoblaster", None, "body")
        rs = {s.getpixel((x, y))[0] for x in range(img.width) for y in range(img.height) if img.getpixel((x, y))[3]}
        self.assertIn(215, rs)      # 亮光漆
        self.assertIn(170, rs)      # 塑料护板
        img, (n, s) = self._tex("modern_t_eco", None, "body")
        rs = {s.getpixel((x, y))[0] for x in range(img.width) for y in range(img.height) if img.getpixel((x, y))[3]}
        self.assertIn(120, rs)      # 哑光
        self.assertNotIn(215, rs)
        img, (n, s) = self._tex("modern_t_eco", None, "metal")
        self.assertEqual(s.getpixel((5, 5))[1], 231)   # 金色五金

    def test_bevel_on_guard_edge(self):
        img, (n, s) = self._tex("stratoblaster", None, "body")
        tilted = [n.getpixel((x, y)) for x in range(img.width) for y in range(img.height)
                  if img.getpixel((x, y))[3] and s.getpixel((x, y))[0] == 170
                  and (abs(n.getpixel((x, y))[0] - 128) >= 10 or abs(n.getpixel((x, y))[1] - 128) >= 10)]
        self.assertTrue(tilted)

    def test_asset_textures_have_pbr(self):
        for p in _originals(ASSETS, ("gui", "misc", "icon")):        # 界面图、缩略图和投影圈（加法混合的特效）不参与光影
            self.assertTrue(os.path.exists(p[:-4] + "_n.png") and os.path.exists(p[:-4] + "_s.png"), p)


if __name__ == "__main__":
    unittest.main()
