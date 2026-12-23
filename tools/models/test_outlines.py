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


WAISTS = [("es_semi", 0.57, 0.72), ("falcon", 0.61, 0.74), ("rick", 0.69, 0.81), ("d_type", 0.69, 0.71), ("jumbo", 0.62, 0.74), ("ga_cut", 0.62, 0.72)]     # 腰宽、上琴身宽 ÷ 下琴身宽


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

    @staticmethod
    def span(name, y):
        """某一高度上琴身的左右边（毫米）。"""
        p = [tuple(q[:2]) for q in O.body(name)]
        xs = [a[0] + (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]) for a, b in zip(p, p[1:] + p[:1]) if (a[1] <= y < b[1]) or (b[1] <= y < a[1])]
        return sorted(xs)

    def test_single_cut_waist_and_cutaway(self):
        """单缺角两把：腰宽约为下琴身的 55–59%（厂家正面照逐行量），缺角开口宽、琴角低于琴颈根部。"""
        for name, neck, floor in (("lp", 433, 361), ("ecl", 443, 371)):
            w = {y: self.span(name, y)[-1] - self.span(name, y)[0] for y in range(60, 350, 5)}
            low, waist = max(w[y] for y in w if y < 200), min(w[y] for y in w if 240 < y < 330)
            self.assertTrue(0.53 <= waist / low <= 0.60, (name, waist / low))
            xs = self.span(name, floor + 10)                       # 缺角里：琴身、琴颈边、琴角内侧、琴角外侧
            self.assertEqual(4, len(xs), (name, xs))
            self.assertGreater(xs[2] - xs[1], 40, name)
            self.assertLess(max(y for x, y in (q[:2] for q in O.body(name)) if x > 60), neck - 30, name)

    def test_double_horns_are_tall(self):
        """双尖角那把：两只角比缺角底高出 50 mm 以上。"""
        p = [q[:2] for q in O.body("sg")]
        for side in (-1, 1):
            tip = max(y for x, y in p if x * side > 60)
            floor = min(y for x, y in p if 45 < x * side < 75 and y > 300)
            self.assertGreater(tip - floor, 50, side)

    def test_hollow_and_acoustic_waists(self):
        """空心琴和木吉他：腰宽、上琴身宽相对下琴身的比例（厂家正面照逐行量）。"""
        for name, waist, upper in WAISTS:
            end = max(q[1] for q in O.body(name))
            w = {y: self.span(name, y)[-1] - self.span(name, y)[0] for y in range(40, int(end) - 24, 4)}
            low = max(w[y] for y in w if y < 200)
            at, mid = min((w[y], y) for y in w if 220 < y < end - 90)[::-1]
            self.assertAlmostEqual(mid / low, waist, delta=0.03, msg=(name, "waist", mid / low))
            top = max(w[y] for y in w if y > at)
            self.assertAlmostEqual(top / low, upper, delta=0.03, msg=(name, "upper", top / low))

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
