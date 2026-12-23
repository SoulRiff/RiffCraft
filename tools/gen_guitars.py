#!/usr/bin/env python3
"""
RiffCraft 吉他模型生成器（第 4b 期）。读取 tools/catalog/guitars.json，为每个吉他物品生成模型与贴图；
贴图按内容去重（同样的琴颈、五金等只存一份）。目前轮廓库还没有的琴形保留 gen_catalog 写的占位模型。
用法：python3 tools/gen_guitars.py [--preview]
"""
import hashlib
import io
import json
import multiprocessing
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_catalog  # noqa: E402
from models import guitar as G, luthier as L, outlines as O, preview as P, surface as S  # noqa: E402

ASSETS = gen_catalog.ASSETS
TEX_DIR = os.path.join(ASSETS, "textures", "item", "guitar", "gen")
PREVIEW = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "docs", "preview")


def supported(m):
    return m["body"] in O.BODY_META


def write_texture(img):
    """写贴图及同名 LabPBR 光影贴图（_n/_s）；哈希里带上材质，同色不同材质的贴图不会合并。"""
    from models import pbr as PBR
    buf = io.BytesIO()
    img.save(buf, "PNG")
    data = buf.getvalue()
    cv = img.info.get("pbr") or PBR.flat_canvas(img, "plastic")
    sig = ("|".join(cv.mat) + "|" + ",".join(map(str, cv.height))).encode()
    h = hashlib.sha1(data + sig).hexdigest()[:12]
    path = os.path.join(TEX_DIR, h + ".png")
    if not os.path.exists(path):
        with open(path, "wb") as f:
            f.write(data)
        n_img, s_img = PBR.maps(img, cv)
        n_img.save(os.path.join(TEX_DIR, h + "_n.png"))
        s_img.save(os.path.join(TEX_DIR, h + "_s.png"))
    return f"{G.MOD}:item/guitar/gen/{h}"


def generate_model(m, preview=False):
    """一个型号的全部配色：写贴图和 4 个物品模型。返回 (把数, 预览图)。各型号互不依赖，可以分进程跑；贴图按内容命名，撞上也是写同样的字节。"""
    done, images = 0, []
    for c in m["colors"]:
        refined = L.has(m, c)                       # 精修版（试点）：自带 LabPBR 画布
        model, tex = L.build(m, c) if refined else G.build(m, c)
        strings_els, strap_els = model.pop("_strings"), model.pop("_strap")
        refs = {k: S.write(img, TEX_DIR, f"{G.MOD}:item/guitar/gen") if refined else write_texture(img) for k, img in tex.items()}
        refs["particle"] = refs["body"]
        model["textures"] = refs
        item_id = gen_catalog.item_id(m, c)
        # 4 个物品模型：没上弦/上弦 × 没背带/有背带；基础模型用 overrides 按物品状态切换（Java 注册 riffcraft:strung / riffcraft:strap）
        for suffix, extra in (("", []), ("_strung", strings_els), ("_strap", strap_els), ("_strung_strap", strings_els + strap_els)):
            variant = dict(model, elements=model["elements"] + extra)
            if suffix == "":
                # 物品属性由 RiffCraft 注册，名字固定在 riffcraft 命名空间（附属模组生成时模型路径用自己的命名空间）
                variant["overrides"] = [
                    {"predicate": {"riffcraft:strung": 1}, "model": f"{G.MOD}:item/{item_id}_strung"},
                    {"predicate": {"riffcraft:strap": 1}, "model": f"{G.MOD}:item/{item_id}_strap"},
                    {"predicate": {"riffcraft:strung": 1, "riffcraft:strap": 1}, "model": f"{G.MOD}:item/{item_id}_strung_strap"}]
            errs = G.validate(variant)
            if errs:
                raise ValueError(f"{m['id']}/{c['id']}{suffix}: {errs[:3]}")
            with open(os.path.join(ASSETS, "models", "item", item_id + suffix + ".json"), "w", encoding="utf-8") as f:
                json.dump(variant, f, separators=(",", ":"))
        done += 1
        if preview and not refined:
            images.append(P.render(model, tex, True))
    return done, images


def generate(preview=False):
    os.makedirs(TEX_DIR, exist_ok=True)
    os.makedirs(os.path.join(ASSETS, "models", "item"), exist_ok=True)   # 附属模组的新命名空间
    # 先清掉旧的生成贴图，避免残留
    for f in os.listdir(TEX_DIR):
        if f.endswith(".png"):
            os.remove(os.path.join(TEX_DIR, f))
    models = [m for m in gen_catalog.load_catalog() if supported(m)]
    # fork：子进程沿用这里已经读好的目录和被测试改过的路径；最多 4 个，不占满机器
    with multiprocessing.get_context("fork").Pool(min(4, os.cpu_count() or 1)) as pool:
        results = pool.starmap(generate_model, [(m, preview) for m in models], chunksize=1)
    done, images = sum(n for n, _ in results), {}
    for m, (_, ims) in zip(models, results):
        images.setdefault(m["brand"]["en_us"], []).extend(ims)
    if preview:
        os.makedirs(PREVIEW, exist_ok=True)
        allimgs = [im for brand in images for im in images[brand]]
        P.sheet(allimgs, cols=8).save(os.path.join(PREVIEW, "guitars_all.png"))
    originals = [f for f in os.listdir(TEX_DIR) if not f.endswith(("_n.png", "_s.png"))]
    print(f"generated {done} guitar models, {len(originals)} unique textures (+ _n/_s)")
    return done


if __name__ == "__main__":
    generate("--preview" in sys.argv)
