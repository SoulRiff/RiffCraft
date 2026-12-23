"""全模组普查：每个方块、物品、部件模型的贴图都有法线 / 材质图且尺寸一致；设备不是一块料到底；该亮的亮、关着的不亮。"""
import functools
import glob
import json
import os
import unittest

from PIL import Image

A = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "common/src/main/resources/assets/riffcraft")
PEDALS = [os.path.basename(p)[:-5] for p in glob.glob(os.path.join(A, "models/item/pedal_*_on.json"))]
# 通电 / 工作时必须发光的模型
LIT = ["item/" + p for p in PEDALS] + [
    "block/amp_head_brit", "block/amp_head_recto", "block/amp_head_rockvault", "block/amp_combo_twin", "block/amp_combo_ac",
    "block/wireless_receiver", "block/pedalboard_small", "block/pedalboard_end_r", "block/recording_desk_cell0", "block/guitar_display_case_upper",
    "part/burner_active_on", "part/deck_power_on", "part/desk_meter_g", "part/desk_meter_y", "part/desk_meter_r", "part/host_lamp_amber_on",
    "part/host_lamp_play_on", "part/host_lamp_rec_on", "part/host_sign_play_on", "part/host_sign_rec_on", "part/speaker_led_paired",
] + [f"part/burner_progress_{i}_on" for i in range(4)]
DARK = ["item/" + p[:-3] for p in PEDALS] + ["part/burner_active_off", "part/deck_power_off", "part/host_lamp_amber_off", "part/host_lamp_play_off",
                                              "part/host_lamp_rec_off", "part/speaker_led_unpaired"] + [f"part/burner_progress_{i}_off" for i in range(4)]
# 至少要分得出几种材质的（木、金属、漆、布……）；单个灯、标签、玻璃不算
RICH = ["block/amp_head_brit", "block/amp_head_recto", "block/amp_head_rockvault", "block/amp_combo_twin", "block/amp_combo_ac",
        "block/cabinet_brit_412", "block/cabinet_recto_412", "block/recording_desk_cell0", "block/monitor_speaker", "block/record_player_cell0",
        "block/disc_burner_cell0", "block/pedalboard_small", "block/wireless_receiver", "block/guitar_stand_lower", "block/guitar_wall_hanger",
        "block/guitar_display_case_lower", "item/instrument_cable_3m", "item/instrument_cable_6m", "item/patch_cable", "item/speaker_cable",
        "item/strap_red", "item/guitar_strings", "part/tonearm", "part/lathe_head"] + ["item/" + p for p in PEDALS]


def models():
    for d in ("block", "item", "part"):
        for p in sorted(glob.glob(os.path.join(A, "models", d, "*.json"))):
            with open(p, encoding="utf-8") as f:
                yield f"{d}/{os.path.basename(p)[:-5]}", json.load(f)


@functools.lru_cache(maxsize=None)
def maps(ref):
    """(三张图都在且同尺寸, 用到的材质集合, 发光像素数)"""
    base, out = os.path.join(A, "textures", ref.split(":")[1]), []
    for s in ("", "_n", "_s"):
        if not os.path.exists(base + s + ".png"):
            return False, frozenset(), 0
        with Image.open(base + s + ".png") as im:
            out.append(im.convert("RGBA"))
    c, n, s = out
    px = [q for a, q in zip(c.getchannel("A").getdata(), s.getdata()) if a]
    return c.size == n.size == s.size, frozenset((r // 24, g) for r, g, _, _ in px), sum(1 for q in px if 0 < q[3] < 255)


@functools.lru_cache(maxsize=None)
def alpha(ref):
    with Image.open(os.path.join(A, "textures", ref.split(":")[1] + ".png")) as im:
        return im.convert("RGBA").getchannel("A")


def refs(m):
    return {v for v in m.get("textures", {}).values() if v.startswith("riffcraft:")}


class EveryModel(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.models = dict(models())

    def test_no_parallax_depth(self):
        """法线图的 alpha 是高度：任何一处小于 255，开视差的光影就会把那块拉成墙。凹凸由真实几何和法线表现。"""
        root, deep = os.path.join(A, "textures"), []
        for d, _, files in os.walk(root):
            for name in files:
                if name.endswith("_n.png") and Image.open(os.path.join(d, name)).convert("RGBA").getchannel("A").getextrema() != (255, 255):
                    deep.append(os.path.relpath(os.path.join(d, name), root))
        self.assertEqual(deep, [])

    def test_every_texture_has_light_maps(self):
        self.assertGreater(len(self.models), 400)
        bad = {(k, r) for k, m in self.models.items() for r in refs(m) if not maps(r)[0]}
        self.assertEqual(sorted(bad), [])

    def test_devices_mix_materials(self):
        for k in RICH:
            mats = frozenset().union(*(maps(r)[1] for r in refs(self.models[k])))
            self.assertGreaterEqual(len(mats), 3, k)

    def test_lights(self):
        self.assertEqual(len(PEDALS), 12)
        for k in LIT:
            m = self.models[k]
            self.assertTrue(any(maps(r)[2] for r in refs(m)), k + " glows under shaders")
            self.assertTrue([e for e in m["elements"] if e.get("neoforge_data", {}).get("block_light") == 15], k + " glows without shaders")
        for k in DARK:
            m = self.models[k]
            self.assertFalse(any(maps(r)[2] for r in refs(m)), k)
            self.assertFalse([e for e in m["elements"] if e.get("neoforge_data")], k)

    def test_transparent_faces_are_cut_out(self):
        """用到透明像素的方块模型必须声明 render_type，否则透明的地方画成黑块。方块实体画的部件本来就走 cutout 层。"""
        with open(os.path.join(A, "../../../../../../fabric/src/main/java/dev/riffcraft/fabric/RiffCraftFabricClient.java"), encoding="utf-8") as f:
            fabric = f.read()
        seen = set()
        for k, m in self.models.items():
            if not (k.startswith("block/") or k in LIT + DARK) or m.get("render_type"):
                if k.startswith("block/"):
                    seen.add(k)
                continue
            for e in m.get("elements", []):
                for f in e["faces"].values():
                    ref = m["textures"][f["texture"][1:]]
                    if ref.startswith("riffcraft:"):
                        self.assertEqual(self.lowest_alpha(ref, f.get("uv", (0, 0, 16, 16))), 255, (k, e.get("name")))
        for block in ("disc_burner", "record_player", "guitar_display_case"):
            self.assertTrue([k for k in seen if k.startswith("block/" + block)], block)
            self.assertIn(f"ModRegistry.{block.upper()}.get()", fabric)          # Fabric 不读 render_type，要在代码里登记

    @staticmethod
    def lowest_alpha(ref, uv):
        im = alpha(ref)
        x0, x1 = sorted((uv[0] * im.width / 16, uv[2] * im.width / 16))
        y0, y1 = sorted((uv[1] * im.height / 16, uv[3] * im.height / 16))
        x0, y0 = int(x0 + .01), int(y0 + .01)
        return im.crop((x0, y0, max(x0 + 1, int(x1 + .99)), max(y0 + 1, int(y1 + .99)))).getextrema()[0]


if __name__ == "__main__":
    unittest.main()
