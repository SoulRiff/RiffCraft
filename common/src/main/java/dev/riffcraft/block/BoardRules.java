package dev.riffcraft.block;

/** 右键效果器板时做什么（纯逻辑）。 */
public final class BoardRules {
    private BoardRules() {}

    public enum Click { TOGGLE, KNOBS, BOARD_MENU }

    /** 点在效果器上：普通右键 = 踩开关，潜行右键 = 调这个效果器的旋钮；点在空位或边框 = 打开效果器板界面。 */
    public static Click click(boolean sneaking, boolean onPedal) {
        if (!onPedal) return Click.BOARD_MENU;
        return sneaking ? Click.KNOBS : Click.TOGGLE;
    }
}
