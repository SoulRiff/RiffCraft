package dev.riffcraft.signal;

/** 按点击位置选插口。纯逻辑。 */
public final class JackPicker {
    private JackPicker() {}

    /** localX：效果器正面朝向玩家时，从玩家视角从左(0)到右(1)。右侧是输入，和真实效果器一致。 */
    public static Jack forPedal(double localX) {
        return localX >= 0.5 ? Jack.IN : Jack.OUT;
    }

    public static Jack forAmp(boolean speakerCable) {
        return speakerCable ? Jack.SPEAKER_OUT : Jack.IN;
    }
}
