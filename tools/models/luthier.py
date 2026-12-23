"""
精修吉他：在实测轮廓与五金位置不变的前提下，把人体工学切削、漆面分区、上弦枕、琴头、旋钮做成独立的几何与材质。

每种琴的差别都写成数据（BASE + SPECS 里只写不同的项），build() 不认识具体琴型：
  contour  正面 / 背面的切削：roundover（整圈圆角）、scoop（切角：哪一侧、沿琴长哪一段、靠边多宽、切多深）
           carve（拱面：中间平台 + 外缘低一圈，一级一级的台阶）、bevel（宽斜边：分段渐隐）见 Body.arch()
  heel     琴颈接合：bolt_plate 螺丝板 / through 贯穿 / set 胶合（没有板，几级台阶收到琴颈）
  burst    日落色由外到内的色环（只有带第二色的配色用）
  其余     塑料颜色、琴桥、上弦枕、旋钮、开关、镶嵌、琴头、开孔、画在漆面上的凹槽与盖板
配色只决定漆和护板；琴颈、指板、五金、背带的贴图同型号各配色共用（meshpack.pack 分组，按内容去重）。
数值旁边标"实测"的来自 outlines.py；标"估计"的没有资料来源，拿到资料要改这里。

胶合琴颈一类（拱面、包边、调音桥、双线圈、3+3 后倾琴头、礼帽旋钮）的零件在 setneck.py，选项说明见 BASE 末尾。

深度场 depth_at() 是连续的：几何取 0.25 单位一级的台阶（保持方块感），法线贴图取真实坡度（光影下是顺滑的切面）。
"""
import copy
import functools
import math
import os
import random

from . import guitar as G
from . import meshpack as MP
from . import outlines as O
from . import pixel as X
from . import pixfont as PF
from . import surface as S

U = O.MM_PER_UNIT
C = 0.25                # 琴身格（与琴头旧格同一套 0.25 网格，比例不变，只是轮廓台阶更细）
ZQ = 0.25               # 切削台阶高度
BP = 16                 # 整把琴统一每单位 16 像素
FP = 16                 # 琴颈、琴头、小五金每单位像素

BLACK_PLASTIC = (46, 44, 50)
BASE = {
    "contour": {
        "front": [{"kind": "roundover", "run": 0.5, "drop": 0.25},
                  # 小臂切角：y 范围取自 guitar.CONTOURS（40–260 mm）；宽度与深度是估计
                  {"kind": "scoop", "side": -1, "y": (30, 85, 195, 268), "run": 2.1, "drop": 0.6}],
        "back": [{"kind": "roundover", "run": 0.5, "drop": 0.25},
                 # 腹部切角：y 起点取自 guitar.CONTOURS（290 mm 起）；两端渐隐、宽度与深度是估计
                 {"kind": "scoop", "side": -1, "y": (248, 318, 392, 468), "run": 2.1, "drop": 0.62}],
    },
    "heel": {"kind": "bolt_plate", "square_mm": (36, 74)},            # 螺丝板接合：板周围不倒角
    "burst": {"mid": (150, 48, 26), "rings": (0.45, 0.85, 1.25, 1.75, 2.45)},   # mid：三色日落里的红；ring：离边多远换色（单位）
    "plastic": (232, 220, 186),                                       # 旧白塑料：拾音器罩、旋钮、开关帽
    "bridge_slant": 0,
    "bridge": "vintage",                                              # vintage 六颗螺丝的摇把 / locking 双摇
    "nut": "bone",                                                    # bone 骨质 / lock 锁弦枕
    "knob": "skirt",                                                  # skirt 带数字圈的塑料旋钮 / metal 金属筒
    "knobs_mm": None,                                                 # 只在 outlines 里没有实测、推算位置又不合适时写
    "neck_strips": False,                                             # 五拼琴颈：两道深色胡桃木
    "guard_screws": 11,                                               # 11 孔护板（guitar-model-lessons.md）
    "back_plate": "guard",                                            # guard 护板色的摇把盖板 / flush 与漆面齐平的黑盖板（画在贴图里）
    "flush_mm": [],                                                   # 齐平盖板的矩形（毫米；"b" 开头的 y 从琴桥算起）
    "route": False,                                                   # 双摇琴桥周围露出的凹槽
    "sample": None,                                                   # 先做样品确认过的那种配色；有它的型号用第二代做法（圆旋钮、贴图拼得更紧、护板去毛刺）
    "fb_end": False,                                                  # 指板末端用 outlines 的实测值，不按品数推算
    "wood": "maple",                                                  # 琴颈、琴头背面：maple / roasted_maple
    "inlays": None,                                                   # 品记样式：None 按目录；tetris 四格方块
    "skunk": False,                                                   # 一体枫木琴颈背后的深色嵌条
    "wood_edge": None,                                                # 侧面靠正面一半露原木（颜色）
    "guard_ply": True,                                                # 护板边缘露出夹层；False = 单层板
    "pickups_off": None,                                              # 拾音器离弦鞍多远（毫米，琴桥 → 琴颈）；None = 实测或通用值
    "pickup_styles": None,                                            # 每只拾音器的样子：None 按目录（单线圈 / 双线圈），另有 metal 金属罩、wide 宽扁、claw 金属爪
    "pickup_in_plate": False,                                         # 琴桥拾音器装在琴桥板里（不在护板上）
    "plates": {},                                                     # 金属板 {名: (多边形毫米, 板面离琴身多高, 螺丝毫米)}
    "knob_plastic": None,                                             # 旋钮颜色和拾音器罩不同时写
    "tip": None,                                                      # 开关帽颜色和拾音器罩不同时写
    "wheels": False,                                                  # knobs_mm 第三、四只是节奏电路的滚轮
    "gem": False,                                                     # 第一只旋钮换成红色像素宝石
    "toggle_mm": None,                                                # 另有一只三挡拨杆
    "slides_mm": [],                                                  # 另有的拨动开关
    "tail_mm": None,                                                  # 浮动摇把：琴弦越过琴桥，固定在琴桥后面这个高度
    "arm": None,                                                      # 摇把杆：((支点毫米), 长度单位, 转角)
    "claw": False,                                                    # 琴桥后面三道爪痕
    "handle_mm": None,                                                # 琴身上的提手开孔
    "head": {"face": "maple", "round_top": True, "first_mm": 37.6, "pitch_mm": 24.3,        # 弦钮间距同 pixel.TUNER_PITCH_MM 的实测 24 mm
             "trees": [((4, 5), 0.56), ((2, 3), 0.62)]},              # (压哪两根弦, 在弦枕→弦柱路径上的位置)，估计
}
_SHRED = {   # 三把双摇琴共有的部分
    "plastic": BLACK_PLASTIC, "bridge": "locking", "nut": "lock", "knob": "metal", "back_plate": "flush", "route": True,
}
_CUTAWAY = {"kind": "scoop", "side": 1, "y": (262, 318, 372, 420), "run": 1.5, "drop": 0.55}       # 高音侧缺角背面的削薄：估计
_RX = {**_SHRED,
       "contour": {"front": [{"kind": "roundover", "run": 0.4, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (45, 95, 170, 235), "run": 1.7, "drop": 0.6}],
                   "back": [{"kind": "roundover", "run": 0.4, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (248, 310, 380, 450), "run": 1.9, "drop": 0.62},
                            _CUTAWAY]},                               # 切角 y 范围参照 CONTOURS，其余是估计
       "neck_strips": True,                                           # 目录：枫木/胡桃木五拼
       "flush_mm": [("b", -40, -30, 40, 110), ("", 60, 108, 112, 228)],   # 摇把盖板取自 guitar.BACK_PLATES；控制腔盖板按旋钮、开关位置推算（估计）
       "head": {"face": "paint", "round_top": False, "first_mm": 38, "pitch_mm": 23.4, "trees": []}}   # 沿斜边 24 mm 一颗，折到竖直方向；first 是估计

SPECS = {
    "stratoblaster": {
        "bridge_slant": 5,                                            # 琴桥拾音器斜置：分几段、每段错一像素（5 段约 9°；低音侧朝琴颈）。角度是估计
    },
    "pacifico": {
        "knobs_mm": [(66, 171), (93, 149)],                            # 估计：outlines 的位置是跟着琴桥平移推算的，第二只会压出护板边
        "plastic": BLACK_PLASTIC, "knob": "metal",                    # 镀铬五金（目录）；黑色拾音器罩沿用旧模型
        "contour": {"front": [{"kind": "roundover", "run": 0.5, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (45, 95, 175, 240), "run": 1.6, "drop": 0.5}],
                    "back": [{"kind": "roundover", "run": 0.5, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (255, 318, 385, 455), "run": 1.7, "drop": 0.6}]},
        "head": {"face": "maple", "round_top": False, "first_mm": 32, "pitch_mm": 23.4, "trees": [((4, 5), 0.56), ((2, 3), 0.62)]},   # 琴头长 166 mm，间距略收才放得下
    },
    "rx": _RX,
    "jemm": {**_RX,
             "claw": True,                                            # 爪痕、提手的位置和大小都是估计（目录只写了"猴子提手"）
             "handle_mm": [(-93, 205), (-78, 205), (-68, 216), (-68, 240), (-60, 248), (-60, 270), (-68, 278), (-68, 296), (-60, 304), (-62, 322), (-70, 334),
                           (-84, 334), (-94, 322), (-97, 300), (-97, 240), (-99, 222)]},
    "soloest": {**_SHRED,
                "contour": {"front": [{"kind": "roundover", "run": 0.35, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (45, 95, 185, 250), "run": 2.0, "drop": 0.6}],
                            "back": [{"kind": "roundover", "run": 0.35, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (262, 325, 400, 475), "run": 2.1, "drop": 0.62},
                                     {**_CUTAWAY, "y": (275, 330, 392, 445)}]},      # 估计
                "heel": {"kind": "through", "square_mm": (28, 40)},   # 目录：贯穿琴颈，没有螺丝板
                "flush_mm": [("b", -40, -30, 40, 110), ("", 62, 106, 116, 244)],      # 估计
                # 斜边从 (−46, 40) 到 (30, 157) mm：沿边 24 mm 一颗，竖直方向约 20 mm
                "head": {"face": "paint", "round_top": False, "first_mm": 47, "pitch_mm": 20.2, "trees": []}},
}
def _rrect(x0, y0, x1, y1, r):
    """圆角矩形（毫米）：四角斜切两刀，落到 0.125 格上就是像素圆角。"""
    a = r * 0.3
    return [(x0 + r, y0), (x1 - r, y0), (x1 - a, y0 + a), (x1, y0 + r), (x1, y1 - r), (x1 - a, y1 - a), (x1 - r, y1),
            (x0 + r, y1), (x0 + a, y1 - a), (x0, y1 - r), (x0, y0 + r), (x0 + a, y0 + a)]


_TELE = {   # 平板琴身一类：琴桥板、控制板
    "knob": "metal", "bridge": "ashtray", "back_plate": None, "pickup_in_plate": True, "guard_ply": False,
    "knobs_mm": [(81.8, 139), (81.8, 69)], "switch_at": (81.8, 174),  # 高度是实测；照片里控制板略斜，横向统一摆到板的中线
    # 琴桥板宽 84 mm（估计），前沿顶着护板下沿（护板实测）；后沿在弦鞍后 26 mm（估计）
    "plates": {"bridge": ([(-42, 114), (42, 114), (42, 194.5), (-42, 194.5)], 0.0625, [(-34, 119), (34, 119), (-34, 189), (34, 189)]),
               # 控制板 163 × 31 mm 是公开的零件尺寸；中线实测 80 mm，挪到 81.8 正好左右对称地落在格子上；上端顶着护板
               "control": (_rrect(66.3, 35, 97.3, 194.5, 13), 0.0625, [(81.8, 43), (81.8, 188)])},
}
# 浮动摇把的长底板：outlines / PLATES_MM 的照片描边整体偏右 4 mm（照片视差），这里按中线摆正
_TREM = [(-48, 127), (-40, 144), (40, 144), (48, 127), (48, 47), (-48, 47)]
_OFFSET = {   # 偏置琴身的两把：浮动琴桥 + 长底板摇把
    "bridge": "floating", "back_plate": None, "fb_end": True, "tail_mm": 112, "wheels": True, "arm": ((36, 113), 3.4, -22.5),     # 底板上压弦口、摇把杆的位置和长度是估计
    "contour": {"front": [{"kind": "roundover", "run": 0.45, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (25, 75, 160, 225), "run": 2.0, "drop": 0.6}],
                "back": [{"kind": "roundover", "run": 0.45, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (235, 300, 400, 475), "run": 2.0, "drop": 0.62}]},   # y 范围照 CONTOURS，其余是估计
    "head": {"face": "maple", "round_top": True, "first_mm": 36, "pitch_mm": 23.4, "trees": [((4, 5), 0.56)]},      # 弦树只有一只：估计
}
# 流线琴头的轮廓（毫米，弦枕中点为原点）。低音侧和长、宽沿用 outlines 的描边；高音侧的鼓肚、收腰、外撇和顶上的弧线
# 按斜拍照片做了透视还原，是估计。弦枕到黑色面板之间露一条原木（约 13 mm，含弦枕厚度，估计）
# 像素台阶琴头：厂家公开的正面照上，每级台阶约 10.9 mm（0.3125 单位），高度逐级照片实测；
# 横向从模型的琴颈边（±0.75，比实物宽）往外数同样大的台阶，最上面两级各多一像素。(离弦枕多高, 边在哪)，单位
_PIXEL_HEAD = {
    "left": [(0, -0.75), (0.375, -1.0625), (1.9375, -0.75), (2.875, -0.4375), (3.8125, -0.0625), (4.4375, 0.3125)],
    "right": [(0, 0.75), (0.6875, 1.0625), (1.0, 1.375), (2.5625, 1.0625), (3.5, 1.375), (4.4375, 1.0625)],
    "top": 4.75,
}
_FLOWING = [(-21, 0, "c"), (21, 0, "c"), (23, 10), (26, 19), (31, 29), (36, 38), (42, 48), (49, 59), (55, 70), (60, 82), (61.5, 93), (60, 104), (55, 116),
            (49.5, 127), (46, 138), (45, 149), (47, 160), (52, 171), (59, 181), (65, 188, "c"), (62, 192), (55, 193.5), (46, 192), (37, 187.5), (28, 180), (21, 170), (15, 158), (11, 146),
            (7, 134), (4, 122), (0, 110), (-3, 98), (-6, 86), (-10, 74), (-13, 62), (-15, 56), (-17, 50), (-19, 44), (-21, 38), (-23, 32), (-20, 26), (-16, 20), (-16, 14), (-19, 6)]
SPECS.update({
    "telecastor": {**_TELE, "sample": "butterscotch",
                   # 平板琴身没有人体工学切角：只有约 3 mm 的边缘圆角，小于一个台阶，几何不动、只写进法线
                   "contour": {f: [{"kind": "roundover", "run": 0.14, "drop": 0.12, "geo": 0}] for f in ("front", "back")},
                   "plastic": BLACK_PLASTIC, "bridge_slant": 8, "pickups_off": (40, 155), "pickup_styles": (None, "metal"),       # 斜 8 段约 12°：估计
                   "guard_screws": 5, "ferrules": True, "skunk": True,
                   "head": {"face": "maple", "round_top": False, "first_mm": 31, "pitch_mm": 23.4, "trees": [((4, 5), 0.42)], "mark": "fendrix_small"}},     # 字标靠近尖端，弦树在字的下方
    "modern_t_eco": {**_TELE, "sample": "matte_black_gold", "bridge": "hardtail",
                     # 小臂、腹部切角的 y 范围照 CONTOURS["t_type"]；宽度、深度是估计
                     "contour": {"front": [{"kind": "roundover", "run": 0.35, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (40, 85, 140, 195), "run": 1.7, "drop": 0.6}],
                                 "back": [{"kind": "roundover", "run": 0.35, "drop": 0.25}, {"kind": "scoop", "side": -1, "y": (262, 315, 370, 425), "run": 1.8, "drop": 0.62}]},
                     "plastic": BLACK_PLASTIC, "pickups_off": (36, 155), "pickup_styles": (None, "metal"), "guard_screws": 8, "ferrules": True,
                     "wood": "roasted_maple", "wood_edge": (214, 176, 120),
                     "head": {"face": (24, 24, 27), "round_top": False, "first_mm": 41.5, "pitch_mm": 24, "trees": [], "mark": "gilmoore", "outline": _FLOWING, "bare_mm": 13}},       # 第一颗弦柱 41.5 mm：outlines 实测
    "stage_t": {**_TELE, "sample": "orange",
                "contour": {"front": [{"kind": "terrace", "drop": 0.125}], "back": [{"kind": "terrace", "drop": 0.125}]},     # 外圈主色比里面低一阶：高低差是估计
                "plastic": BLACK_PLASTIC, "bridge_slant": 8, "pickups_off": (40, 155), "guard_screws": 9, "gem": True,
                "plates": {"bridge": _TELE["plates"]["bridge"]},      # 控制条在逐格像素图里
                "knobs_mm": [(97, 168), (97, 133), (97, 97)], "switch_at": (97, 60),       # 高度照像素图；横向对准两格宽控制条的中线
                "wood": "black", "inlays": "tetris",
                "head": {"face": "paint", "round_top": False, "first_mm": 26.8, "pitch_mm": 22.5, "trees": [((4, 5), 0.46), ((2, 3), 0.37)],
                         "button_gap": 0.09, "mark": "hammer", "steps": _PIXEL_HEAD}},
    "jazzmeister": {**_OFFSET, "sample": "candy_apple_red",
                    "plates": {"trem": (_TREM, 0.0625, [(-42, 54), (42, 54), (-42, 121), (42, 121), (-35, 138), (35, 138)])},
                    "pickup_styles": ("wide", "wide"), "guard_screws": 13, "toggle_mm": (110, 322)},      # 三挡拨杆的位置是估计（outlines 没量）
    "jagwire": {**_OFFSET, "sample": "lake_placid_blue",
                # 三块控制板照 PLATES_MM 的照片描边；压在护板上，板面比护板高一点
                "plates": {"trem": (_TREM, 0.0625, [(-42, 54), (42, 54), (-42, 121), (42, 121), (-35, 138), (35, 138)]),
                           "rhythm": (G.PLATES_MM["offset_jg"][0], 0.15625, [(-99, 418), (-61, 306), (-99, 314)]),
                           "lead": (G.PLATES_MM["offset_jg"][1], 0.15625, [(98, 333), (98, 276)]),
                           "control": (G.PLATES_MM["offset_jg"][2], 0.15625, [(66, 180), (106, 203), (134, 114)])},
                "pickup_styles": ("claw", "claw"), "guard_screws": 10, "knob_plastic": BLACK_PLASTIC,
                "slides_mm": [(98, 321), (98, 304.5), (98, 288)]},      # 三只拨动开关在小板里均分：估计
})
# 胶合琴颈一类用到的选项（零件画法在 setneck.py）
BASE.update({
    "trim_mm": [],                                                    # 描图里要去掉的一小段：[(x0, y0, x1, y1)] 框里的轮廓点删掉
    "thickness": None,                                                # 琴身厚度（单位）：None 用 outlines
    "finish": None,                                                   # 漆 {"top": burst_flame / stain / gloss / candy, "back": 背面和侧面的木色（None = 同正面）}
    "binding": None,                                                  # 包边 {"top" 正面由外到内, "side" 侧面由前到后, "back" 背面, "head" 琴头: [(颜色, 几像素)…], "board": 指板包边色}
    "guard_part": None,                                               # 单独的护板 {"mm" 轮廓, "rgb", "ply" 边上由外到内几条线, "lift" 离琴身多高, "screws", "bracket"}
    "rings": None,                                                    # 拾音器框 {"rgb", "edge" 棱线颜色, "up" (琴桥, 琴颈) 框高}
    "stopbar_mm": None,                                               # 尾件中心的 y
    "knob_ink": None,                                                 # 帽檐上刻度的颜色（None：黑的配金、别的配棕）
    "knob_rgb": None, "knob_cap": None,                               # 礼帽 / 女巫帽旋钮的颜色、顶上圆片的颜色（或 "metal"）
    "toggle": None,                                                   # 三挡拨杆 {"d" 垫圈直径（像素）, "rgb" 或 None=金属, "ink" 垫圈上的字, "tip" 杆帽颜色或 None=金属}
    "lids": [],                                                       # 背面齐平盖板 {"mm" 多边形 或 "disc" (x, y, 半径), "screws": [...]}
    "jack": None,                                                     # {"side" y, "rgb"} 侧面方板；{"face" (x, y)} 正面
    "pins": [],                                                       # 另外的背带钉：("top", x) 肩部外缘；("back", x, y) 背面
})
# 空心琴与木吉他（零件画法在 hollow.py）
BASE.update({
    "soundhole": None,                                                # 音孔 {"at" 圆心, "r" 半径, "inside" 背板颜色, "rings" 花饰由里到外 [(颜色 / 材质 / None=露面板, 几像素)]}
    "fholes": None,                                                   # [(外形函数, 毫米范围)]
    "bridge_part": None,                                              # 贴面琴桥 {"rgb", "shape", "box", "block" 中间高起的矩形, "pin", "inlay"}
    "tail": None,                                                     # 尾件：roller 滚轴摇把 / lattice 镂空尾件
    "toggles": [],                                                    # 另外几只三挡拨杆的位置
    "back_strip": None,                                               # 背板合缝镶条：四列的颜色或材质
    "side_knobs": [],                                                 # 侧板前级旋钮的 x
    "heel_cap": None,                                                 # 琴踵底下盖片的颜色
})
BASE.update({"ferrules": False, "switch_at": None, "knob_style": "cross"})     # knob_style：cross = 两只盒子叠 45°（前 17 把）；round = 像素圆

# ---------------------------------------------------------------- 胶合琴颈：拱面单缺角两把、薄单缺角一把、双尖角斜边一把
_CREAM = (232, 214, 168)
_BLACK = (26, 26, 30)
_IVORY = (236, 232, 218)
# 平台：拱面中间最高、平的一块——拾音器、琴桥、尾件都装在上面；伸到琴颈槽口。形状按五金的实测位置圈出来（估计）
_CROWN = [(-30, 445), (-31, 385), (-44, 362), (-44, 325), (-40, 290), (-44, 262), (-54, 226), (-62, 176), (-52, 134), (-30, 116), (30, 116), (52, 134), (62, 176), (54, 226),
          (44, 262), (40, 290), (42, 318), (38, 334), (30, 342), (30, 445)]
