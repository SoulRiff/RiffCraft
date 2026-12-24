package dev.riffcraft.client.screen;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.audio.io.BluetoothCallMode;
import dev.riffcraft.audio.io.DeviceNames;
import dev.riffcraft.client.ClientAudio;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * K 菜单和设置向导共用的音频控件：设备 / 声道 / 缓冲按钮（按一下换下一个、写配置、引擎在跑就重启），
 * 延迟行的文字和颜色、蓝牙通话模式提示。两个界面用同一套，行为保持一致。
 */
final class AudioControls {
    static final int[] BUFFERS = {64, 128, 256, 512};

    private AudioControls() {}

    static Button inputButton(DeviceList inputs, int x, int y, int w) {
        return Button.builder(inputLabel(inputs), b -> {
            ClientConfig.INPUT_DEVICE.set(inputs.advance());
            b.setMessage(inputLabel(inputs));
            restartIfRunning();
        }).bounds(x, y, w, 20).build();
    }

    static Button outputButton(DeviceList outputs, int x, int y, int w) {
        return Button.builder(outputLabel(outputs), b -> {
            ClientConfig.OUTPUT_DEVICE.set(outputs.advance());
            b.setMessage(outputLabel(outputs));
            restartIfRunning();
        }).bounds(x, y, w, 20).build();
    }

    static Button channelButton(int x, int y, int w) {
        return Button.builder(channelLabel(), b -> {
            ClientConfig.INPUT_CHANNEL.set(1 - ClientConfig.INPUT_CHANNEL.get());
            b.setMessage(channelLabel());
            restartIfRunning();
        }).bounds(x, y, w, 20).build();
    }

    static Button bufferButton(int x, int y, int w) {
        return Button.builder(bufferLabel(), b -> {
            ClientConfig.BUFFER_FRAMES.set(nextBuffer(ClientConfig.BUFFER_FRAMES.get()));
            b.setMessage(bufferLabel());
            restartIfRunning();
        }).bounds(x, y, w, 20).build();
    }

    /** 下一档缓冲（循环）；配置里是不在档位里的值就回到 128。 */
    static int nextBuffer(int cur) {
        for (int i = 0; i < BUFFERS.length; i++) if (BUFFERS[i] == cur) return BUFFERS[(i + 1) % BUFFERS.length];
        return BUFFERS[1];
    }

    /** 引擎在运行就重启（startEngine 内部先 stop 再 start，保证只有一个音频线程）。 */
    static void restartIfRunning() {
        if (ClientAudio.ENGINE.isRunning()) ClientAudio.startEngine();
    }

    static Component deviceName(String d) {
        return d.isEmpty() ? Component.translatable("gui.riffcraft.default_device") : Component.literal(DeviceNames.display(d));
    }

    static Component inputLabel(DeviceList l) { return Component.translatable("gui.riffcraft.device", deviceName(l.selected())); }
    static Component outputLabel(DeviceList l) { return Component.translatable("gui.riffcraft.output_device", deviceName(l.selected())); }
    static Component channelLabel() { return Component.translatable("gui.riffcraft.channel", ClientConfig.INPUT_CHANNEL.get() + 1); }

    static Component bufferLabel() {
        int f = ClientConfig.BUFFER_FRAMES.get();
        return Component.translatable("gui.riffcraft.buffer", f, String.format("%.1f", f / 48.0));
    }

    /** "估算延迟：x ms（后端）"。 */
    static Component latencyText(double ms, String backend) {
        return Component.translatable("gui.riffcraft.latency", String.format("%.1f", ms), backend);
    }

    /** 延迟行的颜色：≤25 ms 绿，≤40 ms 黄，再高红。 */
    static int latencyColor(double ms) {
        return ms <= 25 ? 0x60E060 : ms <= 40 ? 0xE0C040 : 0xE05050;
    }

    /** 选中的（或正在用的）输入/输出是蓝牙耳机的通话模式。 */
    static boolean bluetoothHandsFree(String input, String output) {
        if (BluetoothCallMode.active(input, output)) return true;
        return ClientAudio.ENGINE.isRunning() && ClientAudio.usingBluetoothHandsFree();
    }

    /** 蓝牙耳机通话模式：画一行短提示（居中在 cx）；返回鼠标是否悬停在上面（悬停时调用方显示 {@link #bluetoothTip}）。 */
    static boolean drawBluetoothHint(GuiGraphics g, Font font, int cx, int y, int mouseX, int mouseY) {
        Component bt = Component.translatable("gui.riffcraft.bt_handsfree.short");
        int bw = font.width(bt);
        g.drawCenteredString(font, bt, cx, y, 0xFFFF55);
        return mouseX >= cx - bw / 2 && mouseX < cx + bw / 2 + 1 && mouseY >= y - 1 && mouseY < y + 10;
    }

    /** 蓝牙提示的悬停内容：按平台的完整建议。 */
    static List<FormattedCharSequence> bluetoothTip(Font font) {
        return font.split(Component.translatable(ClientAudio.bluetoothAdviceKey()), 260);
    }
}
