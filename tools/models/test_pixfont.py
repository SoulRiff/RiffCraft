import os
import sys
import unittest

from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from models import pixfont as PF  # noqa: E402
from models import pbr as PBR  # noqa: E402


class PixFontTest(unittest.TestCase):
    def test_all_glyphs_five_rows(self):
        for ch, rows in PF.GLYPHS.items():
            self.assertEqual(len(rows), 5, ch)
            self.assertEqual(len({len(r) for r in rows}), 1, ch)
            self.assertTrue(1 <= len(rows[0]) <= 5, ch)
        for ch in "ABCXYZabcxyz0189-. ":
            self.assertIn(ch, PF.GLYPHS)

    def test_u_and_v_distinct(self):
        """U 平底、V 收尖，看得出区别（审查：VERDANT 读成 UERDANT）。"""
        self.assertGreaterEqual(sum(a != b for a, b in zip(PF.GLYPHS["U"], PF.GLYPHS["V"])), 2)
        self.assertGreaterEqual(PF.GLYPHS["U"][4].count("1"), 2)
        self.assertEqual(PF.GLYPHS["V"][4].count("1"), 1)

    def test_text_width(self):
        self.assertEqual(PF.text_width("AB"), len(PF.GLYPHS["A"][0]) + 1 + len(PF.GLYPHS["B"][0]))
        self.assertEqual(PF.text_width("AB", scale=2), 2 * PF.text_width("AB"))

    def test_stamp_pixels_inside_box(self):
        img = Image.new("RGBA", (40, 10), (0, 0, 0, 255))
        PF.stamp(img, "Gibsen", 2, 2, (255, 255, 255))
        px = img.load()
        hits = [(x, y) for x in range(40) for y in range(10) if px[x, y][:3] == (255, 255, 255)]
        self.assertTrue(hits)
        w = PF.text_width("Gibsen")
        self.assertTrue(all(2 <= x < 2 + w + 1 and 2 <= y < 7 for x, y in hits))

    def test_vertical_stamp(self):
        img = Image.new("RGBA", (10, 40), (0, 0, 0, 255))
        PF.stamp(img, "Fendrix", 2, 35, (255, 255, 255), vertical=True)
        px = img.load()
        xs = {x for x in range(10) for y in range(40) if px[x, y][:3] == (255, 255, 255)}
        self.assertLessEqual(max(xs) - min(xs) + 1, 5)

    def test_stamp_sets_pbr(self):
        img = Image.new("RGBA", (20, 8), (0, 0, 0, 255))
        cv = PBR.PbrCanvas(img.size, "gloss", 128)
        PF.stamp(img, "A", 1, 1, (255, 255, 255), canvas=cv, material="plastic", height=150)
        self.assertIn("plastic", cv.mat)

    def test_auto_ink_contrast(self):
        self.assertGreater(sum(PF.ink_for((20, 20, 20))), 600)
        self.assertLess(sum(PF.ink_for((230, 230, 230))), 120)

    def test_fit_truncates(self):
        t = PF.fit("Rickenbaker", 20)
        self.assertLessEqual(PF.text_width(t), 20)
        self.assertTrue("Rickenbaker".startswith(t))


if __name__ == "__main__":
    unittest.main()
