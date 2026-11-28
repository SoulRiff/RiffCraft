"""吉他的 4 个模型变体（没上弦/上弦 × 没背带/有背带）：状态切换靠 overrides，琴弦/背带部件只出现在对应变体里。"""
import json
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_catalog  # noqa: E402

A = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft"))


def load(name):
    with open(os.path.join(A, "models", "item", name + ".json"), encoding="utf-8") as f:
        return json.load(f)


def names(m):
    return [e.get("name") for e in m["elements"]]


class GuitarVariantTest(unittest.TestCase):
    def test_every_guitar_has_four_variants(self):
        for m in gen_catalog.load_catalog():
            for c in m["colors"]:
                iid = gen_catalog.item_id(m, c)
                base = load(iid)
                preds = [o["predicate"] for o in base["overrides"]]
                self.assertIn({"riffcraft:strung": 1}, preds, iid)
                self.assertIn({"riffcraft:strap": 1}, preds, iid)
                self.assertEqual(base["overrides"][-1]["predicate"], {"riffcraft:strung": 1, "riffcraft:strap": 1}, iid)   # 两个都满足时最后一条胜出
                self.assertNotIn("strings", names(base), iid)
                self.assertNotIn("strap", names(base), iid)
                strung, strap, both = load(iid + "_strung"), load(iid + "_strap"), load(iid + "_strung_strap")
                self.assertGreaterEqual(names(strung).count("strings"), 2, iid)       # 琴颈段 + 琴头段
                self.assertNotIn("strap", names(strung), iid)
                self.assertIn("strap", names(strap), iid)
                self.assertNotIn("strings", names(strap), iid)
                self.assertIn("strings", names(both), iid)
                self.assertIn("strap", names(both), iid)
                for v in (strung, strap, both):
                    self.assertEqual(v["display"], base["display"], iid)            # 手持、展示架上的位置一致
                    self.assertNotIn("overrides", v, iid)

    def test_strap_is_tinted_and_strings_are_planes(self):
        m = load("guitar_stratoblaster_sunburst3_strung_strap")
        for e in m["elements"]:
            if e.get("name") == "strap":
                self.assertTrue(all(f.get("tintindex") == 0 for f in e["faces"].values()))
            if e.get("name") == "strings":
                self.assertEqual(e["from"][2], e["to"][2])                       # 零厚度薄片
                self.assertEqual(set(e["faces"]), {"south", "north"})

    def test_strap_loop_shows_beyond_body(self):
        """背带弧露出琴身低音侧边缘（不然在物品栏和展示架上看不到）。"""
        from models import outlines as O
        from models.guitar import mm
        for mid, cid in (("stratoblaster", "sunburst3"), ("lespole_std", "cherry_burst"), ("md28", "natural")):
            mdl = load(f"guitar_{mid}_{cid}_strap")
            body = gen_catalog_body(mid)
            body_min = mm(min(p[0] for p in O.body(body)), 0)[0]
            strap_min = min(e["from"][0] for e in mdl["elements"] if e.get("name") == "strap")
            self.assertLess(strap_min, body_min - 0.5, mid)

    def test_addon_namespace_generation(self):
        """附属模组用环境变量生成到自己的命名空间：模型/贴图/语言在 myaddon 下，物品属性名仍是 riffcraft:strung / riffcraft:strap，
        不会改动本模组的资源。"""
        import subprocess
        import tempfile
        tmp = tempfile.mkdtemp()
        cat = [dict(m, id="addon_tele", colors=m["colors"][:1]) for m in gen_catalog.load_catalog() if m["id"] == "telecastor"]
        with open(os.path.join(tmp, "g.json"), "w") as f:
            json.dump(cat, f)
        before = sorted(os.listdir(os.path.join(A, "models", "item")))
        env = dict(os.environ, RIFF_MOD_ID="myaddon", RIFF_RESOURCES=os.path.join(tmp, "res"),
                   RIFF_CATALOG=os.path.join(tmp, "g.json"), RIFF_JAVA_OUT="")
        subprocess.run([sys.executable, "-c", "import gen_catalog, gen_guitars; gen_catalog.write_all(); gen_guitars.generate()"],
                       cwd=HERE, env=env, check=True, capture_output=True)
        base = os.path.join(tmp, "res", "assets", "myaddon", "models", "item", "guitar_addon_tele_butterscotch.json")
        with open(base) as f:
            m = json.load(f)
        self.assertEqual(m["overrides"][-1]["predicate"], {"riffcraft:strung": 1, "riffcraft:strap": 1})
        self.assertTrue(m["overrides"][-1]["model"].startswith("myaddon:"))
        self.assertTrue(all(v.startswith("myaddon:") for v in m["textures"].values()))
        with open(os.path.join(tmp, "res", "assets", "myaddon", "lang", "en_us.json")) as f:
            self.assertIn("item.myaddon.guitar_addon_tele_butterscotch", json.load(f))
        self.assertEqual(before, sorted(os.listdir(os.path.join(A, "models", "item"))))


def gen_catalog_body(mid):
    return {m["id"]: m for m in gen_catalog.load_catalog()}[mid]["body"]


if __name__ == "__main__":
    unittest.main()
