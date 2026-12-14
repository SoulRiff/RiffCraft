package dev.riffcraft.jam.disc;

import net.minecraft.world.item.DyeColor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LabelColorsTest {
    @Test
    void sixteenDyesDefaultRed() {
        assertEquals(16, LabelColors.DYES.size());
        assertEquals(DyeColor.RED, LabelColors.DEFAULT);
        assertEquals(LabelColors.DYES.get(DyeColor.RED), LabelColors.DEFAULT_RGB);
        // 默认红 = 用户认可的唱片贴图上的标签红（206, 44, 44）
        assertEquals(0xCE2C2C, LabelColors.DEFAULT_RGB);
        for (DyeColor d : DyeColor.values()) {
            if (d == DyeColor.RED) continue;
            assertEquals(d.getTextureDiffuseColor() & 0xFFFFFF, (int) LabelColors.DYES.get(d), d.getName());
        }
    }

    @Test
    void validOnlyForDyes() {
        for (int rgb : LabelColors.DYES.values()) assertTrue(LabelColors.isValid(rgb));
        assertFalse(LabelColors.isValid(0x123456));
        assertFalse(LabelColors.isValid(DyeColor.RED.getTextureDiffuseColor() & 0xFFFFFF));
        assertEquals(LabelColors.DEFAULT_RGB, LabelColors.orDefault(0x123456));
        assertEquals(LabelColors.DYES.get(DyeColor.BLUE), LabelColors.orDefault(LabelColors.DYES.get(DyeColor.BLUE)));
    }
}
