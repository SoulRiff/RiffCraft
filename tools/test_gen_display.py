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

    def test_every_texture_is_ours_and_has_pbr_maps(self):
        for m in MODELS:
            for k, v in load(f"models/block/{m}.json")["textures"].items():
                self.assertTrue(v.startswith("riffcraft:block/"), (m, k, v))
                base = os.path.join(A, "textures", *v.split(":")[1].split("/"))
                for suffix in (".png", "_n.png", "_s.png"):
                    self.assertTrue(os.path.exists(base + suffix), base + suffix)

    def test_rotations_are_legal(self):
        for m in MODELS:
            for e in load(f"models/block/{m}.json")["elements"]:
                if "rotation" in e:
                    self.assertIn(abs(e["rotation"]["angle"]), (22.5, 45), m)
                    self.assertEqual(e["rotation"]["origin"][1], 8)

    def test_element_ranges(self):
        for m in MODELS:
            for e in load(f"models/block/{m}.json")["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(-16 <= v <= 32, (m, v))

    def test_item_textures_never_leave_the_sheet(self):
        """高过一格的物品模型：每个面的 uv 都要在 0–16 之内，否则采到隔壁贴图。"""
        for name in ("guitar_stand", "guitar_display_case"):
            for e in load(f"models/item/{name}.json")["elements"]:
                for f, face in e["faces"].items():
                    for v in face.get("uv", gen_display.auto_uv(e, f)):
                        self.assertTrue(0 <= v <= 16, (name, f, v))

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
