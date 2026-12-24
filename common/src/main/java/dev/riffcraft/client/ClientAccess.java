package dev.riffcraft.client;

import dev.riffcraft.client.screen.AmpScreen;
import dev.riffcraft.client.screen.PedalScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;

/** 通用代码调用客户端功能的唯一入口（只在 level.isClientSide 时调用）。 */
public final class ClientAccess {
    private ClientAccess() {}

    public static void togglePlaying() { ClientAudio.toggle(); }

    public static void openAmpScreen(BlockPos pos) { Minecraft.getInstance().setScreen(new AmpScreen(pos)); }

    public static void openPedalScreen(InteractionHand hand) { Minecraft.getInstance().setScreen(new PedalScreen(hand)); }

    public static void openPedalBlockScreen(BlockPos pos) { Minecraft.getInstance().setScreen(new PedalScreen(pos)); }

    /** 录音台操作面板（状态由服务器在右键时单独发来，面板从 DeskStates 实时读）。 */
    public static void openRecordingDesk(BlockPos pos) {
        Minecraft.getInstance().setScreen(new dev.riffcraft.client.screen.RecordingDeskScreen(pos));
    }

    /** 唱机面板（取出唱片、调投影站位）；main 是主格坐标。 */
    public static void openRecordPlayer(BlockPos main) {
        Minecraft.getInstance().setScreen(new dev.riffcraft.client.screen.RecordPlayerScreen(main));
    }

    /** 刻录机界面（导出、标签颜色）；main 是主格坐标。 */
    public static void openDiscBurner(BlockPos main) {
        Minecraft.getInstance().setScreen(new dev.riffcraft.client.screen.DiscBurnerScreen(main));
    }

    /** 效果器板上某个槽位的效果器：调旋钮。 */
    public static void openBoardPedalScreen(BlockPos board, int slot) { Minecraft.getInstance().setScreen(new PedalScreen(board, slot)); }
}
