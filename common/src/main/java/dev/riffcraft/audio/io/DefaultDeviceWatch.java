package dev.riffcraft.audio.io;

/** 玩家没选具体设备（用系统默认）时，系统默认设备变了就重新打开，跟随新的默认设备（例如插拔耳机）。 */
public final class DefaultDeviceWatch {
    private DefaultDeviceWatch() {}

    public static boolean shouldReopen(String selectedName, int openedId, int currentDefaultId) {
        return selectedName.isEmpty() && currentDefaultId != 0 && currentDefaultId != openedId;
    }
}
