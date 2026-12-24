#!/usr/bin/env python3
"""
RiffCraft 吉他目录生成器。唯一数据源：tools/catalog/guitars.json。
生成：
  - common/src/main/java/dev/riffcraft/catalog/GeneratedCatalog.java（纯数据，Java 按它注册物品）
  - 语言文件里的目录条目（物品名 "品牌 型号 · 配色"、一句话特点、Shift 详细参数）
  - 每个物品的占位模型（继承现有模板模型；第 4b 期换成新模型）
用法：python3 tools/gen_catalog.py
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
CATALOG_PATH = os.environ.get("RIFF_CATALOG", os.path.join(HERE, "catalog", "guitars.json"))   # 附属模组：自己的目录文件
NS = os.environ.get("RIFF_MOD_ID", "riffcraft")
ASSETS = os.path.join(os.environ.get("RIFF_RESOURCES", os.path.join(ROOT, "common", "src", "main", "resources")), "assets", os.environ.get("RIFF_MOD_ID", "riffcraft"))
JAVA_OUT = os.environ.get("RIFF_JAVA_OUT", os.path.join(ROOT, "common", "src", "main", "java", "dev", "riffcraft", "catalog", "GeneratedCatalog.java"))   # 设为空串则不写 Java
LANGS = ("zh_cn", "en_us")
SPEC_FIELDS = ("body", "top", "neck", "fretboard", "pickups", "bridge", "controls", "hardware")
# 4b 之前借用的模板模型
TEMPLATE = {"d_type": "guitar_md28", "jumbo": "guitar_gj200", "ga_cut": "guitar_t814ce"}


def load_catalog(path=CATALOG_PATH):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def item_id(model, color):
    return f"guitar_{model['id']}_{color['id']}"


def item_ids(catalog):
    ids, seen, models = [], set(), set()
    for m in catalog:
        if m["id"] in models:
            raise ValueError(f"duplicate model id: {m['id']}")
        models.add(m["id"])
        for c in m["colors"]:
            i = item_id(m, c)
            if i in seen:
                raise ValueError(f"duplicate item id: {i}")
            seen.add(i)
            ids.append(i)
    return ids


def lang_entries(catalog, lang):
    out = {}
    for m in catalog:
        name = f"{m['brand'][lang]} {m['model'][lang]}"
        for c in m["colors"]:
            out[f"item.{NS}.{item_id(m, c)}"] = f"{name} · {c[lang]}"
        out[f"tooltip.riffcraft.{m['id']}.tagline"] = m["tagline"][lang]
        for field, text in m["specs"].items():
            out[f"tooltip.riffcraft.{m['id']}.spec.{field}"] = text[lang]
    return out


def pickup_voice(m):
    """琴桥拾音器的声音类型（与 Java PickupVoice 的 id 一致），从 pickups 文字推出。"""
    t = m["specs"].get("pickups", {}).get("en_us", "").lower()
    if m.get("kind") == "acoustic" or "piezo" in t or "magnetic pickup system" in t:
        return "piezo"
    if "active" in t:
        return "active"
    if "wide-range" in t or "filtertron" in t:
        return "filtertron"
    if "wide single" in t:
        return "p90"
    if "toaster" in t:
        return "single"
    import re
    g = re.search(r"\((S{2,3}|H{2}|HSS|HSH|HS|SH)\)", m["specs"].get("pickups", {}).get("en_us", ""))
    if g:
        return "humbucker" if g.group(1)[0] == "H" else "single"     # 排布从琴桥开始写
    return "humbucker" if "humbucker" in t else "single"


def rgb_int(rgb):
    return (rgb[0] << 16) | (rgb[1] << 8) | rgb[2] if rgb else -1


def pins_units(body):
    """背带钉位置（模型单位，吉他物品模型坐标）：琴尾 x, y, 琴角 x, y。"""
    sys.path.insert(0, HERE)
    from models import outlines as O
    from models.guitar import mm
    pins = O.BODY_META.get(body, {}).get("strap_pins_mm")
    if not pins:
        return "8f, 0f, 4f, 12f"
    (tx, ty), (hx, hy) = (mm(*pins[0]), mm(*pins[1]))
    return ", ".join(f"{v:.3f}f" for v in (tx, ty, hx, hy))


def java_source(catalog):
    item_ids(catalog)  # 先检查重复
    rows = []
    for m in catalog:
        fields = ", ".join(f'"{f}"' for f in SPEC_FIELDS if f in m["specs"])
        for c in m["colors"]:
            rows.append(
                f'            new GuitarEntry("{item_id(m, c)}", "{m["id"]}", "{c["id"]}", {str(m["kind"] == "acoustic").lower()}, '
                f'"{m["body"]}", new int[]{{{rgb_int(c["rgb"])}, {rgb_int(c.get("second"))}, {rgb_int(c.get("guard"))}}}, '
                f'List.of({fields}), new float[]{{{pins_units(m["body"])}}}, "{pickup_voice(m)}")')
    return (
        "package dev.riffcraft.catalog;\n\n"
        "import java.util.List;\n\n"
        "/** 由 tools/gen_catalog.py 从 tools/catalog/guitars.json 生成，请勿手改。 */\n"
        "public final class GeneratedCatalog {\n"
        "    private GeneratedCatalog() {}\n\n"
        "    public static final List<GuitarEntry> GUITARS = List.of(\n"
        + ",\n".join(rows) + "\n    );\n}\n")


def write_lang(catalog):
    for lang in LANGS:
        path = os.path.join(ASSETS, "lang", f"{lang}.json")
        d = {}
        if os.path.exists(path):                    # 附属模组的新命名空间里可能还没有语言文件
            with open(path, encoding="utf-8") as f:
                d = json.load(f)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        # 先删掉旧的目录条目（型号或配色被删时不留残留），再写入新的
        prefixes = tuple(f"item.{NS}.guitar_{m['id']}_" for m in catalog) + tuple(f"tooltip.riffcraft.{m['id']}." for m in catalog)
        d = {k: v for k, v in d.items() if not k.startswith(prefixes)}
        d.update(lang_entries(catalog, lang))
        with open(path, "w", encoding="utf-8") as f:
            json.dump(d, f, indent=1, ensure_ascii=False)
            f.write("\n")                           # 以换行结尾


def write_models(catalog):
    """占位模型：只给新生成器（gen_guitars.py）还不支持的琴形写。"""
    sys.path.insert(0, HERE)
    from models import outlines as O
    for m in catalog:
        if m["body"] in O.BODY_META:
            continue
        parent = TEMPLATE.get(m["body"], "guitar_st")
        for c in m["colors"]:
            path = os.path.join(ASSETS, "models", "item", item_id(m, c) + ".json")
            with open(path, "w", encoding="utf-8") as f:
                json.dump({"parent": f"riffcraft:item/{parent}"}, f, indent=1)


def write_java(path, catalog):
    src = java_source(catalog)   # 先生成并检查（重复 id 会在这里报错），再写文件，失败时不破坏现有文件
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(src)


def write_all():
    catalog = load_catalog()
    if JAVA_OUT:
        write_java(JAVA_OUT, catalog)
    write_lang(catalog)
    write_models(catalog)
    print(f"catalog: {len(catalog)} models, {len(item_ids(catalog))} items")


if __name__ == "__main__":
    sys.exit(write_all())
