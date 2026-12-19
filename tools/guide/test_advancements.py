"""新手指南进度生成器：重跑不改字节；根进度列出每个配方。"""
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import advancements as A  # noqa: E402


def snapshot():
    return {f: open(os.path.join(A.OUT, f), "rb").read() for f in sorted(os.listdir(A.OUT))}


class AdvancementsTest(unittest.TestCase):
    def test_generator_is_idempotent(self):
        A.generate()
        first = snapshot()
        A.generate()
        self.assertEqual(first, snapshot())
        self.assertEqual(len(first), 9)

    def test_root_lists_every_recipe(self):
        import json
        A.generate()
        with open(os.path.join(A.OUT, "root.json"), encoding="utf-8") as f:
            self.assertEqual(json.load(f)["rewards"]["recipes"], A.recipe_ids())


if __name__ == "__main__":
    unittest.main()
