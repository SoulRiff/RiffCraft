package dev.riffcraft.api;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AddonBootstrapTest {
    @AfterEach void reset() { RiffCraftApi.clearForTests(); }

    @Test
    void addonsRunBeforeRegistration() {
        List<String> order = new ArrayList<>();
        RiffCraftAddon a = () -> order.add("addon1");
        RiffCraftAddon b = () -> order.add("addon2");
        AddonBootstrap.run(() -> List.of(a, b), () -> order.add("register"));
        assertEquals(List.of("addon1", "addon2", "register"), order);
    }

    @Test
    void failingAddonDoesNotBlockRegistration() {
        List<String> order = new ArrayList<>();
        RiffCraftAddon bad = () -> { throw new IllegalStateException("boom"); };
        RiffCraftAddon good = () -> order.add("good");
        AddonBootstrap.run(() -> List.of(bad, good), () -> order.add("register"));
        assertEquals(List.of("good", "register"), order);
    }

    @Test
    void addAmpBlockAfterSealIsRejectedAndReported() {
        assertTrue(RiffCraftApi.addAmpBlock(() -> null));
        assertEquals(1, RiffCraftApi.extraAmpBlocks().size());
        RiffCraftApi.sealAmpBlocks();
        assertFalse(RiffCraftApi.addAmpBlock(() -> null));
        assertEquals(1, RiffCraftApi.extraAmpBlocks().size());
    }
}
