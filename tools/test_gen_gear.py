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


# J2 4 轨机已认可的两扇显示窗（电平表窗、计数器窗）：模型上标了满亮度（暗处也看得见暗色灯段），
# 但贴图是玻璃（_s 不带自发光），光影下不发光。是 J2 的既有外观，不在 Task 6 改动范围内。
J2_DIM_WINDOWS = {"meter", "counter"}


def gen_desk_field_w():
    import gen_desk
    return gen_desk.SIGN_FIELD_W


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
                ({}, "desk_lamp_amber_off"),
                # 灯箱：PLAY 亮字、REC 亮字（录音中常亮；预备拍的闪由 BER 画）、上传中琥珀色边框
                ({"playing": "true"}, "desk_sign_play_on"), ({"rec": "recording"}, "desk_sign_rec_on"),
                ({"rec": "uploading"}, "desk_sign_amber_on"),
                # 音箱电源灯：空闲蓝、在放绿、录音红、上传琥珀；预备拍时灭着，由 BER 按拍子闪红
                ({"rec": "off", "playing": "false"}, "desk_spk_led_blue"), ({"rec": "off", "playing": "true"}, "desk_spk_led_green"),
                ({"rec": "recording"}, "desk_spk_led_red"), ({"rec": "uploading"}, "desk_spk_led_amber"),
                ({"rec": "count_in"}, "desk_spk_led_off")]
        for f in gear.FACINGS:
            for cond, part in want:
                when = {"facing": f, "cell": "0"} | cond
                hits = [m for m in mp if m["when"] == when and m["apply"]["model"] == f"riffcraft:part/{part}"]
                self.assertEqual(len(hits), 1, (f, cond, part))
        for part in ("desk_lamp_play_on", "desk_lamp_rec_on", "desk_lamp_amber_on", "desk_sign_play_on", "desk_sign_rec_on",
                     "desk_sign_amber_on", "desk_spk_led_blue", "desk_spk_led_green", "desk_spk_led_red", "desk_spk_led_amber"):
            els = load(f"part/{part}")["elements"]
            self.assertTrue(els and all(e.get("neoforge_data", {}).get("block_light") == 15 for e in els), part)
        for part in ("desk_lamp_play_off", "desk_lamp_rec_off", "desk_lamp_amber_off", "desk_spk_led_off"):
            self.assertFalse(any("neoforge_data" in e for e in load(f"part/{part}")["elements"]), part)
        # 每个状态组合下，音箱电源灯恰好一种（multipart 的条件互斥且不漏）
        import itertools
        leds = [m for m in mp if m["apply"]["model"].startswith("riffcraft:part/desk_spk_led_") and m["when"]["facing"] == "north"]
        for rec, playing in itertools.product(("off", "count_in", "recording", "uploading"), ("true", "false")):
            props = {"facing": "north", "cell": "0", "rec": rec, "playing": playing}
            hit = [m for m in leds if all(props[k] in v.split("|") for k, v in m["when"].items())]
            self.assertEqual(len(hit), 1, (rec, playing))
        # 静态几何里不再有常亮的音箱灯（颜色跟状态走）
        self.assertFalse([e for e in self.set_elements() if e.get("name", "").endswith("_led")])

    def test_desk_sign(self):
        """灯箱：桌子后部正中、4 轨机后面，立在短杆上伸进上排格子；整套体积之内；两块字区 REC（左）/ PLAY（右）。"""
        import gen_desk
        els = gen_desk.set_elements()
        sign = [e for e in els if e.get("name", "").startswith("sign")]
        pole = [e for e in els if e.get("name", "").startswith("sign_pole")]
        self.assertTrue(sign and pole)
        for e in sign:
            for k, (lo, hi) in enumerate(((-16, 16), (0, 32), (0, 16))):
                self.assertTrue(lo <= e["from"][k] <= hi and lo <= e["to"][k] <= hi, e)
        box = [e for e in sign if e["name"] == "sign_box"][0]
        self.assertEqual(box["from"][0] + box["to"][0], 0, "centred")
        self.assertGreater(box["from"][1], 16.5, "above the 4-track's meter bridge, in the upper cells")
        self.assertGreaterEqual(box["from"][2], 12.5, "at the back of the table")
        self.assertLessEqual(box["to"][1], 12 + gen_desk.SPEAKER_H + 4, "a short stand, not a tower")
        self.assertGreaterEqual(box["to"][0] - box["from"][0], 12, "wide enough to read from ~8 blocks")
        self.assertEqual(min(e["from"][1] for e in pole), 12, "stands on the table")
        # 两块字区：REC 在观众左手边（+x），PLAY 在右手边
        rec, play = gen_desk.SIGN_FIELDS["rec"], gen_desk.SIGN_FIELDS["play"]
        self.assertGreater(rec[0], play[0])
        # 亮字部件贴在灯箱正面前面（z 更小），盖住对应字区
        front = box["from"][2]
        for name, field in (("desk_sign_rec_on", rec), ("desk_sign_play_on", play)):
            (e,) = load(f"part/{name}")["elements"]
            self.assertLess(e["to"][2], front + 1e-6, name)
            self.assertGreaterEqual(e["to"][2], front - 0.1, name)
            self.assertEqual(sorted((e["from"][0], e["to"][0])), sorted(field[:2]), name)
        amber = load("part/desk_sign_amber_on")["elements"]
        self.assertGreaterEqual(len(amber), 4, "a frame around the sign")

    def test_desk_pbr(self):
        """LabPBR（与别的方块同一套）：录音台用到的每张贴图都有同尺寸的 _n / _s；发光元素的 _s alpha 带自发光
        （< 255），不发光的不带；灯箱杆是金属（_s G ≥ 230），灯箱外壳是塑料，字区是玻璃 / 发光。"""
        models = [f"block/recording_desk_cell{i}" for i in range(4)] + ["item/recording_desk"]
        models += ["part/" + f[:-5] for f in os.listdir(os.path.join(A, "models", "part")) if f.startswith("desk_")]

        def maps(ref):
            base = tex_path(ref)
            img = Image.open(base)
            n, s = Image.open(base[:-4] + "_n.png"), Image.open(base[:-4] + "_s.png")
            self.assertEqual(n.size, img.size, ref)
            self.assertEqual(s.size, img.size, ref)
            return img.convert("RGBA"), s.convert("RGBA")

        def opaque_s(ref, uv=None):
            img, s = maps(ref)
            px, sp = img.load(), s.load()
            w, h = img.size
            if uv is None:
                x0, y0, x1, y1 = 0, 0, w, h
            else:
                us, vs = sorted((uv[0], uv[2])), sorted((uv[1], uv[3]))
                x0, x1 = max(0, int(us[0] * w / 16)), min(w, max(int(us[0] * w / 16) + 1, int(us[1] * w / 16)))
                y0, y1 = max(0, int(vs[0] * h / 16)), min(h, max(int(vs[0] * h / 16) + 1, int(vs[1] * h / 16)))
            return [sp[x, y] for y in range(y0, y1) for x in range(x0, x1) if px[x, y][3]]

        for m in models:
            model = load(m)
            tex = model["textures"]
            for ref in tex.values():
                maps(ref)
            for e in model["elements"]:
                glow = bool(e.get("neoforge_data"))
                for f in e["faces"].values():
                    ref = tex[f["texture"][1:]]
                    alphas = [c[3] for c in opaque_s(ref, f.get("uv"))]
                    self.assertTrue(alphas, (m, e.get("name")))
                    if glow and e.get("name") not in J2_DIM_WINDOWS:
                        self.assertTrue(any(a < 255 for a in alphas), ("emissive without emission", m, e.get("name")))
        # 材质：杆是金属，灯箱外壳是塑料
        cells = [load(f"block/recording_desk_cell{i}") for i in range(4)]
        for name, metal in (("sign_pole", True), ("sign_box", False)):
            seen = False
            for c in cells:
                for e in c["elements"]:
                    if e.get("name") != name:
                        continue
                    for d, f in e["faces"].items():
                        if name == "sign_box" and d == "north":
                            continue                                    # 正面是字区贴图
                        seen = True
                        greens = {c_[1] for c_ in opaque_s(c["textures"][f["texture"][1:]], f.get("uv"))}
                        self.assertEqual(all(g >= 230 for g in greens), metal, (name, d, greens))
            self.assertTrue(seen, name)
        # 字区：灭着是玻璃（不发光），亮着发光
        self.assertTrue(all(c[3] == 255 for c in opaque_s(load("part/desk_spk_led_off")["textures"]["led"])))
        for part in ("desk_sign_rec_on", "desk_sign_play_on"):
            ref = load(f"part/{part}")["textures"]["field"]
            self.assertTrue(all(c[3] < 255 for c in opaque_s(ref, [0, 0, gen_desk_field_w(), 3])), part)

    def test_desk_sign_text_readable(self):
        """字区贴图：亮着时字和底色对比强；灭着时字仍隐约可见（比底色亮一点）。"""
        import gen_desk
        for key in ("rec", "play"):
            for lit in (True, False):
                img = gen_desk.sign_field_texture(key, lit).convert("RGBA")
                cols = sorted({c[:3] for c in img.getdata() if c[3]}, key=lambda c: sum(c))
                lo, hi = sum(cols[0]), sum(cols[-1])
                self.assertGreater(hi - lo, 300 if lit else 60, (key, lit))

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
        # 与 DeskVisualsTest.meterFill / ledsFillSmoothly 同一套数：−48…0 dB 线性，一颗颗亮
        import gen_desk
        self.assertEqual(gen_desk.meter_fill(1.0), 1.0)
        self.assertAlmostEqual(gen_desk.meter_fill(10 ** (-24 / 20)), 0.5, places=4)
        self.assertEqual(gen_desk.meter_fill(10 ** (-60 / 20)), 0.0)
        self.assertEqual(gen_desk.meter_fill(0.0), 0.0)
        self.assertEqual([gen_desk.meter_leds(f, 33) for f in (0.0, 0.001, 0.5, gen_desk.meter_fill(0.5), 1.0, 1.5)],
                         [0, 1, 17, 29, 33, 33])

    def test_desk_preview_scenes(self):
        import preview_sets
        preview_sets._load_modules()
        spec = preview_sets.SETS["desk"]
        scenes = {s["name"]: s for s in spec["scenes"]}
        self.assertEqual(list(scenes), ["idle", "play", "countin", "rec", "upload"])

        def names(n):
            return [p for p, _ in scenes[n]["parts"]]
        for n in ("play", "countin", "rec", "upload"):
            self.assertEqual(names(n).count("desk_reel"), 2, n)
            self.assertTrue(any(p == "desk_meter_r" for p in names(n)), n)
        self.assertFalse(any(p.startswith("desk_meter") for p in names("idle")))
        # 预备拍：BER 闪亮的那一下（三处红灯）
        for p in ("desk_lamp_rec_on", "desk_sign_rec_on", "desk_spk_led_red"):
            self.assertIn(p, names("countin"))
        self.assertIn("desk_lamp_amber_on", names("upload"))
        self.assertNotIn("desk_sign_rec_on", names("play"))
        self.assertEqual(scenes["countin"]["state"]["rec"], "count_in")
        # 远处看（约 8 格）的那张：四个状态都在
        self.assertEqual(spec["far"]["scenes"], ["idle", "play", "countin", "upload"])

    def test_desk_loot_main_only(self):
        import gen_data
        t = gen_data.loot_tables()["recording_desk"]
        self.assertIn({"condition": "minecraft:block_state_property", "block": "riffcraft:recording_desk",
                       "properties": {"cell": "0"}}, t["pools"][0]["conditions"])


