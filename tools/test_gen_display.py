import json
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_display  # noqa: E402

A = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft"))
MODELS = ["guitar_stand_lower", "guitar_stand_upper", "guitar_wall_hanger", "guitar_display_case_lower", "guitar_display_case_upper"]
STATES = ["guitar_stand", "guitar_wall_hanger", "guitar_display_case"]


def load(rel):
    with open(os.path.join(A, rel), encoding="utf-8") as f:
        return json.load(f)


class GenDisplayTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        gen_display.main()

    def test_models_exist(self):
        for m in MODELS:
            self.assertTrue(os.path.exists(os.path.join(A, "models", "block", m + ".json")), m)
        for s in STATES:
            self.assertTrue(os.path.exists(os.path.join(A, "blockstates", s + ".json")), s)
            self.assertTrue(os.path.exists(os.path.join(A, "models", "item", s + ".json")), s)

    def test_only_vanilla_textures(self):
        for m in MODELS:
            for k, v in load(f"models/block/{m}.json")["textures"].items():
                # 只用原版贴图；展示柜的无缝玻璃是唯一的自制贴图（原版玻璃自带边框）
                self.assertTrue(v.startswith("minecraft:block/") or v == "riffcraft:block/display_glass", (m, k, v))

    def test_element_ranges(self):
        for m in MODELS:
            for e in load(f"models/block/{m}.json")["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(-16 <= v <= 32, (m, v))

    def test_case_has_two_halves(self):
        for name in ("guitar_display_case", "guitar_stand"):
            variants = load(f"blockstates/{name}.json")["variants"]
            for f in ("north", "east", "south", "west"):
                for h in ("lower", "upper"):
                    self.assertIn(f"facing={f},half={h}", variants)

    def test_block_models_stay_inside_one_block(self):
        """方块模型不能超出自己那一格：光影/Sodium 下超出部分不会完整渲染（三脚架立杆曾因此断开）。"""
        for m in MODELS:
            for e in load(f"models/block/{m}.json")["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(0 <= v <= 16, (m, v))


if __name__ == "__main__":
    unittest.main()
