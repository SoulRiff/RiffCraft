#!/usr/bin/env python3
"""
生存模式数据：方块掉落表 + 合成配方（全部由这里生成，写到 common/src/main/resources/data/riffcraft/）。
用法：python3 tools/gen_data.py

规则：
- 有代码负责掉落的方块（效果器板、地上的效果器）不写掉落表，避免掉两份；
  两格高的展示方块只有下半格掉落本体。
- 吉他：每个型号一个"造琴"配方（固定图案：拨片位放型号标志物、弦、琴颈木棍、琴身木板 + 红石拾音器/音符盒），
  出该型号第一种配色；换色：任意配色的同型号吉他 + 染料（就近匹配、型号内不重复）→ 对应配色。
- 所有配方的"形状 + 材料"组合唯一（测试检查）。
"""
import json
import os
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_catalog as C  # noqa: E402

MOD = os.environ.get("RIFF_MOD_ID", "riffcraft")
DATA = os.path.normpath(os.path.join(os.environ.get("RIFF_RESOURCES", os.path.join(HERE, "..", "common", "src", "main", "resources")), "data", MOD))
LOOT_DIR = os.path.join(DATA, "loot_table", "blocks")
RECIPE_DIR = os.path.join(DATA, "recipe")

# ------------------------------------------------------------------ 掉落表
SIMPLE_DROP = ["amp_head_brit", "amp_head_recto", "amp_head_rockvault", "cabinet_brit_412", "cabinet_recto_412",
               "amp_combo_twin", "amp_combo_ac", "wireless_receiver", "guitar_wall_hanger", "monitor_speaker"]
TALL_DROP = ["guitar_stand", "guitar_display_case"]      # 两格高：只有下半格掉
MULTI_DROP = ["recording_desk", "record_player", "disc_burner"]        # 多方块（J3）：只有主格（cell=0）掉，整套恰好掉 1 个
CODE_DROP = ["pedalboard_small", "pedalboard_medium", "pedalboard_large", "pedal"]   # 代码里自己掉


def loot_self(block, lower_only=False, main_only=False):
    """掉自己。lower_only：两格高方块只有下半格掉；main_only：多方块只有主格（cell=0）掉，其余格由代码整体拆掉。"""
    entry = {"type": "minecraft:item", "name": f"{MOD}:{block}"}
    pool = {"rolls": 1, "entries": [entry], "conditions": [{"condition": "minecraft:survives_explosion"}]}
    if lower_only:
        pool["conditions"].append({"condition": "minecraft:block_state_property", "block": f"{MOD}:{block}",
                                   "properties": {"half": "lower"}})
    if main_only:
        pool["conditions"].append({"condition": "minecraft:block_state_property", "block": f"{MOD}:{block}",
                                   "properties": {"cell": "0"}})
    return {"type": "minecraft:block", "pools": [pool], "random_sequence": f"{MOD}:blocks/{block}"}


def loot_tables():
    out = {b: loot_self(b) for b in SIMPLE_DROP}
    out.update({b: loot_self(b, lower_only=True) for b in TALL_DROP})
    out.update({b: loot_self(b, main_only=True) for b in MULTI_DROP})
    return out


# ------------------------------------------------------------------ 配方工具
def item(i):
    return {"item": i if ":" in i else "minecraft:" + i}


def shaped(result, pattern, key, count=1, group=None):
    r = {"type": "minecraft:crafting_shaped", "category": "misc", "pattern": pattern,
         "key": {k: (v if isinstance(v, dict) or isinstance(v, list) else item(v)) for k, v in key.items()},
         "result": {"id": result if ":" in result else f"{MOD}:{result}", "count": count}}
    if group:
        r["group"] = group
    return r


def shapeless(result, ingredients, count=1, group=None):
    r = {"type": "minecraft:crafting_shapeless", "category": "misc",
         "ingredients": [i if isinstance(i, (dict, list)) else item(i) for i in ingredients],
         "result": {"id": result if ":" in result else f"{MOD}:{result}", "count": count}}
    if group:
        r["group"] = group
    return r


DYES = {"white": (249, 255, 254), "light_gray": (157, 157, 151), "gray": (71, 79, 82), "black": (29, 29, 33),
        "brown": (131, 84, 50), "red": (176, 46, 38), "orange": (249, 128, 29), "yellow": (254, 216, 61),
        "lime": (128, 199, 31), "green": (94, 124, 22), "cyan": (22, 156, 156), "light_blue": (58, 179, 218),
        "blue": (60, 68, 170), "purple": (137, 50, 184), "magenta": (199, 78, 189), "pink": (243, 139, 170)}

