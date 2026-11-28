package dev.riffcraft.platform;

import java.nio.file.Path;
import java.util.ServiceLoader;

/** 加载器无关的平台入口；实现由 {@link ServiceLoader} 按 META-INF/services 找到。 */
public interface Platform {
    RegistryHelper registry();

    Network network();

    boolean isClient();

    Path configDir();

    boolean isModLoaded(String id);

    static Platform get() {
        return Holder.INSTANCE;
    }

    final class Holder {
        private static final Platform INSTANCE = ServiceLoader.load(Platform.class).findFirst()
                .orElseThrow(() -> new IllegalStateException("No dev.riffcraft.platform.Platform implementation found"));

        private Holder() {}
    }
}
