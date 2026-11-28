import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from models import outlines as O, raster as R  # noqa: E402
from models.test_outlines import area  # noqa: E402


def to_units(poly):
    return [(x / O.MM_PER_UNIT, y / O.MM_PER_UNIT) for x, y in poly]


class RasterTest(unittest.TestCase):
    def test_square_is_one_box(self):
        cells = R.rasterize([(0, 0), (4, 0), (4, 4), (0, 4)])
        self.assertEqual(256, len(cells))
        self.assertEqual([(0.0, 0.0, 4.0, 4.0)], R.merge(cells))

    def test_l_shape_two_boxes(self):
        cells = R.rasterize([(0, 0), (4, 0), (4, 2), (2, 2), (2, 4), (0, 4)])
        self.assertEqual(2, len(R.merge(cells)))

    def test_bodies_single_island_and_accurate_area(self):
        for b in ["s_type", "t_type", "lp"]:
            poly = to_units(O.body(b))
            cells = R.rasterize(poly)
            self.assertEqual(1, R.islands(cells), b)
            got = len(cells) * R.CELL * R.CELL
            self.assertLess(abs(got - area(poly)) / area(poly), 0.03, b)

    def test_merge_is_exact_partition(self):
        cells = R.rasterize(to_units(O.body("s_type")))
        boxes = R.merge(cells)
        total = sum((x1 - x0) * (y1 - y0) for x0, y0, x1, y1 in boxes)
        self.assertAlmostEqual(len(cells) * R.CELL * R.CELL, total, places=6)
        covered = set()
        for x0, y0, x1, y1 in boxes:
            for cx in range(round(x0 / R.CELL), round(x1 / R.CELL)):
                for cy in range(round(y0 / R.CELL), round(y1 / R.CELL)):
                    self.assertNotIn((cx, cy), covered)
                    covered.add((cx, cy))
        self.assertEqual(cells, covered)
        self.assertLessEqual(len(boxes), 70)

    def test_inset_shrinks_and_stays_inside(self):
        cells = R.rasterize(to_units(O.body("lp")))
        inner = R.inset(cells, 1)
        self.assertTrue(inner < cells)
        self.assertEqual(1, R.islands(inner))


if __name__ == "__main__":
    unittest.main()