# 每个型号一个标志物（放在左上角），保证造琴配方唯一；尽量有点联想
GUITAR_SIGNATURE = {
    "stratoblaster": "iron_nugget", "telecastor": "iron_ingot", "jazzmeister": "lapis_lazuli", "jagwire": "chain",
    "lespole_std": "gold_nugget", "lespole_custom": "gold_ingot", "sj": "flint", "es353": "bowl",
    "exploder": "fire_charge", "flyingvee": "feather", "rx": "quartz", "jemm": "amethyst_shard",
    "custom24": "prismarine_shard", "eclipse": "obsidian", "soloest": "blaze_powder", "whitefalkon": "white_wool",
    "rick33": "glowstone_dust", "pacifico": "kelp", "stage_t": "emerald", "modern_t_eco": "copper_ingot",
    "md28": "honeycomb", "gj200": "glow_ink_sac", "t814ce": "nautilus_shell",
}


def body_planks(m):
    t = m["specs"].get("body", {}).get("en_us", "").lower()
    for word, planks in (("mahogany", "mangrove_planks"), ("rosewood", "dark_oak_planks"), ("ash", "oak_planks"),
                         ("alder", "birch_planks"), ("basswood", "bamboo_planks"), ("resin", "crimson_planks"),
                         ("maple", "cherry_planks"), ("matte black", "dark_oak_planks")):
        if word in t:
            return planks
    return "spruce_planks"          # 木吉他面板（云杉）


def dye_for_colors(colors):
    """每个配色就近选一种染料；同一型号里不重复（按"离得最近"的顺序贪心分配）。"""
    def dist(a, b):
        return sum((x - y) ** 2 for x, y in zip(a, b))
    pairs = sorted(((dist(c["rgb"], rgb), c["id"], d) for c in colors for d, rgb in DYES.items()))
    out, used = {}, set()
    for _, cid, d in pairs:
        if cid in out or d in used:
            continue
        out[cid] = d
        used.add(d)
    return out


def guitar_recipes(catalog):
    out = {}
    for m in catalog:
        items = [C.item_id(m, c) for c in m["colors"]]
        acoustic = m["kind"] == "acoustic"
        out[f"build_{m['id']}"] = shaped(items[0], ["X S", " N ", "WPW"], {
            "X": GUITAR_SIGNATURE[m["id"]], "S": "string", "N": "stick", "W": body_planks(m),
            "P": "note_block" if acoustic else "redstone"}, group="riffcraft_guitar")
        if len(items) > 1:
            dyes = dye_for_colors(m["colors"])
            for c, it in zip(m["colors"], items):
                out[f"recolor_{it}"] = shapeless(it, [[item(f"{MOD}:{i}") for i in items], f"{dyes[c['id']]}_dye"],
                                                 group=f"riffcraft_recolor_{m['id']}")
    return out


# 效果器：顶上旋钮（石头按钮）、铁外壳、红石电路 + 标志物（大多是外壳颜色的染料）
PEDAL_SIGNATURE = {
    "pedal_verdant_od": "green_dye", "pedal_ember_ds": "orange_dye", "pedal_echolane_dl": "repeater",
    "pedal_halo_rv": "blue_dye", "pedal_squeeze_cp": "red_dye", "pedal_shimmer_ch": "light_blue_dye",
    "pedal_orbit_ph": "magma_cream", "pedal_funkline_aw": "purple_dye", "pedal_gnawer_ds": "black_dye",
    "pedal_grizzly_fz": "white_dye", "pedal_quietus_ng": "snowball", "pedal_truenote_tu": "comparator",
}


