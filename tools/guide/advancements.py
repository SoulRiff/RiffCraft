#!/usr/bin/env python3
"""
新手指南进度：写出 data/riffcraft/advancement/guide/*.json（9 个）。
根进度的 rewards.recipes 由扫描 data/riffcraft/recipe/*.json 得到（按 id 排序），
新增配方后重跑本脚本即可。用法：python3 tools/guide/advancements.py
"""
import json
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.normpath(os.path.join(HERE, "..", "..", "common", "src", "main", "resources"))
RECIPES = os.path.join(RES, "data", "riffcraft", "recipe")
OUT = os.path.join(RES, "data", "riffcraft", "advancement", "guide")

# (文件名, 父节点, 图标物品, 里程碑 id；None 表示特殊触发)
TREE = [
    ("root", None, "guitar_st", None),
    ("first_guitar", "root", "guitar_st", None),
    ("first_note", "first_guitar", "pick", "first_note"),
    ("plugged_in", "first_note", "instrument_cable_3m", "amp_connected"),
    ("pedal", "plugged_in", "pedal_gnawer_ds", "pedal_in_chain"),
    ("first_track", "plugged_in", "recording_desk", "track_recorded"),
    ("first_disc", "first_track", "master_disc", "disc_burned"),
    ("on_air", "first_disc", "record_player", "disc_played"),
    ("band", "first_track", "amp_combo_ac", "band_member"),
]


def recipe_ids():
    return sorted("riffcraft:" + f[:-5] for f in os.listdir(RECIPES) if f.endswith(".json"))


def build(name, parent, icon, milestone):
    display = {
        "icon": {"id": "riffcraft:" + icon},
        "title": {"translate": "advancements.riffcraft.guide.%s.title" % name},
        "description": {"translate": "advancements.riffcraft.guide.%s.description" % name},
        "frame": "task",
        "show_toast": name != "root",
        "announce_to_chat": False,
        "hidden": False,
    }
    if name == "first_guitar":   # 文字里的键名跟着玩家的键位走
        display["description"]["with"] = [{"keybind": "key.riffcraft.audio_settings"}]
    if name == "root":
        display["background"] = "minecraft:textures/block/dark_oak_planks.png"
        display["show_toast"] = False
    if name == "root":
        trig = {"trigger": "minecraft:tick"}
    elif name == "first_guitar":
        trig = {"trigger": "minecraft:inventory_changed",
                "conditions": {"items": [{"items": "#riffcraft:guitars"}]}}
    else:
        trig = {"trigger": "riffcraft:milestone", "conditions": {"id": milestone}}
    adv = {"display": display}
    if parent:
        adv["parent"] = "riffcraft:guide/" + parent
    adv["criteria"] = {"done": trig}
    if name == "root":
        adv["rewards"] = {"recipes": recipe_ids()}
    return adv


LEGACY = ["guitar_st", "guitar_md28", "guitar_gj200", "guitar_t814ce"]
CATALOG = os.path.normpath(os.path.join(RES, "..", "java", "dev", "riffcraft", "catalog", "GeneratedCatalog.java"))
TAG = os.path.join(RES, "data", "riffcraft", "tags", "item", "guitars.json")


def guitar_ids():
    with open(CATALOG, encoding="utf-8") as f:
        ids = re.findall(r'new GuitarEntry\("([a-z0-9_]+)"', f.read())
    return ["riffcraft:" + i for i in LEGACY + ids]


def generate():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(os.path.dirname(TAG), exist_ok=True)
    with open(TAG, "w", encoding="utf-8", newline="\n") as f:
        json.dump({"replace": False, "values": guitar_ids()}, f, indent=2)
        f.write("\n")
    for name, parent, icon, ms in TREE:
        with open(os.path.join(OUT, name + ".json"), "w", encoding="utf-8", newline="\n") as f:
            json.dump(build(name, parent, icon, ms), f, indent=2, ensure_ascii=False)
            f.write("\n")


if __name__ == "__main__":
    generate()
