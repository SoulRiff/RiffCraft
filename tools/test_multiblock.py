"""多方块生成器（split_cells / write_multiblock / write_part）、整套摆设预览（assemble / 暗处图）和主格掉落表。

整套坐标系就是朝北模型的坐标系（+x = 观众左手边，J2 的模型原样沿用、不镜像）；
格子 (右, 上, 后) 在整套坐标系里占 x ∈ [−16·右, 16 − 16·右]、y ∈ [16·上, 16·上 + 16]、z ∈ [16·后, 16·后 + 16]。
"""
import json
import os
import sys
import tempfile
import unittest

from PIL import Image, ImageStat

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from models import gear as Gr  # noqa: E402
import preview as PV  # noqa: E402
import preview_sets as PS  # noqa: E402
import gen_data as D  # noqa: E402

# 2×2 / 1×2 的多格形状只作分格、拼装测试的夹具（设备改版后三个设备的真形状都缩小了，老形状留在 SHAPES 里）
DESK = Gr.SHAPES["LEGACY_DESK"]
BURNER = Gr.SHAPES["LEGACY_BURNER"]
RECORD_PLAYER = Gr.SHAPES["LEGACY_RECORD_PLAYER"]


def corner_min(pts):
    return tuple(round(min(p[k] for p in pts), 3) for k in range(3))


def mean(img):
    return sum(ImageStat.Stat(img.convert("RGB")).mean) / 3


def solid(rgb):
    img = Image.new("RGBA", (32, 32), tuple(rgb) + (255,))
    img.info["pbr"] = None
    return img


