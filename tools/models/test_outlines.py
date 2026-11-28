import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from models import outlines as O  # noqa: E402


def area(poly):
    a = 0
    for i in range(len(poly)):
        x0, y0 = poly[i]
        x1, y1 = poly[(i + 1) % len(poly)]
        a += x0 * y1 - x1 * y0
    return a / 2


def segments_intersect(p1, p2, p3, p4):
    def orient(a, b, c):
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
    d1, d2, d3, d4 = orient(p3, p4, p1), orient(p3, p4, p2), orient(p1, p2, p3), orient(p1, p2, p4)
    return (d1 * d2 < 0) and (d3 * d4 < 0)


def is_simple(poly):
    n = len(poly)
    for i in range(n):
        for j in range(i + 2, n):
            if i == 0 and j == n - 1:
                continue
            if segments_intersect(poly[i], poly[(i + 1) % n], poly[j], poly[(j + 1) % n]):
                return False
    return True


class OutlinesTest(unittest.TestCase):
    FIRST = ["s_type", "t_type", "lp"]

    def test_first_bodies_present_simple_ccw(self):
        for b in self.FIRST:
            poly = O.body(b)
            self.assertGreaterEqual(len(poly), 12, b)
            self.assertTrue(is_simple(poly), b)
            self.assertGreater(area(poly), 0, f"{b} must be counter-clockwise")

    def test_relative_sizes(self):
        s = area(O.body("s_type"))
        self.assertTrue(0.9 <= area(O.body("lp")) / s <= 1.12, area(O.body("lp")) / s)
        self.assertTrue(0.9 <= area(O.body("t_type")) / s <= 1.12)

    def test_headstocks(self):
        for h in ["fendrix_s", "fendrix_t", "gibsen_open_book"]:
            poly = O.headstock(h)
            self.assertGreaterEqual(len(poly), 8, h)
            self.assertTrue(is_simple(poly), h)

    def test_every_catalog_body_and_headstock(self):
        import gen_catalog
        for m in gen_catalog.load_catalog():
            b = m["body"]
            self.assertIn(b, O.BODY_META, b)
            poly = O.body(b)
            self.assertTrue(is_simple(poly), b)
            self.assertGreater(area(poly), 0, b)
            h = O.headstock_for(m)
            self.assertTrue(is_simple(O.headstock(h)), h)

    def test_acoustic_sizes(self):
        self.assertGreater(area(O.body("jumbo")), area(O.body("d_type")))
        self.assertGreater(area(O.body("d_type")), area(O.body("ga_cut")))
        # 实测：V 形琴身又宽又长但中间挖空，面积和 Strat 相当（差 2% 以内）
        self.assertLess(abs(area(O.body("flying_v")) / area(O.body("s_type")) - 1), 0.15)

    def test_meta(self):
        for b in self.FIRST:
            m = O.BODY_META[b]
            for k in ("thickness", "neck_y_mm", "bridge_y_mm"):
                self.assertIn(k, m)


if __name__ == "__main__":
    unittest.main()
