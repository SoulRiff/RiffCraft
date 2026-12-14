import json
import os
import sys
import unittest

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_gear  # noqa: E402
from models import gear  # noqa: E402

A = gear.ASSETS
PEDALS = ["pedal_verdant_od", "pedal_ember_ds", "pedal_echolane_dl", "pedal_halo_rv"]
OLD_KNOBS = [(10.4, 12.3), (8.0, 12.3), (5.6, 12.3)]


def load(rel):
    with open(os.path.join(A, "models", rel + ".json"), encoding="utf-8") as f:
        return json.load(f)


def tex_path(ref):
    ns, path = ref.split(":")
    return os.path.join(A, "textures", path + ".png")


class GenGearPedalTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_pedal_envelope(self):
        for p in PEDALS:
            for rel in (f"item/{p}", f"item/{p}_on"):
                for e in load(rel)["elements"]:
                    if e.get("name") in ("jack", "dc_jack"):
                        continue
                    self.assertTrue(3.6 <= e["from"][0] and e["to"][0] <= 12.4, (rel, e))
                    self.assertTrue(1.5 <= e["from"][2] and e["to"][2] <= 14.9, (rel, e))
                    self.assertTrue(0 <= e["from"][1] and e["to"][1] <= 5.6, (rel, e))

    def test_knobs_at_old_positions(self):
        for p in PEDALS:
            knobs = [e for e in load(f"item/{p}")["elements"] if e.get("name") == "knob"]
            self.assertEqual(len(knobs), 3, p)
            centres = sorted(((e["from"][0] + e["to"][0]) / 2, (e["from"][2] + e["to"][2]) / 2) for e in knobs)
            for (x, z), (ox, oz) in zip(centres, sorted(OLD_KNOBS)):
                self.assertLess(abs(x - ox), 0.3, p)
                self.assertLess(abs(z - oz), 0.3, p)

    def test_knobs_equal_size(self):
        for p in PEDALS:
            sizes = {(e["to"][0] - e["from"][0], e["to"][2] - e["from"][2]) for e in load(f"item/{p}")["elements"] if e.get("name") == "knob"}
            self.assertEqual(len(sizes), 1, (p, sizes))

    def test_leds_glow_without_shaders(self):
        def glow(e):
            return e.get("neoforge_data", {}).get("block_light") == 15
        for p in PEDALS:
            self.assertTrue(any(glow(e) for e in load(f"item/{p}_on")["elements"] if e.get("name") == "led"), p)
            self.assertFalse(any(glow(e) for e in load(f"item/{p}")["elements"] if e.get("name") == "led"), p)
        self.assertTrue(any(glow(e) for e in load("block/amp_head_brit")["elements"] if e.get("name") == "jewel"))
        self.assertTrue(any(glow(e) for e in load("block/wireless_receiver")["elements"] if e.get("name") == "led"))

    def test_receiver_name_faces_front(self):
        body = [e for e in load("block/wireless_receiver")["elements"] if e.get("name") == "body"][0]
        self.assertEqual(body["faces"]["up"].get("rotation"), 180)

    def test_no_trademark_model_names(self):
        import inspect
        self.assertNotIn("SUPER LEAD", inspect.getsource(gen_gear))

    def test_old_generators_do_not_write_gear_models(self):
        """旧生成器不再写 gen_gear 接管的模型，重跑不会把旧样子盖回来。"""
        import inspect
        import gen_assets
        import gen_accessories
        src = inspect.getsource(gen_assets.main) + inspect.getsource(gen_accessories.main)
        for call in ("gen_pedal(", "gen_amp_head(", "gen_cabinet(", "gen_pedalboard(", "gen_cable(", "gen_receiver("):
            self.assertNotIn(call, src, call)

    def test_jacks_at_old_positions(self):
        for p in PEDALS:
            jacks = [e for e in load(f"item/{p}")["elements"] if e.get("name") == "jack"]
            xs = sorted(e["from"][0] for e in jacks)
            self.assertEqual(len(jacks), 2, p)
            self.assertLessEqual(xs[0], 4.0)
            self.assertGreaterEqual(xs[1], 12.0)
            for e in jacks:
                self.assertTrue(9.5 <= e["from"][2] and e["to"][2] <= 11.5, p)

    def test_on_off_differ_only_in_led(self):
        for p in PEDALS:
            off, on = load(f"item/{p}"), load(f"item/{p}_on")
            self.assertEqual(len(off["elements"]), len(on["elements"]), p)
            for a, b in zip(off["elements"], on["elements"]):
                if a.get("name") == "led":
                    self.assertNotEqual(off["textures"][a["faces"]["up"]["texture"][1:]],
                                        on["textures"][b["faces"]["up"]["texture"][1:]], p)
                else:
                    self.assertEqual((a["from"], a["to"]), (b["from"], b["to"]), p)

    def test_pedal_name_readable(self):
        for p, ink in zip(PEDALS, [(240, 240, 230), (20, 20, 20), (30, 30, 40), (235, 240, 250)]):
            m = load(f"item/{p}")
            top = [e for e in m["elements"] if e.get("name") == "enclosure"][0]
            img = Image.open(tex_path(m["textures"][top["faces"]["up"]["texture"][1:]])).convert("RGB")
            hits = sum(1 for c in img.getdata() if c == ink)
            self.assertGreaterEqual(hits, 40, p)

    def test_textures_have_pbr(self):
        for p in PEDALS:
            for ref in load(f"item/{p}")["textures"].values():
                path = tex_path(ref)
                self.assertTrue(os.path.exists(path), ref)
                self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), ref)


class GenGearAmpTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_amp_models_inside_block(self):
        for rel in ("block/amp_head_brit", "block/cabinet_brit_412"):
            for e in load(rel)["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(0 <= v <= 16, (rel, e.get("name"), v))

    def test_amp_brand_readable(self):
        for rel in ("block/amp_head_brit", "block/cabinet_brit_412"):
            m = load(rel)
            front = [e for e in m["elements"] if e.get("name") == "front"][0]
            img = Image.open(tex_path(m["textures"][front["faces"]["north"]["texture"][1:]])).convert("RGB")
            self.assertGreaterEqual(sum(1 for c in img.getdata() if c == gen_gear.CREAM), 40, rel)

    def test_amp_textures_have_pbr(self):
        for rel in ("block/amp_head_brit", "block/cabinet_brit_412"):
            for ref in load(rel)["textures"].values():
                path = tex_path(ref)
                self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), ref)


NEW_PEDALS = ["pedal_squeeze_cp", "pedal_shimmer_ch", "pedal_truenote_tu"]


class GenGearBatch1Test(unittest.TestCase):
    """第 4c 期第 1 批：压缩、合唱、调音表、Twin 式二合一。"""
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_new_pedals_envelope_and_jacks(self):
        for p in NEW_PEDALS:
            for rel in (f"item/{p}", f"item/{p}_on"):
                els = load(rel)["elements"]
                for e in els:
                    if e.get("name") in ("jack", "dc_jack"):
                        continue
                    self.assertTrue(3.6 <= e["from"][0] and e["to"][0] <= 12.4, (rel, e.get("name")))
                    self.assertTrue(0 <= e["from"][1] and e["to"][1] <= 5.6, (rel, e.get("name")))
                self.assertEqual(len([e for e in els if e.get("name") == "jack"]), 2, rel)

    def test_knob_counts(self):
        for p, n in zip(NEW_PEDALS, (3, 3, 0)):
            self.assertEqual(len([e for e in load(f"item/{p}")["elements"] if e.get("name") == "knob"]), n, p)

    def test_new_pedal_names_readable(self):
        for p, ink in zip(NEW_PEDALS, [(245, 240, 230), (20, 30, 60), (235, 235, 235)]):
            m = load(f"item/{p}")
            top = [e for e in m["elements"] if e.get("name") == "enclosure"][0]
            img = Image.open(tex_path(m["textures"][top["faces"]["up"]["texture"][1:]])).convert("RGB")
            self.assertGreaterEqual(sum(1 for c in img.getdata() if c == ink), 40, p)

    def test_tuner_screen_glows_only_when_on(self):
        def glow(rel):
            return [e for e in load(rel)["elements"] if e.get("name") == "led" and e.get("neoforge_data", {}).get("block_light") == 15]
        self.assertEqual(len(glow("item/pedal_truenote_tu_on")), 2)   # 指示灯 + 显示窗
        self.assertEqual(len(glow("item/pedal_truenote_tu")), 0)

    def test_combo_inside_block_and_branded(self):
        m = load("block/amp_combo_twin")
        for e in m["elements"]:
            for v in e["from"] + e["to"]:
                self.assertTrue(0 <= v <= 16, (e.get("name"), v))
        self.assertEqual(len([e for e in m["elements"] if e.get("name") == "knob"]), 6)
        front = [e for e in m["elements"] if e.get("name") == "front"][0]
        img = Image.open(tex_path(m["textures"][front["faces"]["north"]["texture"][1:]])).convert("RGB")
        data = list(img.getdata())
        self.assertGreaterEqual(sum(1 for c in data if c == gen_gear.LOGO), 60)     # Fendrix
        self.assertGreaterEqual(sum(1 for c in data if c == gen_gear.WHITE), 40)    # TWINLINE REVERB
        for ref in m["textures"].values():
            path = tex_path(ref)
            self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), ref)

    def test_combo_blockstate_and_item(self):
        with open(os.path.join(A, "blockstates", "amp_combo_twin.json"), encoding="utf-8") as f:
            self.assertEqual(len(json.load(f)["variants"]), 4)
        self.assertEqual(load("item/amp_combo_twin")["parent"], "riffcraft:block/amp_combo_twin")

    def test_no_real_trademarks(self):
        shown = [gen_gear.COMBO_BRAND, gen_gear.COMBO_MODEL] + [p["brand"] + " " + p["model"] for p in gen_gear.PEDALS]
        for name in shown:
            for bad in ("FENDER", "TWIN REVERB", "DYNA", "BOSS", "MXR", "CE-2", "TU-3"):
                self.assertNotIn(bad, name.upper(), name)