class GenTurntableTest(unittest.TestCase):
    """J3 唱机整套（§16 / §18）：1 宽 × 2 高；直驱唱机放大到正好 1 格宽，坐在 1 格高的 Hi-Fi 柜上。"""
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_cells_in_range_and_pbr(self):
        for i in range(2):
            m = load(f"block/record_player_cell{i}")
            self.assertTrue(m["elements"], i)
            for e in m["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(0 <= v <= 16, (i, e))
            for ref in m["textures"].values():
                path = tex_path(ref)
                self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), ref)
        self.assertTrue(load("item/record_player")["elements"])

    def test_cabinet_is_one_block_high(self):
        import gen_turntable as T
        cab = [e for e in T.set_elements() if max(e["to"][1], e["from"][1]) <= 16]
        self.assertEqual(min(e["from"][1] for e in cab), 0)
        self.assertEqual(max(e["to"][1] for e in cab), 16)
        self.assertEqual(T.CAB_TOP, 16)

    def test_turntable_scale(self):
        import gen_turntable as T
        plinth = [e for e in T.set_elements() if e.get("name") == "plinth"]
        self.assertEqual(len(plinth), 1)
        w = plinth[0]["to"][0] - plinth[0]["from"][0]
        self.assertTrue(abs(w - T.REAL_MM["width"] / T.MM_PER_UNIT) <= 0.5, w)
        self.assertLessEqual(w, 16)
        d = plinth[0]["to"][2] - plinth[0]["from"][2]
        self.assertTrue(abs(d - T.REAL_MM["depth"] / T.MM_PER_UNIT) <= 0.5, d)
        self.assertTrue(abs(T.PLATTER_D - T.REAL_MM["platter"] / T.MM_PER_UNIT) <= 0.5)
        self.assertTrue(abs(T.RECORD_D - T.REAL_MM["record"] / T.MM_PER_UNIT) <= 0.5)
        self.assertTrue(abs(T.ARM_LEN - T.REAL_MM["arm"] / T.MM_PER_UNIT) <= 0.5)
        self.assertEqual(plinth[0]["from"][1], 16.5, "on its feet on top of the cabinet")

    def test_multipart_power_lamp(self):
        with open(os.path.join(A, "blockstates", "record_player.json"), encoding="utf-8") as f:
            mp = json.load(f)["multipart"]
        for fc in gear.FACINGS:
            for i in range(2):
                self.assertEqual(len([m for m in mp if m["when"] == {"facing": fc, "cell": str(i)}]), 1, (fc, i))
            for playing, part in (("true", "turntable_power_on"), ("false", "turntable_power_off")):
                when = {"facing": fc, "cell": "0", "playing": playing}
                hits = [m for m in mp if m["when"] == when and m["apply"]["model"] == f"riffcraft:part/{part}"]
                self.assertEqual(len(hits), 1, (fc, playing))

    def test_parts(self):
        for part in ("turntable_platter", "turntable_disc", "turntable_spindle", "turntable_label", "tonearm",
                     "turntable_power_on", "turntable_power_off"):
            self.assertTrue(load(f"part/{part}")["elements"], part)
            for ref in load(f"part/{part}")["textures"].values():
                path = tex_path(ref)
                self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), (part, ref))
        on = load("part/turntable_power_on")["elements"]
        self.assertTrue(all(e.get("neoforge_data", {}).get("block_light") == 15 for e in on))
        self.assertFalse(any("neoforge_data" in e for e in load("part/turntable_power_off")["elements"]))
        # 发光的电源灯：_s 的 alpha 带自发光（200），灭的不带
        for part, glow in (("turntable_power_on", True), ("turntable_power_off", False)):
            ref = load(f"part/{part}")["textures"]["lamp"]
            s = Image.open(tex_path(ref)[:-4] + "_s.png").convert("RGBA")
            alphas = {c[3] for c in s.getdata()}
            self.assertEqual(200 in alphas, glow, part)
            self.assertEqual(alphas <= {200} if glow else alphas <= {255}, True, (part, alphas))
        # 唱盘、唱片以中心为原点（左右前后对称），唱片躺在唱盘上面
        for part in ("turntable_platter", "turntable_disc"):
            els = [e for e in load(f"part/{part}")["elements"] if e.get("name") in ("platter", "record")]
            xs = [v for e in els for v in (e["from"][0], e["to"][0])]
            zs = [v for e in els for v in (e["from"][2], e["to"][2])]
            self.assertEqual(min(xs) + max(xs), 0, part)
            self.assertEqual(min(zs) + max(zs), 0, part)
        platter_top = max(e["to"][1] for e in load("part/turntable_platter")["elements"] if e.get("name") == "platter")
        disc = load("part/turntable_disc")["elements"]
        self.assertEqual(min(e["from"][1] for e in disc), platter_top)

    def test_only_the_inside_spins(self):
        """用户选"只转标签纹路"：唱盘、唱片的台阶外沿（金边、黑边）不转，转的只有轴和贴在唱片上的标签层。
        标签层是一张平面（只有顶面），不透明的像素都离外沿至少半格，转到任何角度都碰不到台阶外沿；标签上有不对称的印字条，看得出在转。"""
        import gen_turntable as T
        self.assertFalse([e for e in load("part/turntable_platter")["elements"] if e.get("name") == "spindle"],
                         "the spindle spins: it is its own part")
        spindle = load("part/turntable_spindle")["elements"]
        self.assertTrue(all(e["from"][0] + e["to"][0] == 0 and e["from"][2] + e["to"][2] == 0 for e in spindle), "centred on the axis")
        m = load("part/turntable_label")
        els = m["elements"]
        self.assertEqual(len(els), 1)
        e = els[0]
        self.assertEqual(list(e["faces"]), ["up"])
        self.assertEqual(e["from"][1], e["to"][1], "a flat decal")
        record_top = max(x["to"][1] for x in load("part/turntable_disc")["elements"])
        self.assertGreater(e["from"][1], record_top)
        self.assertLess(e["from"][1] - record_top, 0.1, "lies on the record")
        self.assertEqual(e["from"][0] + e["to"][0], 0)
        self.assertEqual(e["from"][2] + e["to"][2], 0)
        img = Image.open(tex_path(m["textures"]["label"])).convert("RGBA")
        n = int(T.RECORD_D * gear.PX)
        c = n / 2
        limit = (T.RECORD_D / 2 - 0.5) * gear.PX
        opaque = [(x, y) for y in range(img.height) for x in range(img.width) if img.getpixel((x, y))[3]]
        self.assertTrue(opaque)
        far = max(((x + 0.5 - c) ** 2 + (y + 0.5 - c) ** 2) ** 0.5 for x, y in opaque)
        self.assertLessEqual(far, limit, "never reaches the stepped rim")
        crop = img.crop((0, 0, n, n))
        self.assertNotEqual(list(crop.getdata()), list(crop.rotate(180).getdata()), "asymmetric: the turning is visible")
        self.assertTrue(any(img.getpixel((x, y))[3] for x, y in opaque if ((x + 0.5 - c) ** 2 + (y + 0.5 - c) ** 2) ** 0.5 > 17),
                        "a groove streak outside the label")

    def test_parts_json(self):
        import gen_turntable as T
        with open(os.path.join(A, "riffcraft_parts", "record_player.json"), encoding="utf-8") as f:
            p = json.load(f)
        for k in ("platterCenter", "armPivot"):
            self.assertEqual(len(p[k]), 3, k)
        self.assertIsInstance(p["armRestDeg"], float)
        self.assertIsInstance(p["armPlayDeg"], float)
        # 放下时针尖落在唱片最外圈（离中心约 GROOVE_START），静止时在唱片外面
        import math
        ax, _, az = p["armPivot"]
        cx, _, cz = p["platterCenter"]

        def tip(deg):
            t = math.radians(deg)
            return math.hypot(ax - T.ARM_LEN * math.sin(t) - cx, az - T.ARM_LEN * math.cos(t) - cz)
        self.assertLess(abs(tip(p["armPlayDeg"]) - T.GROOVE_START), 0.35)
        self.assertGreater(tip(p["armRestDeg"]), T.RECORD_D / 2)

    def test_preview_scenes(self):
        import preview_sets
        preview_sets._load_modules()
        spec = preview_sets.SETS["record_player"]
        scenes = {s["name"]: s for s in spec["scenes"]}
        self.assertEqual(list(scenes), ["empty", "loaded", "playing"])
        names = {n: [p for p, _ in scenes[n]["parts"]] for n in scenes}
        self.assertNotIn("turntable_disc", names["empty"])
        self.assertIn("turntable_disc", names["loaded"])
        self.assertIn("turntable_disc", names["playing"])
        self.assertIn("turntable_label", names["playing"])
        self.assertNotIn("turntable_label", names["empty"])
        for n in names:
            self.assertIn("turntable_spindle", names[n])
        self.assertEqual(scenes["playing"]["state"], {"playing": True})
        refs = [r for r, _ in spec["compare"]]
        self.assertIn("riffcraft:block/recording_desk_cell0", refs)
        self.assertTrue(any("pedal" in r for r in refs))

    def test_loot_main_only_and_recipe(self):
        import gen_data
        t = gen_data.loot_tables()["record_player"]
        self.assertIn({"condition": "minecraft:block_state_property", "block": "riffcraft:record_player",
                       "properties": {"cell": "0"}}, t["pools"][0]["conditions"])
        r = gen_data.gear_recipes()["record_player"]
        self.assertEqual(r["pattern"], ["SIS", "PJP"])
        self.assertEqual({k: v["item"] for k, v in r["key"].items()},
                         {"S": "minecraft:smooth_stone_slab", "I": "minecraft:iron_ingot", "P": "minecraft:oak_planks",
                          "J": "minecraft:jukebox"})