def gear_recipes():
    r = {}
    for pid, sig in PEDAL_SIGNATURE.items():
        r[pid] = shaped(pid, [" B ", "IXI", "IRI"], {"B": "stone_button", "I": "iron_ingot", "X": sig, "R": "redstone"},
                        group="riffcraft_pedal")
    # 箱头：皮面（羊毛）/ 电子管（玻璃板）+ 标志物 / 木箱 ；二合一：中间多一个喇叭（音符盒）
    heads = {"amp_head_brit": ("black_wool", "gold_ingot"), "amp_head_recto": ("black_wool", "iron_ingot"),
             "amp_head_rockvault": ("orange_wool", "orange_dye")}
    for hid, (wool, sig) in heads.items():
        r[hid] = shaped(hid, ["WWW", "GXG", "PRP"], {"W": wool, "G": "glass_pane", "X": sig, "R": "redstone", "P": "oak_planks"},
                        group="riffcraft_amp")
    combos = {"amp_combo_twin": "quartz", "amp_combo_ac": "copper_ingot"}
    for cid, sig in combos.items():
        r[cid] = shaped(cid, ["WXW", "GRG", "PNP"], {"W": "black_wool", "X": sig, "G": "glass_pane", "R": "redstone",
                                                    "N": "note_block", "P": "oak_planks"}, group="riffcraft_amp")
    cabs = {"cabinet_brit_412": "gold_nugget", "cabinet_recto_412": "iron_nugget"}
    for cid, sig in cabs.items():
        r[cid] = shaped(cid, ["WXW", "NNN", "PPP"], {"W": "black_wool", "X": sig, "N": "note_block", "P": "oak_planks"},
                        group="riffcraft_amp")
    # 效果器板：铝框（铁锭）+ 魔术贴（黑色地毯）
    r["pedalboard_small"] = shaped("pedalboard_small", ["CC", "II"], {"C": "black_carpet", "I": "iron_ingot"})
    r["pedalboard_medium"] = shaped("pedalboard_medium", ["CCC", "III"], {"C": "black_carpet", "I": "iron_ingot"})
    r["pedalboard_large"] = shaped("pedalboard_large", ["CCC", "CCC", "III"], {"C": "black_carpet", "I": "iron_ingot"})
    # 线材
    r["instrument_cable_3m"] = shapeless("instrument_cable_3m", ["string", "string", "copper_ingot", "iron_nugget"])
    r["instrument_cable_6m"] = shapeless("instrument_cable_6m", [f"{MOD}:instrument_cable_3m", f"{MOD}:instrument_cable_3m"])
    r["patch_cable"] = shapeless("patch_cable", ["string", "copper_ingot", "iron_nugget"], count=2)
    r["speaker_cable"] = shapeless("speaker_cable", ["string", "string", "copper_ingot", "copper_ingot", "black_wool"])
    r["wireless_receiver"] = shaped("wireless_receiver", ["IEI", "IRI"], {"I": "iron_ingot", "E": "ender_pearl", "R": "redstone"})
    # 录音台：铁锭机身 + 红石电路 + 音符盒（录放头）+ 黑色混凝土台面
    r["recording_desk"] = shaped("recording_desk", ["CCC", "RNR", "III"],
                                 {"C": "black_concrete", "R": "redstone", "N": "note_block", "I": "iron_ingot"})
    # 监听音箱（J3）：铁锭箱壳 + 音符盒（喇叭）+ 红石（功放）+ 黑色羊毛（网罩），一次一只
    r["monitor_speaker"] = shaped("monitor_speaker", ["IWI", "INI", "IRI"],
                                  {"I": "iron_ingot", "W": "black_wool", "N": "note_block", "R": "redstone"})
    # 空白唱片（J3）：两份黑色染料 + 蜜脾（蜡）+ 铁粒（轴孔），一次出 2 张；母带唱片只能刻录或导入得到
    r["blank_disc"] = shapeless("blank_disc", ["black_dye", "black_dye", "honeycomb", "iron_nugget"], count=2)
    # 唱机（J3）：平滑石半砖 + 铁锭（唱盘与唱臂）放在橡木板 + 唱片机（Hi-Fi 柜）上
    r["record_player"] = shaped("record_player", ["SIS", "PJP"],
                                {"S": "smooth_stone_slab", "I": "iron_ingot", "P": "oak_planks", "J": "jukebox"})
    # 刻录机（J3）：钻石刻针（D）在铁做的车床上，红石（驱动）夹着唱片机（唱盘），底下一排铁机柜
    r["disc_burner"] = shaped("disc_burner", ["IDI", "RJR", "III"],
                              {"I": "iron_ingot", "D": "diamond", "R": "redstone", "J": "jukebox"})
    # 展示方块
    r["guitar_stand"] = shaped("guitar_stand", [" I ", " I ", "I I"], {"I": "iron_ingot"})
    r["guitar_wall_hanger"] = shaped("guitar_wall_hanger", ["I I", "PPP"], {"I": "iron_nugget", "P": "oak_planks"})
    r["guitar_display_case"] = shaped("guitar_display_case", ["GGG", "G G", "PPP"], {"G": "glass", "P": "oak_planks"})
    # 背带：羊毛 + 皮革 + 两根线
    for color in DYES:
        r[f"strap_{color}"] = shapeless(f"strap_{color}", [f"{color}_wool", "leather", "string", "string"], group="riffcraft_strap")
    # 琴弦：铁制，6 个铁粒 → 一套
    r["guitar_strings"] = shapeless("guitar_strings", ["iron_nugget"] * 6)
    # 拨片（Tortex 式按厚度配色）：对应颜色染料 + 燧石，一次出 4 片
    for gid, dye in (("050", "red"), ("060", "orange"), ("073", "yellow"), ("088", "green"), ("100", "blue"), ("114", "purple")):
        r[f"pick_{gid}"] = shapeless(f"pick_{gid}", [f"{dye}_dye", "flint"], count=4, group="riffcraft_pick")
    return r


def all_recipes(catalog=None):
    catalog = catalog if catalog is not None else C.load_catalog()
    r = guitar_recipes(catalog)
    r.update(gear_recipes())
    return r


def write_all():
    for d in (LOOT_DIR, RECIPE_DIR):
        if os.path.isdir(d):
            shutil.rmtree(d)
        os.makedirs(d)
    for name, data in loot_tables().items():
        with open(os.path.join(LOOT_DIR, name + ".json"), "w", encoding="utf-8") as f:
            json.dump(data, f, indent=1)
    recipes = all_recipes()
    for name, data in recipes.items():
        with open(os.path.join(RECIPE_DIR, name + ".json"), "w", encoding="utf-8") as f:
            json.dump(data, f, indent=1)
    print(f"data: {len(loot_tables())} loot tables, {len(recipes)} recipes")


if __name__ == "__main__":
    sys.exit(write_all())