class GenGearBatch2Test(unittest.TestCase):
    """第 4c 期第 2 批：相位、自动哇音、AC30 式二合一。"""
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_pedals(self):
        for p, ink in (("pedal_orbit_ph", (20, 16, 12)), ("pedal_funkline_aw", (240, 232, 250))):
            m = load(f"item/{p}")
            self.assertEqual(len([e for e in m["elements"] if e.get("name") == "knob"]), 3, p)
            self.assertEqual(len([e for e in m["elements"] if e.get("name") == "jack"]), 2, p)
            top = [e for e in m["elements"] if e.get("name") == "enclosure"][0]
            img = Image.open(tex_path(m["textures"][top["faces"]["up"]["texture"][1:]])).convert("RGB")
            self.assertGreaterEqual(sum(1 for c in img.getdata() if c == ink), 40, p)
            self.assertTrue(os.path.exists(tex_path(m["textures"]["top"])[:-4] + "_n.png"))

    def test_ac_combo(self):
        m = load("block/amp_combo_ac")
        for e in m["elements"]:
            for v in e["from"] + e["to"]:
                self.assertTrue(0 <= v <= 16, (e.get("name"), v))
        knobs = [e for e in m["elements"] if e.get("name") == "knob"]
        self.assertEqual(len(knobs), 6)
        self.assertTrue(all(k["from"][1] == gen_gear.CH for k in knobs))          # 顶部面板
        front = [e for e in m["elements"] if e.get("name") == "front"][0]
        f = Image.open(tex_path(m["textures"][front["faces"]["north"]["texture"][1:]])).convert("RGB")
        self.assertGreaterEqual(sum(1 for c in f.getdata() if c == gen_gear.PIPING), 60)   # Voxley + 滚边
        t = Image.open(tex_path(m["textures"][front["faces"]["up"]["texture"][1:]])).convert("RGB")
        self.assertGreaterEqual(sum(1 for c in t.getdata() if c == gen_gear.AC_INK), 40)   # AV-30 TOP BOOST
        with open(os.path.join(A, "blockstates", "amp_combo_ac.json"), encoding="utf-8") as fh:
            self.assertEqual(len(json.load(fh)["variants"]), 4)

    def test_jack_matches_model(self):
        """Java 里输入插口的 x（0.92 → 14.7）落在模型最左侧插孔上（朝北模型 x 大 = 观众左）。"""
        for rel in ("block/amp_combo_twin", "block/amp_combo_ac"):
            xs = [(e["from"][0], e["to"][0]) for e in load(rel)["elements"] if e.get("name") == "jack"]
            self.assertTrue(any(a <= 0.92 * 16 <= b for a, b in xs), (rel, xs))
        xs = [(e["from"][0], e["to"][0]) for e in load("block/amp_head_brit")["elements"] if e.get("name") == "jack"]
        self.assertTrue(any(a <= 0.906 * 16 <= b for a, b in xs), xs)

    def test_no_real_names(self):
        for name in [gen_gear.AC_BRAND, gen_gear.AC_MODEL]:
            for bad in ("VOX", "AC30", "AC-30", "PHASE 90", "MU-TRON"):
                self.assertNotIn(bad, name.upper().replace("VOXLEY", ""), name)