_scale_mm = lambda pts, a, b: [(x * a, y * b) for x, y in pts]
_FLAT = {"kind": "roundover", "run": 0.14, "drop": 0.10, "geo": 0}        # 只有约 3 mm 的棱角圆角：小于一个台阶，只写进法线
_BOOK = {   # 开书琴头：两个浅鼓包、中间一个小尖口、外角尖；侧边从弦枕外撇到肩、中间略收、顶上最宽（宽度照正面照实测，左右取平均）
    "layout": "3+3", "face": "veneer",
    "side": [(0, 26.5), (6, 27), (16, 30), (26, 34), (36, 35.5), (52, 35), (80, 34.5), (104, 35), (128, 37), (150, 39.5), (168, 42)],
    # 小尖口实物约 2 mm：放大到 3 像素才读得出来
    "top": [(0, 169), (2.2, 171), (4.4, 175), (8, 177.5), (14, 177), (20, 174.5), (27, 171.5), (34, 170), (42, 169)],
    "posts": [(10.5, 60), (10.5, 98), (10.5, 136)],                   # 第一颗离弦枕 62 mm、间距 35–40 mm、两列相距 42–45 mm（照片实测，斜拍缩短后还原）
    "truss": {"shape": "bell", "screws": (2, 16)},
    "word": {"text": "gibsen", "mm": 157},
    "button": {"rgb": (226, 208, 164), "size": (9, 9), "back": "ridged"},      # 梯形钮约 20 × 17 mm
}
_SINGLECUT = {   # 拱面单缺角的共同部分
    "bridge": "tom", "stopbar_mm": 142, "nut": "bone", "knob": "tophat", "back_plate": None, "pickups_off": (42, 146), "pickup_styles": ("covered", "covered"),   # 弦鞍起 42 / 146 mm：实测
    "contour": {"front": [_FLAT, {"kind": "carve", "drop": 0.5, "zq": 0.125, "lip": 0.42, "flat_mm": _CROWN}], "back": [_FLAT]},      # 拱高 12–16 mm、回弯带 20–25 mm：估计
    # 琴踵：靠琴身方正，往琴颈方向四分之一圆弧收上去（侧面照），分三级
    "heel": {"kind": "set", "square_mm": (30, 64), "tiers": [(0.75, 0.3125, 1.75), (0.75, 0.625, 1.25), (0.75, 1.0, 0.8125)]},
    # 护板约 165 × 75 mm、厚约 2 mm（估计），上端贴着琴颈末端，下端圆头到琴桥一线
    "pins": [("top", -84)],
    "lids": [{"disc": (-80, 372, 26.5), "screws": [(-80, 392), (-97, 361), (-63, 361)]},                                           # 圆盖直径 53 mm；控制腔盖约 90 × 140 mm：照片实测
             {"mm": [(132, 196), (120, 194), (62, 173), (57, 165), (58, 82), (64, 70), (78, 63), (88, 67), (136, 101), (143, 112), (145, 180), (141, 191)],
              "screws": [(95, 177), (64, 116), (109, 88), (137, 141)]}],
}
# 护板是圆角直角三角形：靠弦一边直、底边近水平、外侧一条斜边；两只拾音器之间往里伸到弦边（照片实测）
_GUARD_LP = [(46, 346), (54, 345), (59, 335), (66, 310), (74, 280), (85, 248), (100, 219), (108, 207), (109, 200), (106, 194), (100, 191), (90, 191), (47, 195), (47, 258), (29, 258), (29, 317), (47, 317), (47, 346)]
SPECS.update({
    "lespole_std": {**_SINGLECUT, "sample": "cherry_burst",
                    "finish": {"top": "burst_flame", "back": (112, 62, 38)}, "burst": {"by": "arch", "rings": (0.13, 0.36, 0.60, 0.86)}, "wood": "paint",
                    "binding": {"top": [(_CREAM, 2)], "side": [(_CREAM, 3)], "board": _CREAM},       # 单层奶油色，连侧面约 6 mm：照片实测
                    "rings": {"rgb": _CREAM, "up": (0.19, 0.12)}, "inlays": "trapezoid",
                    "guard_part": {"mm": _GUARD_LP, "rgb": (236, 220, 178), "lift": 0.12, "boxes": 6, "screws": [(84, 226)], "bracket": ((92, 238), (114, 238))},
                    "knob_rgb": (206, 150, 62), "toggle": {"d": 15, "rgb": (236, 220, 178), "ink": (120, 84, 48), "tip": (222, 164, 72)},
                    "jack": {"side": 106, "rgb": _CREAM}, "head": _BOOK},
    "lespole_custom": {**_SINGLECUT, "sample": "ebony",
                       "finish": {"top": "gloss"}, "wood": "paint", "inlays": "big_blocks",
                       # 正面、背面、琴头多层包边：白里夹黑线，连侧面约 7 mm（照片实测），层数按像素简化
                       "binding": {"top": [(_IVORY, 2), (_BLACK, 1), (_IVORY, 1)], "side": [(_IVORY, 3), (_BLACK, 1), (_IVORY, 1)], "back": [(_IVORY, 2)], "back_side": [(_IVORY, 2)],
                                   "head": [(_IVORY, 1), (_BLACK, 1), ((74, 73, 77), 1)], "board": _IVORY},      # 琴头最里一层压暗，不和字标抢
                       "rings": {"rgb": (34, 34, 38), "edge": (96, 96, 106), "up": (0.19, 0.12)},
                       "guard_part": {"mm": _GUARD_LP, "rgb": (30, 30, 34), "ply": [(_IVORY, 1), (_BLACK, 1), ((150, 148, 146), 1)], "lift": 0.12, "boxes": 6, "screws": [(84, 226)], "bracket": ((92, 238), (114, 238))},
                       "knob": "witch", "knob_rgb": (36, 35, 40), "knob_cap": (222, 214, 190),
                       "toggle": {"d": 15, "rgb": (32, 32, 36), "edge": (112, 110, 116), "ink": (222, 178, 88), "gilt": True, "tip": (236, 224, 190)},
                       "jack": {"side": 106},
                       "head": {**_BOOK, "emblem": {"shape": "shards", "mm": 97}, "button": {"size": (9, 9), "back": "sealed"}, "volute": True,
                                "truss": {"shape": "bell", "screws": (2, 16)}}},
    "eclipse": {**_SINGLECUT, "sample": "candy_apple_red", "thickness": 2.0,        # 比厚的那两把薄约 10 mm（评测给的 41 mm）
                "contour": {"front": [_FLAT, {"kind": "carve", "drop": 0.375, "zq": 0.125, "lip": 0.42, "flat_mm": _scale_mm(_CROWN, 0.96, 1.03)}],      # 拱比厚的那两把浅：估计
                            "back": [_FLAT, {"kind": "scoop", "side": -1, "y": (160, 215, 305, 365), "run": 1.5, "drop": 0.5}]},                 # 低音侧腰部的大切角，长约 220 mm、宽约 40 mm：照片实测
                "finish": {"top": "candy"}, "wood": "paint", "stopbar_mm": 168, "pickups_off": (45, 135), "pickup_styles": ("active", "active"),
                "binding": {"top": [(_IVORY, 1), (_BLACK, 1), (_IVORY, 1)], "side": [(_IVORY, 2), (_BLACK, 1), (_IVORY, 1)], "head": [(_IVORY, 1), (_BLACK, 1), (_IVORY, 1)], "board": _IVORY},
                "inlays": "flags", "knob": "barrel", "knobs_mm": [(80, 215), (107, 178), (117, 134)],      # 三只沿琴身边缘排成一条弯线，间距约 45 mm（照片实测）
                "toggle": {"d": 9}, "jack": {"side": 106}, "pins": [("top", -80)],
                # 高把位一侧的琴踵削得很顺：没有方块，四级小台阶
                "heel": {"kind": "set", "square_mm": (30, 64), "tiers": [(0.75, 0.1875, 1.5), (0.75, 0.5, 1.1875), (0.75, 0.875, 0.9375), (0.75, 1.3125, 0.6875)]},
                "lids": [{"disc": (-76, 388, 22), "screws": [(-76, 404), (-89, 379), (-63, 379)]},
                         {"mm": [(62, 70), (86, 58), (112, 66), (134, 96), (140, 130), (132, 168), (112, 178), (96, 160), (84, 128), (64, 108)], "screws": [(72, 74), (126, 92), (126, 164), (76, 108)]},
                         {"mm": [(-4, 44), (2, 38), (52, 38), (58, 44), (58, 56), (52, 62), (2, 62), (-4, 56)], "screws": [(2, 49), (50, 49)]}],
                # 尖顶琴头：两个尖外角，往里各一段内凹弧，中间一个尖；宽、长、弦柱位置照正面照实测
                "head": {"layout": "3+3", "face": "paint", "side": [(0, 26.5), (10, 28), (24, 30.5), (44, 31.5), (76, 32), (104, 33.5), (126, 36), (142, 38), (156, 40)],
                         "top": [(0, 156), (2.2, 153), (4.5, 149.5), (8, 146.5), (14, 144.5), (20, 144.5), (26, 146), (31, 149), (36, 153), (40, 157)],
                         "posts": [(9.5, 47), (9.5, 77), (9.5, 107)], "truss": {"shape": "leaf", "screws": (12,)}, "word": {"text": "esb", "mm": 128, "rgb": (238, 236, 230)},
                         "button": {"size": (8, 8), "back": "sealed"}}},
    "sj": {**_SINGLECUT, "sample": "heritage_cherry",
           "finish": {"top": "stain"}, "wood": "paint", "stopbar_mm": 189, "pickups_off": None,
           "trim_mm": [(-50, 402, -34.5, 450)],                       # 描图时连着琴颈根部的一条毛边：不是琴身
           # 正反两面宽斜边（约 25–30 mm，照片实测），琴角、两侧腰线、下琴身各一段，两头渐隐；切深是估计。(哪一侧, 渐入 y0–y1, 渐出 y2–y3, 宽度单位)
           "contour": {f: [_FLAT, {"kind": "bevel", "drop": 0.5, "zq": 0.25, "zones": [(-1, 28, 70, 165, 205, 0.80), (-1, 200, 245, 470, 480, 0.80), (1, 28, 70, 165, 200, 0.80), (1, 215, 262, 450, 460, 0.55)]}]
                       for f in ("front", "back")},
           # 护板只在高音侧：上缘下凹、外上角翘成尖、外缘顺着琴腰收进去再甩出来（照片描边）；两只拾音器之间往里伸到弦边
           "guard_part": {"mm": [(47, 386), (54, 381), (66, 373), (78, 373), (88, 378), (96, 390), (102, 372), (105, 350), (103, 326), (95, 296), (92, 274), (94, 256), (100, 240), (109, 226), (100, 214), (88, 207), (74, 214), (58, 228), (47, 234),
                                 (47, 304), (29, 304), (29, 336), (47, 336)],
                          "rgb": (30, 30, 34), "ply": [(_IVORY, 1)], "screws": [(52, 376), (94, 378), (34, 320), (99, 226), (56, 238)]},
           "binding": {"board": _CREAM}, "inlays": "trapezoid",
           "rings": {"rgb": (34, 34, 38), "edge": (90, 88, 94), "up": (0.17, 0.12)},
           "knob_rgb": (36, 35, 40), "knob_cap": "metal", "knob_ink": (150, 148, 146),
           "toggle": {"d": 15, "rgb": (32, 32, 36), "edge": (112, 110, 116), "ink": (214, 208, 194), "tip": (236, 224, 190)},
           "jack": {"face": (98, 53)}, "pins": [("back", 0, 392)],
           # 琴颈接得很高：小圆舌头搭在琴身背面
           "heel": {"kind": "set", "square_mm": (30, 60), "tiers": [(0.75, 0.25, 1.4375), (0.75, 0.5, 1.125), (0.75, 0.875, 0.8125)]},
           "lids": [{"mm": [(120, 203), (100, 203), (94, 194), (62, 70), (66, 59), (76, 53), (86, 55), (104, 82), (122, 130), (126, 156)],      # 带棱角的长盖板：背面照实测，按斜边让位略收
                     "screws": [(115, 184), (93, 170), (80, 118), (92, 74)]}],
           "head": {**_BOOK, "emblem": {"shape": "sprout", "mm": 92}}},
})
# ---------------------------------------------------------------- 双缺角提琴式拱面一把；V 形、折线形平板各一把
# 除了下面三项，原有选项新增的写法：
#   contour carve    dish 回弯槽有多深（只进法线）；scoops [((圆心毫米), 半径毫米, 深度)] 缺角处把面板连同外缘往下挖一勺，包边跟着走
#   finish           top 可以是 "flame"（虎纹，纹路跨过合缝左右对称）、"natural"（直木纹原木色）；edge_line 平板琴身的棱描一像素亮 / 暗；crest False = 台阶边不描亮线
#   binding          每层可以写第三个数 = 光滑度（漆下面露出的枫木边和塑料包边不一样）
#   bridge           "onepiece" 一体式摇把 + arm 摇把杆；knob "speed" 带一圈数字的直筒旋钮；inlays "birds" 小鸟（自己画的点阵，见 setneck.BIRDS）
#   guard_part       mount True = 拾音器、琴桥、旋钮装在护板上面，影子落在护板上
#   lids             "pill" (两头圆心毫米, 半径) 长圆盖板；"slot" 盖板上露出弹簧的长槽
#   jack             size (沿琴长, 沿厚度) 像素
#   head             top_bass 低音侧顶边另写（尖角一高一低）；layout "6" + outline（毫米描边）+ grid（几像素一格）单排弦钮，posts 用像素；
#                    truss 的 rgb / edge / spread（底下两颗螺丝离中线多远）；button 的 housing（背面盒子大小）、shape "half" 半月钮；emblem 的 at（像素）
BASE.update({
    "split_paint": False,                                             # 漆面贴图分成"正面"和"侧面、琴颈、琴头"两张：正面太大、一张放不下时更省
    "nut_rgb": None,                                                  # 上弦枕颜色：None = 骨色
    "blade": None,                                                    # 装在拱面上的多挡拨杆 {"tip" 杆帽颜色, "turn" 槽的转角}
})
_MAPLE_EDGE = (236, 212, 160)                                         # 面板没有染色的那一圈枫木
# 平台：拾音器框、琴桥都装在上面，两头照五金的实测位置圈出来（估计）
_CROWN_DC = [(-30, 364), (-32, 334), (-47, 318), (-52, 284), (-49, 240), (-54, 200), (-57, 165), (-50, 130), (-30, 112), (30, 112), (50, 130), (57, 165), (54, 200),
             (49, 240), (52, 284), (47, 318), (32, 334), (30, 364)]
_SLAB = {f: [_FLAT] for f in ("front", "back")}                       # 平板琴身：没有拱、没有切角，只有约 3 mm 的边缘圆角（估计）
_GUARD_V = [(-43, 474), (43, 474), (48, 466), (56, 430), (172, 122), (173, 112), (168, 104), (157, 101), (62, 178), (56, 186), (56, 272), (51, 278), (-54, 278), (-62, 274),
            (-104, 246), (-112, 246), (-117, 252), (-116, 262), (-56, 430), (-48, 466)]
_GUARD_X = [(-26, 430), (-28, 420), (-28, 354), (43, 354), (43, 314), (50, 309), (50, 283), (82, 283), (86, 292), (97, 322), (100, 352), (161, 532), (168, 556), (167, 566), (160, 570), (150, 564), (128, 540),
            (98, 508), (76, 494), (56, 487), (46, 478), (46, 430)]
# 冰球杆琴头（毫米，沿琴头面）：低音侧一条直斜边，斜率取 2:3，台阶才整齐；高音侧一条内凹弧甩到尖端。
# 照正面照实测（直角 −41…−50、弧线离中线 44 / 64 mm），长度按后倾缩短还原；尖端的圆角是估计
_STICK = [(-26.5, 0, "c"), (26.5, 0, "c"), (28, 18), (31, 36), (35.5, 56), (41, 75), (48, 94), (55.5, 110), (64, 124), (76, 140), (88, 156), (96, 167), (99, 174), (97, 180), (90, 184), (76, 186),
          (62, 186), (50.3, 186, "c"), (-46.4, 41, "c"), (-39, 32), (-32, 22), (-28, 11)]
SPECS.update({
    "custom24": {**BASE, "sample": "emerald",
                 "contour": {"front": [_FLAT, {"kind": "carve", "drop": 0.5, "zq": 0.125, "lip": 0.62, "dish": 0.10, "flat_mm": _CROWN_DC,       # 拱高 12–15 mm、回弯槽离边 30 mm 左右：估计
                                               "scoops": [((62, 384), 62, 0.27)]}],      # 高音侧缺角里面板往下挖一勺（位置照轮廓，深度估计）
                             "back": [_FLAT]},
                 "finish": {"top": "flame", "back": (112, 62, 38), "crest": False}, "burst": {"by": "arch", "rings": (0.10, 0.40, 0.80)}, "wood": "paint",
                 "binding": {"top": [(_MAPLE_EDGE, 2, 236)], "side": [(_MAPLE_EDGE, 3, 236)]},          # 露出的枫木边 3–5 mm：照片
                 "bridge": "onepiece", "arm": ((28, 141), 3.1, -22.5), "nut_rgb": (62, 62, 68), "back_plate": None,       # 摇把杆朝琴颈和高音侧；长度是估计
                 "rings": {"rgb": _CREAM, "up": (0.17, 0.12)}, "pickup_styles": ("open", "open"), "inlays": "birds",
                 "knob": "tophat", "knob_rgb": (38, 36, 40), "knob_ink": (222, 216, 198), "blade": {"tip": (34, 33, 38), "turn": 22.5},      # 槽顺着两只旋钮的连线
                 # 方正的琴踵，约 50 mm 宽，四角收圆
                 "heel": {"kind": "set", "square_mm": (30, 60), "tiers": [(0.75, 0.25, 1.6875), (0.75, 0.5, 1.25), (0.75, 0.8125, 0.875)]},
                 "jack": {"side": 97}, "pins": [("top", -95)],
                 # 弹簧腔盖约 137 × 67–83 mm、控制腔靴形盖约 93 × 150 mm：照片实测；控制腔盖的位置按旋钮推
                 "lids": [{"mm": [(-37, 118), (37, 118), (41, 122), (41, 130), (34, 250), (30, 255), (-30, 255), (-34, 250), (-41, 130), (-41, 122)],
                           "screws": [(-35, 125), (32, 125), (-28, 247), (25, 247)], "slot": (-28.5, 148, 28.5, 160)},
                          {"mm": [(54, 226), (80, 226), (87, 220), (94, 196), (108, 172), (132, 150), (139, 138), (139, 100), (132, 86), (116, 76), (92, 76), (78, 84), (66, 108), (56, 150), (50, 190), (50, 220)],
                           "screws": [(56, 219), (128, 142), (126, 92), (74, 98)]}],
                 "head": {"layout": "3+3", "face": "paint",
                          # 肩部外撇约 83 mm、腰约 52、顶约 56 mm；顶边是一道内凹弧，低音侧的尖角高几毫米：照片实测，长度按后倾缩短还原
                          "side": [(0, 26.5), (8, 27), (16, 30), (24, 35), (31, 40), (36, 41.5), (42, 40), (50, 36.5), (62, 33), (80, 29.5), (100, 27), (124, 26), (140, 26.5), (152, 27.5), (168, 29)],
                          "top": [(0, 146.5), (8, 146.5), (14, 148), (19, 151), (23, 155), (27, 160)], "top_bass": [(0, 146.5), (5, 147), (10, 149), (15, 152.5), (19, 157), (23, 162), (27, 167)],
                          "posts": [(10.5, 54), (7.5, 94), (5.5, 130)], "truss": {"shape": "slim", "screws": (3,)},
                          "button": {"size": (8, 10), "back": "sealed"}}},
    "flyingvee": {**BASE, "sample": "cherry", "thickness": 1.75,       # 35 mm：公开尺寸，和薄的双尖角那把一样
                  "trim_mm": [(213, -30, 230, 1), (-230, -30, -213, 1), (34.5, 526, 40, 540), (-40, 526, -34.5, 540)],      # 平滑曲线在尖角处冲出去的点：实物翼尖是圆的
                  "contour": _SLAB, "finish": {"top": "stain", "edge_line": True}, "wood": "paint", "bridge": "tom", "stopbar_mm": 258, "back_plate": None, "fb_end": True,
                  # 护板约 365 mm 长：左边一个尖伸进低音翼、绕开尾件、右边一条顺着高音翼收窄（照片实测，旋钮等位置照 outlines）
                  "guard_part": {"mm": _GUARD_V, "rgb": (236, 233, 224), "ply": [((66, 64, 70), 1)], "boxes": 9, "mount": True,
                                 "screws": [(-37, 466), (36, 466), (-64, 385), (63, 385), (-85, 318), (-104, 256), (86, 318), (124, 200), (162, 113), (64, 187), (-49, 285), (-2, 384)]},
                  "rings": {"rgb": (34, 34, 38), "edge": (92, 91, 98), "up": (0.17, 0.15)}, "pickup_styles": ("open", "open"),
                  "knob": "tophat", "knob_rgb": (36, 35, 40), "knob_cap": "metal", "knob_ink": (176, 174, 170), "toggle": {"d": 11, "tip": (236, 224, 190)},
                  "jack": {"face": (124, 169)}, "pins": [("back", 0, 486)],                 # 背带钉在琴踵上
                  "heel": {"kind": "set", "square_mm": (30, 60), "tiers": [(0.75, 0.25, 1.4375), (0.75, 0.5, 1.125), (0.75, 0.875, 0.8125)]},
                  # 箭头琴头：弦枕后内凹外撇到约 100 mm 的两只下角，直线收到圆头；照片实测，长度按后倾缩短还原
                  "split_paint": True,
                  "head": {"layout": "3+3", "face": "paint",
                           "side": [(0, 26.5), (8, 27.5), (16, 30.5), (24, 35), (32, 41), (39, 47), (43, 49.8), (47, 49.8), (180, 11.5), (200, 11.5)],
                           "top": [(0, 190), (4, 189.5), (8, 186), (11, 181), (13, 178), (50, 178)],
                           "posts": [(13.5, 64), (10.5, 100), (7.5, 135)], "truss": {"shape": "bullet", "screws": (4, 36, 36), "rgb": (236, 233, 224), "edge": (52, 50, 56), "spread": 4},
                           "button": {"size": (7, 10), "back": "sealed", "shape": "half"}}},
    "exploder": {**BASE, "sample": "natural", "thickness": 1.75,       # 同类平板琴身 35 mm（公开尺寸），这一把没有查到，照它（估计）
                 "trim_mm": [(103, 328, 110, 336), (-82, 352, -75, 360)],      # 平滑曲线留下的两处小毛刺
                 "contour": _SLAB, "finish": {"top": "natural", "edge_line": True}, "wood": "paint", "bridge": "tom", "stopbar_mm": 252, "back_plate": None, "fb_end": True,
                 # 护板只垫在两只拾音器之间和高音侧，往上伸进长琴角；下端是琴桥旁边一小截方头（照片）
                 "guard_part": {"mm": _GUARD_X, "rgb": (236, 233, 224), "ply": [((66, 64, 70), 1)], "boxes": 9, "mount": True,
                                "screws": [(-21, 418), (-21, 366), (56, 290), (75, 290), (87, 342), (107, 404), (131, 478), (158, 556), (108, 510), (62, 480)]},
                 "binding": {"board": _IVORY}, "rings": {"rgb": (34, 34, 38), "edge": (92, 91, 98), "up": (0.17, 0.15)}, "pickup_styles": ("open", "open"),
                 "knob": "speed", "knob_rgb": (36, 35, 40), "knob_ink": (226, 222, 212), "toggle": {"d": 11, "tip": (236, 224, 190)},
                 "jack": {"side": 194, "size": (9, 17)}, "pins": [("back", 0, 470)],
                 "heel": {"kind": "set", "square_mm": (30, 60), "tiers": [(0.75, 0.25, 1.4375), (0.75, 0.5, 1.125), (0.75, 0.875, 0.8125)]},
                 # 长圆盖板约 150 × 35 mm，斜着垫在三只旋钮后面，两头各一颗螺丝：照片实测
                 "lids": [{"pill": ((99, 280), (56, 157), 17), "screws": [(98, 281), (55, 156)]}],
                 "split_paint": True,
                 "head": {"layout": "6", "face": "veneer", "outline": _STICK, "grid": 2,
                          "posts": [(-9 + 6 * k, 24 + 9 * k) for k in range(6)],            # 像素：沿斜边 24 mm 一颗（照片实测），横 6 竖 9 和斜边平行
                          "truss": {"shape": "bell", "screws": (2, 16), "edge": (150, 148, 146)}, "emblem": {"shape": "sprout", "at": (33, 76)},
                          "button": {"size": (7, 7), "back": "sealed", "housing": (8, 8), "shape": "half"}}},
})
from . import hollow as HL  # noqa: E402  下面的规格要用它的外形和材质

