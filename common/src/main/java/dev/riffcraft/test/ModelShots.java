package dev.riffcraft.test;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 模型在游戏里的截图（开发工具，{@code -Driffcraft.test.models=true}，配合任一测试角色）。外部脚本用服务器命令摆场景、传送玩家，
 * 再往游戏目录写一个 {@code shot.txt}：{@code <名字> <first|hand|front|back|inv> <帧数统计秒数>}；客户端读完删掉它，
 * 等 1 秒让区块重建好，统计平均帧数，截图到 {@code screenshots/<名字>.png}，并打 {@code [rc-test] model shot ...}。内容是 quit 就退出。
 */
public final class ModelShots {
    private ModelShots() {}

    public static final boolean ENABLED = Boolean.getBoolean("riffcraft.test.models");
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    private static final int SETTLE_TICKS = 20;

    private static String name;
    private static int left, samples;
    private static long fpsSum;

    public static void tick(Minecraft mc) {
        try {
            if (name == null) {
                poll(mc);
                return;
            }
            left--;
            if (left < 0) {
                String done = name;
                name = null;
                LOG.info("[rc-test] model shot {} fps={}", done, samples == 0 ? -1 : fpsSum / samples);
                Screenshot.grab(mc.gameDirectory, done + ".png", mc.getMainRenderTarget(),
                        m -> LOG.info("[rc-test] model shot saved {}", done));
            } else if (left % 20 == 0 && samples >= 0) {
                fpsSum += mc.getFps();
                samples++;
            }
        } catch (Exception e) {
            LOG.warn("[rc-test] model shot failed", e);
            name = null;
        }
    }

    private static void poll(Minecraft mc) throws Exception {
        Path f = mc.gameDirectory.toPath().resolve("shot.txt");
        if (!Files.exists(f)) return;
        String[] a = Files.readString(f).trim().split("\\s+");
        Files.delete(f);
        if (a[0].equals("quit")) {
            mc.stop();
            return;
        }
        String cam = a.length > 1 ? a[1] : "first";
        mc.setScreen(cam.equals("inv") ? new InventoryScreen(mc.player) {
            @Override public void render(net.minecraft.client.gui.GuiGraphics g, int mx, int my, float pt) { super.render(g, -999, -999, pt); }   // 鼠标提示会挡住图标
        } : null);   // inv：生存模式物品栏，看物品缩略图
        mc.options.setCameraType(switch (cam) {
            case "front" -> CameraType.THIRD_PERSON_FRONT;
            case "back" -> CameraType.THIRD_PERSON_BACK;
            default -> CameraType.FIRST_PERSON;
        });
        mc.options.hideGui = !cam.equals("hand");   // 第一人称手里的琴只有不隐藏界面时才画
        left = SETTLE_TICKS + 20 * (a.length > 2 ? Integer.parseInt(a[2]) : 0);
        samples = 0;
        fpsSum = 0;
        name = a[0];
    }
}