class GenLatheTest(unittest.TestCase):
    """J3 刻录机整套（§16 / §18）：2 宽 × 2 高；机柜按真实高度做满下排，刻纹车床放大到占满台面以上两格。"""
    @classmethod
    def setUpClass(cls):
        gen_gear.main()

    def test_cells_in_range_and_pbr(self):
        for i in range(4):
            m = load(f"block/disc_burner_cell{i}")
            self.assertTrue(m["elements"], i)
            for e in m["elements"]:
                for v in e["from"] + e["to"]:
                    self.assertTrue(0 <= v <= 16, (i, e))
            for ref in m["textures"].values():
                path = tex_path(ref)
                self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), ref)
        self.assertTrue(load("item/disc_burner")["elements"])

    def test_cabinet_is_one_block_high(self):
        import gen_lathe as L
        cab = [e for e in L.set_elements() if e["to"][1] <= 16]
        self.assertEqual(min(e["from"][1] for e in cab), 0)
        self.assertEqual(max(e["to"][1] for e in cab), 16)
        self.assertEqual(L.DECK_Y, 16)

    def test_lathe_scale(self):
        import gen_lathe as L
        self.assertTrue(L.MM_PER_UNIT > 0)
        deck = [e for e in L.set_elements() if e.get("name") == "deck"]
        w = max(e["to"][0] for e in deck) - min(e["from"][0] for e in deck)
        self.assertTrue(abs(w - L.REAL_MM["width"] / L.MM_PER_UNIT) <= 0.5, w)
        self.assertEqual(w, 32, "fills both cells")
        self.assertTrue(abs(L.PLATTER_D - L.REAL_MM["platter"] / L.MM_PER_UNIT) <= 0.5)
        self.assertTrue(abs(L.DISC_D - L.REAL_MM["disc"] / L.MM_PER_UNIT) <= 0.5)

    def test_multipart_lamps(self):
        with open(os.path.join(A, "blockstates", "disc_burner.json"), encoding="utf-8") as f:
            mp = json.load(f)["multipart"]
        for fc in gear.FACINGS:
            for i in range(4):
                self.assertEqual(len([m for m in mp if m["when"] == {"facing": fc, "cell": str(i)}]), 1, (fc, i))
            for active, part in (("true", "lathe_active_on"), ("false", "lathe_active_off")):
                hits = [m for m in mp if m["when"] == {"facing": fc, "cell": "0", "active": active}
                        and m["apply"]["model"] == f"riffcraft:part/{part}"]
                self.assertEqual(len(hits), 1, (fc, active))
            for i in range(4):
                on = [m for m in mp if m["apply"]["model"] == f"riffcraft:part/lathe_progress_{i}_on" and m["when"]["facing"] == fc]
                off = [m for m in mp if m["apply"]["model"] == f"riffcraft:part/lathe_progress_{i}_off" and m["when"]["facing"] == fc]
                self.assertEqual(len(on), 1)
                self.assertEqual(len(off), 1)
                self.assertEqual(set(on[0]["when"]["progress"].split("|")), {str(p) for p in range(i + 1, 5)}, "lit when progress > i")
                self.assertEqual(set(off[0]["when"]["progress"].split("|")), {str(p) for p in range(0, i + 1)})

    def test_parts(self):
        parts = ["lathe_platter", "lathe_disc", "lathe_spin", "lathe_head", "lathe_active_on", "lathe_active_off"]
        parts += [f"lathe_progress_{i}_{s}" for i in range(4) for s in ("on", "off")]
        for part in parts:
            self.assertTrue(load(f"part/{part}")["elements"], part)
            for ref in load(f"part/{part}")["textures"].values():
                path = tex_path(ref)
                self.assertTrue(os.path.exists(path[:-4] + "_n.png") and os.path.exists(path[:-4] + "_s.png"), (part, ref))
        for part in [p for p in parts if p.endswith("_on")]:
            self.assertTrue(all(e.get("neoforge_data", {}).get("block_light") == 15 for e in load(f"part/{part}")["elements"]), part)
            ref = load(f"part/{part}")["textures"]["lamp"]
            alphas = {c[3] for c in Image.open(tex_path(ref)[:-4] + "_s.png").convert("RGBA").getdata()}
            self.assertEqual(alphas, {200}, part)
        for part in [p for p in parts if p.endswith("_off")]:
            self.assertFalse(any("neoforge_data" in e for e in load(f"part/{part}")["elements"]), part)
        # 唱盘、唱片以中心为原点；唱片躺在唱盘上；转的标签层是一张平面
        for part in ("lathe_platter", "lathe_disc"):
            els = load(f"part/{part}")["elements"]
            xs = [v for e in els for v in (e["from"][0], e["to"][0])]
            zs = [v for e in els for v in (e["from"][2], e["to"][2])]
            self.assertEqual(min(xs) + max(xs), 0, part)
            self.assertEqual(min(zs) + max(zs), 0, part)
        top = max(e["to"][1] for e in load("part/lathe_platter")["elements"])
        self.assertEqual(min(e["from"][1] for e in load("part/lathe_disc")["elements"]), top)
        spin = load("part/lathe_spin")["elements"]
        self.assertEqual(len(spin), 1)
        self.assertEqual(list(spin[0]["faces"]), ["up"])

    def test_parts_json(self):
        import gen_lathe as L
        with open(os.path.join(A, "riffcraft_parts", "disc_burner.json"), encoding="utf-8") as f:
            p = json.load(f)
        for k in ("platterCenter", "headFrom", "headTo"):
            self.assertEqual(len(p[k]), 3, k)
        self.assertNotIn("armPivot", p)
        import math
        cx, _, cz = p["platterCenter"]
        r0 = math.hypot(p["headFrom"][0] - cx, p["headFrom"][2] - cz)
        r1 = math.hypot(p["headTo"][0] - cx, p["headTo"][2] - cz)
        self.assertLessEqual(r0, L.DISC_D / 2)
        self.assertGreater(r0, r1)
        self.assertGreater(r1, L.LABEL_R, "stops at the label")
        self.assertEqual(p["headFrom"][1], p["headTo"][1])

    def test_panel(self):
        with open(os.path.join(A, "panels", "disc_burner.txt"), encoding="utf-8") as f:
            lines = f.read().split("\n")
        names = {ln.split()[1] for ln in lines if ln.startswith("rect ")}
        for n in ["export", "status", "progress", "disc"] + [f"swatch{i}" for i in range(16)]:
            self.assertIn(n, names)

    def test_preview_scenes(self):
        import preview_sets
        preview_sets._load_modules()
        spec = preview_sets.SETS["burner"]
        scenes = {s["name"]: s for s in spec["scenes"]}
        self.assertEqual(list(scenes)[:2], ["idle", "exporting"])
        self.assertEqual(scenes["exporting"]["state"], {"active": True, "progress": 2})
        names = {n: [p for p, _ in scenes[n]["parts"]] for n in scenes}
        self.assertIn("lathe_head", names["idle"])
        self.assertIn("lathe_disc", names["exporting"])
        refs = [r for r, _ in spec["compare"]]
        self.assertIn("riffcraft:block/recording_desk_cell0", refs)
        self.assertIn("riffcraft:block/record_player_cell0", refs)

    def test_loot_main_only_and_recipe(self):
        import gen_data
        t = gen_data.loot_tables()["disc_burner"]
        self.assertIn({"condition": "minecraft:block_state_property", "block": "riffcraft:disc_burner",
                       "properties": {"cell": "0"}}, t["pools"][0]["conditions"])
        r = gen_data.gear_recipes()["disc_burner"]
        self.assertEqual(r["pattern"], ["IDI", "RJR", "III"])
        self.assertEqual({k: v["item"] for k, v in r["key"].items()},
                         {"I": "minecraft:iron_ingot", "D": "minecraft:diamond", "R": "minecraft:redstone",
                          "J": "minecraft:jukebox"})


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
