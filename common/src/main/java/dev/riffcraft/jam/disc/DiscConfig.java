package dev.riffcraft.jam.disc;

import dev.riffcraft.ServerConfig;

/** 导入的服务器设置（discs.*）。每次取值都读最新设置，改完不用重启。 */
public record DiscConfig(boolean importEnabled, int cooldownSeconds, int perDay) {
    /** 服务器设置的默认值。 */
    public static final DiscConfig DEFAULTS = new DiscConfig(true, 60, 10);

    public static DiscConfig fromConfig() {
        return new DiscConfig(ServerConfig.DISCS_IMPORT_ENABLED.get(), ServerConfig.DISCS_IMPORT_COOLDOWN_SECONDS.get(),
                ServerConfig.DISCS_IMPORTS_PER_DAY.get());
    }
}
