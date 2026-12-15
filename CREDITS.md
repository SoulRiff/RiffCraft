# RiffCraft — 致谢与素材来源 / Credits

模组里所有品牌、型号都是致敬名，不使用原厂商标或 logo 图形。部分轮廓按公开授权的图片测量，来源如下。
All brand and model names are tribute names; no manufacturer trademarks or logo artwork are used. Some outlines were measured from openly licensed images:

## 许可证说明 / Licence note
本项目代码与其余资源按 [MIT](LICENSE) 发布；**例外**：下表中从 CC BY-SA 素材测得的琴头轮廓数据（`tools/models/outlines.py` 中注明来源的条目）按原许可证 CC BY-SA 发布。
The project is MIT-licensed, **except** the headstock outline data derived from the CC BY-SA sources below, which stays CC BY-SA.

## 琴头轮廓 / Headstock outlines
从下列图片测得的轮廓数据（`tools/models/outlines.py` 中的 `_HEADSTOCKS`）按原许可证 **CC BY-SA** 发布。
Outline data derived from these files is shared under the same licence (CC BY-SA).

| 用途 Used for | 文件 File | 作者 Author | 许可证 Licence |
|---|---|---|---|
| Gibsen 开书琴头 | [Gibson-headstock-LP.svg](https://commons.wikimedia.org/wiki/File:Gibson-headstock-LP.svg) | GreyCat (Wikimedia Commons) | CC BY-SA 3.0 / GFDL |
| Ibanex 尖头 | [Ibanez headstock pointed.svg](https://commons.wikimedia.org/wiki/File:Ibanez_headstock_pointed.svg) | GreyCat | CC BY-SA 3.0 / GFDL |
| Jaxon 尖头 | [Jackson headstock pointed.svg](https://commons.wikimedia.org/wiki/File:Jackson_headstock_pointed.svg) | GreyCat | CC BY-SA 3.0 / GFDL |
| PRZ 琴头 | [PRS headstock.svg](https://commons.wikimedia.org/wiki/File:PRS_headstock.svg) | GreyCat | CC BY-SA 3.0 / GFDL |
| ESB 琴头 | [ESP headstock EC.svg](https://commons.wikimedia.org/wiki/File:ESP_headstock_EC.svg) | GreyCat | CC BY-SA 3.0 / GFDL |
| Rickenbaker 琴头 | [Rickenbacker headstock.svg](https://commons.wikimedia.org/wiki/File:Rickenbacker_headstock.svg) | GreyCat | CC BY-SA 3.0 / GFDL |
| Marlowe（D-28 式）琴头 | [Matrin D-28 Headstock.jpg](https://commons.wikimedia.org/wiki/File:Matrin_D-28_Headstock.jpg) | Niranjan Arminius | CC BY-SA 4.0 |
| S/T 型琴头核对 | [Fender headstock normal.svg](https://commons.wikimedia.org/wiki/File:Fender_headstock_normal.svg), [Fender headstock telecaster.svg](https://commons.wikimedia.org/wiki/File:Fender_headstock_telecaster.svg) | GreyCat | CC BY-SA 3.0 / GFDL |

参考过但未用于轮廓（拍摄角度太斜）：[Yamaha Pacifica 012 electric guitar headstock.jpg](https://commons.wikimedia.org/wiki/File:Yamaha_Pacifica_012_electric_guitar_headstock.jpg)，Elmschrat，CC BY 4.0。

## 其他轮廓 / Other outlines
琴身与部分琴头的照片测量来源写在 `tools/models/outlines.py` 各条目的注释里（维基共享资源上的照片与矢量图，作者与文件名见注释）。
Sources for body and other headstock measurements are noted inline in `tools/models/outlines.py`.

## 录音台尺寸 / Recording desk proportions
四轨录音台（致敬名 Tapewell TW-4）的比例取自公开规格文字，没有使用或描摹任何图片：TASCAM 424MKIII 用户手册的规格页（419 × 115 × 357 mm，[manualsdir.com](https://www.manualsdir.com/manuals/216431/tascam-424mkiii.html?page=44)）和 Sound On Sound 评测里对推子与电平表的描述（[soundonsound.com](https://www.soundonsound.com/reviews/tascam-424-mkiii-414-mkii)）。详见 `tools/gen_desk.py` 开头。
The Four-Track Recording Desk (tribute name Tapewell TW-4) takes its proportions from published spec text only (no images): the TASCAM 424MKIII manual specifications page and the Sound On Sound review linked above. See the header of `tools/gen_desk.py`.

## 唱机尺寸 / Record player proportions
唱机（致敬名 Spinwell SW-12）的比例取自公开规格文字，没有使用或描摹任何图片：HiFi-Wiki 上 Technics SL-1200MK2 的规格表（453 × 162 × 360 mm、唱盘直径 332 mm、唱臂有效长度 230 mm、超距 15 mm，[hifi-wiki.com](https://hifi-wiki.com/index.php/Technics_SL-1200MK2)）。Hi-Fi 柜的尺寸是构建者取值。详见 `tools/gen_turntable.py` 开头。
The Record Player (tribute name Spinwell SW-12) takes its proportions from published spec text only (no images): the Technics SL-1200MK2 specification table on HiFi-Wiki linked above. The hi-fi cabinet dimensions are builder-chosen. See the header of `tools/gen_turntable.py`.

## 刻录机尺寸 / Disc burner proportions
刻录机（致敬名 Groovewell GL-70）只用了一个公开数字：Copper Magazine（PS Audio）"Around the World in 80 Lathes, Part Nine" 一文提到 Neumann VMS-70 的唱盘是 16 英寸（406 mm）（[psaudio.com](https://www.psaudio.com/copper/article/around-the-world-in-80-lathes-part-nine)）。没有使用或描摹任何图片。漆盘 14 英寸是常用规格；台面宽、刻纹头、导轨、显微镜、电子机架和机柜都是构建者取值。详见 `tools/gen_lathe.py` 开头。
The Disc Burner (tribute name Groovewell GL-70) uses one published figure only: the 16-inch (406 mm) platter of the Neumann VMS-70 mentioned in Copper Magazine's "Around the World in 80 Lathes, Part Nine" (linked above). No images were used. The 14-inch lacquer is a common size; the deck width, cutter head, rail, microscope, electronics rack and cabinet are builder-chosen. See the header of `tools/gen_lathe.py`.

投影乐手（`tools/gen_projection.py` 生成的脚下光圈）是纯程序生成的，没有参考任何外部素材；投影用的是录音者自己的皮肤（或 Minecraft 的默认皮肤），模组不打包任何皮肤图片。
The projected players' foot ring (`tools/gen_projection.py`) is fully procedural with no outside reference; projections wear the recorder's own skin (or Minecraft's default skin), and the mod ships no skin images.

## Opus 编解码 / Opus codec (Concentus)
联机弹奏（jam）的音频编码使用 [Concentus](https://github.com/lostromb/concentus)（`io.github.jaredmdobson:concentus:1.0.2`，Opus 的纯 Java 移植），随 jar 打包并重定位到 `dev.riffcraft.shaded.concentus`。
Jam audio is encoded with Concentus 1.0.2, a pure-Java port of Opus, bundled and relocated to `dev.riffcraft.shaded.concentus`.

- 版权 Copyright：by various holding parties, including (but not limited to) Skype Limited, Xiph.Org Foundation, CSIRO, Microsoft Corporation, Jean-Marc Valin, Gregory Maxwell, Mark Borgerding, Timothy B. Terriberry, Logan Stromberg（与许可证文件一致）。
- 许可证 Licence：BSD-3-Clause 风格；全文见仓库 [licenses/concentus-LICENSE.txt](licenses/concentus-LICENSE.txt)，并随每个发布 jar 打包在 `META-INF/licenses/concentus-LICENSE.txt`。
  Full text: `licenses/concentus-LICENSE.txt`, also bundled in every release jar at `META-INF/licenses/concentus-LICENSE.txt`.

## Windows 音频后端 / Windows audio backend (WASAPI)
WASAPI 后端没有新增任何依赖：它通过 Minecraft 自带的 JNA 直接调用系统的 WASAPI（COM），不打包任何原生库或额外 jar。Concentus 保持不变。
The WASAPI backend adds no new dependency: it calls the system WASAPI (COM) through the JNA that Minecraft already bundles, and ships no native library or extra jar. Concentus is unchanged.
