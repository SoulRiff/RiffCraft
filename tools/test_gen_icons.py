import json
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_icons  # noqa: E402
from test_gen_data import LEGACY  # noqa: E402
from PIL import Image  # noqa: E402


class GenIconsTest(unittest.TestCase):
    """画到临时目录里检查，不改动仓库里的图标。"""

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        gen_icons.main([gen_icons.RES, cls.tmp.name])
        cls.tex = os.path.join(cls.tmp.name, gen_icons.NS, "textures", "item", "icon")
        cls.models = os.path.join(cls.tmp.name, gen_icons.NS, "models", "icon")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def images(self, prefix):
        out = {}
        for f in sorted(os.listdir(self.tex)):
            if f.startswith(prefix):
                with Image.open(os.path.join(self.tex, f)) as im:
                    out[f] = im.convert("RGBA")
        return out

    def test_repo_icons_are_up_to_date(self):
        for d, sub in ((self.tex, ("textures", "item", "icon")), (self.models, ("models", "icon"))):
            repo = os.path.join(gen_icons.RES, gen_icons.NS, *sub)
            self.assertEqual(sorted(os.listdir(d)), sorted(os.listdir(repo)))
            for f in os.listdir(d):
                if f.endswith(".png"):
                    with Image.open(os.path.join(d, f)) as a, Image.open(os.path.join(repo, f)) as b:
                        self.assertEqual(a.tobytes(), b.tobytes(), f + "：模型改了，重跑 tools/gen_icons.py")
                else:
                    with open(os.path.join(d, f)) as a, open(os.path.join(repo, f)) as b:
                        self.assertEqual(json.load(a), json.load(b), f)

    def test_guitars_fill_the_slot_and_differ(self):
        seen = {}
        icons = {n: im for n, im in self.images("guitar_").items() if n[:-4] not in ("guitar_stand", "guitar_strings", "guitar_display_case", "guitar_wall_hanger")}
        self.assertEqual(77 * 2, len(icons))
        for name, im in icons.items():
            self.assertEqual((32, 32), im.size)
            box = im.getbbox()
            self.assertGreaterEqual(max(box[2] - box[0], box[3] - box[1]), 28, name)
            self.assertNotIn(im.tobytes(), seen, name)
            seen[im.tobytes()] = name

    def test_strung_and_unstrung_guitars(self):
        """每把琴两张：换状态时琴不能挪位；上弦的不多出像素，没上弦的多一截完整的断弦。"""
        icons = self.images("guitar_")
        for name, im in icons.items():
            if not name.endswith("_strung.png"):
                continue
            bare = icons[name.replace("_strung", "")]
            a, b = im.load(), bare.load()
            cells = [(x, y) for x in range(32) for y in range(32)]
            self.assertFalse([q for q in cells if a[q][3] and not b[q][3]], name + "：琴挪位了")
            loose = [q for q in cells if b[q][3] and not a[q][3]]
            silver = sum(sum(b[q][:3]) > 650 for q in loose)   # 根部那一格可能正好压在琴头上
            self.assertIn(silver, (len(gen_icons.LOOSE) - 1, len(gen_icons.LOOSE)), name + "：断弦被裁掉了")
            self.assertGreaterEqual(sum(a[q] != b[q] for q in cells) - len(loose), 24, name + "：看不出弦")
            changed = [q for q in cells if a[q][3] and a[q] != b[q]]
            self.assertTrue(all(24 <= x + y <= 38 for x, y in changed), (name, "弦只在琴颈那条斜线上", [q for q in changed if not 24 <= sum(q) <= 38]))

    def test_pedal_on_icon_shows_the_led(self):
        icons = self.images("pedal_")
        for name, im in icons.items():
            if not name.endswith("_on.png"):
                self.assertNotEqual(im.tobytes(), icons[name[:-4] + "_on.png"].tobytes(), name)

    def test_every_item_has_a_flat_icon_inside_the_slot(self):
        """每个物品都有图标；图标四周的描边要完整，不能被画布裁掉一截。"""
        with open(os.path.join(gen_icons.RES, gen_icons.NS, "lang", "en_us.json"), encoding="utf-8") as f:
            items = {k.split(".")[2] for k in json.load(f) if k.count(".") == 2 and k.startswith(("item.riffcraft.", "block.riffcraft."))}
        icons = self.images("")
        self.assertEqual(set(), {n for n in items - LEGACY if n + ".png" not in icons})
        for name, im in icons.items():
            self.assertEqual((32, 32), im.size, name)
            self.assertEqual({0, 255}, set(im.getchannel("A").getdata()), name)
            if name[:-4] + "_strung.png" in icons:
                continue                                     # 断弦可以碰到边（上面单独查它画全了）；琴身和上弦的那张一样
            rim = [im.getpixel(q) for i in range(32) for q in ((i, 0), (i, 31), (0, i), (31, i))]
            self.assertTrue(all(sum(c[:3]) < 260 for c in rim if c[3]), name + "：画面被裁掉了")


if __name__ == "__main__":
    unittest.main()
