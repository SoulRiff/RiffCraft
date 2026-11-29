package dev.riffcraft.platform;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlatformLookupTest {
    private static Platform fake() {
        return (Platform) Proxy.newProxyInstance(Platform.class.getClassLoader(), new Class<?>[]{Platform.class},
                (p, m, a) -> { throw new UnsupportedOperationException(); });
    }

    @Test
    void singleImplementationIsUsed() {
        Platform only = fake();
        assertSame(only, PlatformLookup.select(List.of(only)));
    }

    @Test
    void noImplementationFailsLoudly() {
        assertThrows(IllegalStateException.class, () -> PlatformLookup.select(List.<Platform>of()));
    }

    @Test
    void multipleImplementationsFailLoudlyInsteadOfPickingOne() {
        var e = assertThrows(IllegalStateException.class, () -> PlatformLookup.select(List.of(fake(), fake())));
        assertTrue(e.getMessage().contains("Multiple"), e.getMessage());
    }
}