class TempAssets:
    """把生成器和预览的资源目录临时换到一个空目录里，测试不碰真实资源。"""

    def __enter__(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = self.tmp.name
        self.saved = (Gr.ASSETS, Gr.TEX_DIR, PV.ASSETS, dict(PV._tex_cache))
        Gr.ASSETS = os.path.join(root, Gr.MOD)
        Gr.TEX_DIR = os.path.join(Gr.ASSETS, "textures", "item", "gear", "gen")
        PV.ASSETS = root
        self._write_texture = Gr.write_texture
        Gr.write_texture = self._fake_texture        # 不走 PBR：测试只关心几何
        return self

    def _fake_texture(self, img):
        os.makedirs(Gr.TEX_DIR, exist_ok=True)
        name = "t%d" % len(os.listdir(Gr.TEX_DIR))
        img.save(os.path.join(Gr.TEX_DIR, name + ".png"))
        return f"{Gr.MOD}:item/gear/gen/{name}"

    def read(self, rel):
        with open(os.path.join(Gr.ASSETS, rel), encoding="utf-8") as f:
            return json.load(f)

    def __exit__(self, *a):
        Gr.ASSETS, Gr.TEX_DIR, PV.ASSETS, cache = self.saved
        PV._tex_cache.clear()
        PV._tex_cache.update(cache)
        Gr.write_texture = self._write_texture
        self.tmp.cleanup()


class SplitTest(unittest.TestCase):
    def test_split_box_across_seam(self):
        # 主格 x 0–16，格 1（观众右手边）在 x −16–0：x −4–12 的盒子切成格 0 的 0–12 和格 1 的 12–16
        e = Gr.box(-4, 2, 3, 12, 6, 9, {"north": ("t", [0, 0, 16, 4]), "south": ("t", [0, 0, 16, 4]),
                                        "up": ("t", [0, 0, 16, 6]), "east": "t", "west": "t"})
        out = Gr.split_cells([e], DESK)
        self.assertEqual(sorted(k for k, v in out.items() if v), [0, 1])
        a, b = out[0][0], out[1][0]
        self.assertEqual((a["from"], a["to"]), ([0, 2, 3], [12, 6, 9]))
        self.assertEqual((b["from"], b["to"]), ([12, 2, 3], [16, 6, 9]))
        # south 面 u 随 x 增大：格 1（x −4–0）拿 0–4，格 0（x 0–12）拿 4–16 —— 12 : 4
        self.assertEqual(a["faces"]["south"]["uv"], [4, 0, 16, 4])
        self.assertEqual(b["faces"]["south"]["uv"], [0, 0, 4, 4])
        # north 面 u 随 x 减小（从北面看 +x 在左边）
        self.assertEqual(a["faces"]["north"]["uv"], [0, 0, 12, 4])
        self.assertEqual(b["faces"]["north"]["uv"], [12, 0, 16, 4])
        self.assertEqual(a["faces"]["up"]["uv"], [4, 0, 16, 6])
        # 切口处不加面；东面（x 最大）只留在格 0，西面只留在格 1
        self.assertIn("east", a["faces"])
        self.assertNotIn("west", a["faces"])
        self.assertIn("west", b["faces"])
        self.assertNotIn("east", b["faces"])

    def test_split_rotated_uv_follows_texture(self):
        # 顶面贴图转 180°（gen_desk 的写法）：切开后两段拼起来仍是同一张图
        e = Gr.box(-8, 0, 0, 8, 4, 16, {"up": ("t", [0, 0, 16, 16], 180)})
        out = Gr.split_cells([e], DESK)
        a, b = out[0][0]["faces"]["up"], out[1][0]["faces"]["up"]
        self.assertEqual((a["uv"], a["rotation"]), ([0, 0, 8, 16], 180))
        self.assertEqual((b["uv"], b["rotation"]), ([8, 0, 16, 16], 180))

    def test_split_across_rows(self):
        e = Gr.box(2, 10, 2, 6, 20, 6, {"north": ("t", [0, 0, 4, 10])})
        out = Gr.split_cells([e], DESK)
        lo, hi = out[0][0], out[2][0]
        self.assertEqual((lo["from"], lo["to"]), ([2, 10, 2], [6, 16, 6]))
        self.assertEqual((hi["from"], hi["to"]), ([2, 0, 2], [6, 4, 6]))
        # v 从上往下：上排（y 16–20）拿 v 0–4，下排拿 4–10
        self.assertEqual(hi["faces"]["north"]["uv"], [0, 0, 4, 4])
        self.assertEqual(lo["faces"]["north"]["uv"], [0, 4, 4, 10])

    def test_split_keeps_inside_boxes(self):
        inside0 = Gr.box(1, 1, 1, 5, 5, 5, {"up": "t"}, name="a")
        inside3 = Gr.box(-10, 18, 2, -2, 22, 6, {"up": "t"}, name="b",
                         rotation={"origin": [-6, 20, 4], "axis": "y", "angle": 22.5})
        out = Gr.split_cells([inside0, inside3], DESK)
        self.assertEqual(out[0], [inside0])
        self.assertEqual(out[1], [])
        self.assertEqual(out[2], [])
        b = out[3][0]
        self.assertEqual((b["from"], b["to"]), ([6, 2, 2], [14, 6, 6]))
        self.assertEqual(b["rotation"]["origin"], [10, 4, 4])     # 旋转中心跟着平移
        self.assertEqual(b["name"], "b")

    def test_split_rejects_outside_and_rotated_across_seam(self):
        with self.assertRaises(ValueError):
            Gr.split_cells([Gr.box(17, 0, 0, 20, 2, 2, {"up": "t"})], DESK)     # 主格左边不是格子
        with self.assertRaises(ValueError):
            Gr.split_cells([Gr.box(-2, 0, 0, 2, 2, 2, {"up": "t"},
                                   rotation={"origin": [0, 1, 1], "axis": "y", "angle": 22.5})], DESK)


class WriteTest(unittest.TestCase):
    def test_multipart_has_every_facing_and_cell(self):
        with TempAssets() as t:
            els = [Gr.box(-12, 0, 2, 12, 20, 14, {"north": "body", "up": "body"})]
            Gr.write_multiblock("test_set", DESK, els, {"body": solid((90, 90, 90))},
                                parts=[({"playing": "true"}, "part/test_lamp_on"),
                                       ({"playing": "false", "cell": "1"}, "part/test_lamp_off")])
            bs = t.read("blockstates/test_set.json")
            mp = bs["multipart"]
            base = [m for m in mp if m["apply"]["model"].startswith(Gr.MOD + ":block/test_set_cell")]
            self.assertEqual(len(base), 4 * 4)
            seen = {(m["when"]["facing"], m["when"]["cell"]) for m in base}
            self.assertEqual(seen, {(f, str(i)) for f in Gr.FACINGS for i in range(4)})
            rot = {m["when"]["facing"]: m["apply"].get("y", 0) for m in base}
            self.assertEqual(rot, {"north": 0, "east": 90, "south": 180, "west": 270})
            for m in base:
                i = m["when"]["cell"]
                self.assertEqual(m["apply"]["model"], f"{Gr.MOD}:block/test_set_cell{i}")
            lamps = [m for m in mp if "lamp" in m["apply"]["model"]]
            self.assertEqual(len(lamps), 8)
            on = [m for m in lamps if m["apply"]["model"].endswith("_on")]
            self.assertTrue(all(m["when"]["cell"] == "0" and m["when"]["playing"] == "true" for m in on))   # 默认挂在主格
            off = [m for m in lamps if m["apply"]["model"].endswith("_off")]
            self.assertTrue(all(m["when"]["cell"] == "1" for m in off))
            for i in range(4):
                m = t.read(f"models/block/test_set_cell{i}.json")
                for e in m["elements"]:
                    for v in e["from"] + e["to"]:
                        self.assertTrue(0 <= v <= 16, (i, e))

    def test_part_written_with_pivot_origin(self):
        with TempAssets() as t:
            e = Gr.box(4, 10, 4, 12, 11, 12, {"up": "disc"}, rotation={"origin": [8, 10, 8], "axis": "y", "angle": 0})
            Gr.write_part("test_platter", [e], {"disc": solid((20, 20, 20))}, pivot=(8, 10, 8))
            m = t.read("models/part/test_platter.json")
            el = m["elements"][0]
            self.assertEqual((el["from"], el["to"]), ([-4, 0, -4], [4, 1, 4]))
            self.assertEqual(el["rotation"]["origin"], [0, 0, 0])
            # 默认原点 (0,0,0)：multipart 叠加的灯就是格内坐标；换到别的格子用 cell_origin
            Gr.write_part("test_lamp", [Gr.box(-14, 18, 1, -13, 19, 2, {"north": "disc"})], {"disc": solid((200, 0, 0))},
                          pivot=Gr.cell_origin(DESK[3]))
            lamp = t.read("models/part/test_lamp.json")["elements"][0]
            self.assertEqual((lamp["from"], lamp["to"]), ([2, 2, 1], [3, 3, 2]))

    def test_part_rejects_out_of_range(self):
        with TempAssets():
            with self.assertRaises(ValueError):
                Gr.write_part("test_far", [Gr.box(0, 0, 0, 40, 1, 1, {"up": "a"})], {"a": solid((1, 1, 1))})


class AssembleTest(unittest.TestCase):
    def test_cell_offsets(self):
        self.assertEqual(PS.cell_offset(BURNER, "north", 3), (-16, 16, 0))
        self.assertEqual(PS.cell_offset(BURNER, "east", 1), (0, 0, -16))
        self.assertEqual(PS.cell_offset(BURNER, "south", 1), (16, 0, 0))
        self.assertEqual(PS.cell_offset(BURNER, "west", 1), (0, 0, 16))
        self.assertEqual(PS.cell_offset(RECORD_PLAYER, "west", 1), (0, 16, 0))
        # 设备改版后的真形状：刻录机只剩下排两格，唱机、录音台单格
        self.assertEqual(PS.cell_offset(Gr.SHAPES["BURNER"], "north", 1), (-16, 0, 0))
        self.assertEqual(Gr.SHAPES["DESK"], [(0, 0, 0)])
        self.assertEqual(Gr.SHAPES["RECORD_PLAYER"], [(0, 0, 0)])

    def test_assemble_offsets_cells(self):
        with TempAssets():
            # 每格放一个 2×2×2 小方块（格内坐标 0–2），拼起来后格 3 的小方块应平移 (−16, 16, 0)
            els = [Gr.box(-16 * r, 16 * u, 16 * b, -16 * r + 2, 16 * u + 2, 16 * b + 2, {"up": "a"})
                   for r, u, b in BURNER]
            Gr.write_multiblock("test_burner", BURNER, els, {"a": solid((120, 0, 0))})
            faces = PS.assemble("test_burner", BURNER, "north")
            ups = sorted(corner_min(pts) for pts, _ in faces)
            self.assertEqual(len(ups), 4)
            self.assertIn((-16.0, 18.0, 0.0), ups)                  # 格 3：(0,2,0) + (−16, 16, 0)
            self.assertIn((-16.0, 2.0, 0.0), ups)                   # 格 1
            self.assertIn((0.0, 18.0, 0.0), ups)                    # 格 2
            # 朝东：模型绕竖轴转 90°，格 1 跑到 −z（北）
            east = PS.assemble("test_burner", BURNER, "east")
            mins = sorted(corner_min(pts) for pts, _ in east)
            self.assertIn((14.0, 2.0, -16.0), mins)

    def test_assemble_parts_and_state(self):
        with TempAssets():
            Gr.write_multiblock("test_lit", RECORD_PLAYER,
                                [Gr.box(0, 0, 0, 16, 16, 16, {"up": "a"})], {"a": solid((60, 60, 60))},
                                parts=[({"playing": "true"}, "part/test_led")])
            Gr.write_part("test_led", [Gr.box(1, 16, 1, 2, 17, 2, {"up": "a"}, emissive=True)], {"a": solid((0, 255, 0))})
            Gr.write_part("test_arm", [Gr.box(-1, 0, -1, 1, 1, 1, {"up": "a"})], {"a": solid((200, 200, 200))})
            off = PS.assemble("test_lit", RECORD_PLAYER, "north", state={"playing": "false"})
            on = PS.assemble("test_lit", RECORD_PLAYER, "north", state={"playing": "true"},
                             parts=[("test_arm", PS.pose((8, 20, 8), yaw=90))])
            self.assertEqual(len(on) - len(off), 2)
            arm = on[-1][0]
            self.assertAlmostEqual(min(p[1] for p in arm), 21.0)       # 部件原点 → (8, 20, 8)


class DarkTest(unittest.TestCase):
    def test_dark_keeps_emissive(self):
        with TempAssets():
            PV._tex_cache["t:lit"] = Image.new("RGBA", (16, 16), (40, 240, 60, 255))
            PV._tex_cache["t:body"] = Image.new("RGBA", (16, 16), (200, 200, 200, 255))
            model = {"textures": {"lit": "t:lit", "body": "t:body"}, "elements": [
                Gr.box(0, 0, 0, 4, 4, 4, {"up": "body"}),
                Gr.box(6, 0, 0, 8, 4, 4, {"up": "lit"}, emissive=True)]}
            normal = PV.collect_faces(model, PV.ident)
            dark = PV.collect_faces(model, PV.ident, dark=True)
            self.assertEqual(normal[1][1].getpixel((0, 0)), dark[1][1].getpixel((0, 0)))
            a, b = normal[0][1].getpixel((0, 0)), dark[0][1].getpixel((0, 0))
            self.assertEqual(b[:3], tuple(int(v * 0.15) for v in a[:3]))
            self.assertEqual(b[3], 255)


class RenderSetTest(unittest.TestCase):
    def test_render_set_views_and_player(self):
        with TempAssets():
            Gr.write_multiblock("test_view", RECORD_PLAYER,
                                [Gr.box(1, 0, 1, 15, 24, 15, {f: "a" for f in Gr.ALL6})], {"a": solid((150, 120, 90))})
            scenes = [{"name": "idle", "block": "test_view", "shape": RECORD_PLAYER}]
            imgs = PS.render_set("test_view", scenes)
            self.assertEqual(len(imgs), 4)                       # 正面、斜上方、暗处 + 玩家对照
            names = [im.info["view"] for im in imgs]
            self.assertEqual(names, ["idle_front", "idle_above", "idle_dark", "player"])
            # 暗处图整体比斜上方暗
            self.assertLess(mean(imgs[2]), mean(imgs[1]))


class DeviceBlockstateTest(unittest.TestCase):
    """真实资源里三个设备的方块状态：cell 属性的每个取值都有变体（Java 的 CELL 范围保持改版前的大小），
    超出现在形状的老格子指向空模型 empty_cell，不缺变体、不渲染东西。"""
    STATES = {"recording_desk": (1, 4), "record_player": (1, 2), "disc_burner": (2, 4)}      # (现在的格数, CELL 取值个数)

    def blockstate(self, block):
        with open(os.path.join(Gr.ASSETS, "blockstates", block + ".json"), encoding="utf-8") as f:
            return json.load(f)["multipart"]

    def test_every_cell_value_has_a_variant_for_every_facing(self):
        for block, (cells, states) in self.STATES.items():
            mp = self.blockstate(block)
            for f in Gr.FACINGS:
                for i in range(states):
                    base = [m for m in mp if m["when"] == {"facing": f, "cell": str(i)} and m["apply"]["model"].startswith(f"{Gr.MOD}:block/")]
                    self.assertEqual(len(base), 1, (block, f, i))
                    model = base[0]["apply"]["model"]
                    if i < cells:
                        self.assertEqual(model, f"{Gr.MOD}:block/{block}_cell{i}", (block, f, i))
                    else:
                        self.assertEqual(model, f"{Gr.MOD}:block/empty_cell", (block, f, i))

    def test_empty_cell_model_has_no_geometry(self):
        path = os.path.join(Gr.ASSETS, "models", "block", "empty_cell.json")
        with open(path, encoding="utf-8") as f:
            m = json.load(f)
        self.assertEqual(m["elements"], [])
        self.assertIn("particle", m["textures"])

    def test_lamps_only_on_the_main_cell(self):
        for block in self.STATES:
            for m in self.blockstate(block):
                if "/part/" in m["apply"]["model"] or ":part/" in m["apply"]["model"]:
                    self.assertEqual(m["when"]["cell"], "0", (block, m))

    def test_stale_cells_in_write_multiblock(self):
        with TempAssets() as t:
            els = [Gr.box(0, 0, 0, 16, 4, 16, {"north": "body", "up": "body"})]
            Gr.write_multiblock("test_dev", [(0, 0, 0)], els, {"body": solid((90, 90, 90))}, state_cells=3)
            mp = t.read("blockstates/test_dev.json")["multipart"]
            self.assertEqual(len(mp), 4 * 3)
            stale = [m for m in mp if m["when"]["cell"] in ("1", "2")]
            self.assertEqual(len(stale), 8)
            self.assertTrue(all(m["apply"]["model"] == f"{Gr.MOD}:block/empty_cell" for m in stale))
            self.assertTrue(os.path.exists(os.path.join(Gr.ASSETS, "models", "block", "empty_cell.json")))
            self.assertFalse(os.path.exists(os.path.join(Gr.ASSETS, "models", "block", "test_dev_cell1.json")))


class LootTest(unittest.TestCase):
    def test_loot_main_only(self):
        t = D.loot_self("record_player", main_only=True)
        conds = t["pools"][0]["conditions"]
        self.assertIn({"condition": "minecraft:block_state_property", "block": f"{D.MOD}:record_player",
                       "properties": {"cell": "0"}}, conds)
        self.assertIn({"condition": "minecraft:survives_explosion"}, conds)
        plain = D.loot_self("record_player")
        self.assertEqual(plain["pools"][0]["conditions"], [{"condition": "minecraft:survives_explosion"}])


if __name__ == "__main__":
    unittest.main()
