package dev.riffcraft.catalog;

import java.util.List;

/**
 * 目录里的一个吉他物品（某型号的某个配色）。纯数据。
 * colors = {主色, 第二色（日落边缘等，-1 表示无）, 护板色（-1 表示无）}，RGB 打包成 int。
 * specFields = 这个型号有哪些 Shift 详细参数（按显示顺序）。
 * strapPins = 背带钉位置（吉他物品模型单位）：琴尾 x, y, 琴角 x, y。
 * pickup = 琴桥拾音器的声音类型（PickupVoice 的 id：single/p90/humbucker/active/filtertron/piezo）。
 */
public record GuitarEntry(String itemId, String modelId, String colorId, boolean acoustic, String body, int[] colors,
                          List<String> specFields, float[] strapPins, String pickup) {}
