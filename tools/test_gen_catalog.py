import os
import re
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_catalog as C  # noqa: E402

SMALL = [
    {"id": "telecastor", "brand": {"zh_cn": "Fendrix", "en_us": "Fendrix"}, "model": {"zh_cn": "Telecastor", "en_us": "Telecastor"},
     "kind": "electric", "body": "t_type", "tagline": {"zh_cn": "x", "en_us": "x"}, "specs": {},
     "colors": [{"id": "black", "zh_cn": "黑", "en_us": "Black", "rgb": [20, 20, 20]},
                {"id": "butterscotch", "zh_cn": "奶油金", "en_us": "Butterscotch", "rgb": [230, 190, 110]}]},
    {"id": "stratoblaster", "brand": {"zh_cn": "Fendrix", "en_us": "Fendrix"}, "model": {"zh_cn": "Stratoblaster", "en_us": "Stratoblaster"},
     "kind": "electric", "body": "s_type", "tagline": {"zh_cn": "x", "en_us": "x"}, "specs": {},
     "colors": [{"id": "black", "zh_cn": "黑", "en_us": "Black", "rgb": [20, 20, 20]},
                {"id": "white", "zh_cn": "白", "en_us": "White", "rgb": [240, 240, 230]}]},
]

REAL_BRANDS = (r"\b(fender|gibson|ibanez|prs|esp|jackson|gretsch|rickenbacker|yamaha|martin|taylor|mojolnir|gilmore"
               r"|custom 24|fireglo|jetglo|mapleglo|tune-o-matic|les paul|stratocaster|telecaster|jazzmaster|jaguar)\b")


class GenCatalogTest(unittest.TestCase):
    def test_item_ids(self):
        self.assertEqual(C.item_ids(SMALL), ["guitar_telecastor_black", "guitar_telecastor_butterscotch",
                                             "guitar_stratoblaster_black", "guitar_stratoblaster_white"])

    def test_duplicate_ids_rejected(self):
        dup = [dict(SMALL[0], colors=[SMALL[0]["colors"][0], SMALL[0]["colors"][0]])]
        with self.assertRaises(ValueError) as e:
            C.item_ids(dup)
        self.assertIn("guitar_telecastor_black", str(e.exception))

    def test_lang_name(self):
        self.assertEqual(C.lang_entries(SMALL, "zh_cn")["item.riffcraft.guitar_telecastor_black"], "Fendrix Telecastor · 黑")

    def test_real_catalog(self):
        cat = C.load_catalog(C.CATALOG_PATH)
        self.assertEqual(len(cat), 23)
        stage = [m for m in cat if m["id"] == "stage_t"][0]
        self.assertEqual(len(stage["colors"]), 5)
        self.assertIn("guitar_modern_t_eco_matte_black_gold", C.item_ids(cat))
        for lang in ("zh_cn", "en_us"):
            for k, v in C.lang_entries(cat, lang).items():
                self.assertIsNone(re.search(REAL_BRANDS, v, re.I), f"{k}: {v}")

    def test_every_model_has_tagline_and_specs(self):
        for m in C.load_catalog(C.CATALOG_PATH):
            for lang in ("zh_cn", "en_us"):
                self.assertTrue(m["tagline"][lang], m["id"])
            self.assertGreaterEqual(len(m["specs"]), 5, m["id"])


    def test_duplicate_model_ids_rejected(self):
        with self.assertRaises(ValueError) as e:
            C.item_ids([SMALL[0], dict(SMALL[1], id="telecastor", colors=[dict(SMALL[1]["colors"][1], id="white")])])
        self.assertIn("duplicate model id: telecastor", str(e.exception))

    def test_failed_generation_keeps_existing_java(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "GeneratedCatalog.java")
            with open(path, "w") as f:
                f.write("old content")
            dup = [dict(SMALL[0], colors=[SMALL[0]["colors"][0], SMALL[0]["colors"][0]])]
            with self.assertRaises(ValueError):
                C.write_java(path, dup)
            with open(path) as f:
                self.assertEqual("old content", f.read())


class StrapPinsTest(unittest.TestCase):
    def test_strap_pins_present(self):
        from models import outlines as O
        for name, meta in O.BODY_META.items():
            if name not in O._BODIES:
                continue
            pins = meta.get("strap_pins_mm")
            self.assertIsNotNone(pins, name)
            self.assertEqual(len(pins), 2, name)
            ys = [p[1] for p in O._BODIES[name]]
            for x, y in pins:
                self.assertTrue(min(ys) - 3 <= y <= max(ys) + 3, (name, x, y))

    def test_java_has_strap_pins(self):
        src = C.java_source(C.load_catalog())
        import re
        rows = [l for l in src.splitlines() if "new GuitarEntry(" in l]
        self.assertTrue(rows)
        for l in rows:
            m = re.search(r"new float\[\]\{([^}]*)\}", l)
            self.assertIsNotNone(m, l)
            self.assertEqual(len(m.group(1).split(",")), 4, l)

    def test_java_file_is_current(self):
        """仓库里的 GeneratedCatalog.java 与目录、轮廓一致（改了轮廓却没重新生成时，背带会挂偏）。"""
        with open(C.JAVA_OUT, encoding="utf-8") as f:
            self.assertEqual(f.read(), C.java_source(C.load_catalog()), "请重新运行 python3 tools/gen_catalog.py")

    def test_pickup_voice(self):
        """每个型号都有琴桥拾音器类型（Java 的 PickupVoice id）。"""
        want = {"stratoblaster": "single", "telecastor": "single", "jazzmeister": "p90", "lespole_std": "humbucker",
                "eclipse": "active", "whitefalkon": "filtertron", "rick33": "single", "pacifico": "humbucker",
                "modern_t_eco": "humbucker", "md28": "piezo", "t814ce": "piezo", "custom24": "humbucker"}
        cat = {m["id"]: m for m in C.load_catalog()}
        for mid, pv in want.items():
            self.assertEqual(C.pickup_voice(cat[mid]), pv, mid)
        for m in cat.values():
            self.assertIn(C.pickup_voice(m), ("single", "p90", "humbucker", "active", "filtertron", "piezo"), m["id"])
        src = C.java_source(C.load_catalog())
        self.assertIn('"stratoblaster", "sunburst3", false, "s_type"', src)
        self.assertRegex(src, r'new GuitarEntry\("guitar_stratoblaster_sunburst3".*"single"\)')


if __name__ == "__main__":
    unittest.main()
