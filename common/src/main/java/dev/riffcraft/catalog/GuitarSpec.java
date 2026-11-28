package dev.riffcraft.catalog;

/** 一把吉他的型号与配色（数据组件 guitar_spec；以后制琴时还会加入木材等字段）。纯数据。 */
public record GuitarSpec(String modelId, String colorId) {}
