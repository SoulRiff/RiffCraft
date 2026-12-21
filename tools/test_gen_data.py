import json
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_data as D  # noqa: E402
import gen_catalog as C  # noqa: E402

ASSETS = os.path.normpath(os.path.join(HERE, "..", "common", "src", "main", "resources", "assets", "riffcraft"))
LEGACY = {"guitar_st", "guitar_md28", "guitar_gj200", "guitar_t814ce", "pick", "pedal",   # 旧存档专用 / 无物品形态
          "master_disc"}                                                                    # 只能刻录或导入得到


def grid(r):
    """配方的"指纹"：有序配方按格子展开成物品名网格；无序配方按材料多重集。"""
    def name(v):
        if isinstance(v, list):
            return tuple(sorted(x["item"] for x in v))
        return v["item"]
    if r["type"].endswith("shaped"):
        return ("shaped", tuple(tuple(name(r["key"][c]) if c != " " else None for c in row) for row in r["pattern"]))
    return ("shapeless", tuple(sorted(map(str, (name(i) for i in r["ingredients"])))))


class GenDataTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        D.write_all()
        cls.recipes = D.all_recipes()

    def test_every_block_drops(self):
        blocks = [f[:-5] for f in os.listdir(os.path.join(ASSETS, "blockstates"))]
        for b in blocks:
            has = os.path.exists(os.path.join(D.LOOT_DIR, b + ".json"))
            self.assertTrue(has or b in D.CODE_DROP, b)
            self.assertFalse(has and b in D.CODE_DROP, b)       # 代码已经掉落的不能再有掉落表（会掉两份）

    def test_tall_blocks_drop_only_lower_half(self):
        for b in D.TALL_DROP:
            with open(os.path.join(D.LOOT_DIR, b + ".json"), encoding="utf-8") as f:
                conds = json.load(f)["pools"][0]["conditions"]
            self.assertIn({"condition": "minecraft:block_state_property", "block": f"riffcraft:{b}",
                           "properties": {"half": "lower"}}, conds)

    def test_every_item_craftable(self):
        with open(os.path.join(ASSETS, "lang", "en_us.json"), encoding="utf-8") as f:
            lang = json.load(f)
        ids = {k.split(".", 2)[2] for k in lang if k.startswith(("item.riffcraft.", "block.riffcraft.")) and k.count(".") == 2}
        ids -= LEGACY
        made = {r["result"]["id"].split(":")[1] for r in self.recipes.values()}
        self.assertEqual(sorted(ids - made), [])

    def test_monitor_speaker_recipe(self):
        with open(os.path.join(D.RECIPE_DIR, "monitor_speaker.json"), encoding="utf-8") as f:
            r = json.load(f)
        self.assertEqual(r["result"]["id"], "riffcraft:monitor_speaker")
        self.assertIn("monitor_speaker", self.recipes)

    def test_blank_disc_recipe(self):
        with open(os.path.join(D.RECIPE_DIR, "blank_disc.json"), encoding="utf-8") as f:
            r = json.load(f)
        self.assertEqual(grid(r), ("shapeless", ("minecraft:black_dye", "minecraft:black_dye", "minecraft:honeycomb",
                                                 "minecraft:iron_nugget")))
        self.assertEqual(r["result"], {"id": "riffcraft:blank_disc", "count": 2})
        self.assertNotIn("master_disc", self.recipes)

    def test_recipes_unique(self):
        seen = {}
        for name, r in self.recipes.items():
            g = grid(r)
            self.assertNotIn(g, seen, f"{name} 与 {seen.get(g)} 冲突")
            seen[g] = name

    def test_recolor_covers_every_colour_once(self):
        for m in C.load_catalog():
            if len(m["colors"]) < 2:
                continue
            dyes = D.dye_for_colors(m["colors"])
            self.assertEqual(len(set(dyes.values())), len(m["colors"]), m["id"])

    def test_vanilla_ingredients_known(self):
        """只用 1.21.1 原版里确实存在的物品名（防止拼错导致配方加载失败）。"""
        known = set(D.DYES) | {"string", "stick", "redstone", "note_block", "stone_button", "iron_ingot", "iron_nugget", "gold_ingot",
                               "gold_nugget", "copper_ingot", "glass_pane", "glass", "oak_planks", "black_wool", "orange_wool",
                               "black_carpet", "ender_pearl", "leather", "flint", "lapis_lazuli", "chain", "bowl", "fire_charge",
                               "feather", "quartz", "amethyst_shard", "prismarine_shard", "obsidian", "blaze_powder", "white_wool",
                               "glowstone_dust", "kelp", "emerald", "honeycomb", "glow_ink_sac", "nautilus_shell", "repeater",
                               "magma_cream", "snowball", "comparator", "mangrove_planks", "dark_oak_planks", "birch_planks",
                               "bamboo_planks", "crimson_planks", "cherry_planks", "spruce_planks", "black_concrete",
                               "smooth_stone_slab", "jukebox", "diamond"}
        known |= {d + "_dye" for d in D.DYES} | {d + "_wool" for d in D.DYES}

        def items(v):
            if isinstance(v, list):
                for x in v:
                    yield from items(x)
            else:
                yield v["item"]
        for name, r in self.recipes.items():
            vals = r["key"].values() if "key" in r else r["ingredients"]
            for v in vals:
                for i in items(v):
                    ns, path = i.split(":")
                    if ns == "minecraft":
                        self.assertIn(path, known, (name, i))


if __name__ == "__main__":
    unittest.main()
