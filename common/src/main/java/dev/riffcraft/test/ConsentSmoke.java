package dev.riffcraft.test;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.screen.AudioSettingsScreen;
import dev.riffcraft.client.screen.MicConsentScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * "启用音频输入"冒烟（截图冒烟开头跑一遍，用合成后端，不碰真设备）：没同意时预热 / 启动引擎都不动 → 开弹弹出说明界面 →
 * 点"启用" → 开始演奏、麦克风标志亮 → 停止后灭。日志：{@code [rc-test] consent ok} 或 {@code consent FAILED …}。
 */
final class ConsentSmoke {
    private ConsentSmoke() {}

    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    private static int step, wait;
    private static boolean done;

    /** 每 tick；返回 true = 跑完了。 */
    static boolean tick(Minecraft mc) {
        if (done) return true;
        mc.getToasts().clear();
        if (wait > 0) { wait--; return false; }
        try {
            switch (step++) {
                case 0 -> {
                    ClientConfig.SETUP_WIZARD_DONE.set(true);
                    ClientConfig.MIC_CONSENT.set(false);
                    ClientAudio.shutdown();
                    wait = 20;
                }
                case 1 -> {
                    check(!ClientAudio.ENGINE.capturing(), "capturing after shutdown");
                    ClientAudio.prewarm();
                    ClientAudio.startEngine();
                    wait = 10;
                }
                case 2 -> {
                    check(!ClientAudio.ENGINE.isRunning() && !ClientAudio.ENGINE.capturing() && !ClientAudio.ENGINE.devicesKept(), "engine opened a device without consent");
                    hands(mc);
                    ClientAudio.toggle();
                    wait = 10;
                }
                case 3 -> {
                    check(mc.screen instanceof MicConsentScreen, "no consent screen: " + mc.screen);
                    check(!ClientAudio.isPlaying() && !ClientAudio.ENGINE.capturing(), "playing before consent");
                    shot(mc, "consent");
                    press(mc, "gui.riffcraft.mic.decline");
                    wait = 12;
                }
                case 4 -> {
                    check(mc.screen == null && !ClientConfig.MIC_CONSENT.get() && !ClientAudio.isPlaying(), "declining changed something");
                    hands(mc);
                    ClientAudio.toggle();
                    press(mc, "gui.riffcraft.mic.enable");
                    wait = 30;
                }
                case 5 -> {
                    check(ClientConfig.MIC_CONSENT.get() && ClientAudio.isPlaying() && ClientAudio.ENGINE.capturing(), "not playing after consent");
                    shot(mc, "hud-mic");
                    mc.setScreen(new AudioSettingsScreen(null));
                    wait = 15;
                }
                case 6 -> {
                    shot(mc, "settings-mic");
                    mc.setScreen(null);
                    ClientAudio.stop();
                    wait = 20;
                }
                default -> {
                    check(!ClientAudio.ENGINE.capturing(), "indicator still on after stopping");
                    LOG.info("[rc-test] consent ok");
                    done = true;
                }
            }
        } catch (IllegalStateException e) {
            LOG.error("[rc-test] consent FAILED at step {}: {}", step - 1, e.getMessage());
            ClientConfig.MIC_CONSENT.set(true);
            done = true;
        }
        return done;
    }

    private static void hands(Minecraft mc) {   // 只改客户端
        var inv = mc.player.getInventory();
        inv.setItem(inv.selected, new ItemStack(ModRegistry.PICK.get()));
        ItemStack g = new ItemStack(ModRegistry.GUITAR_ST.get());
        g.set(ModRegistry.STRINGS.get(), 3600);
        inv.offhand.set(0, g);
    }

    private static void press(Minecraft mc, String key) {
        String want = Component.translatable(key).getString();
        for (var c : mc.screen.children()) {
            if (c instanceof Button b && b.getMessage().getString().equals(want)) { b.onPress(); return; }
        }
        throw new IllegalStateException("no button " + key);
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, "smoke-" + name + ".png", mc.getMainRenderTarget(), m -> { });
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException(what);
    }
}
