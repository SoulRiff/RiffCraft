#!/usr/bin/env python3
"""
吉他物品模型的第三人称显示变换：缩放为 0。
吉他由 GuitarBodyLayer 画在玩家身上（斜挎、按真人比例），手里不再画一把。
用法：python3 tools/guitar_display.py  —— 给 models/item/guitar_*.json 打补丁（生成器也会引用 HIDDEN_THIRD_PERSON）
"""
import glob
import json
import os

HIDDEN = {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0, 0, 0]}
HIDDEN_THIRD_PERSON = {"thirdperson_righthand": HIDDEN, "thirdperson_lefthand": HIDDEN}
# 第一人称：模型本身不做旋转，只缩小；演奏时的摆放由 GuitarArmPoses.applyForgeHandTransform 负责
NEUTRAL = {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]}
FIRST_PERSON = {"firstperson_righthand": NEUTRAL, "firstperson_lefthand": NEUTRAL}

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "common", "src", "main", "resources", "assets", "riffcraft", "models", "item")


def patch_all():
    for path in sorted(glob.glob(os.path.join(ROOT, "guitar_*.json"))):
        with open(path, encoding="utf-8") as f:
            m = json.load(f)
        m.setdefault("display", {}).update(HIDDEN_THIRD_PERSON)
        m["display"].update(FIRST_PERSON)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(m, f, indent=1, ensure_ascii=False)
        print("patched", os.path.basename(path))


if __name__ == "__main__":
    patch_all()