# ---------------------------------------------------------------- 空心电吉他三把、木吉他三把（尺寸照厂家正面照实测，标"估计"的没有资料）
_WHITE = (240, 236, 222)
_MAHOGANY = (112, 62, 40)
_HOLLOW = {   # 拱面空心琴的共同部分
    "nut": "bone", "back_plate": None, "fb_end": True, "wood": "paint",
    "heel": {"kind": "set", "square_mm": (30, 60), "tiers": [(0.75, 0.3125, 1.75), (0.75, 0.625, 1.25), (0.75, 1.0, 0.8125)]},
}
_FLATTOP = {   # 木吉他的共同部分：平面板、厚侧板、贴面琴桥、尖下来的琴踵
    "nut": "bone", "back_plate": None, "fb_end": True, "wood": "paint", "bridge": "pins",
    "contour": {"front": [_FLAT], "back": [_FLAT]},
    "heel": {"kind": "set", "square_mm": (30, 60), "tiers": [(0.5625, 0.3125, 3.625), (0.625, 0.5, 2.5), (0.6875, 0.75, 1.75), (0.75, 1.125, 1.125), (0.75, 1.5, 0.8125)]},
}
SPECS.update({
    "es353": {**_HOLLOW, "sample": "cherry", "thickness": 2.25, "bridge": "tom", "stopbar_mm": 209, "pickup_styles": ("covered", "covered"),
              "contour": {"front": [_FLAT, {"kind": "carve", "drop": 0.375, "zq": 0.125, "lip": 0.42, "flat_mm": HL.ARCH_ES}], "back": [_FLAT]},      # 拱高是估计
              "finish": {"top": "acoustic", "grain": "maple", "back": ("maple", None), "neck": ("mahogany", None)},
              "binding": {"top": [(_CREAM, 2)], "side": [(_CREAM, 3)], "back": [(_CREAM, 1)], "back_side": [(_CREAM, 2)], "board": _CREAM},
              "fholes": HL.both_sides(*HL.F_ES), "inlays": "dots", "rings": {"rgb": (34, 34, 38), "edge": (92, 91, 98), "up": (0.17, 0.12)},
              "guard_part": {"mm": HL.GUARD_ES, "rgb": (30, 30, 34), "ply": [(_IVORY, 1)], "lift": 0.12, "boxes": 7, "screws": [(36, 420)], "bracket": ((108, 298), (134, 298))},
              "knob": "tophat", "knob_rgb": (36, 35, 40), "knob_cap": "metal", "knob_ink": (206, 202, 190), "toggle": {"d": 11, "tip": (232, 196, 128)},
              "jack": {"face": (78, 52)}, "pins": [("back", 0, 424)],
              "head": {**_BOOK, "emblem": {"shape": "crown", "mm": 97}, "truss": {"shape": "bell", "screws": (2, 16), "edge": (226, 222, 210)},
                       "button": {"rgb": (212, 210, 178), "size": (9, 9), "back": "ridged"}}},
    "whitefalkon": {**_HOLLOW, "sample": "white", "bridge": "ebony", "tail": "roller", "stopbar_mm": 112, "pickup_styles": ("filter", "filter"),
                    "contour": {"front": [_FLAT, {"kind": "carve", "drop": 0.25, "zq": 0.25, "lip": 0.42, "flat_mm": HL.ARCH_FALCON}], "back": [_FLAT]},
                    "finish": {"top": "gloss"},
                    "binding": {"top": [(HL.GOLD_SPARKLE, 3), (_BLACK, 1)], "side": [(HL.GOLD_SPARKLE, 3), (_BLACK, 1)], "back": [(HL.GOLD_SPARKLE, 2)], "back_side": [(HL.GOLD_SPARKLE, 3)],
                                "head": [(HL.GOLD_SPARKLE, 2), (_BLACK, 1)], "board": HL.GOLD_SPARKLE},
                    "fholes": HL.both_sides(*HL.F_FALCON), "inlays": "humps", "rings": {"rgb": "metal", "up": (0.15, 0.12)},
                    "guard_part": {"mm": HL.GUARD_FALCON, "mat": HL.PLEXI, "lift": 0.12, "boxes": 7, "art": "bird", "screws": [(38, 418), (104, 230)], "bracket": ((112, 290), (138, 290))},
                    "knob": "barrel", "toggle": {"d": 9}, "toggles": [(-115, 404)], "jack": {"side": 90, "size": (9, 9)}, "pins": [("back", 0, 500)],
                    "head": {"layout": "3+3", "face": "paint",
                             "side": [(0, 26.5), (10, 28), (22, 36), (34, 45), (46, 49.5), (58, 48.5), (76, 43), (98, 40), (124, 41), (158, 45), (196, 48.5)],
                             # V 形顶口：一级四像素，少几只方块
                             "top": [(0, 177), (8.8, 177), (8.9, 182), (17.6, 182), (17.7, 186.5), (28.7, 186.5), (28.8, 191), (39.7, 191), (39.8, 195), (49, 195)],
                             "posts": [(12, 60), (12, 101), (12, 142)], "truss": {"shape": "vee", "screws": (4, 18), "rgb": (214, 168, 72), "edge": (120, 78, 26)},
                             "word": {"text": "gretch", "mm": 162, "rgb": (178, 108, 26)}, "button": {"size": (8, 9), "back": "sealed"}}},
    "rick33": {**_HOLLOW, "sample": "fireglo", "thickness": 1.875, "bridge": "cover", "tail": "lattice", "stopbar_mm": 70, "pickup_styles": ("toaster", "toaster"),
               "contour": {f: [{"kind": "roundover", "run": 0.5, "drop": 0.25}] for f in ("front", "back")},
               "finish": {"top": "acoustic", "grain": "maple", "back": ("maple", (206, 74, 34)), "both": True, "neck": ("maple", (226, 176, 108)), "side": (150, 26, 18), "head": HL.lacquer((176, 44, 26)),
                          "rings": {"fireglo": [(128, 18, 16), (166, 28, 18), (196, 50, 26), (216, 88, 36), (230, 128, 52), (238, 160, 76)]}},
               "burst": {"by": "lobe", "at": (0, 205), "r": (205, 235), "rim": 62, "limits": (0.90, 0.76, 0.62, 0.48, 0.34)},
               "fholes": [HL.SLASH_RICK], "inlays": "wedges", "rings": {"rgb": "metal", "up": (0.10, 0.10)},
               "guard_part": {"mm": HL.GUARD_RICK, "rgb": (238, 236, 228), "boxes": 6, "screws": [(38, 318), (152, 206), (104, 58), (54, 180)], "upper": {"mm": HL.GUARD_RICK_UP, "boxes": 6, "screws": [(108, 200), (160, 190), (108, 62)]}},
               "knob": "tophat", "knob_rgb": (36, 35, 40), "knob_cap": "metal", "knob_ink": (206, 202, 190), "toggle": {"d": 9, "tip": (36, 35, 40)},
               "jack": {"side": 96, "size": (11, 13)}, "pins": [("back", 0, 346)],
               "head": {"layout": "3+3", "face": "paint", "outline": HL.HEAD_RICK, "posts": [(9.5, 44), (9.5, 84), (9.5, 124)], "posts_treble": [(9.5, 56), (9.5, 96), (9.5, 136)],
                        "blade": {"mm": HL.BLADE_RICK, "rgb": (240, 238, 230), "word": "Rickenbaker", "from": 12}, "button": {"size": (8, 8), "back": "sealed"}}},
    "md28": {**_FLATTOP, "sample": "natural", "tail_mm": 206,
             "finish": {"top": "acoustic", "grain": "spruce", "back": ("rosewood", (92, 52, 38)), "neck": ("mahogany", _MAHOGANY), "head": HL.lacquer((74, 42, 32), "rosewood"),
                        "rings": {"sunburst": [(34, 18, 12), (84, 42, 20), (142, 82, 34), (190, 124, 52), (220, 160, 74)]}},
             "burst": {"by": "lobe", "at": (0, 215), "r": (190, 215), "rim": 46, "more": [((0, 430), (150, 120))], "limits": (0.92, 0.80, 0.68, 0.54)},
             "binding": {"top": [(_WHITE, 2), (HL.HERRING, 2)], "side": [(_WHITE, 3), (_BLACK, 1)], "back": [(_WHITE, 2), (_BLACK, 1)], "back_side": [(_WHITE, 3), (_BLACK, 1)]},
             "soundhole": {"at": (0, 360), "r": 50, "inside": (150, 98, 70), "rings": [(_BLACK, 1), (None, 1), (_BLACK, 1), (_WHITE, 1), (_BLACK, 1), (_WHITE, 1), (_BLACK, 1), (None, 1), (_BLACK, 1)]},
             "bridge_part": {"rgb": (44, 36, 36), "shape": HL.poly(HL.BELLY), "box": (-82, 186, 82, 234), "block": (-34, 196, 34, 228), "pin": (236, 230, 212), "pin_dot": (60, 40, 32)},
             "guard_part": {"mm": HL.GUARD_D, "mat": "tortoise", "boxes": 6}, "inlays": "dots",
             "back_strip": [(210, 170, 108), (120, 50, 36), (60, 78, 58), (210, 170, 108)], "heel_cap": _WHITE,
             "head": {"layout": "3+3", "face": "paint", "side": [(0, 26.5), (10, 28), (22, 31.5), (30, 33), (100, 35), (168, 38)], "top": [(0, 168), (40, 168)],
                      "posts": [(10.5, 48), (10.5, 86), (10.5, 124)], "word": {"text": "marlowe", "mm": 150, "rgb": (226, 186, 98)}, "button": {"size": (9, 9), "back": "ridged", "shape": "half"}}},
    "gj200": {**_FLATTOP, "sample": "vintage_burst", "tail_mm": 229,
              "finish": {"top": "acoustic", "grain": "spruce", "back": ("flame", (196, 128, 62)), "neck": ("maple", (190, 120, 58)),
                         "rings": {"vintage_burst": [(40, 20, 12), (92, 46, 20), (150, 88, 34), (200, 138, 58), (230, 180, 92)]}},
              "burst": {"by": "lobe", "at": (0, 215), "r": (205, 235), "rim": 48, "more": [((0, 440), (165, 135))], "limits": (0.94, 0.82, 0.70, 0.56)},
              "binding": {"top": [(_CREAM, 2), (_BLACK, 1), (_CREAM, 1), (_BLACK, 1)], "side": [(_CREAM, 3), (_BLACK, 1), (_CREAM, 1)], "back": [(_CREAM, 2), (_BLACK, 1)], "back_side": [(_CREAM, 3)],
                          "head": [(_CREAM, 2)], "board": _CREAM},
              "soundhole": {"at": (0, 390), "r": 50, "inside": (176, 124, 74), "rings": [(_BLACK, 1), (_CREAM, 1), (_BLACK, 1), (None, 1), (_CREAM, 1), (_BLACK, 1), (_CREAM, 1), (_BLACK, 1)]},
              "bridge_part": {"rgb": (74, 42, 32), "shape": HL.MOUSTACHE, "box": (-96, 190, 96, 256), "block": (-36, 214, 36, 250), "boxes": 9, "pin": (236, 230, 212), "inlay": HL.moustache_pearl},
              "guard_part": {"mm": HL.GUARD_J, "mat": HL.RED_SHELL, "boxes": 8, "art": "flowers"}, "inlays": "crowns",
              "back_strip": [_BLACK, _CREAM, _CREAM, _BLACK], "heel_cap": _CREAM,
              "head": {**_BOOK, "emblem": {"shape": "crown", "mm": 97}, "truss": {"shape": "bell", "screws": (2, 16), "edge": (226, 214, 178)}}},
    "t814ce": {**_FLATTOP, "sample": "natural", "tail_mm": 201,
               "finish": {"top": "acoustic", "grain": "spruce", "back": ("rosewood", (104, 62, 44)), "neck": ("mahogany", (134, 80, 52)), "head": HL.lacquer((44, 36, 36), "rosewood"),
                          "rings": {"kona_edgeburst": [(64, 32, 16), (108, 62, 28), (160, 108, 54), (206, 154, 88)], "shaded_edgeburst": [(38, 22, 14), (92, 54, 28), (160, 112, 62), (218, 178, 114)]}},
               "burst": {"by": "lobe", "at": (0, 220), "r": (520, 620), "rim": 58, "limits": (0.88, 0.68, 0.46)},
               "binding": {"top": [((186, 128, 74), 2), (_BLACK, 1)], "side": [((186, 128, 74), 3), (_BLACK, 1)], "back": [((186, 128, 74), 2)], "back_side": [((186, 128, 74), 3)], "head": [((186, 128, 74), 1)]},
               "soundhole": {"at": (0, 356), "r": 50, "inside": (150, 98, 70), "rings": [((96, 58, 40), 1), (_BLACK, 1), (HL.ABALONE, 2), (_BLACK, 1), ((96, 58, 40), 1)]},
               "bridge_part": {"rgb": (44, 36, 36), "shape": HL.poly(HL.WING), "box": (-84, 176, 84, 236), "block": (-34, 192, 34, 220), "pin": (42, 38, 42), "pin_dot": (206, 200, 186)},
               "guard_part": {"mm": HL.GUARD_T, "mat": HL.ROSE_GUARD, "boxes": 6}, "inlays": "leaves",
               "side_knobs": [-74, -58, -42], "heel_cap": (96, 58, 40), "back_strip": [_BLACK, (186, 128, 74), (186, 128, 74), _BLACK],
               "head": {"layout": "3+3", "face": "paint", "side": [(0, 26.5), (10, 28.5), (22, 33), (30, 35), (100, 35.5), (160, 37)],
                        "top": [(0, 166), (13, 166), (15, 163), (21, 158.5), (29, 156), (38, 155.5)], "posts": [(10.5, 47), (10.5, 84), (10.5, 121)],
                        "word": {"text": "talon", "mm": 149}, "truss": {"shape": "leaf", "screws": (12,)}, "button": {"size": (8, 9), "back": "sealed"}}},
})
# 样品以外的配色：只写和样品不一样的地方。形状一律不变，换的是漆、木头和随漆色搭配的塑料件
_GLOSS, _BROWN = {"top": "gloss"}, (112, 62, 38)
_BLACK_LACQUER = S.Mat((26, 26, 30), 238, 4)
_GUARD_DARK = {"guard_part": {"rgb": (30, 30, 34), "ply": [(_IVORY, 1)]}}                    # 白琴配黑护板：边上露一线白
VARIANTS = {
    "lespole_std": {"honey_burst": {"finish": {"top": "burst_flame", "back": _BROWN, "rim": (84, 36, 12)}},
                    "tobacco_burst": {"finish": {"top": "burst_flame", "back": (84, 46, 30), "rim": (18, 10, 10)}},
                    "goldtop": {"finish": {"top": "gold", "back": _BROWN}}},                      # 只有面板喷金，背面、琴颈露桃花心木
    "lespole_custom": {"wine_red": {"finish": {"top": "stain"}}},
    "eclipse": {"black": {"finish": _GLOSS}, "goldtop": {"finish": {"top": "gold", "back": _BROWN, "head": _BLACK_LACQUER}}},
    "sj": {"ebony": {"finish": _GLOSS}, "polar_white": {"finish": _GLOSS}},
    # glow：亮条由暗到亮偏向哪种颜色（染料最薄、透出枫木的地方）
    "custom24": {k: {"finish": {"top": "flame", "back": _BROWN, "crest": False, "glow": g}} for k, g in {
        "lilac": [(168, 112, 214), (186, 134, 226), (208, 166, 238), (226, 196, 246)],
        "fire_red": [(244, 116, 44), (250, 140, 56), (254, 172, 84), (255, 202, 124)],
        "charcoal_burst": [(136, 136, 142), (156, 156, 160), (184, 184, 186), (208, 208, 208)]}.items()},
    "flyingvee": {"ebony": {"finish": {**_GLOSS, "edge_line": True}}, "polar_white": {"finish": {**_GLOSS, "edge_line": True}, **_GUARD_DARK}},
    "exploder": {"ebony": {"finish": {**_GLOSS, "edge_line": True}}, "polar_white": {"finish": {**_GLOSS, "edge_line": True}, **_GUARD_DARK}},
    "es353": {"vintage_burst": {"finish": {"top": "acoustic", "grain": "maple", "back": ("maple", None), "both": True, "side": (62, 30, 18), "neck": ("mahogany", (96, 50, 34)),
                                           "rings": {"vintage_burst": [(42, 20, 12), (92, 42, 20), (148, 82, 32), (192, 122, 46), (215, 150, 60)]}},
                                "burst": {"by": "lobe", "at": (0, 205), "r": (190, 215), "rim": 46, "more": [((0, 410), (160, 120))], "limits": (0.92, 0.80, 0.68, 0.54)}},
              "natural": {"finish": {"top": "acoustic", "grain": "maple", "back": ("maple", None), "neck": ("mahogany", (164, 106, 66))}}},
    "rick33": {"jetglo": {"finish": _GLOSS},
               "mapleglo": {"finish": {"top": "acoustic", "grain": "maple", "back": ("maple", None), "neck": ("maple", (224, 188, 132)), "head": HL.lacquer((222, 190, 138))}}},
    "gj200": {"natural": {"finish": {"top": "acoustic", "grain": "spruce", "back": ("flame", (214, 160, 94)), "neck": ("maple", (212, 164, 104))}},
              "ebony": {"finish": _GLOSS},
              "wine_red": {"finish": {"top": "acoustic", "grain": "spruce", "back": ("flame", (120, 28, 32)), "neck": ("maple", (104, 26, 30))}}},
}
VARIANTS["flyingvee"]["polar_white"]["head"] = {"truss": {**SPECS["flyingvee"]["head"]["truss"], "rgb": (34, 33, 38), "edge": (150, 148, 146)}}      # 白琴头配黑盖板
VARIANTS["whitefalkon"] = {"black": {"head": {"word": {**SPECS["whitefalkon"]["head"]["word"], "rgb": (232, 184, 88)}}}}      # 黑琴头上的字要亮一些
VARIANTS["md28"] = {"ambertone": {"finish": {**SPECS["md28"]["finish"], "rings": {"ambertone": [(150, 90, 34), (176, 112, 44), (196, 130, 52), (207, 141, 59), (212, 146, 62)]}}}}      # 琥珀色：只有边上一圈略深
SPECS = {k: {**BASE, **({"knob_style": "round"} if v.get("sample") else {}), **v} for k, v in SPECS.items()}

NICKEL = S.Mat(None, 214, 255, 0, S.p_flat, colors=S.STEEL_RAMP)     # 品丝、磁极：不随五金颜色变
MAPLE = S.Mat((226, 190, 128), 222, 11, 0, S.p_grain, 0.9)            # 亮光透明漆下的枫木
ROSE = S.Mat((86, 54, 42), 96, 9, 22, S.p_rosewood, 1.05)             # 不上漆的玫瑰木：哑，木孔更糙
EBONY = S.Mat((46, 41, 43), 122, 9, 14, S.p_rosewood, 0.6)            # 乌木：更黑更密，木孔不明显
WALNUT = S.Mat((112, 72, 48), 222, 11, 0, S.p_grain, 0.8)
BONE = S.Mat((230, 220, 194), 158, 11, 6)
STEEL = S.Mat(None, 214, 255, 0, S.p_flat, colors=S.STEEL_RAMP)
CHROME = S.Mat(None, 236, 255, 0, S.p_flat, colors=S.CHROME_RAMP)
SATIN = S.Mat(None, 204, 255, 0, S.p_brush_h, colors=S.CHROME_RAMP)
BLACK_RAMP = [(16, 16, 20), (28, 28, 33), (40, 40, 46), (54, 54, 61), (76, 77, 85), (112, 114, 123), (158, 160, 168)]
BLK = S.Mat(None, 206, 255, 0, S.p_flat, colors=BLACK_RAMP)           # 黑色五金：黑铬
BLK_SATIN = S.Mat(None, 186, 255, 0, S.p_brush_h, colors=BLACK_RAMP)
GOLD_RAMP = [(74, 48, 22), (116, 80, 34), (164, 122, 52), (206, 164, 74), (228, 192, 104), (244, 218, 146), (254, 240, 190)]
GOLD = S.Mat(None, 232, 231, 0, S.p_flat, colors=GOLD_RAMP)           # F0 231 = LabPBR 的金
GOLD_SATIN = S.Mat(None, 198, 231, 0, S.p_brush_h, colors=GOLD_RAMP)
BRASS = S.Mat(None, 206, 255, 0, S.p_flat, colors=S.BRASS_RAMP)
ROASTED = S.Mat((184, 128, 76), 150, 10, 0, S.p_grain, 1.0)           # 烤枫木：缎面
WOODS = {"maple": MAPLE, "roasted_maple": ROASTED, "black": S.Mat((33, 32, 37), 206, 11, 0, S.p_flat)}      # black：枫木琴颈整根喷黑亮漆
NICKEL_RAMP = [(62, 58, 60), (102, 97, 94), (146, 140, 132), (186, 179, 168), (212, 206, 194), (234, 229, 217), (252, 248, 238)]
NICKEL_HW = S.Mat(None, 222, 255, 0, S.p_flat, colors=NICKEL_RAMP)    # 镍色五金：比镀铬暖一点、略软
HARDWARE = {"nickel": (NICKEL_HW, S.Mat(None, 196, 255, 0, S.p_brush_h, colors=NICKEL_RAMP), NICKEL_HW), "chrome": (CHROME, SATIN, STEEL), "black": (BLK, BLK_SATIN, BLK), "gold": (GOLD, GOLD_SATIN, GOLD)}      # 亮面、拉丝面、螺丝
TORTOISE = S.Mat(None, 176, 11, 0, S.p_tortoise, colors=[(40, 16, 10), (56, 24, 14), (72, 31, 16), (92, 41, 20), (122, 60, 26), (152, 80, 32), (182, 104, 46)])
LEATHER = S.Mat((92, 60, 40), 88, 9, 40)
WEB = S.Mat((222, 222, 222), 62, 9, 60, S.p_webbing, 0.7, )


def has(m, c):
    if m["id"] not in SPECS or os.environ.get("RIFF_MOD_ID"):         # 附属模组沿用通用生成器
        return False
    return True


def spec_for(mid, cid):
    """一种配色的规格：型号的规格上盖一层 VARIANTS。漆（finish）整项替换，别的字典只换写到的键。"""
    spec = dict(SPECS[mid])
    for k, v in VARIANTS.get(mid, {}).get(cid, {}).items():
        spec[k] = {**spec[k], **v} if isinstance(v, dict) and isinstance(spec[k], dict) and k != "finish" else v
    return spec


# ------------------------------------------------------------------ 几何工具
def _maximal(allowed):
    """allowed 里所有"不能再长大"的矩形 (i0, j0, i1, j1)。"""
    j0, j1 = min(c[1] for c in allowed), max(c[1] for c in allowed) + 1
    rows = {j: {i for i, k in allowed if k == j} for j in range(j0 - 1, j1 + 1)}
    out = set()
    for a in range(j0, j1):
        row = set(rows[a])
        for b in range(a, j1):
            row &= rows[b]
            if not row:
                break
            for i in row:
                if i - 1 in row:
                    continue
                e = i
                while e in row:
                    e += 1
                run = set(range(i, e))
                if not run <= rows[a - 1] and not run <= rows[b + 1]:
                    out.add((i, a, e, b + 1))
    return sorted(out)


def cover(target, allowed=None):
    return _cover(frozenset(target), frozenset(allowed or target))


@functools.lru_cache(maxsize=512)                                     # 同型号各配色的几何一样，只算一次
def _cover(target, allowed, tries=300):
    """用最少的矩形盖住 target；矩形可以互相重叠、也可以伸进 allowed 里（那里会被更高的盒子挡住），
    重叠处贴图按位置取、颜色相同，不会闪。做法：只在极大矩形里挑（集合覆盖），先化简（被包含的矩形、必选的矩形），
    剩下的用固定种子的多次贪心 + 去冗余取最好的一次，结果是确定的。"""
    allowed = set(allowed) | set(target)
    sets = {}
    for q in _maximal(allowed):
        g = frozenset((i, j) for i in range(q[0], q[2]) for j in range(q[1], q[3])) & frozenset(target)
        if g:
            sets[q] = set(g)
    left, picked = set(target), []
    while left:                                                     # 化简到不动为止
        n = (len(left), len(sets))
        keys = sorted(sets, key=lambda q: (-len(sets[q]), q))
        keep = []
        for q in keys:
            if sets[q] and not any(sets[q] <= sets[k] for k in keep):
                keep.append(q)
        sets = {q: sets[q] for q in keep}
        by = {}
        for q in keep:
            for c in sets[q]:
                by.setdefault(c, []).append(q)
        for q in sorted({v[0] for v in by.values() if len(v) == 1}):
            picked.append(q)
            left -= sets.pop(q)
        sets = {q: g & left for q, g in sets.items() if g & left}
        if n == (len(left), len(sets)):
            break
    best = None
    rnd = random.Random(7)
    keys = sorted(sets)
    for t in range(tries if left else 0):
        todo, sel = set(left), []
        while todo:
            top = max(len(sets[q] & todo) * (1 + 0.35 * rnd.random() * (t > 0)) for q in keys) if t == 0 else None
            if t == 0:
                q = next(k for k in keys if len(sets[k] & todo) == top)
            else:
                q = max(keys, key=lambda k: len(sets[k] & todo) * (1 + 0.5 * rnd.random()))
            sel.append(q)
            todo -= sets[q]
        for q in sorted(sel, key=lambda k: len(sets[k])):          # 去掉多余的
            if all(any(c in sets[o] for o in sel if o != q) for c in sets[q]):
                sel.remove(q)
        if best is None or len(sel) < len(best):
            best = sel
    out, left = [], set(target)
    for q in sorted(picked + (best or []), key=lambda k: (-(k[2] - k[0]) * (k[3] - k[1]), k)):
        got = {(i, j) for i in range(q[0], q[2]) for j in range(q[1], q[3])} & left
        if got:                                                     # 收回没用的边：只留到新盖住的格子
            out.append((min(c[0] for c in got), min(c[1] for c in got), max(c[0] for c in got) + 1, max(c[1] for c in got) + 1))
            left -= got
    return tuple(out)


TALL = {"body", "body_back", "body_riser", "back_riser", "edge_u"}      # 琴身可以比 16 单位长：拼大图之前 uv 可以超过 16


def el(x0, y0, z0, x1, y1, z1, faces, name=None, rot=None):
    """faces：{面: (贴图键, uv, 旋转)}。"""
    e = {"from": [round(v, 4) for v in (x0, y0, z0)], "to": [round(v, 4) for v in (x1, y1, z1)], "faces": {}}
    for d, spec in faces.items():
        lim = 20.0 if spec[0] in TALL else 16.0
        f = {"texture": "#" + spec[0], "uv": [round(max(0.0, min(lim, v)), 4) for v in spec[1]]}
        if len(spec) > 2 and spec[2]:
            f["rotation"] = spec[2]
        e["faces"][d] = f
    if name:
        e["name"] = name
    if rot:
        e["rotation"] = {"angle": rot[0], "axis": rot[1], "origin": [round(v, 4) for v in rot[2]]}
    return e


class Atlas:
    """小零件拼在一张贴图里：add 画一块小图并返回它的 uv。"""

    def __init__(self, size=128, key="parts"):
        self.s, self.key = S.Surf(size, ppu=FP), key
        self.x = self.y = self.row = 0
        self.uv = {}

    def add(self, name, w, h, paint):
        if self.x + w > self.s.w:
            self.x, self.y, self.row = 0, self.y + self.row + 1, 0
        if self.y + h > self.s.h:
            raise ValueError("atlas full")
        paint(self.s, self.x, self.y)
        k = 16 / self.s.w
        self.uv[name] = (self.key, [self.x * k, self.y * k, (self.x + w) * k, (self.y + h) * k])
        self.x += w + 1
        self.row = max(self.row, h)
        return self.uv[name]

    def __getitem__(self, name):
        return self.uv[name]


def smooth01(a, b, v):
    t = max(0.0, min(1.0, (v - a) / ((b - a) or 1)))
    return t * t * (3 - 2 * t)


# ------------------------------------------------------------------ 琴身
def cx0(i):
    return X.cell_x0(i, C)


def cy0(j):
    return X.cell_y0(j, C)


def poly_dist(poly, x, y):
    """点到多边形边线的距离。"""
    best = 1e9
    for (ax, ay), (bx, by) in zip(poly, poly[1:] + poly[:1]):
        dx, dy = bx - ax, by - ay
        t = max(0.0, min(1.0, ((x - ax) * dx + (y - ay) * dy) / ((dx * dx + dy * dy) or 1)))
        best = min(best, (x - ax - t * dx) ** 2 + (y - ay - t * dy) ** 2)
    return math.sqrt(best)


def _inside(poly, x, y):
    hit = False
    for (ax, ay), (bx, by) in zip(poly, poly[1:] + poly[:1]):
        if (ay > y) != (by > y) and x < ax + (bx - ax) * (y - ay) / (by - ay):
            hit = not hit
    return hit


