"""审美关卡预览套装：SETS 的结构（每套带 kind，Task 4 再加方块套装）和物品套装的出图。"""
import os
import sys
import tempfile
import unittest

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import preview_sets as P  # noqa: E402


class PreviewSetsTest(unittest.TestCase):
    def test_every_set_has_known_kind(self):
        for name, spec in P.SETS.items():
            self.assertIn(spec["kind"], P.RENDERERS, name)

    def test_discs_is_item_set(self):
        spec = P.SETS["discs"]
        self.assertEqual(spec["kind"], "items")
        self.assertEqual(spec["items"], ["riffcraft:item/blank_disc", "riffcraft:item/master_disc"])
        self.assertEqual(spec["label_colors"], "riffcraft:item/master_disc")
        self.assertEqual(spec["vanilla"], ["minecraft:item/music_disc_13", "minecraft:item/music_disc_cat"])

    def test_render_discs(self):
        import gen_accessories
        gen_accessories.disc_items()
        with tempfile.TemporaryDirectory() as out:
            paths = P.render("discs", out)
            names = sorted(os.path.basename(p) for p in paths)
            self.assertEqual(names, ["j3_discs_compare.png", "j3_discs_labels.png", "j3_discs_slots.png"])
            for p in paths:
                im = Image.open(p)
                self.assertGreaterEqual(min(im.size), 16 * 8, p)

    def test_render_at_fixed_scale(self):
        """px_per_unit：固定比例出图（模拟多远看），图的大小按模型的跨度算，不再缩放到固定边长。"""
        import preview as PV
        img = Image.new("RGBA", (4, 4), (200, 0, 0, 255))
        quad = ([(0, 0, 0), (16, 0, 0), (16, 16, 0), (0, 16, 0)], img)   # 16 × 16 单位、朝 −z
        a = PV.render([quad], (0, 0, -1), px_per_unit=4, margin=0)
        b = PV.render([quad], (0, 0, -1), px_per_unit=8, margin=0)
        self.assertEqual(a.size, (64, 64))
        self.assertEqual(b.size, (128, 128))

    def test_far_view_scale(self):
        """约 8 格外、1920 × 1080、视野 70°：每格约 171 像素。"""
        self.assertAlmostEqual(P.far_px_per_block(8), 1080 / (2 * 8 * __import__("math").tan(__import__("math").radians(35))), places=3)

    def test_unknown_set_rejected(self):
        with self.assertRaises(KeyError):
            P.render("no_such_set", tempfile.gettempdir())


if __name__ == "__main__":
    unittest.main()
