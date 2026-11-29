package dev.riffcraft.api;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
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
    void throwingEntrypointSupplierStillRunsRegistrationAndLogsError() {
        List<String> order = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        var logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger("RiffCraft");
        var appender = new AbstractAppender("addon-bootstrap-test", null, null, true, org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
            @Override public void append(LogEvent e) {
                if (e.getLevel().isMoreSpecificThan(org.apache.logging.log4j.Level.ERROR)) errors.add(e.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        logger.addAppender(appender);
        try {
            AddonBootstrap.run(() -> { throw new IllegalStateException("no entrypoints"); }, () -> order.add("register"));
        } finally {
            logger.removeAppender(appender);
            appender.stop();
        }
        assertEquals(List.of("register"), order);
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains("Could not collect RiffCraft addon entrypoints"), errors.get(0));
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