class GenGearBatch3Test(unittest.TestCase):
    """第 4c 期第 3 批：失真、法兹、降噪、高增益箱头 + 箱体。"""
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_pedals(self):
        for p, ink in (("pedal_gnawer_ds", (242, 242, 242)), ("pedal_grizzly_fz", (176, 28, 30)), ("pedal_quietus_ng", (30, 30, 38))):
            m = load(f"item/{p}")
            self.assertEqual(len([e for e in m["elements"] if e.get("name") == "knob"]), 3, p)
            self.assertEqual(len([e for e in m["elements"] if e.get("name") == "jack"]), 2, p)
            top = [e for e in m["elements"] if e.get("name") == "enclosure"][0]
            img = Image.open(tex_path(m["textures"][top["faces"]["up"]["texture"][1:]])).convert("RGB")
            self.assertGreaterEqual(sum(1 for c in img.getdata() if c == ink), 40, p)

    def test_head_and_cab(self):
        for rel in ("block/amp_head_recto", "block/cabinet_recto_412"):
            m = load(rel)
            for e in m["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(0 <= v <= 16, (rel, e.get("name"), v))
            front = [e for e in m["elements"] if e.get("name") == "front"][0]
            img = Image.open(tex_path(m["textures"][front["faces"]["north"]["texture"][1:]])).convert("RGB")
            self.assertGreaterEqual(sum(1 for c in img.getdata() if c == gen_gear.LOGO), 60, rel)
            for ref in m["textures"].values():
                self.assertTrue(os.path.exists(tex_path(ref)[:-4] + "_s.png"), ref)
        head = load("block/amp_head_recto")
        self.assertEqual(len([e for e in head["elements"] if e.get("name") == "knob"]), 6)
        xs = [(e["from"][0], e["to"][0]) for e in head["elements"] if e.get("name") == "jack"]
        self.assertTrue(any(a <= 0.906 * 16 <= b for a, b in xs), xs)       # 与英式箱头同一个插口

    def test_cab_same_shape_as_brit(self):
        """箱体外壳与英式一致：叠放/音箱线连接的判断不依赖型号。"""
        a = [e for e in load("block/cabinet_brit_412")["elements"] if e.get("name") == "front"][0]
        b = [e for e in load("block/cabinet_recto_412")["elements"] if e.get("name") == "front"][0]
        self.assertEqual((a["from"], a["to"]), (b["from"], b["to"]))

    def test_no_real_names(self):
        for name in (gen_gear.RECTO_BRAND, gen_gear.RECTO_MODEL, "GNAWER GR-1", "GRIZZLY GZ-2", "QUIETUS NG-2"):
            for bad in ("MESA", "RECTIFIER", "BOOGIE", "RAT", "MUFF", "PROCO", "ELECTRO", "BOSS"):
                self.assertNotIn(bad, name.upper().replace("RECTRON", ""), name)


class GenGearBatch4Test(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_rockvault(self):
        m = load("block/amp_head_rockvault")
        for e in m["elements"]:
            for v in e["from"] + e["to"]:
                self.assertTrue(0 <= v <= 16, (e.get("name"), v))
        self.assertEqual(len([e for e in m["elements"] if e.get("name") == "knob"]), 6)
        front = [e for e in m["elements"] if e.get("name") == "front"][0]
        img = Image.open(tex_path(m["textures"][front["faces"]["north"]["texture"][1:]])).convert("RGB")
        data = list(img.getdata())
        self.assertGreaterEqual(sum(1 for c in data if c == gen_gear.RV_ORANGE), 30)     # Clementine
        self.assertGreaterEqual(sum(1 for c in data if c == gen_gear.RECTO_INK), 40)     # ROCKVAULT 50
        xs = [(e["from"][0], e["to"][0]) for e in m["elements"] if e.get("name") == "jack"]
        self.assertTrue(any(a <= 0.906 * 16 <= b for a, b in xs), xs)
        for bad in ("ORANGE", "ROCKERVERB"):
            self.assertNotIn(bad, (gen_gear.RV_BRAND + gen_gear.RV_MODEL).upper())


def panel(dev):
    out = {"knob": []}
    with open(os.path.join(A, "panels", dev + ".txt"), encoding="utf-8") as f:
        for line in f:
            k, *rest = line.split()
            if k == "knob":
                out["knob"].append(rest)
            else:
                out[k] = rest
    return out


class GenGearPanelTest(unittest.TestCase):
    """第 5 期：界面面板布局与模型一致（同一张贴图、旋钮在同一位置、参数下标齐全）。"""
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def _centres(self, rel, axis):
        return sorted(((e["from"][0] + e["to"][0]) / 2, (e["from"][axis] + e["to"][axis]) / 2)
                      for e in load(rel)["elements"] if e.get("name") == "knob")

    def test_pedal_panels_match_models(self):
        for p in gen_gear.PEDALS:
            pl, m = panel(p["id"]), load(f"item/{p['id']}")
            top = [e for e in m["elements"] if e.get("name") == "enclosure"][0]
            self.assertEqual(pl["texture"][0], m["textures"][top["faces"]["up"]["texture"][1:]], p["id"])
            got = sorted((gen_gear.X1 - float(k[0]) / 8, gen_gear.Z1 - float(k[1]) / 8) for k in pl["knob"])
            self.assertEqual(got, self._centres(f"item/{p['id']}", 2), p["id"])
            self.assertEqual(sorted(int(k[3]) for k in pl["knob"]), list(range(len(pl["knob"]))))
            self.assertIn("switch", pl)
            self.assertIn("led", pl)
        self.assertIn("screen", panel("pedal_truenote_tu"))

    def test_amp_panels_match_models(self):
        cases = {"amp_head_brit": (lambda u, v: (15.5 - u, 7 - v), 1, "north"),
                 "amp_head_recto": (lambda u, v: (15.5 - u, 7 - v), 1, "north"),
                 "amp_head_rockvault": (lambda u, v: (15.5 - u, 7 - v), 1, "north"),
                 "amp_combo_twin": (lambda u, v: (16 - u, gen_gear.CH - v), 1, "north"),
                 "amp_combo_ac": (lambda u, v: (16 - u, gen_gear.CZ1 - v), 2, "up")}
        for dev, (to_model, axis, face) in cases.items():
            pl, m = panel(dev), load(f"block/{dev}")
            front = [e for e in m["elements"] if e.get("name") == "front"][0]
            self.assertEqual(pl["texture"][0], m["textures"][front["faces"][face]["texture"][1:]], dev)
            got = sorted(to_model(float(k[0]) / 8, float(k[1]) / 8) for k in pl["knob"])
            self.assertEqual(got, self._centres(f"block/{dev}", axis), dev)
            self.assertEqual(sorted(int(k[3]) for k in pl["knob"]), [0, 1, 2, 3, 4, 5], dev)
            self.assertTrue(all(k[4] != "-" for k in pl["knob"]), dev)


class GenGearRestTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_board_inside_block(self):
        for e in load("block/pedalboard_small")["elements"]:
            for v in e["from"] + e["to"]:
                self.assertTrue(0 <= v <= 16, (e.get("name"), v))

    def test_restyled_use_gear_textures(self):
        for rel in ("block/pedalboard_small", "block/wireless_receiver", "item/instrument_cable_3m",
                    "item/instrument_cable_6m", "item/patch_cable", "item/speaker_cable"):
            refs = [r for r in load(rel)["textures"].values()]
            self.assertTrue(all(r.startswith("riffcraft:item/gear/gen/") for r in refs), rel)

    def test_all_texture_refs_exist(self):
        """所有 riffcraft 模型引用的 riffcraft 贴图都存在（重跑后不留悬空引用）。"""
        root = os.path.join(A, "models")
        for d, _, files in os.walk(root):
            for f in files:
                with open(os.path.join(d, f), encoding="utf-8") as fh:
                    m = json.load(fh)
                for ref in m.get("textures", {}).values():
                    if ref.startswith("riffcraft:"):
                        self.assertTrue(os.path.exists(tex_path(ref)), (f, ref))



class GenDeskTest(unittest.TestCase):
    """J3 录音台整套（§18）：2 宽 × 2 高；J2 的 4 轨机原样居中坐在 0.75 m 高的录音桌上，两侧各一只同倍数放大的监听音箱。"""
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    @staticmethod
    def set_elements():
        """四格的模型拼回整套坐标系。"""
        out = []
        for i, c in enumerate(gear.SHAPES["DESK"]):
            o = gear.cell_origin(c)
            for e in load(f"block/recording_desk_cell{i}")["elements"]:
                out.append(gear._translate(e, o))
        return out

    def test_desk_set_cells(self):
        for i in range(4):
            for e in load(f"block/recording_desk_cell{i}")["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(0 <= v <= 16, (i, e))
        els = self.set_elements()
        lo = [min(min(e["from"][k], e["to"][k]) for e in els) for k in range(3)]
        hi = [max(max(e["from"][k], e["to"][k]) for e in els) for k in range(3)]
        self.assertLessEqual(hi[0] - lo[0], 32)
        self.assertLessEqual(hi[1] - lo[1], 32)
        self.assertLessEqual(hi[2] - lo[2], 16)
        for ref in load("block/recording_desk_cell0")["textures"].values():
            path = tex_path(ref)
            self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), ref)
        self.assertTrue(load("item/recording_desk")["elements"])        # 物品显示整套

    def test_desk_enlarged_scale(self):
        import gen_desk
        self.assertTrue(abs(419 / gen_desk.MM_PER_UNIT - 16) <= 0.5)
        els = gen_desk.set_elements()
        top = [e for e in els if e.get("name") == "table_top"]
        self.assertEqual(max(e["to"][1] for e in top), 12)                # 桌面 0.75 m
        # 4 轨机：J2 的几何逐元素相同，只平移到整套正中、坐在桌面上
        j2 = gen_desk.four_track_elements()
        xs = [v for e in j2 for v in (e["from"][0], e["to"][0])]
        self.assertTrue(abs(max(xs) - min(xs) - 16) <= 0.5)
        moved = [gear._translate(e, gen_desk.FOUR_TRACK_OFFSET) for e in j2]
        for e in moved:
            self.assertIn(e, els, e.get("name"))
        mx = [v for e in moved for v in (e["from"][0], e["to"][0])]
        self.assertEqual(min(mx) + max(mx), 0)                           # 左右居中
        self.assertEqual(min(e["from"][1] for e in moved), 12)            # 坐在桌面上
        # 音箱：约 6.5 宽 × 10 高，左右各一只，贴着桌面两端
        for side, edge in (("speaker_l", 16), ("speaker_r", -16)):
            sp = [e for e in els if e.get("name", "").startswith(side)]
            self.assertTrue(sp, side)
            x0, x1 = min(e["from"][0] for e in sp), max(e["to"][0] for e in sp)
            y0, y1 = min(e["from"][1] for e in sp), max(e["to"][1] for e in sp)
            self.assertTrue(abs(x1 - x0 - 6.5) <= 0.5, (side, x0, x1))
            self.assertTrue(abs(y1 - y0 - 10) <= 0.5, (side, y0, y1))
            self.assertEqual(y0, 12)
            self.assertIn(edge, (x0, x1))

    def test_desk_multipart_lamps(self):
        with open(os.path.join(A, "blockstates", "recording_desk.json"), encoding="utf-8") as f:
            bs = json.load(f)
        self.assertIn("multipart", bs)
        mp = bs["multipart"]
        want = [({"playing": "true"}, "desk_lamp_play_on"), ({"playing": "false"}, "desk_lamp_play_off"),
                ({"rec": "recording"}, "desk_lamp_rec_on"), ({"rec": "off|count_in|uploading"}, "desk_lamp_rec_off"),
                ({}, "desk_lamp_amber_off")]
        for f in gear.FACINGS:
            for cond, part in want:
                when = {"facing": f, "cell": "0"} | cond
                hits = [m for m in mp if m["when"] == when and m["apply"]["model"] == f"riffcraft:part/{part}"]
                self.assertEqual(len(hits), 1, (f, cond, part))
        for part in ("desk_lamp_play_on", "desk_lamp_rec_on", "desk_lamp_amber_on"):
            els = load(f"part/{part}")["elements"]
            self.assertTrue(els and all(e.get("neoforge_data", {}).get("block_light") == 15 for e in els), part)
        for part in ("desk_lamp_play_off", "desk_lamp_rec_off", "desk_lamp_amber_off"):
            self.assertFalse(any("neoforge_data" in e for e in load(f"part/{part}")["elements"]), part)

    def test_desk_parts_json(self):
        with open(os.path.join(A, "riffcraft_parts", "recording_desk.json"), encoding="utf-8") as f:
            parts = json.load(f)
        self.assertEqual(len(parts["reel_pivots"]), 2)
        self.assertEqual(len(parts["meters"]), 6)
        for m in parts["meters"]:
            self.assertEqual(len(m["origin"]), 3)
            self.assertEqual(len(m["step"]), 3)
            self.assertGreater(m["count"], 0)
        for part in ("desk_reel", "desk_meter_g", "desk_meter_y", "desk_meter_r"):
            self.assertTrue(load(f"part/{part}")["elements"], part)

    def test_desk_meter_leds_match_java(self):
        # 与 DeskVisualsTest.ledsKeepTheColourBands 同一张表：8 段的 5 绿 / 2 黄 / 1 红落在模型灯的颜色带上
        import gen_desk
        self.assertEqual([gen_desk.meter_leds(s, 33, 21, 28) for s in range(9)], [0, 4, 8, 13, 17, 21, 25, 28, 33])
        m = gen_desk.METER_ORIGINS[0]
        self.assertEqual(gen_desk.meter_leds(5, m["count"], m["yellow_from"], m["red_from"]), m["yellow_from"])
        self.assertEqual(gen_desk.meter_leds(7, m["count"], m["yellow_from"], m["red_from"]), m["red_from"])

    def test_desk_animated_preview_scenes(self):
        import preview_sets
        preview_sets._load_modules()
        scenes = {s["name"]: s for s in preview_sets.SETS["desk"]["scenes"]}
        for n in ("anim_play", "anim_countin", "anim_upload"):
            names = [p for p, _ in scenes[n]["parts"]]
            self.assertEqual(names.count("desk_reel"), 2, n)
            self.assertTrue(any(p.startswith("desk_meter_r") for p in names), n)
        self.assertIn("desk_lamp_rec_on", [p for p, _ in scenes["anim_countin"]["parts"]])
        self.assertIn("desk_lamp_amber_on", [p for p, _ in scenes["anim_upload"]["parts"]])
        self.assertNotIn("desk_lamp_rec_on", [p for p, _ in scenes["anim_play"]["parts"]])

    def test_desk_loot_main_only(self):
        import gen_data
        t = gen_data.loot_tables()["recording_desk"]
        self.assertIn({"condition": "minecraft:block_state_property", "block": "riffcraft:recording_desk",
                       "properties": {"cell": "0"}}, t["pools"][0]["conditions"])


class DiscItemsTest(unittest.TestCase):
    """J3 空白唱片 / 母带唱片：原版风格 16×16 物品贴图（外形和原版唱片一致，只换标签和边）。
    母带唱片的标签是单独的灰度层（layer1，按标签颜色染色，§19）；默认红染色后要和用户认可的贴图一致。"""
    FIXTURES = os.path.join(HERE, "fixtures")

    @classmethod
    def setUpClass(cls):
        import gen_accessories
        cls.G = gen_accessories
        gen_accessories.disc_items()
        cls.img = {n: Image.open(os.path.join(A, "textures", "item", "disc", n + ".png")).convert("RGBA")
                   for n in ("blank_disc", "master_disc", "master_disc_label")}
        cls.master = gen_accessories.compose_disc(cls.img["master_disc"], cls.img["master_disc_label"],
                                                  gen_accessories.LABEL_DEFAULT)

    def approved(self, n):
        return Image.open(os.path.join(self.FIXTURES, n + "_approved.png")).convert("RGBA")

    def test_textures_16x16(self):
        for n, im in self.img.items():
            self.assertEqual(im.size, (16, 16), n)

    def test_item_models(self):
        self.assertEqual(load("item/blank_disc"), {"parent": "minecraft:item/generated",
                                                   "textures": {"layer0": "riffcraft:item/disc/blank_disc"}})
        # item/generated 的 layerN 就是 tintindex N：layer1 = 标签，由物品颜色染
        self.assertEqual(load("item/master_disc"), {"parent": "minecraft:item/generated",
                                                    "textures": {"layer0": "riffcraft:item/disc/master_disc",
                                                                 "layer1": "riffcraft:item/disc/master_disc_label"}})

    def test_vanilla_silhouette(self):
        # 原版唱片的外形：x 0–14、y 3–12 的扁椭圆（倾斜着看的唱片），左右以 x=7 对称
        for n, im in (("blank_disc", self.img["blank_disc"]), ("master_disc", self.img["master_disc"])):
            box = im.getchannel("A").getbbox()
            self.assertEqual(box, (0, 3, 15, 13), n)
            for y in range(16):
                for x in range(15):
                    self.assertEqual(im.getpixel((x, y))[3] > 0, im.getpixel((14 - x, y))[3] > 0, (n, x, y))
        self.assertEqual(list(self.img["blank_disc"].getchannel("A").getdata()),
                         list(self.img["master_disc"].getchannel("A").getdata()))

    def test_label_layer_is_grayscale_inside_disc(self):
        lab, base = self.img["master_disc_label"], self.img["master_disc"]
        n = 0
        for y in range(16):
            for x in range(16):
                r, g, b, a = lab.getpixel((x, y))
                if a:
                    n += 1
                    self.assertEqual(a, 255)
                    self.assertTrue(r == g == b, (x, y))
                    self.assertGreater(base.getpixel((x, y))[3], 0, (x, y))   # 标签在唱片里面
        self.assertGreaterEqual(n, 6)

    def test_default_red_matches_approved(self):
        # 用户认可的贴图（tools/fixtures，取自提交 78a4d49）逐像素对比，误差 ±8
        for name, got in (("master_disc", self.master), ("blank_disc", self.img["blank_disc"])):
            ref = self.approved(name)
            for y in range(16):
                for x in range(16):
                    p, q = got.getpixel((x, y)), ref.getpixel((x, y))
                    self.assertEqual(p[3] > 0, q[3] > 0, (name, x, y))
                    if q[3]:
                        self.assertTrue(all(abs(a - b) <= 8 for a, b in zip(p[:3], q[:3])), (name, x, y, p, q))

    def test_label_colours(self):
        self.assertEqual(len(self.G.LABEL_COLORS), 16)
        self.assertEqual(self.G.LABEL_COLORS["red"], self.G.LABEL_DEFAULT)
        self.assertEqual(self.G.LABEL_DEFAULT, (206, 44, 44))   # 与 Java LabelColors.DEFAULT_RGB = 0xCE2C2C 一致
        # 其余是提亮后的原版染料色，和 Java LabelColorsTest.tableMatchesPythonGenerator 是同一张表
        expected = [0xF9FFFE, 0xFF831E, 0xE95BDD, 0x44D1FF, 0xFFD93D, 0x96E924, 0xFF92B2, 0x7D8B90,
                    0xB8B8B1, 0x1AB7B7, 0xA03AD7, 0x4650C7, 0x99623A, 0x6E911A, 0xCE2C2C, 0x545460]
        self.assertEqual([((r << 16) | (g << 8) | b) for r, g, b in self.G.LABEL_COLORS.values()], expected)
        for n, v in self.G.VANILLA_DYES.items():
            got, van = self.G.LABEL_COLORS[n], ((v >> 16) & 255, (v >> 8) & 255, v & 255)
            if n != "red":
                self.assertTrue(all(a >= b for a, b in zip(got, van)), n)   # 不比原版暗

    def test_label_colors_json_for_java(self):
        # Java 的 LabelColorsTest.tableMatchesPythonGeneratorFile 读这个文件和 LabelColors.DYES 比：两张表靠它对上
        path = os.path.join(HERE, "..", "common", "src", "test", "resources", "label_colors.json")
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
        self.assertEqual(data, {n: "#%02X%02X%02X" % c for n, c in self.G.LABEL_COLORS.items()})

    def test_label_and_rim_colours(self):
        def red(p):
            return p[3] and p[0] > 120 and p[0] > 2 * p[1] and p[0] > 2 * p[2]

        def gold(p):
            return p[3] and p[0] > 120 and p[1] > 80 and p[2] < p[1] * 0.6

        px = {"master_disc": list(self.master.getdata()), "blank_disc": list(self.img["blank_disc"].getdata())}
        self.assertGreaterEqual(sum(map(red, px["master_disc"])), 6)       # 红色标签
        self.assertEqual(sum(map(red, px["blank_disc"])), 0)
        self.assertGreaterEqual(sum(map(gold, px["master_disc"])), 20)     # 一道金边
        self.assertEqual(sum(map(gold, px["blank_disc"])), 0)
        light = [p for p in px["blank_disc"] if p[3] and min(p[:3]) > 150]   # 素色（浅色纸）标签
        self.assertGreaterEqual(len(light), 6)

if __name__ == "__main__":
    unittest.main()