class Body:
    def __init__(self, m, spec):
        self.name = m["body"]
        self.meta = O.BODY_META[self.name]
        self.spec = spec
        self.T = spec["thickness"] or self.meta["thickness"]
        self.z0, self.z1 = 8 - self.T / 2, 8 + self.T / 2
        cmap = {}
        rows_ = O.CELL_MAPS.get(self.name, [])                      # 逐格像素图的琴：每个 0.5 格拆成 2×2，外形不变
        for r, line in enumerate(rows_):
            for k, ch in enumerate(line):
                if ch != ".":
                    cmap.update({((k + 5) * 2 + a, (len(rows_) - 1 - r) * 2 + b): ch for a in (0, 1) for b in (0, 1)})
        shape = [(x, y) for x, y in O.body(self.name) if not any(a < x < c and b < y < d for a, b, c, d in spec["trim_mm"])]
        self.cells = set(cmap) or X.clean(X.cells_of([G.mm(x, y) for x, y in shape], C))
        self.poly = [G.mm(x, y) for x, y in shape]
        for _ in range(0 if cmap else 2):                           # 三面都是木头的单格小缺口补上（0.25 格上这是取样毛刺，不是腰线那样的特征）
            hole = {n for c in self.cells for n in X.neighbours4(c)} - self.cells
            self.cells |= {n for n in hole if sum(q in self.cells for q in X.neighbours4(n)) >= 3}
        if spec["handle_mm"]:                                       # 提手：直通的开孔，内壁也是上漆的侧面
            self.cells -= X.cells_of([G.mm(x, y) for x, y in spec["handle_mm"]], C)
        self.rows = {}
        for i, j in self.cells:
            a, b = self.rows.get(j, (i, i))
            self.rows[j] = (min(a, i), max(b, i))
        self.x0 = min(cx0(c[0]) for c in self.cells)
        self.x1 = max(cx0(c[0]) for c in self.cells) + C
        self.y1 = max(cy0(c[1]) for c in self.cells) + C
        self.tall = max(256, int(math.ceil(self.y1 * BP / 16 - 1e-6)) * 16)      # 琴身贴图的高
        self.outside = {n for c in self.cells for n in ((c[0] + a, c[1] + b) for a in (-1, 0, 1) for b in (-1, 0, 1))} - self.cells
        self.rim = {c for c in self.cells if any(n not in self.cells for n in X.neighbours4(c))}
        self.hole = HL.hole_cells(spec["soundhole"]) if spec["soundhole"] else set()
        self.guard = (X.clean(X.cells_of([G.mm(x, y) for x, y in G.GUARD_MM[self.name]], C)) & self.cells) - self.rim if self.name in G.GUARD_MM else set()
        if spec["guard_part"]:                                      # 护板是单独的零件（setneck.guard），琴身照常削
            self.guard = set()
        if spec["sample"]:                                            # 描图留下的单格毛刺：护板上窄于两格的尖角去掉
            sq = [{(i + a, j + b) for a in (0, 1) for b in (0, 1)} for i, j in self.guard]
            self.guard = set().union(*[q for q in sq if q <= self.guard])
            if self.name == "t_type":                               # 护板下沿是一条直线：描图的最低一排只有半截，补齐
                low = min(j for _, j in self.guard)
                self.guard |= {(i, low) for i, j in self.guard if j == low + 1}
            if self.name == "offset_jg":                            # 同上：最低一排是两小截突出的毛边，去掉
                low = min(j for _, j in self.guard)
                self.guard = {c for c in self.guard if c[1] > low}
        if cmap:                                                    # 三层：外圈主色、里面一圈台阶色、面板色；护板和控制条也在图里
            half = {(i // 2, j // 2) for i, j in cmap}
            out_ = {c for c in half if any(n not in half for n in X.neighbours4(c))}
            self._rings = {(i, j): 0 if (i // 2, j // 2) in out_ else 1 if any(n in out_ for n in X.neighbours4((i // 2, j // 2))) else 2 for i, j in cmap}
            self.guard = {c for c, ch in cmap.items() if ch in "KS"}
        top = O._top_center(self.name)
        w, h = spec["heel"]["square_mm"]
        self.square = {c for c in self.cells if abs(cx0(c[0]) + C / 2 - 8) * U <= w and cy0(c[1]) * U >= top - h}
        self.pocket_y = max(cy0(c[1]) + C for c in self.cells if abs(cx0(c[0]) + C / 2 - 8) < 0.2)
        self._arch_setup()
        self.fd = {c: self._level("front", c) for c in self.cells}
        self.bd = {c: self._level("back", c) for c in self.cells}
        for face, lev in (("front", self.fd), ("back", self.bd)):
            if self.arches[face]:
                self._tidy(lev)
        if any(f.get("scoops") for f in self.arches["front"]):
            base = self.arches["front"][0]["drop"]
            self.dips = {v: n + 1 for n, v in enumerate(sorted({self.fd[c] for c in self.rim if self.fd[c] > base}))}
        self._slopes = {}

    def edge_dist(self, x, y):
        """点到琴身外缘（格子边）的距离，单位。"""
        best = 9.0
        ci, cj = int(math.floor((x - X.GX) / C)), int(math.floor(y / C))
        for i, j in ((ci + a, cj + b) for a in range(-3, 4) for b in range(-3, 4)):       # 圆角只看 0.5 单位以内
            if (i, j) in self.cells:
                continue
            a, b = cx0(i), cy0(j)
            dx = max(a - x, 0, x - a - C)
            dy = max(b - y, 0, y - b - C)
            d = dx * dx + dy * dy
            if d < best:
                best = d
        return math.sqrt(best)

    def side_dist(self, x, y, side):
        """沿 x 到低音侧（side=−1）/ 高音侧外缘的距离：切角的坡从这条边往里走。"""
        j = int(math.floor(y / C))
        ds = []
        for k, w in ((j - 4, 1), (j - 2, 2), (j - 1, 3), (j, 3), (j + 1, 3), (j + 2, 2), (j + 4, 1)):   # 多行加权，坡的走向不跟着单格台阶跳
            row = self.rows.get(k)
            if row:
                e = cx0(row[0]) if side < 0 else cx0(row[1]) + C
                ds.append(((x - e) if side < 0 else (e - x), w))
        return sum(d * w for d, w in ds) / sum(w for _, w in ds) if ds else 9.0

    def depth_at(self, face, x, y, parts=("roundover", "scoop")):
        """连续深度场（单位）：正面 / 背面在 (x, y) 处比最高面低多少。"""
        total = 0.0
        for f in self.spec["contour"][face]:
            if f["kind"] not in parts:
                continue
            if f["kind"] == "roundover":
                d = self.edge_dist(x, y)
                if d < f["run"]:
                    total += f["drop"] * (1 - d / f["run"]) ** 1.4
            elif f["kind"] == "scoop":
                a, b, c, d_ = f["y"]
                fade = smooth01(a, b, y * U) * (1 - smooth01(c, d_, y * U))
                if fade > 0:
                    d = max(0.0, self.side_dist(x, y, f["side"]))
                    total += f["drop"] * max(0.0, 1 - d / f["run"]) * fade
        return total

    # ---- 拱面与宽斜边：按离轮廓、离平台的真实距离算，等高线自然从琴身外形过渡到平台外形
    def _arch_setup(self):
        self.arches = {f: [k for k in self.spec["contour"][f] if k["kind"] in ("carve", "bevel")] for f in ("front", "back")}
        top = O._top_center(self.name)
        pocket = lambda p: abs(p[0] - 8) * U <= 37 and p[1] * U >= top - 75                # 琴颈槽口的边不算外缘：指板下面不往下削
        self.deck = SN.polygon_cells(self.spec["guard_part"]["mm"]) if (self.spec["guard_part"] or {}).get("mount") else set()      # 旋钮、开关、框都装在这块护板上
        self.dips = {}                                                # 缺角里往下挖的那几级外缘：{台阶高度: 侧面贴图用第几份}
        self.rims = [(a, b) for a, b in zip(self.poly, self.poly[1:] + self.poly[:1]) if not (pocket(a) and pocket(b))]
        self.pocket = {c for c in self.cells if abs(cx0(c[0]) + C / 2 - 8) <= 0.76 and cy0(c[1]) * U >= top - 75}
        side = [cy0(j) for i, j in self.pocket & self.rim if abs(cx0(i) + C / 2 - 8) > 0.6 and cy0(j) * U < top - 12]
        self.tongue_y = min(side) if side else None                   # 缺角一侧：琴颈的侧面从这里开始露出来
        self._fields = {}

    def rim_dist(self, x, y):
        best = 1e9
        for (ax, ay), (bx, by) in self.rims:
            dx, dy = bx - ax, by - ay
            t = max(0.0, min(1.0, ((x - ax) * dx + (y - ay) * dy) / ((dx * dx + dy * dy) or 1)))
            best = min(best, (x - ax - t * dx) ** 2 + (y - ay - t * dy) ** 2)
        return math.sqrt(best)

    def rise(self, f, x, y):
        """拱面从外缘（0）到平台（1）走了多少。"""
        if "poly" not in f:
            f["poly"] = [G.mm(a, b) for a, b in f["flat_mm"]]
        if _inside(f["poly"], x, y):
            return 1.0
        d = max(0.0, self.rim_dist(x, y) - f["lip"])
        return d / (d + poly_dist(f["poly"], x, y) + 1e-9)

    @staticmethod
    def scooped(f, x, y):
        """缺角处另外挖下去的一勺：((圆心毫米), 半径毫米, 深度单位)。"""
        out = 0.0
        for (mx, my), r, depth in f.get("scoops", ()):
            q = math.hypot((x - 8) * U - mx, y * U - my) / r
            out += depth * (1 - smooth01(0.45, 1.0, q))
        return out

    def arch(self, face, x, y, fine=False):
        """拱面 / 斜边在 (x, y) 处比最高面低多少（单位，连续）。"""
        out = 0.0
        for f in self.arches[face]:
            if f["kind"] == "carve":                                  # 外缘先平一圈（回弯），再鼓起来到平台
                t = self.rise(f, x, y)
                out += f["drop"] * (1 - t * t * (3 - 2 * t))
                out += self.scooped(f, x, y)
                if fine and f.get("dish"):                            # 提琴式的回弯：槽底比外缘还低一点，不到一级台阶，只进法线
                    out += f["dish"] * math.exp(-((self.rim_dist(x, y) - f["lip"]) / 0.3) ** 2) * (1 - t)
            else:                                                    # 斜边：每段有自己的宽度，两头越来越窄直到没有
                d = None
                for side, a, b, c, e, run in f["zones"]:
                    w = smooth01(a, b, y * U) * (1 - smooth01(c, e, y * U)) if (x - 8) * side >= 0 else 0
                    if w > 0.02:
                        d = self.rim_dist(x, y) if d is None else d
                        out = max(out, f["drop"] * w ** 0.5 * max(0.0, 1 - d / (run * w)))
        return out

    def field(self, face):
        """逐像素的 arch()：{(第几列, 第几行)}，格子 GX 起每 1/16 单位一格。"""
        if face not in self._fields:
            n4 = int(C * BP)
            px = {(i * n4 + a, j * n4 + b) for i, j in self.cells for a in range(-1, n4 + 1) for b in range(-1, n4 + 1)}
            self._fields[face] = {(a, b): self.arch(face, X.GX + (a + 0.5) / BP, (b + 0.5) / BP, True) for a, b in px}
        return self._fields[face]

    def _tidy(self, lev):
        """每一级台阶的轮廓去掉单格的尖刺和缺口。"""
        for _ in range(3):
            for c in sorted(lev):
                if c in self.rim or c in self.pocket:
                    continue
                i, j = c
                v = lev[c]
                around = [lev.get(n, v) for n in X.neighbours4(c)]
                if sum(q > v for q in around) >= 3:
                    lev[c] = sorted(around)[1]
                elif sum(q < v for q in around) >= 3:
                    lev[c] = sorted(around)[2]
                elif around[0] == around[1] != v or around[2] == around[3] != v:      # 一格宽的细条并进两边
                    q = around[0] if around[0] == around[1] != v else around[2]
                    if abs(q - v) < 0.2:
                        lev[c] = q

    def top(self, x0, y0, x1=None, y1=None):
        """这块矩形（或一点）下面琴身正面的（最高, 最低）高度。"""
        x1, y1 = x0 if x1 is None else x1, y0 if y1 is None else y1
        v = [self.z1 - d for (i, j), d in self.fd.items() if cx0(i) < x1 + 1e-6 and cx0(i) + C > x0 - 1e-6 and cy0(j) < y1 + 1e-6 and cy0(j) + C > y0 - 1e-6]
        if self.deck and (int(math.floor(((x0 + x1) / 2 - X.GX) / 0.125)), int(math.floor((y0 + y1) / 2 / 0.125))) in self.deck:
            v = [self.z1 + 0.0625 + (0.0625 if self.spec["guard_part"].get("upper") else 0)]
        return (max(v), min(v)) if v else (self.z1, self.z1)

    def _level(self, face, c):
        x, y = cx0(c[0]) + C / 2, cy0(c[1]) + C / 2
        if face == "front" and c in self.hole:                       # 音孔：一直挖到背板
            return self.T - 0.375
        if self.arches[face]:
            f = self.arches[face][0]
            if c in self.pocket - self.rim or (face == "back" and c in self.square):
                return 0.0
            if f["kind"] == "carve" and c in self.rim:                # 包边所在的一圈高度必须一致
                return f["drop"] + math.floor(self.scooped(f, x, y) / f["zq"] + 0.5) * f["zq"]
            q = f.get("zq", ZQ)
            return math.floor(self.arch(face, x, y) / q + 0.5) * q
        if face == "front" and c in self.guard:
            return 0.0
        if face == "back" and c in self.square:
            return 0.0
        d = self.depth_at(face, x, y, ("scoop",))
        if c in self.rim:
            d = math.floor(d / ZQ + 0.5) * ZQ + max((f.get("geo", f["drop"]) for f in self.spec["contour"][face] if f["kind"] == "roundover"), default=0)
        low = sum(f["drop"] for f in self.spec["contour"][face] if f["kind"] == "terrace" and self._rings[c] == 0)
        return math.floor(d / ZQ + 0.5) * ZQ + low

    # ---- 颜色：日落色按离边远近分环，绕过切角和侧面；单色漆一环，切角的坡面亮一级；原木色满铺木纹
    def coat(self, color, face="front"):
        """一种配色的漆：{mats 各环材质, bright 台阶立面, edge 侧面, quiet 前几环是不透明深漆（法线收着点）, grain 立面与侧面有没有木纹}。"""
        if self.spec["finish"]:
            return (HL if self.spec["finish"]["top"] == "acoustic" else SN).finish(self, color, face)
        base = G._rgb(color["rgb"])
        ash = S.p_ash(int(round(((8 - self.x0) if face == "front" else (self.x1 - 8)) * BP)))
        warm = lambda m_: S.Mat(S.mix(m_.colors[3], (255, 214, 170), 0.10), m_.smooth, 11, 0, m_.pattern, 0.85)
        if self.name in O.CELL_MAPS:                                 # 外圈主色、中间一圈掺四分之一主色、里面第二色（approved 的双色像素描边）
            face_ = G._rgb(color["second"])
            mats = [self.flat_coat(v, 214, 11) for v in (base, S.mix(face_, base, 0.25), face_)]        # 光敏树脂上漆：比琴漆略哑
            return {"mats": mats, "bright": [S.Mat(S.mix(base, (235, 236, 246), 0.08), 214, 11)] * 3, "edge": mats[0], "quiet": 0, "grain": False, "head": mats[0]}
        if "matte" in color["id"]:                                   # 哑光漆：光滑度压到 60 出头，没有清漆的镜面反光；比黑塑料、亮面黑漆都"干"
            m_ = self.flat_coat(base, 62, 8)
            return {"mats": [m_], "bright": [S.Mat(S.mix(base, (235, 236, 246), 0.03), 62, 8)], "edge": m_, "quiet": 0, "grain": False}
        if color["id"] == "butterscotch":                            # 半透明的奶油糖果色，罩在白蜡木上：木纹透得出来，漆面亮
            mats = [S.Mat(base, 232, 11, 0, ash, 0.62)]
            return {"mats": mats, "bright": [warm(mats[0])], "edge": S.Mat(S.mix(base, (150, 96, 48), 0.10), 232, 11, 0, ash, 0.62), "quiet": 0, "grain": True, "edge_grain": True}
        if color.get("second"):
            second, mid = G._rgb(color["second"]), self.spec["burst"]["mid"]
            cols = [S.mix(second, (110, 64, 58), 0.16), S.mix(second, mid, 0.42), S.mix(mid, base, 0.12), S.mix(mid, base, 0.52),
                    base, S.mix(base, (255, 214, 120), 0.42)]
            mats = [S.Mat(c, 236, 11 if k > 1 else 4, 0, ash if k > 1 else S.p_flat, 0.85 if k > 1 else 1.1) for k, c in enumerate(cols)]   # 最外两环漆不透明，看不见木纹
            # 外两环是不透明的黑漆：台阶立面不提亮，不然会描出一道道棕边
            return {"mats": mats, "bright": [m_ if k < 2 else warm(m_) for k, m_ in enumerate(mats)], "edge": mats[0], "quiet": 2, "grain": True}
        if color["id"] == "natural":                                 # 目录：缎面原木
            mats = [S.Mat(base, 168, 10, 0, ash, 0.95)]
            return {"mats": mats, "bright": [warm(mats[0])], "edge": S.Mat(S.mix(base, (120, 80, 50), 0.10), 168, 10, 0, ash, 0.95), "quiet": 0, "grain": True}
        if color["id"] in ("candy_apple_red", "lake_placid_blue"):   # 金属漆：清漆下一层金属粉，反射比普通漆强（F0 提高），颜色不加噪点
            m_ = self.flat_coat(base, 238, 20)
            return {"mats": [m_], "bright": [S.Mat(S.mix(base, (235, 236, 246), 0.10), 238, 20)], "edge": m_, "quiet": 0, "grain": False}
        dark = G._lum(base) < 60
        base = S.mix(base, (92, 88, 104), 0.05) if G._lum(base) < 40 else base       # 黑漆只抬一点点，和五金的黑分得开
        step = lambda t: S.mix(base, (235, 236, 246) if t > 0 else (30, 24, 44), abs(t))                  # 三级平涂：背光的边、平面、切角坡面
        cols = [step(t) for t in ((0, 0, 0, 0, 0.022, 0.022, 0.022) if dark else (-0.09, -0.09, -0.09, 0, 0.065, 0.065, 0.065))]
        m_ = S.Mat(None, 236, 4 if dark else 11, 0, S.p_pearl if "pearl" in color["id"] else S.p_flat, colors=cols)
        lift = S.Mat(step(0.03 if dark else 0.10), 236, m_.f0)
        return {"mats": [m_], "bright": [lift], "edge": m_, "quiet": 1 if dark else 0, "grain": False}

    @staticmethod
    def flat_coat(base, smooth, f0):
        """不透明单色漆：背光的边、平面、切角坡面三级平涂。"""
        dark = G._lum(base) < 60
        return S.Mat(None, smooth, f0, 0, S.p_flat, colors=[S.mix(base, (235, 236, 246) if t > 0 else (30, 24, 44), abs(t))
                                                            for t in ((0, 0, 0, 0, 0.03, 0.03, 0.03) if dark else (-0.09, -0.09, -0.09, 0, 0.065, 0.065, 0.065))])

    def ring(self, c):
        """色环下标；去掉四邻都不同色的孤立格。"""
        if not hasattr(self, "_rings"):
            raw = {q: self._ring(q) for q in self.cells}
            self._rings = {q: v if any(raw.get(n) == v for n in X.neighbours4(q)) else min(raw[n] for n in X.neighbours4(q) if n in raw)
                           for q, v in raw.items()}
            for _ in range(3):                                      # 一两格宽的尖刺抹平
                cur = dict(self._rings)
                for (i, j), v in cur.items():
                    for a, b in ((1, 0), (0, 1)):
                        for w in (1, 2):
                            l_, r_ = cur.get((i - a, j - b)), cur.get((i + a * w, j + b * w))
                            if l_ is not None and l_ == r_ != v and all(cur.get((i + a * k, j + b * k)) == v for k in range(w)):
                                self._rings[(i, j)] = l_
        return self._rings[c]

    def _ring(self, c):
        x, y = cx0(c[0]) + C / 2, cy0(c[1]) + C / 2
        if self.spec["burst"].get("by") == "lobe":
            return HL.lobe_ring(self, x, y)
        if self.spec["burst"].get("by") == "arch":                  # 拱面的琴：日落色跟着拱面的等高线走
            t = self.rise(self.arches["front"][0], x, y) if self.arches["front"] else 1
            return sum(t >= lim for lim in self.spec["burst"]["rings"])
        cx, cy = 8.1, 4.9                                          # 椭圆与"离边远近"各半：不跟着单格台阶起尖角
        r = math.hypot((x - cx) / 4.7, (y - cy) / 5.6)
        e = poly_dist(self.poly, x, y)
        d = min(e * 1.15, e * 0.3 + max(0.0, 1 - r) * 3.0 + 0.2)
        for k, lim in enumerate(self.spec["burst"]["rings"]):
            if d < lim:
                return k
        return len(self.spec["burst"]["rings"])

    def slopes(self, face):
        """每个像素的 (环, 坡度, 切角级数)：只跟形状有关，各配色共用。"""
        if face in self._slopes:
            return self._slopes[face]
        lev = self.fd if face == "front" else self.bd
        n4, out = int(C * BP), []
        field = self.field(face) if self.arches[face] else None
        for c in sorted(self.cells):
            gx0, gy0 = cx0(c[0]), cy0(c[1])
            near_rim = c in self.rim or any((c[0] + a, c[1] + b) in self.rim for a in (-1, 0, 1) for b in (-1, 0, 1))
            flat = c in self.square or (face == "front" and c in self.guard)
            sc = 0 if flat else int(self.depth_at(face, gx0 + C / 2, gy0 + C / 2, ("scoop",)) / ZQ + 0.5)
            for a in range(n4):
                for b in range(n4):
                    x, y = gx0 + (a + 0.5) / BP, gy0 + (b + 0.5) / BP
                    sl = None
                    if (lev[c] > 0 or near_rim) and not flat:
                        e = 0.07
                        gx = (self.depth_at(face, x + e, y) - self.depth_at(face, x - e, y)) / (2 * e)
                        gy = (self.depth_at(face, x, y + e) - self.depth_at(face, x, y - e)) / (2 * e)
                        sl = (gx * (1 if face == "front" else -1), -gy)
                    if field and not (face == "back" and flat) and c not in self.pocket:
                        k, q = c[0] * n4 + a, c[1] * n4 + b
                        gx, gy = (field[(k + 1, q)] - field[(k - 1, q)]) * BP / 2, (field[(k, q + 1)] - field[(k, q - 1)]) * BP / 2
                        o_ = sl or (0, 0)
                        sl = (o_[0] + gx * (1 if face == "front" else -1), o_[1] - gy)
                    out.append((c, self.px(face, x), self.py(y), sl, sc))
        self._slopes[face] = out
        return out

    def crests(self, face):
        """拱面每级台阶的边、斜边与平面交界的那道棱：高的一侧一像素。{(u, v): 明暗}：拱面朝左上的边亮、朝右下的边暗；斜边的棱一圈都亮。"""
        out = {}
        if not self.arches[face]:
            return out
        lev, n4 = self.fd if face == "front" else self.bd, int(C * BP)
        bevel, turn = self.arches[face][0]["kind"] == "bevel", 1 if face == "front" else -1
        for c, d in lev.items():
            u0, v0 = self.px(face, cx0(c[0]) + 0.03), self.py(cy0(c[1]) + 0.03)
            for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                n = lev.get((c[0] + a, c[1] + b))
                if n is None or n <= d or (bevel and d > 0):
                    continue
                t = 2 if bevel else 1 if a * turn < 0 or b > 0 else -1
                for k in range(n4):
                    q = (u0 + turn * ((n4 - 1 if a > 0 else 0) if a else k), v0 - ((n4 - 1 if b > 0 else 0) if b else k))
                    out[q] = max(t, out.get(q, -9))
        return out

    def px(self, face, x):
        return int(round(((x - self.x0) if face == "front" else (self.x1 - x)) * BP - 0.5))

    def py(self, y):
        return int(round((self.y1 - y) * BP - 0.5))

    def paint(self, face, coat):
        """正面 / 背面贴图；同时出一张 riser（切角台阶的立面）：颜色同位置、提亮一级抵消原版侧面的压暗，法线朝坡面倾，整段切角看起来连成一片。"""
        s, ris = S.Surf(256, self.tall, ppu=BP), S.Surf(256, self.tall, ppu=BP)
        many = len(coat["mats"]) > 1
        rt = 1 if face == "front" else -1                          # 倒下去的外圈里，朝下、朝右的一段背光（光从左上来）
        shade = {c for c in self.rim if (c[0], c[1] - 1) not in self.cells or (c[0] + rt, c[1]) not in self.cells}
        mean = {}
        if not many and all(f.get("geo", 1) for f in self.spec["contour"][face]):      # 单色漆：坡度按格取平均（同一格里方向突变会照出小三角），整体放缓
            for c, _, _, sl, _ in self.slopes(face):
                if sl:
                    m = mean.setdefault(c, [0, 0, 0])
                    m[0], m[1], m[2] = m[0] + sl[0], m[1] + sl[1], m[2] + 1
        form, crest = {}, self.crests(face) if (self.spec["finish"] or {}).get("crest", True) else {}
        bevel = any(f["kind"] == "bevel" for f in self.arches[face])
        if bevel:                                                   # 宽斜边是一整块斜面：朝左上的整块亮一级，朝右下的整块暗一级
            fld, n4 = self.field(face), int(C * BP)
            for i, j in self.cells:
                a, b = i * n4, j * n4
                gx, gy = sum(fld[(a + n4, b + k)] - fld[(a - 1, b + k)] for k in range(n4)), sum(fld[(a + k, b + n4)] - fld[(a + k, b - 1)] for k in range(n4))
                form[(i, j)] = SN.facing(gx * rt, -gy) if (i, j) not in self.pocket else 0
            form = SN.settle(form)
        for c, u, v, sl, sc in self.slopes(face):
            if c in mean:
                gx, gy, n = mean[c]
                sl = (gx / n * 0.65, gy / n * 0.65)
            k = self.ring(c) if many else 0
            w = 0.45 if k < coat["quiet"] else 1.0                  # 黑漆的法线收着点：整圈都去反射天边的话，黑边会泛白
            t = form.get(c, 0) if bevel else 0 if coat["grain"] else 1 if sc else -1 if c in shade else 0
            t = crest.get((u, v), t)
            s.px(u, v, coat["mats"][k], t, 0, slope=sl and (sl[0] * w, sl[1] * w))   # 颜色里不画高光：棱线交给几何和法线
            ris.px(u, v, coat["bright"][k], 0, 0, slope=(1.1, 0))
        return s, ris

    def paint_edges(self, coat):
        """侧面：最外圈的漆绕过来；靠背面一侧转暗，圆角的反光交给法线。u = 从正面往背面。"""
        d = int(round(self.T * BP))
        eu, ev = S.Surf(256, self.tall, ppu=BP), S.Surf(256, ppu=BP)
        rgb = self.spec["wood_edge"]                                # 靠正面一半露原木：木纹 + 缎面；另一半和琴身同漆
        wood = rgb and S.Mat(rgb, 150, 10, 0, S.p_grain, 0.9)
        wood_end = rgb and S.Mat(rgb, 140, 10, 6)
        end = coat["edge"].__class__(None, coat["edge"].smooth, coat["edge"].f0, colors=coat["edge"].colors)     # 上下两头是端面，没有长木纹
        for k in range(d + 1):                # 厚度不是整数像素时最后还有一丝，不涂就是透明的，会露出里面的面
            f = k / (d - 1) * 2 - 1
            t = -0.5 if f > 0.45 else 0.0
            sl = f * abs(f) ** 2.5 * 0.5
            for j in range(self.tall):
                bare = wood and k < d / 2
                eu.px(k, j, wood if bare else coat["edge"], t, slope=(sl, 0))
                ev.px(j, k, wood_end if bare else end, t, slope=(0, sl))
                for n in self.dips.values():                        # 挖低的外缘用另外几份，包边画在各自的上沿
                    eu.px(k + 64 * n, j, coat["edge"], t, slope=(sl, 0))
                    ev.px(j, k + 64 * n, end, t, slope=(0, sl))
        if self.spec["binding"]:
            SN.bind_edges(self, eu, ev)
            if self.T * BP > d + 0.01:                                # 那一丝跟最后一列同色，背面的包边不断开
                for j in range(256):
                    for s, a, b in ((eu, j * eu.w + d, j * eu.w + d - 1), (ev, d * ev.w + j, (d - 1) * ev.w + j)):
                        for ch in (s.rgb, s.z, s.spec, s.ao, s.slope):
                            ch[a] = ch[b]
        return eu, ev

    def elements(self, grain, edge_grain=False):
        """grain=False：侧面和台阶立面各处颜色一样，贴图只取一小条（uv 压到同一处），省贴图。"""
        groups = {}
        # 拱面、斜边：和外缘同一层的格子并进外缘那一组（侧面都用侧面的漆），省方块，外缘上也不会混进台阶立面的颜色
        low = {(self.bd[c], self.fd[c]) for c in self.rim} if any(self.arches.values()) or self.spec["finish"] else set()
        # 有挖低的外缘时：紧挨着更低一级的里侧格子单独一组，立面跟面板同色，不露出外缘的包边
        inner = {c for c in self.cells - self.rim if any(self.fd.get(n, 0) > self.fd[c] for n in X.neighbours4(c))} if self.dips or self.hole else set()
        for c in self.cells:
            k = (self.bd[c], self.fd[c])
            groups.setdefault(k + ((k in low and c not in inner) if low else (c in self.rim),), set()).add(c)
        out = []
        for (b, f, rim), cs in sorted(groups.items()):
            allowed = {c for c in self.cells if self.bd[c] <= b and self.fd[c] <= f}
            if (self.dips or self.hole) and (b, f) in low:
                allowed -= inner if rim else self.rim
            dip = 4 * self.dips.get(f, 0)                            # 侧面贴图的第几份
            if dip:                                                  # 不伸到别的高度的外缘下面：那里侧面的包边位置不同
                allowed -= {c for c in self.rim if self.fd[c] != f}
            for i0, j0, i1, j1 in cover(cs, allowed):
                xa, xb, ya, yb = cx0(i0), cx0(i1), cy0(j0), cy0(j1)
                za, zb = self.z0 + b, self.z1 - f
                fu = [xa - self.x0, self.y1 - yb, xb - self.x0, self.y1 - ya]
                bu = [self.x1 - xb, self.y1 - yb, self.x1 - xa, self.y1 - ya]
                faces = {"south": ("body", fu), "north": ("body_back", bu)}
                if rim:
                    w0, w1 = f + dip, self.T - b + dip            # 侧面贴图：离正面多远
                    va, vb = (fu[1], fu[3]) if edge_grain else (0, 0.25)
                    faces.update({"east": ("edge_u", [w0, va, w1, vb]), "west": ("edge_u", [w1, va, w0, vb]),
                                  "up": ("edge_v", [0, w1, 0.25, w0]), "down": ("edge_v", [0, w0, 0.25, w1])})
                else:                                             # 切角里的台阶立面：颜色取正面紧挨着的那一排像素，日落色不断
                    q = 1 / BP
                    t, w = ("body_riser", fu) if f >= b else ("back_riser", bu)
                    lo, hi = [w[0], w[1], w[0] + q, w[3]], [w[2] - q, w[1], w[2], w[3]]
                    if not grain:
                        faces.update(side_faces(("swatch", [0, 0, 0.25, 0.25])))
                        if low:
                            faces["east" if f >= b else "west"] = ("swatch", [0.25, 0, 0, 0.25])
                            faces["up"] = ("swatch", [0.375, 0, 0.625, 0.25])      # 朝上的立面原版不压暗，用原色
                    else:
                        if low:                                       # 立面的法线都要朝外倒：u 从正面往背面的那一侧翻过来
                            lo, hi = (lo, [hi[2], hi[1], hi[0], hi[3]]) if f >= b else ([lo[2], lo[1], lo[0], lo[3]], hi)
                        faces.update({"east": (t, hi if f >= b else lo), "west": (t, lo if f >= b else hi),
                                      "up": (t, [w[0], w[1], w[2], w[1] + q]), "down": (t, [w[0], w[3] - q, w[2], w[3]])})
                        if low and not self.hole:
                            faces["up"] = ("body" if f >= b else "body_back", faces["up"][1])
                out.append(el(xa, ya, za, xb, yb, zb, faces))
        return out


# ------------------------------------------------------------------ 护板
def contact(s, body, marks):
    """上面零件的接触阴影，画在护板上；没有护板的琴画在琴身漆面上。"""
    for mk in marks:
        if len(mk) == 2:                                             # 斜拾音器的影子：几段合起来的外形往外扩一圈
            on = {(u, v) for x0, y0, x1, y1 in mk[1] for u in range(int(round((x0 - body.x0) * BP)), int(round((x1 - body.x0) * BP)))
                  for v in range(int(round((body.y1 - y1) * BP)), int(round((body.y1 - y0) * BP)))}
            for reach, st in ((2, 0.8), (1, 1.0)):
                for u, v in {(u + a, v + b) for u, v in on for a in range(-reach, reach + 1) for b in range(-reach, reach + 1)}:
                    s.shade(u, v, u + 1, v + 1, st, 195)
            continue
        x0, y0, x1, y1, *round_ = mk                                    # 上面零件的接触阴影（单位坐标）
        a, b = int(round((x0 - body.x0) * BP)), int(round((body.y1 - y1) * BP))
        c, d = int(round((x1 - body.x0) * BP)), int(round((body.y1 - y0) * BP))
        if round_:                                                  # 旋钮：圆的影子，偏右下
            q, w = (a + c) / 2 + 0.8, (b + d) / 2 + 1.2
            for u in range(a - 5, c + 6):
                for v in range(b - 5, d + 6):
                    e = math.hypot(u + 0.5 - q, v + 0.5 - w)
                    if e < 7.4:
                        s.shade(u, v, u + 1, v + 1, 1.4 if e < 6.2 else 0.6, 190)
        else:
            s.drop(a, b, c, d, 2, 2.0)


def tortoise(rgb):
    return G._lum(rgb) < 90 and rgb[0] > 1.8 * rgb[1]


def guard_part(body, spec, rgb, els, tex, marks, STEEL=STEEL):
    """护板：独立薄板（0.125 单位），三层塑料的斜边，周围螺丝，拾音器和旋钮下面一圈暗缝。"""
    s = S.Surf(256, ppu=BP)
    white = TORTOISE if tortoise(rgb) else S.Mat(rgb, 168, 11, 0, S.p_flat, 0.8)
    ply = S.Mat((206, 198, 180) if tortoise(rgb) else (138, 136, 140), 150, 11)
    px = {}
    for c in body.guard:
        u0, v0 = int(round((cx0(c[0]) - body.x0) * BP)), int(round((body.y1 - cy0(c[1]) - C) * BP))
        for a in range(4):
            for b in range(4):
                px[(u0 + a, v0 + b)] = c
    ringd = {}
    for p in px:                                                   # 离护板边几像素（只算到 3）
        ringd[p] = min((max(abs(a), abs(b)) for a in range(-5, 6) for b in range(-5, 6) if (p[0] + a, p[1] + b) not in px), default=9)
    for (u, v), r in ringd.items():
        if r == 1:
            up = (u, v - 1) not in px or (u - 1, v) not in px
            s.px(u, v, white, 1.0 if up else -1.0, -0.5)
        elif r == 2 and spec["guard_ply"]:
            s.px(u, v, ply, 0.6, -0.15)
        else:
            s.px(u, v, white, 0, 0)
    # 螺丝：沿护板内侧一圈均匀分布
    loop = sorted((p for p, r in ringd.items() if r == 5), key=lambda p: math.atan2(p[1] - 120, p[0] - 90))
    n = spec["guard_screws"]
    for k in range(n):
        at = int((k + 0.35) * len(loop) / n)
        while spec["sample"] and any(m[0] - 0.1 < body.x0 + loop[at][0] / BP < m[2] + 0.1 and m[1] - 0.1 < body.y1 - loop[at][1] / BP < m[3] + 0.1 for m in marks if len(m) > 2):
            at = (at + 1) % len(loop)                               # 让开拾音器、旋钮：沿边往后挪
        u, v = loop[at]
        for a, b, t in ((0, 0, 1.4), (1, 0, 0), (0, 1, 0), (1, 1, -1.6)):
            s.px(u + a, v + b, STEEL, t, 0.2)
    contact(s, body, marks)
    tex["guard"] = s
    z = body.z1
    for i0, j0, i1, j1 in cover(body.guard):
        xa, xb, ya, yb = cx0(i0), cx0(i1), cy0(j0), cy0(j1)
        uv = [xa - body.x0, body.y1 - yb, xb - body.x0, body.y1 - ya]
        q = 1 / BP
        els.append(el(xa, ya, z, xb, yb, z + 0.125, {
            "south": ("guard", uv), "east": ("guard", [uv[2] - q, uv[1], uv[2], uv[3]]), "west": ("guard", [uv[0], uv[1], uv[0] + q, uv[3]]),
            "up": ("guard", [uv[0], uv[1], uv[2], uv[1] + q]), "down": ("guard", [uv[0], uv[3] - q, uv[2], uv[3]])}, name="guard"))


# 像素圆：直径（像素）→ 几只轴对齐的盒子 (宽, 高)，叠起来四角是一级一级的台阶，正面看是圆的
ROUND = {4: ((2, 4), (4, 2)), 5: ((3, 5), (5, 3)), 6: ((4, 6), (6, 4)), 8: ((4, 8), (6, 6), (8, 4)), 10: ((4, 10), (8, 8), (10, 4)),
         7: ((3, 7), (5, 5), (7, 3)), 9: ((5, 9), (7, 7), (9, 5)), 11: ((5, 11), (9, 9), (11, 5))}


def in_round(d, a, b):
    return any(abs(a + 0.5 - d / 2) < w / 2 and abs(b + 0.5 - d / 2) < h / 2 for w, h in ROUND[d])


def turned(els, A, x, y, z0, z1, d, top, side, names):
    """一段车削件：直径 d 像素，从 z0 到 z1。几只盒子的顶面取同一张圆贴图的对应位置，重叠处颜色一样，不会闪。"""
    for n, (w, h) in enumerate(ROUND[d]):
        a, b = w / 2 / FP, h / 2 / FP
        els.append(el(x - a, y - b, z0, x + a, y + b, z1, {"south": ("parts", _sub(A[top][1], 0.5 - w / d / 2, 0.5 - h / d / 2, 0.5 + w / d / 2, 0.5 + h / d / 2)),
                                                          **side_faces(A[side])}, name=names[min(n, 1)]))


def turned_top(d, mat, rim=1.0, pit=-0.7, dome=0.5, pointer=None, ticks=None, under=0):
    """圆顶面：外缘一圈受光的棱（左上亮、右下暗）→ 稍暗的外环 → 鼓起的顶。under：上面还有一段多大直径的帽，给它留影子。"""
    def paint(s, x, y):
        c = (d - 1) / 2
        for a in range(d):
            for b in range(d):
                if not in_round(d, a, b):
                    continue
                q, lit = math.hypot(a - c, b - c), -(a - c + b - c) / max(0.7, math.hypot(a - c, b - c)) / 1.42         # lit：1 = 正对左上的光
                edge = not all(in_round(d, a + i, b + j) for i, j in ((1, 0), (-1, 0), (0, 1), (0, -1)))
                if edge:
                    t = rim * (0.35 + 1.5 * lit)
                elif under:
                    t = pit - (1.3 if math.hypot(a - c - 0.7, b - c - 0.9) < under / 2 + 0.7 else 0)                   # 帽子在裙边上的投影，偏右下
                elif q > d / 2 - 2.1:
                    t = pit + 0.5 * lit
                else:
                    t = dome + 0.9 * lit * min(1, q)
                s.px(x + a, y + b, mat, t, 0, slope=((a - c) * (0.75 / d), (b - c) * (0.75 / d)))
        for a, b, m_ in (ticks or []) + (pointer or []):
            s.px(x + a, y + b, m_, 0, 0.05)
    return paint


def wide_pickup(els, A, yc, gz, parch, marks):
    """宽扁单线圈：罩子约 92 × 38 mm（估计），很矮，圆角，六颗磁极一排在正中。"""
    def paint(s, x, y):
        s.panel(x, y, x + 42, y + 18, parch, 0, 0, 0.9, -1.0)
        for k in range(6):
            u = x + 6 + int(round(k * 5.8))
            for a, b, t in ((0, 0, 1.8), (1, 0, 0.4), (0, 1, 0.4), (1, 1, -0.8)):
                s.px(u + a, y + 8 + b, NICKEL, t, 0.1)
    if "wide" not in A.uv:
        A.add("wide", 42, 18, paint)
    uv = A["wide"][1]
    w, h, r = 42 / 32, 18 / 32, 0.09375
    for a, b, t in ((r, 0, 0), (0, r, 0.0625)):                       # 两只盒子叠出圆角
        els.append(el(8 - w + a, yc - h + b, gz, 8 + w - a, yc + h - b, gz + 0.1875 - t, {"south": ("parts", _sub(uv, a / w / 2, b / h / 2, 1 - a / w / 2, 1 - b / h / 2)), **side_faces(A["parch_side"])},
                      name="pickup" if a else "pickup_end"))
    marks.append((8 - w, yc - h, 8 + w, yc + h))


def claw(els, A, yc, gz, HW):
    """金属屏蔽爪：比拾音器罩四周各宽两三毫米，上沿一排方齿。齿数是估计。"""
    if "claw" not in A.uv:
        def paint(s, x, y):
            for a in range(36):
                for b in range(14):
                    if b in (0, 1) and a % 6 in (4, 5) or (a in (0, 35) and b in (2, 13)):       # 齿间缺口、圆角：镂空
                        continue
                    s.px(x + a, y + b, HW[0], 1.4 if b in (0, 2) or a == 0 else -1.4 if b == 13 or a == 35 else 0.2, 0)
        A.add("claw", 36, 14, paint)
    els.append(el(8 - 1.125, yc - 0.375, gz + 0.06, 8 + 1.125, yc + 0.5, gz + 0.06, {"south": A["claw"]}, name="pickup_claw"))


def gem(els, A, x, y, z):
    """红色像素宝石：两级台阶的方块，亮面在左上（颜色沿用旧模型的 220, 30, 36）。"""
    red = S.Mat((206, 30, 38), 246, 28, 0, S.p_flat, 1.3)
    A.add("gem", 8, 8, lambda s, u, v: s.panel(u, v, u + 8, v + 8, red, 0, -0.6, 1, -1.4))

    def top(s, u, v):
        s.panel(u, v, u + 5, v + 5, red, 0.4, 0.4, 1.6, -0.8)
        s.px(u + 1, v + 1, red, 3, 0.4)
    A.add("gem_top", 5, 5, top)
    els.append(el(x - 0.25, y - 0.25, z, x + 0.25, y + 0.25, z + 0.1875, {"south": A["gem"], **side_faces(A["gem"])}, name="gem"))
    els.append(el(x - 0.15625, y - 0.15625, z + 0.1875, x + 0.15625, y + 0.15625, z + 0.34, {"south": A["gem_top"], **side_faces(A["gem_top"])}, name="gem"))


def side_faces(ref, dirs=("east", "west", "up", "down")):
    return {d: ref for d in dirs}


def plain_knobs(els, A, m, spec, meta, CHROME, parch, rd, height, marks):
    """平顶琴的旋钮：height(x, y) 给出装在多高的面上。"""
    # ---- 旋钮：带数字圈的裙边 + 滚花帽，都是十字叠 45° 的两只盒子，看上去是圆的
    kp = spec["knob_plastic"] or spec["plastic"]
    kpl = S.Mat(kp, 164, 11, 0, S.p_flat, 0.9)
    A.add("knob_side", 8, 4, lambda s, x, y: s.panel(x, y, x + 8, y + 4, kpl, 0, -0.8, 0.6, -1)) if spec["knob_plastic"] else A.uv.update(knob_side=A["parch_side"])

    def skirt(s, x, y):
        for a in range(8):
            for b in range(8):
                r = math.hypot(a - 3.5, b - 3.5)
                s.px(x + a, y + b, kpl, 0.6 if r < 3 else -0.6, 0, slope=((a - 3.5) * 0.09, (b - 3.5) * 0.09))
        for a, b in ((0, 1), (0, 4), (0, 6), (2, 0), (5, 0), (7, 2), (7, 5)):           # 数字圈
            s.px(x + a, y + b, S.Mat((58, 54, 60) if not spec["knob_plastic"] else (214, 208, 196), 150), 0, 0.1)
    A.add("skirt", 8, 8, skirt)
    A.add("skirt45", 8, 8, lambda s, x, y: [s.px(x + a, y + b, kpl, 0.0, 0, slope=((a - 3.5) * 0.09, (b - 3.5) * 0.09)) for a in range(8) for b in range(8)])

    def crown(s, x, y):
        for a in range(6):
            for b in range(6):
                t = 1.5 if a + b < 4 else -0.4 if a + b > 7 else 0.7
                s.px(x + a, y + b, kpl, t, 0, slope=((a - 2.5) * 0.05, (b - 2.5) * 0.05))
        for b in range(3):
            s.px(x + 3, y + b, S.Mat((50, 46, 54) if not spec["knob_plastic"] else (226, 220, 208), 150), 0, 0.1)
    A.add("crown", 6, 6, crown)
    A.add("knurl", 8, 5, lambda s, x, y: [s.px(x + a, y + b, S.Mat(kp, 140, 11, 0, S.p_knurl, 0.55), -0.4 - 0.25 * b, 0) for a in range(8) for b in range(5)])
    if spec["knob"] == "metal":
        A.add("barrel", 8, 6, lambda s, x, y: [s.px(x + a, y + b, S.Mat(None, 180, CHROME.f0, 0, S.p_knurl, colors=CHROME.colors), 0.6 - 0.35 * b, 0) for a in range(8) for b in range(6)])

        def dome(s, x, y):
            for a in range(8):
                for b in range(8):
                    q = math.hypot(a - 3.5, b - 3.5)
                    s.px(x + a, y + b, CHROME, -1.2 if q > 3.6 else 1.8 if a + b < 6 else 0.2 if a + b < 9 else -0.6, 0, slope=((a - 3.5) * 0.06, (b - 3.5) * 0.06))
            for b in range(1, 4):                                    # 指示线
                s.px(x + 4, y + b, S.Mat((236, 232, 220), 150) if G.hardware(m) == "black" else S.Mat((44, 42, 50), 150), 0, 0.1)
        A.add("dome", 8, 8, dome)
    KNOBS = {"skirt": ((0.25, 0, 0.125, "skirt", "knob_side", 0), (0.25, 0, 0.1094, "skirt45", "knob_side", 45),
                       (0.1875, 0.1, 0.4375, "crown", "knurl", 0), (0.1875, 0.1, 0.4219, "crown", "knurl", 45)),
             "metal": ((0.25, 0, 0.4375, "dome", "barrel", 0), (0.25, 0, 0.4219, "dome", "barrel", 45))}[spec["knob"]]
    round_knob = spec["knob_style"] == "round"
    if round_knob:
        light = G._lum(kp) > 90
        body_ = S.Mat(kp, 164, 11, 0, S.p_flat, 1.9 if light else 1.3)
        mark = S.Mat((48, 42, 46) if light else (226, 220, 208), 150)
        fine = S.Mat((112, 98, 84) if light else (150, 146, 140), 150)
        if spec["knob"] == "metal":                                  # 滚花圆筒 + 低一圈的圆顶
            line = S.Mat((236, 232, 220) if G.hardware(m) == "black" else (34, 32, 40), 150)
            A.add("k_rim", 8, 8, turned_top(8, CHROME, 1.1, -1.3, 0, under=6))
            A.add("k_dome", 6, 6, turned_top(6, CHROME, 0.9, 0.2, 1.4, pointer=[(3, 0, line), (3, 1, line)]))
            A.add("k_side", 8, 6, lambda s, u, v: [s.px(u + a, v + b, S.Mat(None, 180, CHROME.f0, 0, S.p_knurl, colors=CHROME.colors), 0.6 - 0.35 * b, 0) for a in range(8) for b in range(6)])
        else:                                                        # 带数字圈的宽裙边 + 滚花帽
            A.add("k_rim", 10, 10, turned_top(10, body_, 1.0, -0.5, 0, under=6, ticks=[(a, b, fine) for a, b in ((1, 3), (1, 6), (3, 1), (6, 1), (8, 3), (8, 6), (3, 8), (6, 8))]))
            A.add("k_dome", 6, 6, turned_top(6, body_, 1.1, 0.1, 0.9, pointer=[(3, 0, mark), (3, 1, mark), (3, 2, mark)]))
            A.add("k_side", 8, 5, lambda s, u, v: [s.px(u + a, v + b, S.Mat(kp, 140, 11, 0, S.p_knurl, 1.1), 0.3 - 0.4 * b, 0) for a in range(8) for b in range(5)])
            A.add("k_skirt", 8, 2, lambda s, u, v: [s.px(u + a, v + b, body_, (-0.2, -1.4)[b], 0) for a in range(8) for b in range(2)])
    knobs_ = (spec["knobs_mm"] or meta["knobs_mm"])[:2 if spec["wheels"] else None]
    for n, (kx, ky) in enumerate(knobs_):
        x, y = G.mm(kx, ky)
        x, y = round(x * rd) / rd, round(y * rd) / rd
        gz = height(x, y)
        if spec["gem"] and n == 0:
            gem(els, A, x, y, gz)
            marks.append((x - 0.25, y - 0.25, x + 0.25, y + 0.25))
            continue
        if round_knob:
            if spec["knob"] == "metal":
                turned(els, A, x, y, gz, gz + 0.375, 8, "k_rim", "k_side", ("knob_part", "knob_part"))
                turned(els, A, x, y, gz + 0.375, gz + 0.4375, 6, "k_dome", "chrome_v", ("knob", "knob_part"))
            else:
                turned(els, A, x, y, gz, gz + 0.125, 10, "k_rim", "k_skirt", ("knob_part", "knob_part"))
                turned(els, A, x, y, gz + 0.125, gz + 0.4375, 6, "k_dome", "k_side", ("knob", "knob_part"))
            marks.append((x - 0.25, y - 0.25, x + 0.25, y + 0.25, True))
            continue
        for h, zl, z, top, sd, ang in KNOBS:                         # 正的一只 + 转 45° 的一只叠成八角
            els.append(el(x - h, y - h, gz + zl, x + h, y + h, gz + z, {"south": A[top], **side_faces(A[sd])},
                          name="knob" if top in ("crown", "dome") and not ang else "knob_part", rot=(45, "z", (x, y, 8)) if ang else None))
        marks.append((x - 0.25, y - 0.25, x + 0.25, y + 0.25, True))


# ------------------------------------------------------------------ 画在漆面里的东西：双摇凹槽、爪痕、齐平盖板
def body_decals(s, body, face, spec, coat, HW):
    """都在琴身表面以内，不另起方块：颜色、高度、遮蔽一起画。"""
    by = body.meta["bridge_y_mm"]
    U_ = lambda mmx: body.px(face, 8 + mmx / U)
    V_ = lambda mmy: body.py(mmy / U)
    live = lambda u, v: 0 <= u < s.w and 0 <= v < s.h and s.rgb[v * s.w + u] is not None

    def box(x0, y0, x1, y1):
        a, b = sorted((U_(x0), U_(x1)))
        c, d = sorted((V_(y0), V_(y1)))
        return a, c, b + 1, d + 1
    if face == "front" and spec["claw"]:                              # 三道斜的爪痕，从凹槽后沿往琴尾收窄，漆面跟着凹下去
        m_ = coat["mats"][0]
        for k, x in enumerate((-24, 0, 24)):
            u0, v0 = U_(x), V_(by - 42)
            for q in range(17):
                w = 3 if q < 11 else 2 if q < 15 else 1
                c = u0 - q // 4                                      # 往低音侧斜
                for a in range(-w, w + 1):
                    if live(c + a, v0 + q):
                        s.px(c + a, v0 + q, m_, -2.6 if a == -w else 0.6 if a == w else -1.8, -1.0, ao=185, slope=(a * 0.16, 0))
    if face == "front" and spec["route"]:                             # 双摇琴桥坐在凹槽里，四周露出一圈黑
        pit = S.Mat((26, 24, 29), 46, 9, 20)
        x0, y0, x1, y1 = box(-46, by - 44, 46, by + 22)
        for u in range(x0, x1):
            for v in range(y0, y1):
                if live(u, v) and not ((u in (x0, x1 - 1)) and (v in (y0, y1 - 1))):
                    s.px(u, v, pit, -1 if u == x0 or v == y0 else 0.6 if u == x1 - 1 or v == y1 - 1 else 0, -1.6, ao=150)
    if face == "back":
        lid = S.Mat((40, 39, 45), 132, 10, 0, S.p_flat, 0.8)
        if spec["ferrules"]:                                         # 弦从背面穿入：六只金属套圈（BACK_PLATES 的一排，弦鞍后 25 mm）
            for k in range(6):
                q, w = U_(-26 + k * 10.4) + 0.5, V_(by - 25) + 0.5
                s.disc(q, w, 2.9, coat["mats"][0], -2, 0, plain=True)
                s.disc(q, w, 2.2, HW[0], 0.4, 0.2, edge=(0.8, 1.6))
                s.px(int(q), int(w), S.Mat((30, 27, 34), 40), 0, -1, ao=150)
        for ref, a, b, c, d in spec["flush_mm"]:
            x0, y0, x1, y1 = box(a, b + (by if ref else 0), c, d + (by if ref else 0))
            for u in range(x0, x1):
                for v in range(y0, y1):
                    e, f = min(u - x0, x1 - 1 - u), min(v - y0, y1 - 1 - v)
                    if e + f < 3 or not live(u, v):                  # 圆角
                        continue
                    if min(e, f) == 0 or e + f == 3:
                        s.shade(u, v, u + 1, v + 1, 3, 150)          # 盖板与琴身之间的一圈缝
                    else:
                        s.px(u, v, lid, 0.8 if v - y0 == 1 or u - x0 == 1 else 0, -0.2)
            for u in (x0 + 4, x1 - 6):
                for v in (y0 + 4, y1 - 6) if y1 - y0 < 50 else (y0 + 4, (y0 + y1) // 2, y1 - 6):
                    for a_, b_, t in ((0, 0, 1.6), (1, 0, 0.6), (0, 1, 0.4), (1, 1, -1.4)):
                        s.px(u + a_, v + b_, HW[2], t, 0)


# ------------------------------------------------------------------ 金属板与平板琴、偏置琴的琴桥
class Plate:
    """贴在琴身或护板上的薄金属板：轮廓取 0.125 格。x0 / y1 与 Body 同名，接触阴影可以直接画上来。"""

    def __init__(self, body, poly_mm, top, screws, mat, screw):
        self.top = top
        cells = {(i, j) for i, j in X.clean(X.cells_of([G.mm(x, y) for x, y in poly_mm], HQ)) if (i // 2, j // 2) in body.cells - body.rim}      # 不伸出琴身外缘
        sq = [{(i + a, j + b) for a in (0, 1) for b in (0, 1)} for i, j in cells]
        self.cells = set().union(*[q for q in sq if q <= cells])     # 去掉单格毛刺
        self.x0 = min(X.cell_x0(i, HQ) for i, _ in self.cells)
        self.y1 = max(X.cell_y0(j, HQ) for _, j in self.cells) + HQ
        self.s = S.Surf(256, ppu=FP)
        px = {}
        for i, j in self.cells:
            u0, v0 = int(round((X.cell_x0(i, HQ) - self.x0) * FP)), int(round((self.y1 - X.cell_y0(j, HQ) - HQ) * FP))
            px.update({(u0 + a, v0 + b): 1 for a in range(HC) for b in range(HC)})
        for u, v in px:
            up, dn = (u, v - 1) not in px or (u - 1, v) not in px, (u, v + 1) not in px or (u + 1, v) not in px
            sheen = 0.9 if (u + v) % 46 in range(8, 17) else 0        # 抛光板：干净的底 + 一两道斜的反光带，零件放在上面才看得清
            self.s.px(u, v, mat, 1.6 if up else -1.6 if dn else sheen - 0.6, -0.4 if up or dn else 0)
        for x, y in screws:                                          # 沉头螺丝：三像素圆头 + 一道槽
            q, w = (8 + x / U - self.x0) * FP, (self.y1 - y / U) * FP
            u, v = int(q), int(w)
            self.s.shade(u - 1, v - 1, u + 3, v + 3, 1, 215)
            for a, b, t in ((0, 0, 2), (1, 0, 0.6), (0, 1, 0.6), (1, 1, -2.4)):
                self.s.px(u + a, v + b, screw, t, 0.1)

    def has(self, x, y):
        return (int(math.floor((x - X.GX) / HQ)), int(math.floor(y / HQ))) in self.cells

    def rects(self):
        return [(X.cell_x0(a, HQ), X.cell_y0(b, HQ), X.cell_x0(c, HQ), X.cell_y0(d, HQ)) for a, b, c, d in cover(self.cells)]

    def elements(self, key, z1, side):
        rects, zt = self.rects(), z1 + self.top
        if len(rects) > 4:                                           # 带弧线、斜边的板：板面是一片镂空贴片，下面垫三只最大的盒子给出厚度，省方块
            w, h = max(c for _, _, c, _ in rects) - self.x0, self.y1 - min(b for _, b, _, _ in rects)
            seen, boxes = set(), []
            for _ in range(3):
                got = lambda q: {(i, j) for i, j in self.cells if q[0] < X.cell_x0(i, HQ) + 0.06 < q[2] and q[1] < X.cell_y0(j, HQ) + 0.06 < q[3]}
                q = max(rects, key=lambda q: (len(got(q) - seen), q))
                seen |= got(q)
                boxes.append(q)
            return [el(self.x0, self.y1 - h, zt, self.x0 + w, self.y1, zt, {"south": (key, [0, 0, w, h])}, name="plate_face")] + [
                el(a, b, z1, c, d, zt - 0.005, side_faces(side), name="plate") for a, b, c, d in boxes]
        return [el(a, b, z1, c, d, z1 + self.top, {"south": (key, [a - self.x0, self.y1 - d, c - self.x0, self.y1 - b]), **side_faces(side)}, name="plate")
                for a, b, c, d in self.rects()]


def ashtray_bridge(els, A, by, z1, pl, HW, HB):
    """烟灰缸式琴桥：板的三边翻起矮墙，三只黄铜圆筒弦鞍（各管两根弦），后面三根调节螺杆。圆筒直径约 7 mm、矮墙约 9 mm 是估计。"""
    shiny = HW[0]
    zb = z1 + pl.top
    x0, x1 = pl.x0, 16 - pl.x0
    y0 = min(X.cell_y0(j, HQ) for _, j in pl.cells)
    t = 0.0625
    side = side_faces(A["chrome_v"])
    for a, b, c, d in ((x0, y0, x0 + t, pl.y1), (x1 - t, y0, x1, pl.y1), (x0 + t, y0, x1 - t, y0 + t)):
        els.append(el(a, b, zb, c, d, zb + 0.21875, {"south": A["chrome_h"], "north": A["chrome_h"], **side}, name="bridge_wall"))

    def barrel(s, x, y):
        for a in range(10):
            for b in range(4):
                s.px(x + a, y + b, BRASS, (1.2, 2.6, 0, -1.8)[b] - (1.2 if a in (0, 9) else 0), 0, slope=(0, (b - 1.5) * 0.3))
        for a in (2, 7):                                             # 每根弦旁一颗高度螺丝
            s.px(x + a, y + 1, STEEL, -2.4, -0.4)
    A.add("barrel_brass", 10, 4, barrel)
    A.add("barrel_side", 4, 4, lambda s, x, y: [s.px(x + a, y + b, BRASS, (1, 0.4, -0.6, -1.6)[b], 0) for a in range(4) for b in range(4)])
    for k in range(3):
        x = 8 + (k - 1) * 4 * HB / 5
        yc = by + (-0.03, 0.0, -0.06)[k]
        els.append(el(x - 0.285, yc - 0.125, z1 + 0.15, x + 0.285, yc + 0.125, z1 + 0.385, {"south": A["barrel_brass"], "up": A["barrel_brass"], "down": A["barrel_brass"],
                                                                                         "east": A["barrel_side"], "west": A["barrel_side"]}, name="saddle"))
        els.append(el(x - 0.03, y0 + t, z1 + 0.24, x + 0.03, yc - 0.125, z1 + 0.3, {"south": A["chrome_v"], "east": A["chrome_v"], "west": A["chrome_v"]}, name="saddle_screw"))


def hardtail_bridge(els, A, by, z1, pl, HW, HB):
    """固定琴桥：平板上六只独立弦鞍，各有一根调节螺杆（画在板上）。"""
    shiny, satin, screw = HW
    side = side_faces(A["chrome_v"])
    y0 = min(X.cell_y0(j, HQ) for _, j in pl.cells)

    def saddle(s, x, y):
        for a in range(4):
            for b in range(8):
                t = (0.4, 1.6, -0.4, -1.4)[a] + (1.0 if b == 0 else -1.2 if b == 7 else 0)
                s.px(x + a, y + b, shiny, t, (0.0, 0.3, 0.3, 0.0)[a])
        s.px(x + 1, y + 5, S.Mat((60, 40, 24), 120), 0, -0.6)
        s.px(x + 2, y + 5, S.Mat((60, 40, 24), 120), 0, -0.6)
    A.add("saddle", 4, 8, saddle)
    A.add("tail", 36, 3, lambda s, x, y: s.panel(x, y, x + 36, y + 3, shiny, 0, 0.6, 1.4, -1.6))
    els.append(el(pl.x0, y0, z1 + pl.top, 16 - pl.x0, y0 + 0.1875, z1 + 0.25, {"south": A["tail"], **side}, name="bridge_wall"))      # 后沿的调节螺杆座
    for k in range(6):
        x = 8 - HB + k * 2 * HB / 5
        dy = (0, 0.0625, 0.125, 0, 0.0625, 0.125)[k] * -1
        u = int((x - pl.x0) * FP)
        for v in range(int((pl.y1 - by + 0.3) * FP), int((pl.y1 - y0) * FP) - 3):
            pl.s.px(u, v, screw, 1.4 if v % 2 else -1.2, 0.3)
        els.append(el(x - 0.1094, by - 0.4375 + dy, z1 + pl.top, x + 0.1094, by + 0.0625 + dy, z1 + 0.375, {"south": A["saddle"], **side}, name="saddle"))


def floating_bridge(els, A, by, z1, gz, pl, spec, HW, HB, stamps):
    """浮动琴桥：桥身架在两只套筒里的立柱上，六只圆筒弦鞍；后面是长底板摇把：压弦块、摇把杆座、摇把杆。桥身约 76 × 13 mm 是估计。"""
    shiny, satin, screw = HW
    side = side_faces(A["chrome_v"])

    def thimble(s, x, y):                                            # 套筒口：金属圈，中间露出立柱
        s.disc(x + 4, y + 4, 3.9, shiny, 0.4, 0, edge=(1.2, 1.4))
        s.disc(x + 4, y + 4, 2.0, S.Mat((32, 30, 36), 60), 0, -1)
        s.disc(x + 4, y + 4, 1.2, screw, 1, 0)
    A.add("rail", 34, 6, lambda s, x, y: s.panel(x, y, x + 34, y + 6, satin, 0, -0.6, 1.8, -1.4))

    def saddle(s, x, y):
        for a in range(4):
            for b in range(4):
                s.px(x + a, y + b, shiny, (1.0, 2.4, 0, -1.8)[b] - (1.0 if a == 3 else 0), 0.3, slope=(0, (b - 1.5) * 0.25))
    A.add("saddle", 4, 4, saddle)
    for x in (8 - 1.2, 8 + 1.2):
        stamps.append((x - 0.25, by + 0.25, thimble))
    els.append(el(8 - 1.0625, by - 0.1875, gz + 0.06, 8 + 1.0625, by + 0.1875, z1 + 0.25, {"south": A["rail"], "north": A["rail"], **side}, name="bridge"))
    for k in range(6):
        x = 8 - HB + k * 2 * HB / 5
        els.append(el(x - 0.115, by - 0.11, z1 + 0.25, x + 0.115, by + 0.11, z1 + 0.385, {"south": A["saddle"], **side}, name="saddle"))
    ty, zb = spec["tail_mm"] / U, z1 + pl.top
    A.add("tail", 30, 6, lambda s, x, y: [s.panel(x, y, x + 30, y + 6, satin, 0, 0.2, 1.6, -1.6)] + [s.px(x + 3 + int(k * 4.75) + a, y + 1 + b, S.Mat((38, 36, 42), 70), 0, -0.8)
                                                                                                    for k in range(6) for a in (0, 1) for b in (0, 1, 2)])
    els.append(el(8 - 0.9375, ty - 0.1875, zb, 8 + 0.9375, ty + 0.1875, zb + 0.125, {"south": A["tail"], **side}, name="tailbar"))
    if spec["arm"]:
        (ax, ay), length, ang = spec["arm"]
        x, y = G.mm(ax, ay)
        A.add("collet", 6, 6, lambda s, u, v: s.disc(u + 3, v + 3, 3.4, shiny, 0.6, 0.2, edge=(1, -1.4), dome=0.3))
        els.append(el(x - 0.1875, y - 0.1875, zb, x + 0.1875, y + 0.1875, zb + 0.26, {"south": A["collet"], **side}, name="arm_collet"))
        zr = zb + 0.32
        A.add("rod", 48, 2, lambda s, u, v: [s.px(u + a, v + b, shiny, (2.2, -1.2)[b], 0, slope=(0, (b - 0.5) * 0.8)) for a in range(48) for b in range(2)])
        els.append(el(x - 0.06, y - 0.06, zr - 0.06, x + length, y + 0.06, zr + 0.06, {d: A["rod"] for d in ("south", "north", "up", "down")}, name="arm", rot=(ang, "z", (x, y, 8))))
        A.add("arm_tip", 6, 4, lambda s, u, v: s.panel(u, v, u + 6, v + 4, S.Mat(spec["plastic"], 164, 11), 0, 0.3, 1.2, -1.2))
        els.append(el(x + length - 0.02, y - 0.11, zr - 0.11, x + length + 0.36, y + 0.11, zr + 0.11, {d: A["arm_tip"] for d in ("south", "north", "up", "down", "east", "west")},
                      name="arm_tip", rot=(ang, "z", (x, y, 8))))


# ------------------------------------------------------------------ 整把琴
@functools.lru_cache(maxsize=None)
def _body(mid, body_name):
    return Body({"id": mid, "body": body_name}, SPECS[mid])


def build(m, color):
    """返回 (model, tex)，结构与 pixel.build 相同：_strings / _strap 单列；tex 的值可以直接交给 surface.write。"""
    spec = spec_for(m["id"], color["id"])
    body = copy.copy(_body(m["id"], m["body"]))                      # 形状各配色共用一份；规格换成这种配色的
    body.spec = spec
    meta, z0, z1 = body.meta, body.z0, body.z1
    coat = body.coat(color)
    edge_grain = color["id"] == "natural" or coat.get("edge_grain") or bool(spec["wood_edge"])
    els, tex = [dict(e, faces={d: dict(f) for d, f in e["faces"].items()}) for e in body.elements(coat["grain"], edge_grain)], {}
    CHROME, SATIN, STEEL = HW = HARDWARE[G.hardware(m)]               # 五金颜色按目录；下面的零件只管用
    parch = S.Mat(spec["plastic"], 164, 11, 0, S.p_flat, 0.9)
    A = Atlas(256 if spec["finish"] else 128)
    tex["parts"] = A.s
    by = meta["bridge_y_mm"] / U
    has_guard = bool(body.guard and color.get("guard"))
    gz = z1 + (0.125 if has_guard else 0)                            # 护板顶面；没有护板就直接装在琴身上

    # 通用小面
    A.add("chrome_v", 8, 8, lambda s, x, y: [s.px(x + a, y + b, CHROME, (1.6, 2.4, 1, 0, -1, -2.2, -1, 0.4)[b], slope=(0, (b - 3.5) * 0.12)) for a in range(8) for b in range(8)])
    A.add("chrome_h", 8, 8, lambda s, x, y: [s.px(x + a, y + b, CHROME, (0.6, 2.2, 1, 0, -1, -2.2, -1.4, -0.4)[a], slope=((a - 3.5) * 0.12, 0)) for a in range(8) for b in range(8)])
    A.add("parch_side", 8, 4, lambda s, x, y: s.panel(x, y, x + 8, y + 4, parch, 0, -0.8, 0.6, -1))

    # ---- 琴桥：底板（后沿翻起）、六只独立弦鞍、前沿六颗螺丝
    HB, HN = 0.74, 0.5                                             # 琴桥、上弦枕处六弦的半宽（两弦枕间距 52 / 35 mm，同旧模型量级）
    marks, stamps = [], []                                         # stamps：画在护板 / 金属板 / 漆面贴图里的小东西 (x, y, 画法)
    plates = {k: Plate(body, *v[:3], CHROME, STEEL) for k, v in spec["plates"].items()}

    def floor(x, y):
        """(x, y) 处能装零件的表面：金属板 > 护板 > 琴身。"""
        c = (int(math.floor((x - X.GX) / C)), int(math.floor(y / C)))
        return max([z1] + [z1 + p.top for p in plates.values() if p.has(x, y)] + ([gz] if has_guard and c in body.guard else []))
    if spec["bridge"] == "locking":
        locking_bridge(els, A, by, z1, HW)
    elif spec["bridge"] == "ashtray":
        ashtray_bridge(els, A, by, z1, plates["bridge"], HW, HB)
    elif spec["bridge"] == "hardtail":
        hardtail_bridge(els, A, by, z1, plates["bridge"], HW, HB)
    elif spec["bridge"] == "tom":
        SN.tom_bridge(els, A, body, by, spec["stopbar_mm"] / U, HB, HW, marks)
    elif spec["bridge"] in HL.BRIDGES:
        HL.BRIDGES[spec["bridge"]](els, A, body, by, spec, HB, HW, marks)
    elif spec["bridge"] == "onepiece":
        SN.onepiece_bridge(els, A, by, z1, spec, HB, HW, marks)
    elif spec["bridge"] == "floating":
        floating_bridge(els, A, by, z1, floor(8, by), plates["trem"], spec, HW, HB, stamps)
    else:
        bw = 1.125
        y_lo, y_hi = by - 0.6875, by + 0.4375

        def plate(s, x, y):
            s.panel(x, y, x + 36, y + 18, SATIN, 0, 0, 1.2, -1.4)
            for k in range(6):
                u = x + 3 + int(round(k * 5.8))
                s.px(u, y + 2, STEEL, -2, -0.3)
                s.px(u + 1, y + 2, STEEL, 2, 0.2)
                s.shade(u - 1, y + 5, u + 3, y + 14, 1.6, 190)
        A.add("trem", 36, 18, plate)
        els.append(el(8 - bw, y_lo, z1, 8 + bw, y_hi, z1 + 0.125, {"south": A.add("trem2", 36, 18, plate), **side_faces(A["chrome_v"])}, name="trem"))
        els.append(el(8 - bw, y_lo, z1 + 0.125, 8 + bw, y_lo + 0.0625, z1 + 0.375, {"south": A["chrome_h"], "north": A["chrome_h"], **side_faces(A["chrome_v"])}, name="trem_wall"))

        def saddle(s, x, y):
            for a in range(4):
                for b in range(8):
                    t = (0.4, 1.6, -0.4, -1.4)[a] + (1.0 if b == 0 else -1.2 if b == 7 else 0)
                    s.px(x + a, y + b, CHROME, t, (0.0, 0.3, 0.3, 0.0)[a])
            s.px(x + 1, y + 5, STEEL, -3, -0.6)
            s.px(x + 2, y + 5, STEEL, -3, -0.6)
        A.add("saddle", 4, 8, saddle)
        for k in range(6):
            x = 8 - HB + k * 2 * HB / 5
            dy = (0, 0.0625, 0.125, 0, 0.0625, 0.125)[k] * -1          # 各弦补偿不同：两组三级错落
            els.append(el(x - 0.1094, by - 0.4375 + dy, z1 + 0.125, x + 0.1094, by + 0.0625 + dy, z1 + 0.375,
                          {"south": A["saddle"], **side_faces(A["chrome_v"])}, name="saddle"))

    # ---- 拾音器：旧白塑料罩，两端收窄，六颗磁极；琴桥位三段错开成斜置
    layout = G.pickup_layout(m)
    offs = [v - meta["bridge_y_mm"] for v in meta["pickups_mm"]] if meta.get("pickups_mm") else list(spec["pickups_off"] or [40, 99, 159])      # 实测优先；S 型 40/99/159
    if meta["acoustic"]:
        offs = []
    nut_y = round((meta["bridge_y_mm"] + meta["scale_mm"]) / U * 2) / 2
    scale_u = meta["scale_mm"] / U
    frets = X.fret_count(m)
    fb_y = round(meta["fb_end_mm"] / U * 16) / 16 if spec["fb_end"] else round((nut_y - scale_u * (1 - 2 ** (-(frets + (0.55 if frets < 24 else 0.2)) / 12))) * 16) / 16       # 24 品的指板末端紧贴琴颈拾音器

    def cover(w, h, poles):
        def paint(s, x, y):
            for a in range(w):
                for b in range(h):
                    t = 0.9 if b == 0 else -1.0 if b == h - 1 else 0.0
                    s.px(x + a, y + b, parch, t, -0.5 if b in (0, h - 1) else 0)
            for u in poles:
                for a in (0, 1):
                    for b in (0, 1):
                        s.px(x + u + a, y + h // 2 - 1 + b, NICKEL, (1.8 if a + b == 0 else -0.6 if a + b == 2 else 0.4), 0.25)
        return paint
    full = [int(round(16 - 0.95 * 11.8 + k * 0.95 * 4.72 - 1)) for k in range(6)]
    A.add("pickup", 32, 8, cover(32, 8, full))
    pz = gz + 0.1875

    def humbucker(s, x, y):
        s.panel(x, y, x + 32, y + 16, parch, 0, 0, 0.9, -1.0)
        s.rect(x + 1, y + 8, x + 31, y + 9, parch, -1.6, -0.6)
        for u in full:
            for a in (0, 1):
                for b in (0, 1):
                    s.px(x + u + a, y + 4 + b, NICKEL,
                         1.8 if a + b == 0 else -0.6 if a + b == 2 else 0.4, 0.25)
                    s.px(x + u + a, y + 11 + b, NICKEL, 0.2 if a + b == 0 else -1.4, 0.15)
    styles = spec["pickup_styles"] or [None] * len(offs)
    gz_guard = gz
    for n, off in enumerate(offs):
        gz = z1 if n == 0 and spec["pickup_in_plate"] else gz_guard   # 装在琴桥板里的从琴身面起，顶面与其他拾音器一样高
        yc = round((meta["bridge_y_mm"] + off) / U * 8) / 8
        if styles[n] in SN.PICKUPS:                                  # 装在框里或直接装在琴身上的双线圈
            SN.humbucker(els, A, body, spec, styles[n], n, (meta["bridge_y_mm"] + off) / U, fb_y, HW, marks)
            continue
        if layout[n] == "H":                                         # 双线圈：两排磁极（一排螺丝、一排圆柱），中间一道缝
            yc = min(yc, fb_y - 0.5)                                  # 24 品放得下的前提下，琴颈拾音器顶着指板末端
            els.append(el(7, yc - 0.5, gz, 9, yc + 0.5, pz, {"south": A.add("humbucker", 32, 16, humbucker) if "humbucker" not in A.uv else A["humbucker"],
                                                              **side_faces(A["parch_side"])}, name="pickup"))
            marks.append((7, yc - 0.5, 9, yc + 0.5))
            continue
        if styles[n] == "wide":
            wide_pickup(els, A, yc, gz, parch, marks)
            continue
        if styles[n] == "claw":                                      # 两条长边外露出锯齿的金属屏蔽爪
            claw(els, A, yc, gz, HW)
        if styles[n] == "metal":                                     # 金属罩：没有磁极，两端收圆
            A.add("cover", 32, 8, lambda s, x, y: [s.px(x + a, y + b, CHROME, (2.0, 1.0, 0.2, 0, 0, -0.4, -1.2, -2.2)[b] - (0.8 if a > 29 else 0), 0, slope=((a - 15.5) * 0.02, (b - 3.5) * 0.09))
                                                   for a in range(32) for b in range(8)])
            for h, w, t in ((0.1875, 1, 0.0625), (0.25, 0.9375, 0)):
                els.append(el(8 - w, yc - h, gz, 8 + w, yc + h, pz - t, {"south": ("parts", _sub(A["cover"][1], (1 - w) / 2, 0.5 - h * 2, (1 + w) / 2, 0.5 + h * 2)), **side_faces(A["chrome_v"])},
                              name="pickup" if w < 1 else "pickup_end"))
            marks.append((7, yc - 0.25, 9, yc + 0.25))
            continue
        if n == 0 and spec["bridge_slant"]:
            # 一整只斜罩，不用旋转：贴图是一张连续的斜条，几何分段、每段错开 1 像素，两端低一点像圆头
            n_ = spec["bridge_slant"]
            cuts = [round(k * 32 / n_) for k in range(n_ + 1)]
            seg = lambda u: next(k for k in range(n_) if cuts[k] <= u < cuts[k + 1])

            def slanted(s, x, y):
                for a in range(32):
                    k = seg(a)
                    for b in range(8):
                        end = a in (0, 31)
                        t = 0.9 if b == 0 else -1.0 if b == 7 else -0.5 if end else 0.0
                        s.px(x + a, y + k + b, parch, t, -0.5 if b in (0, 7) or end else 0)
                for u in full:
                    for a in (0, 1):
                        for b in (0, 1):
                            s.px(x + u + a, y + seg(u) + 3 + b, NICKEL, (1.8 if a + b == 0 else -0.6 if a + b == 2 else 0.4), 0.25)
            A.add("pickup_slant", 32, 8 + n_ - 1, slanted)
            H_ = (8 + n_ - 1) / 16
            for k in range(n_):
                end = k in (0, n_ - 1)
                y1 = yc + H_ / 2 - k / 16
                els.append(el(7 + cuts[k] / 16, y1 - 0.5, gz, 7 + cuts[k + 1] / 16, y1, pz - (0.0625 if end else 0), {
                    "south": ("parts", _sub(A["pickup_slant"][1], cuts[k] / 32, k / (8 + n_ - 1), cuts[k + 1] / 32, (k + 8) / (8 + n_ - 1))),
                    **side_faces(A["parch_side"])}, name="pickup" if k == n_ // 2 else "pickup_end"))
            marks.append((yc, [(7 + cuts[k] / 16, yc + H_ / 2 - k / 16 - 0.5, 7 + cuts[k + 1] / 16, yc + H_ / 2 - k / 16) for k in range(n_)]))
            continue
        els.append(el(7, yc - 0.1875, gz, 9, yc + 0.1875, pz - 0.0625, {"south": ("parts", _sub(A["pickup"][1], 0, 1 / 8, 1, 7 / 8)),
                                                                        **side_faces(A["parch_side"])}, name="pickup_end"))
        els.append(el(7.125, yc - 0.25, gz, 8.875, yc + 0.25, pz, {"south": ("parts", _sub(A["pickup"][1], 1 / 16, 0, 15 / 16, 1)),
                                                                   **side_faces(A["parch_side"])}, name="pickup"))
        marks.append((7, yc - 0.25, 9, yc + 0.25))

    gz = gz_guard

    rd = 16 if plates else 8                                         # 金属板有奇数格宽的，旋钮要能落在格子正中
    if spec["knob"] in SN.KNOBS:
        SN.knobs(els, A, body, spec, spec["knobs_mm"] or meta["knobs_mm"], HW, marks)
    else:
        plain_knobs(els, A, m, spec, meta, CHROME, parch, rd, lambda x, y: floor(x, y) if plates else gz_guard, marks)
    if spec["wheels"]:                                               # 节奏电路：两只滚花滚轮从槽里露出半圈
        dark = S.Mat((30, 28, 34), 50, 9)
        A.add("wheel", 3, 8, lambda s, u, v: [s.px(u + a, v + b, S.Mat((66, 63, 70), 120), (1.4 if b % 2 == 0 else -1.4) - abs(b - 3.5) * 0.3 + (0.4 if a == 1 else 0), 0, slope=(0, (b - 3.5) * 0.16)) for a in range(3) for b in range(8)])
        for kx, ky in meta["knobs_mm"][2:]:
            x, y = G.mm(kx, ky)
            x, y = round(x * 8) / 8, round(y * 8) / 8
            z = floor(x, y)
            stamps.append((x - 0.15625, y + 0.3125, lambda s, u, v: s.rect(u, v, u + 5, v + 10, dark, 0, -0.8)))
            els.append(el(x - 0.09375, y - 0.25, z, x + 0.09375, y + 0.25, z + 0.11, {"south": A["wheel"], **side_faces(A["wheel"])}, name="wheel"))
    slides = spec["slides_mm"] + ([meta["switch_mm"]] if spec["wheels"] else [])
    if slides:                                                       # 拨动开关：黑槽里一颗小方钮
        slot = (lambda s, u, v: s.panel(u, v, u + 8, v + 5, S.Mat((34, 32, 38), 60), -0.8, 0, -1, 1))
        A.add("slide", 3, 3, lambda s, u, v: s.panel(u, v, u + 3, v + 3, S.Mat((226, 222, 210), 150), 0, 0.2, 0.9, -1.2))
        for n, (kx, ky) in enumerate(slides):
            x, y = G.mm(kx, ky)
            z = floor(x, y)
            d = 0.09 if n % 2 == 0 else -0.09
            stamps.append((x - 0.25, y + 0.15625, slot))
            els.append(el(x + d - 0.09375, y - 0.09375, z, x + d + 0.09375, y + 0.09375, z + 0.14, {"south": A["slide"], **side_faces(A["slide"])}, name="switch"))
    for k, p in plates.items():
        els += p.elements("plate_" + k, z1, A["chrome_v"])
        tex["plate_" + k] = p.s
    # ---- 五挡开关：斜槽里伸出的金属杆 + 旧白帽
    x, y = G.mm(*(spec["toggle_mm"] or spec["switch_at"] or meta["switch_mm"]))
    x, y = round(x * rd) / rd, round(y * rd) / rd
    gz = floor(x, y) if plates else gz_guard
    if meta["switch"] == "none":                                     # 木吉他没有开关
        pass
    elif spec["toggle"]:
        SN.toggle(els, A, body, spec, *G.mm(*(spec["switch_at"] or meta["switch_mm"])), HW, marks)
    elif spec["blade"]:
        SN.blade(els, A, body, spec, *G.mm(*meta["switch_mm"]), HW)
    elif spec["wheels"] and not spec["toggle_mm"]:
        pass                                                         # 全是拨动开关，上面已经放好
    elif spec["knob"] == "metal" and plates:                         # 平板琴的三挡：槽顺着控制板，杆上一顶圆帽
        tipm = S.Mat(spec["tip"] or spec["plastic"], 170, 11)
        A.add("lever_tip", 5, 5, turned_top(5, S.Mat(spec["tip"] or spec["plastic"], 170, 11, 0, S.p_flat, 1.5), 1.2, 0.2, 1.6))
        A.add("lever_side", 5, 4, lambda s, u, v: s.panel(u, v, u + 5, v + 4, tipm, 0, 0, 1.4, -1))
        stamps.append((x - 0.09375, y + 0.4375, lambda s, u, v: s.panel(u, v, u + 3, v + 14, S.Mat((24, 22, 28), 50), -0.8, 0, -1, 1)))
        els.append(el(x - 0.04, y + 0.06, gz, x + 0.04, y + 0.2, gz + 0.3, side_faces(A["chrome_v"]), name="switch_stem"))
        turned(els, A, x, y + 0.13, gz + 0.28, gz + 0.56, 5, "lever_tip", "lever_side", ("switch", "switch_cap"))
        marks.append((x - 0.125, y, x + 0.125, y + 0.25))
    elif meta["switch"] == "toggle" or spec["toggle_mm"]:                                    # 三挡拨杆：六角螺母 + 斜着的杆
        A.add("hexnut", 6, 6, lambda s, u, v: s.panel(u, v, u + 6, v + 6, CHROME, 0, 0.2, 1.6, -1.6))
        els.append(el(x - 0.1875, y - 0.1875, gz, x + 0.1875, y + 0.1875, gz + 0.09, {"south": A["hexnut"], **side_faces(A["chrome_v"])}, name="switch_slot"))
        els.append(el(x - 0.07, y - 0.07, gz + 0.02, x + 0.07, y + 0.07, gz + 0.55, {"south": A["hexnut"], **side_faces(A["chrome_v"])},
                      name="switch", rot=(22.5, "x", (x, y, gz))))
        marks.append((x - 0.1875, y - 0.1875, x + 0.1875, y + 0.1875))
    else:
        A.add("tip", 5, 4, lambda s, u, v: s.panel(u, v, u + 5, v + 4, parch, 0, 0.6, 0.8, -1.2))
        A.add("slot", 10, 3, lambda s, u, v: s.rect(u, v, u + 10, v + 3, S.Mat((74, 72, 78), 60), 0, 0))
        els.append(el(x - 0.25, y - 0.0469, gz, x + 0.25, y + 0.0469, gz + 0.02, {"south": A["slot"]}, name="switch_slot", rot=(-45, "z", (x, y, 8))))
        els.append(el(x - 0.0625, y - 0.09, gz, x + 0.0625, y + 0.09, gz + 0.25, side_faces(A["chrome_v"]), name="switch_stem", rot=(-45, "z", (x, y, 8))))
        els.append(el(x - 0.125, y - 0.125, gz + 0.25, x + 0.125, y + 0.125, gz + 0.5, {"south": A["tip"], "north": A["tip"], **side_faces(A["parch_side"])},
                      name="switch", rot=(-45, "z", (x, y, 8))))

    (tex["body"], tex["body_riser"]), (tex["body_back"], tex["back_riser"]) = body.paint("front", coat), body.paint("back", body.coat(color, "back"))
    tex["edge_u"], tex["edge_v"] = body.paint_edges(coat)
    tex["swatch"] = S.Surf(256, ppu=BP)                               # 单色漆的台阶立面、贯穿琴颈的过渡段：各处同色
    tex["swatch"].rect(0, 0, 4, 4, coat["bright"][0], slope=(1.1, 0), plain=True)
    tex["swatch"].rect(6, 0, 10, 4, coat["edge"], plain=True)
    if (spec["finish"] or {}).get("edge_line"):
        SN.edge_line(tex["body"], body, "front", coat["mats"][0])
        SN.edge_line(tex["body_back"], body, "back", coat["mats"][0])
    body_decals(tex["body"], body, "front", spec, coat, HW)
    body_decals(tex["body_back"], body, "back", spec, coat, HW)
    if spec["binding"]:
        SN.bind_face(tex["body"], body, "front", spec["binding"].get("top", ()))
        SN.bind_face(tex["body_back"], body, "back", spec["binding"].get("back", ()))
    SN.lids(tex["body_back"], body, spec["lids"], HW)
    if spec["guard_part"]:
        SN.guard(els, A, tex, body, spec["guard_part"], HW, marks)
    if spec["tail"]:
        HL.TAILS[spec["tail"]](els, A, body, spec, HB, HW, marks)
    for q in spec["toggles"]:
        SN.toggle(els, A, body, spec, *G.mm(*q), HW, marks)
    body.coat_mats = coat["mats"]
    SN.jack_and_pins(els, A, body, spec, HW)
    if has_guard:
        guard_part(body, spec, G._rgb(color["guard"]), els, tex, marks, GOLD if G.hardware(m) == "gold" else STEEL)
    else:
        contact(tex["body"], body, marks)
    HL.fittings(els, A, tex, body, spec, HW, marks)
    if plates:                                                       # 板子本身在琴身、护板上投影；零件的影子落在板上
        shade_ = [(0, p.rects()) for p in plates.values()]
        if spec["bridge"] == "floating":
            shade_.append((8 - 1.0625, by - 0.1875, 8 + 1.0625, by + 0.1875))
        contact(tex["body"], body, shade_)
        if has_guard:
            contact(tex["guard"], body, shade_)
        for p in plates.values():
            contact(p.s, p, marks)
        for x, y, paint_ in stamps:
            cx_, cy_ = x + 0.15, y - 0.15
            fr, sf = next(((p, p.s) for p in plates.values() if p.has(cx_, cy_)), None) or (body, tex["guard"] if floor(cx_, cy_) > z1 else tex["body"])
            paint_(sf, int(round((x - fr.x0) * BP)), int(round((fr.y1 - y) * BP)))

    # ---- 背面：琴颈固定板（四颗螺丝）、摇把盖板（六个穿弦孔）
    top = O._top_center(body.name) / U
    if spec["heel"]["kind"] == "bolt_plate":
        def neckplate(s, x, y):
            s.panel(x, y, x + 28, y + 22, SATIN, 0, 0.2, 1.2, -1.4)
            for a, b in ((3, 3), (22, 3), (3, 16), (22, 16)):
                s.disc(x + a + 1.5, y + b + 1.5, 1.9, STEEL, 0.8, 0.1, edge=(0.8, -1.6))
                s.px(x + a + 1, y + b + 1, STEEL, -2.4, -0.2)
        A.add("neckplate", 28, 22, neckplate)
        els.append(el(8 - 0.75, top - 1.75, z0 - 0.04, 8 + 0.75, top - 0.375, z0, {"north": A["neckplate"], **side_faces(A["chrome_v"])}, name="neckplate"))
    if spec["back_plate"] == "guard":
        white = TORTOISE if tortoise(G._rgb(color["guard"])) else S.Mat(G._rgb(color["guard"]), 160, 11, 0, S.p_flat, 0.8)

        def cover_plate(s, x, y):
            s.panel(x, y, x + 38, y + 62, white, 0, 0, 0.8, -1.4)
            for k in range(6):                                          # 穿弦孔：竖着的长圆孔
                u = x + 5 + k * 5
                s.rect(u, y + 40, u + 3, y + 46, S.Mat((30, 27, 34), 40), 0, -1.2, ao=150)
            for a in (2, 35):
                for b in (2, 30, 59):
                    s.px(x + a, y + b, STEEL, -0.6, 0.1)
        tex["cover"] = S.Surf(256, ppu=BP)                          # 和护板同色，拼在护板那张贴图里
        cover_plate(tex["cover"], 0, 0)
        e = [p for p in G.BACK_PLATES[body.name] if len(p) > 2][0][1]
        ya, yb = by + e[1] / U, by + e[3] / U
        els.append(el(8 + e[0] / U, ya, z0 - 0.04, 8 + e[2] / U, yb, z0, {"north": ("cover", [0, 0, 38 / 16, 62 / 16]), **side_faces(("cover", [0.0625, 0.0625, 0.125, 0.125]))}, name="trem_cover"))

    # ---- 琴颈：全宽上层 + 收窄的下层 = C 形背弧；接合处方正
    tex["neck"] = S.Surf(256, ppu=FP)
    WOOD = WOODS.get(spec["wood"]) or coat["neck"]                   # wood = "paint"：琴颈和琴身背面同一层漆
    for v in range(256):
        for u in range(24):
            f = (u - 11.5) / 11.5
            tex["neck"].px(u, v, WALNUT if spec["neck_strips"] and u in (7, 8, 15, 16) or spec["skunk"] and u in (11, 12) else WOOD, 0.7 if abs(f) < 0.3 else 0 if abs(f) < 0.75 else -0.8, slope=(f * abs(f) * 0.8, 0))
        for u in range(28, (96 if meta["acoustic"] else 64) if spec["heel"]["kind"] == "set" else 44):      # 侧面：越往背面越暗，法线往下倒；胶合的琴踵更深
            f = min(1, (u - 28) / 15)
            tex["neck"].px(u, v, WOOD, 0.3 - 1.2 * f, slope=(0.5 * f, 0))
    py = body.pocket_y
    zf = z1 + 0.25                                                  # 指板面

    def neck_box(w, ya, yb, za, zb, name=None):
        v0, v1 = max(0, (nut_y - yb)), min(16, nut_y - ya)
        if v0 >= v1:                                                 # 离弦枕超过一整张贴图的小块：取最后一截木纹
            v0, v1 = 16 - (yb - ya), 16
        L0 = (z1 - zb) + 28 / FP
        L1 = (z1 - za) + 28 / FP
        return el(8 - w, ya, za, 8 + w, yb, zb, {"south": ("neck", [0.75 - w, v0, 0.75 + w, v1]), "north": ("neck", [0.75 - w, v0, 0.75 + w, v1]),
                                                 "east": ("neck", [L0, v0, L1, v1]), "west": ("neck", [L1, v0, L0, v1]),
                                                 "up": ("neck", [0, 0, 2 * w, 0.0625]), "down": ("neck", [0, 0, 2 * w, 0.0625])}, name=name)
    tilted = spec["head"].get("layout") in ("3+3", "6")                     # 后倾琴头：琴颈一直伸到弦枕下面
    els.append(neck_box(0.75, max(py - 0.25, fb_y) if frets >= 24 else py - 0.25, nut_y + (0.1875 if tilted else 0), z1 - 0.25, z1, "neck"))
    els.append(neck_box(0.5, py + 0.5, nut_y + 0.25, z1 - 0.5, z1 - 0.25, "neck_back"))
    if spec["heel"]["kind"] == "set":                                 # 胶合：没有螺丝板，方正的琴踵分几级收到琴颈（木头同琴颈）
        for w, dy, depth in spec["heel"]["tiers"]:
            els.append(neck_box(w, py - 0.25, py + dy, z1 - min(depth, body.T - 0.02), z1 - 0.25, "heel"))      # 不顶穿背板
        if body.tongue_y is not None:                                # 单缺角：琴颈侧面在缺角里露到面板的包边为止
            els.append(neck_box(0.75, body.tongue_y, py - 0.25, z1 - max(body.fd.values()), z1, "neck"))
    elif spec["heel"]["kind"] != "through":
        els.append(neck_box(0.75, py - 0.25, py + 0.5, z1 - 0.5, z1 - 0.25, "neck_heel"))
    else:                             # 贯穿琴颈：琴身厚度分三级收到琴颈，跟琴身同一层漆
        for w, dy, zb in ((0.75, 0.375, z0 + 0.25), (0.75, 0.875, z0 + 0.6875), (0.75, 1.375, z0 + 1.125)):
            q = ("swatch", [0.375, 0, 0.625, 0.25])
            els.append(el(8 - w, py - 0.5, zb, 8 + w, py + dy, z1 - 0.375, {"north": q, **side_faces(q, ("east", "west", "up"))}, name="heel"))

    # ---- 指板、品丝、品记
    fb = tex["fretboard"] = S.Surf(256, ppu=FP)
    board = {"ebony": EBONY, "rosewood": ROSE, **WOODS}[G.fretboard_wood(m)]
    L = nut_y - fb_y
    rows = int(round(L * FP))
    fv = [scale_u * (1 - 2 ** (-n / 12)) * FP for n in range(frets + 1)]
    for v in range(rows):
        for u in range(24):
            f = (u - 11.5) / 11.5
            fb.px(u, v, board, -0.8 if u in (0, 23) else 0, slope=(f * 0.1, 0))
        for u in range(28, 32):
            fb.px(u, v, board, -0.6)
    for n in range(1, frets + 1):
        v = int(round(fv[n]))
        if v < rows - 1:
            fb.shade(0, v - 2, 24, v + 2, 1.0, 215)                  # 品丝根部的接触阴影
    black_dot = G.fretboard_wood(m) == "maple"                        # 亮枫木指板配黑点；烤枫木按目录写明的白点
    pearl = S.Mat((40, 36, 38), 170, 11, 0) if black_dot else S.Mat((214, 206, 186), 178, 12, 0)
    bound = spec["binding"] and spec["binding"].get("board")
    if spec["inlays"] in SN.INLAYS:
        SN.board_inlays(fb, spec["inlays"], fv, frets, S.Mat((218, 214, 200), 196, 14, 0, SN.p_shell, 0.8))
    else:
        inlays(fb, spec["inlays"] or G.inlays(m), fv, frets, rows, pearl)
    if bound:
        SN.bind_board(fb, bound, fv, frets, rows)
    v1 = min(16.0, L)
    els.append(el(7.25, fb_y, z1, 8.75, nut_y, zf, {"south": ("fretboard", [0, 0, 1.5, v1]), "west": ("fretboard", [1.75, 0, 2.0, v1]),
                                                    "east": ("fretboard", [1.8125, 0, 2.0, v1]), "down": ("fretboard", [0, v1 - 0.25, 1.5, v1])}, name="fretboard"))
    # 品丝：只有一像素高，用一层镂空贴片画全部品丝；正下方的指板上画暗一些的金属当侧壁，斜着看也是实心的
    fr0, fr1 = int(fv[1]), int(fv[frets]) + 1
    for n in range(1, frets + 1):
        v = int(fv[n])
        for a in range(1, 23) if bound else range(24):               # 有包边的指板：品丝收在包边里面
            t = 0.4 if 3 < a < 20 else -0.6
            fb.px(a, v, NICKEL, t - 2.4, 0)
            fb.px(32 + a, v, NICKEL, t, 0)
    els.append(el(7.25, nut_y - fr1 / FP, zf + 0.0625, 8.75, nut_y - fr0 / FP, zf + 0.0625,
                  {"south": ("fretboard", [2, fr0 / FP, 3.5, fr1 / FP])}, name="fret"))

    # ---- 上弦枕：单独的骨质小条，高出指板，六道弦槽
    sx = [8 - HN + k * 2 * HN / 5 for k in range(6)]

    nt = 0.1875 if spec["nut"] == "bone" else 0.25
    bone = S.Mat(spec["nut_rgb"], 150, 11) if spec["nut_rgb"] else BONE
    if spec["nut"] == "lock":
        lock_nut(els, A, nut_y, nt, z1, zf, HW)
    else:
        def nut(s, x, y):
            s.panel(x, y, x + 24, y + 3, bone, 0, 0.6, 1.0, -0.6)
            for q in sx:
                u = x + int((q - 7.25) * FP)
                for b in range(3):
                    s.px(u, y + b, S.Mat((96, 78, 62), 60, 9, 10), -0.4, -0.9, ao=170)

        def nut_front(s, x, y):
            for a in range(24):
                for b in range(6):
                    s.px(x + a, y + b, bone, 0.8 if b == 0 else 0 if b < 4 else -0.9)
            for q in sx:
                u = x + int((q - 7.25) * FP)
                s.px(u, y, S.Mat((96, 78, 62), 60, 9, 10), -0.6, -0.9)
                s.px(u, y + 1, S.Mat((96, 78, 62), 60, 9, 10), 0.4, -0.5)
        A.add("nut", 24, 3, nut)
        A.add("nut_f", 24, 6, nut_front)
        A.add("nut_s", 3, 6, lambda s, x, y: s.panel(x, y, x + 3, y + 6, bone, 0, -0.4, 0.8, -0.8))
        els.append(el(7.25, nut_y, z1 - (0 if tilted else 0.125), 8.75, nut_y + nt, zf + 0.125, {
            "south": A["nut"], "up": A["nut_f"], "down": A["nut_f"], "east": A["nut_s"], "west": A["nut_s"]}, name="nut"))

    head, hinfo = (SN.headstock if tilted else headstock)(m, spec, A, tex, nut_y, nt, z1, sx, HW, coat)
    els += head
    # ---- 背带钉
    A.add("pin", 6, 6, lambda s, x, y: [s.px(x + a, y + b, CHROME, 1.6 if a + b < 5 else -1.2 if a + b > 6 else 0.2) for a in range(6) for b in range(6)])
    (tx, ty), (hx, hy) = (G.mm(*p) for p in meta["strap_pins_mm"])
    pin_top, pin_low = 0.0625, -0.1875
    if spec["sample"]:                                                 # 偏置琴身的尾端是斜的，中线处的外缘高一些：钉子要接到琴身上
        pin_top += max(min(cy0(j) for i, j in body.cells if i == k) for k in {int(math.floor((8 + d - X.GX) / C)) for d in (-0.18, 0.18)})
    if spec["pins"]:
        pin_low = pin_top - 0.25                                      # 尾端收得高的琴：钉子只露出一颗头的长度
    els.append(el(8 - 0.1875, pin_low, 8 - 0.1875, 8 + 0.1875, pin_top, 8 + 0.1875, {d: A["pin"] for d in ("south", "north", "east", "west", "down")}, name="strap_pin"))

    strings = strings_part(tex, spec, by, nut_y, nt, sx, HB, zf, hinfo)
    # ---- 收尾：删掉看不见的面，贴图拼成"漆面 / 护板 / 同型号共用"几张
    els = MP.cull(els)
    strap = strap_part(m, body, tex, max(0, LIMIT - len(els) - len(strings) - 3))          # 3 = 织带正反面 + 两头皮片
    strap = MP.cull(strap, els)
    paint = ["body", "body_riser", "edge_u", "edge_v", "swatch"] + (["head"] if spec["head"]["face"] != "maple" else []) + (
        ["neck", "head_back", "head_side"] if spec["wood"] == "paint" else [])
    shared = [*sorted(k for k in tex if k.startswith("plate_")), "strings_tail", "fretboard", "neck", "strings_neck", "parts", "head", "head_back", "head_side", "strings_head", "strap", "strap_end", "strap_face", "guard2"]      # guard2（上层小护板）塞得进公用那张的空位
    if spec["split_paint"]:                                          # 琴头上的弦也拼进"侧面"那张，公用的第二张能少一半
        paint.append("strings_head")
    body_own = [k for k in paint if not (spec["split_paint"] and k in ("neck", "head", "head_back", "head_side", "strings_head"))]
    tex = MP.pack(els + strings + strap, tex, [("body", body_own), ("trim", [k for k in paint if k not in body_own]), ("body_back", ["body_back", "back_riser"]), ("guard", ["guard", "cover"]),
                                               ("shared", [k for k in shared if k not in paint])], tight=bool(spec["sample"]))
    model = {"render_type": "minecraft:cutout", "textures": {k: "" for k in tex}, "display": G.display(old_top(m, nut_y)), "elements": els,
             "_strings": strings, "_strap": strap}
    return model, tex


def old_top(m, nut_y):
    """琴头顶的高度（按通用生成器的 0.25 格取样）：display 变换由它定，精修前后手持、展示位置不变。"""
    hname = O.headstock_for(m)
    if hname in O.HEAD_CELLS:
        return (int(math.ceil(nut_y / 0.5 - 1e-6)) + len(O.HEAD_CELLS[hname])) * 0.5
    cells = X.clean(X.cells_of([(8 + x / U, nut_y + y / U) for x, y in O.headstock(hname)], X.HC))
    return max(X.cell_y0(c[1], X.HC) for c in cells) + X.HC


def locking_bridge(els, A, by, z1, HW):
    """双摇：底板、六只带锁弦螺丝的长弦鞍、尾部一排六只微调。尺寸是估计（底板约 80 × 48 mm）。"""
    shiny, satin, screw = HW

    def plate(s, x, y):
        s.panel(x, y, x + 36, y + 22, satin, 0, 0, 1.4, -1.4)
        for u in (x + 2, x + 31):                                    # 两根支点螺柱
            s.disc(u + 1.5, y + 3.5, 1.9, screw, 1.4, 0.3, edge=(0.8, -1.2))
        for k in range(6):
            s.shade(x + 5 + int(k * 4.75), y + 3, x + 8 + int(k * 4.75), y + 15, 1.4, 190)
    A.add("lt_plate", 36, 22, plate)

    def saddle(s, x, y):
        for a in range(4):
            for b in range(12):
                t = (0.6, 1.8, 0.2, -1.4)[a] + (1.0 if b == 0 else -1.4 if b in (6, 11) else 0)
                s.px(x + a, y + b, shiny, t, (0.0, 0.3, 0.3, 0.0)[a])
        for a in (1, 2):                                             # 锁弦块的内六角螺丝
            s.px(x + a, y + 9, screw, -2.6, -0.6)
    A.add("lt_saddle", 4, 12, saddle)

    def tuners(s, x, y):
        s.rect(x, y, x + 28, y + 6, shiny, -1.8, -0.6)
        for k in range(6):
            for a in range(4):
                for b in range(6):
                    s.px(x + int(k * 4.8) + a, y + b, shiny, (0.8, 2.4, 0.6, -1.0)[a] - (0.8 if b % 2 else 0), 0.3, slope=((a - 1.5) * 0.25, 0))
    A.add("lt_tuners", 28, 6, tuners)
    side = side_faces(A["chrome_v"])
    els.append(el(8 - 1.125, by - 1.0, z1, 8 + 1.125, by + 0.375, z1 + 0.125, {"south": A["lt_plate"], **side}, name="trem"))
    for k in range(6):
        x = 8 - 0.74 + k * 2 * 0.74 / 5
        dy = (0, 0.0625, 0.125, 0, 0.0625, 0.125)[k] * -1
        els.append(el(x - 0.125, by - 0.5625 + dy, z1 + 0.125, x + 0.125, by + 0.1875 + dy, z1 + 0.375, {"south": A["lt_saddle"], **side}, name="saddle"))
    els.append(el(8 - 0.875, by - 1.0625, z1 + 0.125, 8 + 0.875, by - 0.6875, z1 + 0.4375, {"south": A["lt_tuners"], **side}, name="fine_tuners"))


def lock_nut(els, A, nut_y, nt, z1, zf, HW):
    """锁弦枕：金属底座 + 三块压板，每块一颗内六角螺丝，各压两根弦。"""
    shiny, satin, screw = HW
    A.add("ln_base", 24, 4, lambda s, x, y: s.panel(x, y, x + 24, y + 4, satin, 0, -0.4, 1.2, -1.4))

    def pad(s, x, y):
        s.panel(x, y, x + 7, y + 4, shiny, 0, 0.6, 1.8, -1.6)
        s.rect(x + 3, y + 1, x + 5, y + 3, screw, -2.8, -0.6)
    A.add("ln_pad", 7, 4, pad)
    side = side_faces(A["chrome_v"])
    els.append(el(7.25, nut_y, z1 - 0.125, 8.75, nut_y + nt, zf + 0.0625, {"south": A["ln_base"], **side}, name="nut"))
    for x in (7.5, 8, 8.5):
        els.append(el(x - 0.21875, nut_y, zf + 0.0625, x + 0.21875, nut_y + nt, zf + 0.21875, {"south": A["ln_pad"], **side}, name="nut_clamp"))


TETRIS = {3: [(6, ("#", "#", "#", "#"))], 5: [(6, ("#.", "#.", "##"))], 7: [(6, (".#.", "###"))], 9: [(6, (".##", "##."))],
          12: [(5, ("##", "##")), (19, ("##", "##"))], 15: [(18, (".#.", "###"))], 17: [(18, ("####",))], 19: [(18, ("####",))],
          21: [(18, ("##", "##"))], 24: [(5, ("##", "##")), (19, ("##", "##"))]}


def inlays(fb, style, fv, frets, rows, pearl):
    """品记（指板宽 24 像素）。圆点：12、24 品两个；鲨鱼鳍：低音侧直边、斜边往高音侧；藤蔓：一条绕着中线摆的茎，每半摆两片叶。"""
    marks = [n for n in X.INLAY_FRETS if n <= frets]
    if style == "vine":                                              # 走向与叶形自己画的，不照任何实物
        stem, leaf, lit = S.Mat((122, 158, 118), 186, 14), S.Mat((196, 206, 176), 196, 14), S.Mat((222, 206, 190), 196, 14)
        prev = None
        for v in range(4, rows - 3):
            x = 11.5 + 5.0 * math.sin(v * math.pi / 21)
            u = int(round(x))
            for q in range(min(u, prev if prev is not None else u), max(u, prev if prev is not None else u) + 1):
                fb.px(q, v, stem, 0, 0)
            prev = u
        for n, v in enumerate(range(10, rows - 8, 10)):
            u = int(round(11.5 + 5.0 * math.sin(v * math.pi / 21)))
            d = -1 if n % 2 else 1
            shape = [(1, 0), (2, -1), (3, -1), (2, 0), (3, 0), (4, -1), (3, -2), (4, -2), (5, -2)]
            for a, b in shape:
                if 1 <= u + d * a <= 22:
                    fb.px(u + d * a, v + b, lit if n % 3 == 0 else leaf, 0.6 if b == -2 else 0, 0.05)
    for n in marks:
        a, b = fv[n - 1], fv[n]
        cy = (a + b) / 2
        if style == "sharkfin":
            h = max(4, int(round((b - a) * 0.62)))
            y0 = int(round(cy - h / 2))
            for k in range(h):
                w = max(1, int(round(17 * (k + 1) / h)))
                for q in range(w):
                    fb.px(4 + q, y0 + k, pearl, 0.8 if q == w - 1 else 0 if (q + k) % 7 else 0.6, 0)
        elif style == "blocks":                                     # 方块品记：正方形，和琴身的像素格同一个味道
            fb.rect(9, round(cy) - 3, 15, round(cy) + 3, pearl, 0.4, 0)
        elif style == "tetris":                                     # 四格方块（2 像素一格），低把位靠低音弦、12 品两只田字、高把位靠高音弦
            for cx, shape in TETRIS[n]:
                sh, w = 2 * len(shape), 2 * len(shape[0])
                for r_, row in enumerate(shape):
                    for q, bit in enumerate(row):
                        if bit == "#":
                            x_, y_ = cx - w // 2 + 2 * q, round(cy) - sh // 2 + 2 * r_
                            fb.rect(x_, y_, x_ + 2, y_ + 2, pearl, 0.4, 0)
        elif style == "dots":
            for cx in ((6, 18) if n in (12, 24) else (12,)):
                fb.disc(cx, round(cy), 2.1, pearl, 0.4, 0, edge=(0.9, -0.6))
        fb.px(29, int(cy), pearl, 0.6)                              # 侧点（低音侧）


def _sub(uv, a, b, c, d):
    """uv 矩形里的一块（0–1 比例）。"""
    w, h = uv[2] - uv[0], uv[3] - uv[1]
    return [uv[0] + a * w, uv[1] + b * h, uv[0] + c * w, uv[1] + d * h]


# ------------------------------------------------------------------ 琴头
HQ = 0.125             # 琴头轮廓格：比旧的 0.25 再细一倍，钩、腰、圆头的弧线才收得干净
HC = int(HQ * FP)      # 每格贴图像素


def clean_steps(cells, round_top=True):
    """把琴头轮廓收拾成干净的像素台阶：每行只留左右两条边，去掉"进一格又退一格"的抖动。"""
    rows = {}
    for i, j in cells:
        a, b = rows.get(j, (i, i))
        rows[j] = (min(a, i), max(b, i))
    js = sorted(rows)
    L, R = [rows[j][0] for j in js], [rows[j][1] for j in js]
    for side in (L, R):
        for k in range(1, len(side) - 1):
            if side[k - 1] == side[k + 1] != side[k]:
                side[k] = side[k - 1]
    # 边线上的小坑（两头都更鼓、长度不到 10 行）填平，圆弧才是一段一段单向的台阶
    for side, sg in ((L, -1), (R, 1)):
        v = [x * sg for x in side]
        for k in range(1, len(v) - 1):
            for n in range(1, 10):
                if k + n < len(v) and v[k - 1] > v[k] and v[k + n] > v[k] and max(v[k:k + n]) < min(v[k - 1], v[k + n]) + 1 and v[k - 1] - v[k] <= 1:
                    for q in range(k, k + n):
                        v[q] = max(v[q], min(v[k - 1], v[k + n]))
                    break
        side[:] = [x * sg for x in v]
    if not round_top:
        return {(i, j) for j, a, b in zip(js, L, R) for i in range(a, b + 1)}
    # 琴头顶端收圆（实测的圆角小于一格，按像素画的做法夸张一点）
    n = len(js)
    ball = sorted(R[-12:])[-3]                                     # 圆头最鼓处，去掉单格的尖
    R[-12:] = [min(x, ball) for x in R[-12:]]
    for k, cut in enumerate((4, 2, 1, 0, 0, 0, 1)):
        R[n - 1 - k] = ball - cut
    for k, cut in enumerate((3, 2, 1)):
        L[n - 1 - k] = max(L[n - 1 - k], min(L[n - 8:]) + cut)
    return {(i, j) for j, a, b in zip(js, L, R) for i in range(a, b + 1)}


def _tree_xy(sx, posts, nut_y, tree):
    """弦树中心：两根弦在"弦枕后 → 弦柱"路径上 f_ 处的中点。"""
    (a, c), f_ = tree
    ye = nut_y + 0.93
    pa = [(sx[k] + (posts[k][0] - sx[k]) * f_, ye + (posts[k][1] - ye) * f_) for k in (a, c)]
    return (pa[0][0] + pa[1][0]) / 2, (pa[0][1] + pa[1][1]) / 2


def headstock(m, spec, A, tex, nut_y, nt, z1, sx, HW, coat):
    CHROME, SATIN, STEEL = HW
    head = spec["head"]
    painted = head["face"] == "paint"
    WOOD = WOODS[spec["wood"]]
    if isinstance(head["face"], tuple):                              # 琴头面自己的颜色（与琴身同一种哑光）
        painted, face = True, Body.flat_coat(head["face"], 70, 8)
    else:
        face = coat.get("head") or coat["mats"][-1]
    face = face if painted else WOOD                     # 琴头面跟琴身同漆，背面和侧面露木头
    hname = O.headstock_for(m)
    steps = head.get("steps")
    HQ = 0.0625 if steps else globals()["HQ"]                       # 台阶琴头的一级是 5 像素，要用一像素的细格
    HC = int(HQ * FP)
    poly = [(8 + x / U, nut_y + y / U) for x, y in (O._ccw(O._smooth(head["outline"])) if head.get("outline") else O.headstock(hname))]
    if steps:
        jn = int(math.ceil(nut_y / HQ - 1e-6))
        side = lambda k, y: [x for y_, x in steps[k] if y_ <= y + 1e-6][-1]
        cells = {(i, jn + r) for r in range(int(steps["top"] / HQ))
                 for i in range(int(round((8 + side("left", r * HQ) - X.GX) / HQ)), int(round((8 + side("right", r * HQ) - X.GX) / HQ)))}
    elif hname in O.HEAD_CELLS:                                        # 逐格像素琴头：0.5 格拆成 4×4
        jn = int(math.ceil(nut_y / 0.5 - 1e-6))
        cells = {((k + 5) * 4 + a, (jn + r) * 4 + b) for r, p, q in O.HEAD_CELLS[hname] for k in range(p, q + 1) for a in range(4) for b in range(4)}
    else:
        cells = clean_steps(X.clean(X.cells_of(poly, HQ)), head["round_top"])
    cells = {c for c in cells if X.cell_y0(c[1], HQ) >= nut_y - 1e-6}
    x0 = min(X.cell_x0(c[0], HQ) for c in cells)
    x1 = max(X.cell_x0(c[0], HQ) for c in cells) + HQ
    top = max(X.cell_y0(c[1], HQ) for c in cells) + HQ
    zh, zb = z1 - 0.125, z1 - 0.5                                   # 琴头面比指板面低 0.375 单位（约 13 mm）
    span = {}
    for i, j in cells:
        a, b = span.get(j, (i, i))
        span[j] = (min(a, i), max(b, i))

    def left(y):
        j = int(math.floor(y / HQ))
        return X.cell_x0(span[min(max(j, min(span)), max(span))][0], HQ)
    ys = [nut_y + (head["first_mm"] + k * head["pitch_mm"]) / U for k in range(6)]
    xa, xb = left(ys[0]), left(ys[5])
    edge = [xa + (xb - xa) * k / 5 for k in range(6)]               # 弦钮沿一条直线
    posts = [(edge[k] + 0.3125, ys[k]) for k in range(6)]
    # ---- 面板贴图：枫木 + 高光边 + 弦柱垫圈 + 品牌字
    f, b = S.Surf(256, ppu=FP), S.Surf(256, ppu=FP)
    for (i, j) in sorted(cells):
        for a in range(HC):
            for c in range(HC):
                x, y = X.cell_x0(i, HQ) + (a + 0.5) / FP, X.cell_y0(j, HQ) + (c + 0.5) / FP
                tn, sl = 0.0, [0, 0]
                for d, hit in (((1, 0), a == HC - 1), ((-1, 0), a == 0), ((0, 1), c == HC - 1), ((0, -1), c == 0)):
                    if hit and (i + d[0], j + d[1]) not in cells:
                        tn = 1.0 if d in ((-1, 0), (0, 1)) else -1.2
                        sl = [d[0] * 0.5, -d[1] * 0.5]
                v = int((top - y) * FP)
                f.px(int((x - x0) * FP), v, WOOD if y < nut_y + head.get("bare_mm", 0) / U else face, tn, 0, slope=tuple(sl))
                b.px(int((x1 - x) * FP), v, WALNUT if spec["neck_strips"] and 0.22 < abs(x - 8) < 0.345 else WOOD, tn - 0.4, 0, slope=tuple(sl))
    for k, (x, y) in enumerate(posts):
        u, v = (x - x0) * FP, (top - y) * FP
        f.disc(u + 0.4, v + 0.8, 3.6, S.Mat(S.mix(face.colors[3], (20, 16, 24), 0.35) if painted else (150, 108, 66), 200, 11, 0, S.p_flat), 0, 0)
        f.disc(u, v, 3.1, CHROME, 0.6, 0.2, edge=(1.0, -1.2), dome=0.3)
    if head.get("mark") == "hammer":
        hammer_mark(f, m, cells, x0, top, nut_y, HQ, face)
    else:
        logo(f, m, cells, x0, top, posts, face, [((sx[k], nut_y), posts[k]) for k in range(6)] if painted or not head["round_top"] else [],
             head.get("mark"), [_tree_xy(sx, posts, nut_y, t_) for t_ in head["trees"]])
    tex["head"], tex["head_back"] = f, b
    es = tex["head_side"] = S.Surf(128, ppu=FP)
    for u in range(8):
        for v in range(128):
            es.px(u, v, WOOD, (1.0, 0.3, 0, -0.3, -0.7, -1.2, -1.2, -1.2)[u], slope=((u - 2.5) * 0.12, 0))
            es.px(16 + v % 100, 16 + u, WOOD, (1.0, 0.3, 0, -0.3, -0.7, -1.2, -1.2, -1.2)[u], slope=(0, (u - 2.5) * 0.12))
    out = []
    dz = zh - zb
    for i0, j0, i1, j1 in cover(cells):
        xa_, xb_, ya, yb = X.cell_x0(i0, HQ), X.cell_x0(i1, HQ), X.cell_y0(j0, HQ), X.cell_y0(j1, HQ)
        w, h = xb_ - xa_, yb - ya
        out.append(el(xa_, ya, zb, xb_, yb, zh, {
            "south": ("head", [xa_ - x0, top - yb, xb_ - x0, top - ya]), "north": ("head_back", [x1 - xb_, top - yb, x1 - xa_, top - ya]),
            "east": ("head_side", [0, 0, 2 * dz, 2 * h]), "west": ("head_side", [2 * dz, 0, 0, 2 * h]),
            "up": ("head_side", [2, 2 + 2 * dz, 2 + 2 * w, 2]), "down": ("head_side", [2, 2, 2 + 2 * w, 2 + 2 * dz])}, name="head"))
    # 弦枕后面到琴头面的过渡小台阶
    q = ("swatch", [0.375, 0, 0.625, 0.25])
    out.append(el(7.3125, nut_y + nt, zh, 8.6875, nut_y + nt + 0.1875, z1 + 0.0625, side_faces(q, ("south", "up", "east", "west")) if painted and not head.get("bare_mm") else {
        "south": ("neck", [0.0625, 1, 0.625 if spec["skunk"] else 1.4375, 1.1875]), "up": ("neck", [0.0625, 1, 0.625 if spec["skunk"] else 1.4375, 1.1875]),
        "east": ("neck", [1.8, 1, 2, 1.2]), "west": ("neck", [1.8, 1, 2, 1.2])}, name="head_ramp"))
    # ---- 弦钮：椭圆扳片（两只盒子叠出圆角）+ 轴 + 背面齿轮盒；正面弦柱
    def button(s, x, y):
        for a in range(8):
            for c in range(7):
                t_ = 2.2 if c == 1 else 1.0 if c in (0, 2) else -0.4 if c < 5 else -1.8
                s.px(x + a, y + c, CHROME, t_ - (0.8 if a in (0, 7) else 0), slope=((a - 3.5) * 0.08, (c - 3) * 0.14))
    A.add("button", 8, 7, button)

    def housing(s, x, y):
        s.panel(x, y, x + 8, y + 8, CHROME, 0, 0.4, 1.6, -1.8)
        s.disc(x + 4, y + 4, 1.6, STEEL, -1.0, 0.2, edge=(0.8, 1.4))
    A.add("housing", 8, 8, housing)
    A.add("post", 4, 4, lambda s, x, y: [s.px(x + a, y + c, CHROME, 2.4 if a + c < 2 else -1.8 if (a, c) in ((1, 2), (2, 1)) else 0.4) for a in range(4) for c in range(4)])
    A.add("post_s", 4, 4, lambda s, x, y: [s.px(x + a, y + c, CHROME, (1.6, 0.6, -1.8, -0.6)[c]) for a in range(4) for c in range(4)])
    zc = (zh + zb) / 2
    for k in range(6):
        x, y = edge[k] - head.get("button_gap", 0), ys[k]
        ex = left(y)                                                # 琴头真实边缘；轴要插进木头里
        btn = {**{d: A["button"] for d in ("south", "north")}, **side_faces(A["chrome_v"])}
        out.append(el(x - 0.75, y - 0.15625, zc - 0.09375, x - 0.1875, y + 0.15625, zc + 0.09375, btn, name="tuner"))
        out.append(el(x - 0.6875, y - 0.21875, zc - 0.0781, x - 0.25, y + 0.21875, zc + 0.0781, btn, name="tuner_btn"))
        out.append(el(x - 0.1875, y - 0.0625, zc - 0.0625, max(x, ex) + 0.02, y + 0.0625, zc + 0.0625, {d: A["chrome_v"] for d in ("south", "north", "up", "down")}, name="tuner_shaft"))
        px_, _ = posts[k]
        out.append(el(px_ - 0.25, y - 0.25, zb - 0.125, px_ + 0.25, y + 0.25, zb, {"north": A["housing"], **side_faces(A["chrome_v"]),
                      **({"south": A["housing"]} if spec["sample"] else {})}, name="tuner_housing"))        # 朝前的一面多半贴着木头（cull 会删）；琴头边太窄时会露出来
        h = 0.09375                                                 # 弦柱：垫圈已画圆，柱子转 45° 就不像方钉
        out.append(el(px_ - h, y - h, zh, px_ + h, y + h, zh + 0.3125, {"south": A["post"], **side_faces(A["post_s"])}, name="tuner_post", rot=(45, "z", (px_, y, 8))))
    # ---- 弦树
    zs = zh + 0.15                                                  # 琴头段琴弦的高度
    ye = nut_y + 0.93
    trees = []
    for t_ in head["trees"]:
        cx, cy = _tree_xy(sx, posts, nut_y, t_)
        trees.append((cx, cy))
        if spec["sample"]:                                             # 立柱画在压片正中，压片直接落到琴头面：省一个元素给背带
            A.add("tree", 14, 4, lambda s, u, v: (s.panel(u, v, u + 14, v + 4, CHROME, 0, 0.6, 1.4, -1.6), s.disc(u + 7, v + 2, 3, CHROME, 1.6, 0.2, dome=0.4), s.px(u + 7, v + 2, CHROME, -2.4, 0)))
            out.append(el(cx - 0.21875, cy - 0.0625, zh, cx + 0.21875, cy + 0.0625, zs + 0.11, {"south": A["tree"], **side_faces(A["chrome_v"])}, name="string_tree"))
            continue
        out.append(el(cx - 0.21875, cy - 0.0625, zs + 0.02, cx + 0.21875, cy + 0.0625, zs + 0.1, {"south": A["button"], **side_faces(A["chrome_v"])}, name="string_tree"))
        out.append(el(cx - 0.0469, cy - 0.0469, zh, cx + 0.0469, cy + 0.0469, zs + 0.13, {"south": A["post"], **side_faces(A["post_s"])}, name="tree_post"))
    if spec["nut"] == "lock":                                        # 锁弦枕后面的压弦杆
        A.add("bar", 20, 3, lambda s, x, y: s.panel(x, y, x + 20, y + 3, CHROME, 0, 0.8, 1.4, -1.8))
        zt = z1 + 0.41 - (0.77 - nt * 0.6) * math.tan(math.radians(22.5)) + 0.05          # 弦从弦枕斜着下来，压弦杆刚好盖住
        out.append(el(7.375, nut_y + 0.6875, zh, 8.625, nut_y + 0.8438, zt, {"south": A["bar"], **side_faces(A["chrome_v"])}, name="string_bar"))
    return out, {"posts": posts, "zs": zs, "zh": zh, "top": top, "x0": x0, "x1": x1}


LOGO = {   # 自家的小草写体（9 像素高），只给琴头用
    "F": ["1111111", "0100001", "0100000", "0111100", "0100000", "0100000", "1110000", "0000000", "0000000"],
    "e": ["000", "000", "000", "010", "101", "110", "011", "000", "000"], "n": ["0000", "0000", "0000", "1110", "1101", "1001", "1001", "0000", "0000"],
    "d": ["0010", "0010", "0010", "0110", "1010", "1010", "0111", "0000", "0000"], "r": ["000", "000", "000", "111", "110", "100", "100", "000", "000"],
    "i": ["1", "0", "0", "1", "1", "1", "1", "0", "0"],
    "a": ["0000", "0000", "0000", "0110", "1010", "1010", "0111", "0000", "0000"], "b": ["1000", "1000", "1000", "1110", "1001", "1001", "1110", "0000", "0000"],
    "h": ["1000", "1000", "1000", "1110", "1001", "1001", "1001", "0000", "0000"], "m": ["00000", "00000", "00000", "11110", "10101", "10101", "10101", "00000", "00000"],
    "o": ["0000", "0000", "0000", "0110", "1001", "1001", "0110", "0000", "0000"], "I": ["111", "010", "010", "010", "010", "010", "111", "000", "000"],
    "G": ["011110", "100001", "100000", "100111", "100001", "100001", "011110", "000000", "000000"], "l": ["1", "1", "1", "1", "1", "1", "1", "0", "0"],
    "J": ["00111", "00010", "00010", "00010", "10010", "10010", "01100", "00000", "00000"], "Y": ["10001", "10001", "01010", "00100", "00100", "00100", "01110", "00000", "00000"], "x": ["000", "000", "000", "101", "010", "010", "101", "000", "000"],
}


MARKS = {   # 整个词一起画的字标（琴头的空白放不下 LOGO 的单字时用）：墨色、沿长度的位置（0 = 琴头尖端）、点阵
    "fendrix_small": ((52, 36, 30), 0.17, [
        ".####...........#.....#....",
        ".#..............#..........",
        ".###...#..##...##.#.#.#.#.#",
        ".#....#.#.#.#.#.#.##..#..#.",
        ".#....##..#.#.#.#.#...#..#.",
        "##.....##.#.#..##.#...#.#.#",
    ]),
    "gilmoore": ((240, 230, 204), 0.42, [                             # 斜体草写，奶油色
        "....###....#......................",
        "..#...#...#.......................",
        ".#......#.#.......................",
        ".#........#.......................",
        "#...#..#.#.####...##...##..#.#..#.",
        "#...#..#.#.#.#.#.#..#.#..#.##..###",
        ".#..#..#.#.#.#.#.#..#.#..#.#...#..",
        "..###..#.#.#.#.#..##...##..#....##",
        "...#..............................",
        "###...............................",
    ]),
}


def wordmark(s, solid, taken, mark):
    """整词字标：在琴头面上找离弦、弦柱、弦树和边缘都有空隙的位置；空隙先要 2 像素，放不下再退到 1 像素。"""
    ink, at, rows = MARKS[mark]
    px = [(a, r_) for r_, row in enumerate(rows) for a, ch in enumerate(row) if ch == "#"]
    w, h = max(a for a, _ in px) + 1, max(r_ for _, r_ in px) + 1
    umax, vmax = max(p[0] for p in solid), max(p[1] for p in solid)
    for gap in (2, 1):
        near = {(u + a, v + b) for u, v in taken for a in range(-gap + 1, gap) for b in range(-gap + 1, gap)}
        best = None
        for v in range(w, vmax + 1):
            for u in range(umax - h + 1):
                pts = [(u + r_, v - a) for a, r_ in px]
                if any(p in near or (p[0] + gap, p[1]) not in solid or (p[0], p[1] - gap) not in solid for p in pts):
                    continue
                score = abs((v - w / 2) / vmax - at) * vmax - u * 0.5
                if best is None or score < best[0]:
                    best = (score, pts)
        if best:
            for p in best[1]:
                s.px(p[0], p[1], S.Mat(ink, 190, 11), 0, 0.05)
            return best[1]
    raise ValueError("字标放不下：" + mark)


HAMMER = [   # 像素琴头顶上一格的小战锤：自己画的，不照任何商标
    ".....##...",
    "....####..",
    "...######.",
    "....######",
    ".....#####",
    "....#.###.",
    "...##..#..",
    "..##......",
    ".##.......",
    "##........",
]


def hammer_mark(s, m, cells, x0, top, nut_y, hq, face):
    """像素琴头的正面：顶上的小战锤 + 右边竖排的品牌小字和十字键。弦柱中间不放图案，会被五金和琴弦切碎。"""
    dark = G._lum(face.colors[3]) < 128
    ink = S.Mat((226, 222, 214) if dark else (38, 35, 40), 172, 11)
    solid = {(int(round((X.cell_x0(i, hq) - x0) * FP)), int(round((top - X.cell_y0(j, hq) - hq) * FP))) for i, j in cells}

    def put(u, v):
        if (u, v) in solid:
            s.px(u, v, ink, 0, 0.05)
    at = lambda x, y: (int(round((8 + x - x0) * FP)), int(round((top - nut_y - y) * FP)))       # 离琴颈中线、离弦枕（单位）→ 像素
    u0, v0 = at(0.625, 4.25)
    for r_, row in enumerate(HAMMER):
        for q, bit in enumerate(row):
            if bit == "#":
                put(u0 + q, v0 + r_)
    name, x, px = m["brand"]["en_us"], 0, []
    for ch in name.upper():
        g = ("1001", "1101", "1011", "1001", "1001") if ch == "N" else None      # 3 像素宽的 N 看着像 M
        px += [(x + a, r_) for r_, row in enumerate(g) for a in range(4) if row[a] == "1"] if g else [(x + a, r_) for a, r_ in PF.pixels(ch)]
        x += (4 if g else PF.text_width(ch)) + 1
    u0, v0 = at(0.6875, 0.875)
    for a, r_ in px:
        put(u0 + r_, v0 - a)
    u0, v0 = at(1.21875, 2.375)
    for a, b in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1)):
        put(u0 + a, v0 + b)
    s.brand = {"px": [(u0 + r_, v0 - a) for a, r_ in px], "text": name}


def logo(s, m, cells, x0, top, posts, face, lines, mark=None, trees=()):
    """品牌字沿琴头长度方向，从下往上读，放在弦柱另一侧的空白面正中；下面一行小字型号。"""
    dark = G._lum(face.colors[3]) < 128
    ink = S.Mat((232, 230, 224) if dark else (52, 36, 30), 190, 11)
    name = m["brand"]["en_us"]

    def big():
        px, x = [], 0
        for ch in name:
            g = LOGO[ch]
            px += [(x + a, r, x) for r, row in enumerate(g) for a, bit in enumerate(row) if bit == "1"]
            x += len(g[0]) + 1
        return px, x - 1, 8 if "F" in name else 7

    def small():
        px, x = [], 0
        for ch in name.upper():
            if ch == "N":                                           # 3 像素宽的 N 看着像 M：放宽到 4 像素，斜笔才看得出来
                px += [(x + a, r, x) for r, row in enumerate(("1001", "1101", "1011", "1001", "1001")) for a in range(4) if row[a] == "1"]
                x += 5
                continue
            px += [(x + a, r, x) for a, r in PF.pixels(ch)]
            x += PF.text_width(ch) + 1
        return px, x - 1, 5
    faces_ = ([big()] if all(ch in LOGO for ch in name) else []) + [small()]
    best = None
    solid = {(int(round((X.cell_x0(i, HQ) - x0) * FP)) + a, int(round((top - X.cell_y0(j, HQ) - HQ) * FP)) + b)
             for i, j in cells for a in range(HC) for b in range(HC)}
    posts_ = {(int((x - x0) * FP) + a, int((top - y) * FP) + b) for x, y in posts for a in range(-5, 6) for b in range(-5, 6)}
    wires = set()
    for (xa, ya), (xb, yb) in lines:                                 # 窄琴头：字让开琴弦，不然被弦切碎
        for k in range(200):
            t = k / 199
            u, v = int((xa + (xb - xa) * t - x0) * FP), int((top - ya - (yb - ya) * t) * FP)
            wires |= {(u, v), (u + 1, v)}
    if mark:
        pads = {(int((x - x0) * FP) + a, int((top - y) * FP) + b) for x, y in trees for a in range(-4, 4) for b in range(-2, 3)}
        s.brand = {"px": wordmark(s, solid, posts_ | wires | pads, mark), "text": name}
        return
    umax, vmax = max(p[0] for p in solid), max(p[1] for p in solid)
    # 依次退让：大字正排 → 大字逐字错开、顺着斜边走 → 小字同样两种 → 实在没有空处才压在弦下面
    for wire, (px, w, h), slant, m_ in [(q, f_, k, m_) for q in (wires, set()) for f_ in faces_ for k in ((0, 0.2, 0.35, 0.5) if lines else (0,)) for m_ in ((2,) if not lines else (2, 1))]:
        taken = posts_ | wire
        for v in range(w, vmax + 1):
            for u in range(umax - h, 0, -1):
                pts = [(u + r + int(slant * x), v - a) for a, r, x in px]
                if any(p in taken or any((p[0] + a, p[1] + b) not in solid for a in (-m_, 0, m_) for b in (-m_, 0, m_)) for p in pts):
                    continue
                # 离右缘 3 像素左右、沿长度居中偏上
                row = [p[0] for p in solid if p[1] == v - w // 2]
                score = abs((max(row) - (u + int(slant * w / 2) + h)) - 3) * 2 + abs((v - w / 2) - vmax * 0.6)
                if best is None or score < best[0]:
                    best = (score, pts)
        if best:
            break
    if best:
        for p in best[1]:
            s.px(p[0], p[1], ink, 0, 0.05)
    s.brand = {"px": best[1] if best else [], "text": name if best else ""}


# ------------------------------------------------------------------ 琴弦、背带
WOUND = S.Mat(None, 170, 255, 0, S.p_flat, colors=[(48, 42, 40), (70, 62, 58), (94, 84, 78), (118, 107, 98), (142, 130, 118), (168, 156, 142), (196, 186, 170)])
PLAIN = S.Mat(None, 226, 255, 0, S.p_flat, colors=S.STEEL_RAMP)


def _string(s, k, pts):
    """画一根弦：1 像素宽；低音三根缠绕弦偏暗、一节一节，高音三根光面钢弦偏亮。"""
    for (xa, ya), (xb, yb) in zip(pts, pts[1:]):
        n = int(max(abs(xb - xa), abs(yb - ya))) + 1
        for q in range(n + 1):
            x, y = int(math.floor(xa + (xb - xa) * q / n)), int(math.floor(ya + (yb - ya) * q / n))
            if k < 3:
                s.px(x, y, WOUND, 0.8 if y % 3 else -1.0)
            else:
                s.px(x, y, PLAIN, 1.4)


def strings_part(tex, spec, by, nut_y, nt, sx, HB, zf, h):
    zs = zf + 0.16
    out = []
    a = tex["strings_neck"] = S.Surf(256, ppu=FP)
    y_top = nut_y + nt * 0.6
    L = y_top - by
    k = min(16.0, L)
    W = 1.6
    for i in range(6):
        xb = 8 - HB + i * 2 * HB / 5
        _string(a, i, [((sx[i] - 8 + W / 2) * FP, 0), ((xb - 8 + W / 2) * FP, k * FP - 1)])
    both = lambda t, uv: {"south": (t, uv), "north": (t, [uv[2], uv[1], uv[0], uv[3]])}
    out.append(el(8 - W / 2, by, zs, 8 + W / 2, y_top, zs, both("strings_neck", [0, 0, W, k]), name="strings"))
    if spec["tail_mm"] or spec["stopbar_mm"]:                        # 浮动摇把 / 尾件：弦越过琴桥，往下斜到底板上的压弦块（尾件的前侧）
        ty = (spec["tail_mm"] or spec["stopbar_mm"]) / U
        b = tex["strings_tail"] = S.Surf(64, ppu=FP)
        n = by - ty
        for i in range(6):
            _string(b, i, [((W / 2 - HB + i * 2 * HB / 5) * FP, 0), ((W / 2 - HB * 0.96 + i * 2 * HB * 0.96 / 5) * FP, n * FP - 1)])
        zt = zs - 0.03
        out.append(el(8 - W / 2, ty, zt - 0.12, 8 + W / 2, by, zt - 0.12, both("strings_tail", [0, 0, 4 * W, 4 * n]), name="strings"))
    if "tilt" in h:                                                  # 后倾琴头：弦贴着琴头面一直走到弦柱
        s = tex["strings_head"] = S.Surf(256, ppu=FP)
        return out + [SN.head_strings(s, sx, y_top, zs, h, both)]
    # 弦枕后折下去 22.5°，落到琴头面上方
    ln = (zs - h["zs"]) / math.sin(math.radians(22.5))
    yf = y_top + ln * math.cos(math.radians(22.5))
    x0, x1, top = h["x0"], h["x1"], h["top"]
    s = tex["strings_head"] = S.Surf(256, ppu=FP)
    paths = []
    for i, (px_, py_) in enumerate(h["posts"]):
        paths.append([(sx[i], y_top), (px_, py_)])
    for i, p in enumerate(paths):
        _string(s, i, [((x - x0) * FP, (top - y) * FP) for x, y in p])
    va, vb = top - yf, top - y_top
    out.append(el(x0, y_top, zs, x1, y_top + ln, zs, both("strings_head", [0, va, x1 - x0, vb]), name="strings", rot=(-22.5, "x", (8, y_top, zs))))
    out.append(el(x0, yf, h["zs"], x1, top, h["zs"], both("strings_head", [0, 0, x1 - x0, va]), name="strings"))
    return out


LIMIT = 220             # 上弦 + 背带的整把最多多少个元素：背带四周的盒子用剩下的名额


def strap_part(m, body, tex, room):
    """背带的走向沿用 pixel.strings_and_strap（位置、染色索引不变），只换织带材质。"""
    old = {}
    _, strap = X.strings_and_strap(m, old, body.meta["bridge_y_mm"] / U, 21.0, body.z0 - 0.04, body.z1, body.z1, set(), [], True)
    s = tex["strap"] = S.Surf(256, ppu=BP)
    s.rect(0, 0, 256, 256, WEB, 0.4)
    e = tex["strap_end"] = S.Surf(128, ppu=8)
    e.panel(0, 0, 4, 4, LEATHER, 0, 0.3, 1.2, -1.2)
    e.rect(4, 0, 128, 128, LEATHER)
    band = [x for x in strap if x.get("name") == "strap"]
    cells = {(i, j) for x in band for i in range(round((x["from"][0] - X.GX) / 0.25), round((x["to"][0] - X.GX) / 0.25))
             for j in range(round(x["from"][1] / 0.25), round(x["to"][1] / 0.25))}
    za, zb = band[0]["from"][2], band[0]["to"][2]
    ends = [x for x in strap if x.get("name") == "strap_end"]
    strap = []
    ox, oy = min(c[0] for c in cells), max(c[1] for c in cells) + 1
    # 正反两面：一片镂空贴图，外形逐像素不变；四周的厚度由直角盒子给出，只舍去最后几只只补一两格的
    x1_, y0_ = max(c[0] for c in cells) + 1, min(c[1] for c in cells)
    fc = tex["strap_face"] = S.Surf(256, ppu=BP)
    n4 = int(0.25 * BP)
    for i, j in sorted(cells):
        fc.rect((i - ox) * n4, (oy - 1 - j) * n4, (i - ox + 1) * n4, (oy - j) * n4, WEB, 0.4)
    w_, h_ = (x1_ - ox) * 0.25, (oy - y0_) * 0.25
    strap.append(el(X.GX + ox * 0.25, y0_ * 0.25, za, X.GX + x1_ * 0.25, oy * 0.25, zb,
                    {"south": ("strap_face", [0, 0, w_, h_]), "north": ("strap_face", [w_, 0, 0, h_])}, name="strap"))
    boxes, seen = [], set()
    for q in cover(cells):                                          # cover 按面积从大到小给，数每只新盖住几格
        g = {(i, j) for i in range(q[0], q[2]) for j in range(q[1], q[3])}
        boxes.append((len(g - seen), q))
        seen |= g
    for _, (i0, j0, i1, j1) in sorted(boxes, key=lambda b: (-b[0], b[1]))[:room]:
        d, w, h = zb - za, (i1 - i0) * 0.25, (j1 - j0) * 0.25
        strap.append(el(X.GX + i0 * 0.25, j0 * 0.25, za, X.GX + i1 * 0.25, j1 * 0.25, zb, {
            "east": ("strap", [0, 0, d, h]), "west": ("strap", [0, 0, d, h]), "up": ("strap", [0, 0, w, d]), "down": ("strap", [0, 0, w, d])}, name="strap"))
    for x in strap:
        for f in x["faces"].values():
            f["tintindex"] = 0
    strap += ends
    for x in strap:
        if x.get("name") == "strap_end":
            x["to"][2] = round(body.z0 + 0.5, 4)                      # 背面倒角后也贴得住
    return strap


from . import setneck as SN  # noqa: E402  放在最后：setneck 也要用上面的工具
