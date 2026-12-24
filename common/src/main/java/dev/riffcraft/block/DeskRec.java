package dev.riffcraft.block;

import net.minecraft.util.StringRepresentable;

import java.util.Locale;

/**
 * 录音台主格的录音状态（方块状态 rec，§16）：只有 RECORDING 让 multipart 换上常亮的 REC 灯；
 * 预备拍的红灯闪、上传中的琥珀灯闪由方块实体渲染器按同步的服务器时钟画，不改方块状态。
 */
public enum DeskRec implements StringRepresentable {
    OFF, COUNT_IN, RECORDING, UPLOADING;

    private final String name = name().toLowerCase(Locale.ROOT);

    @Override
    public String getSerializedName() { return name; }
}
