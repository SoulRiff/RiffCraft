package dev.riffcraft.api.event;

import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RiffEventsTest {
    private static GuitarStringWearEvent wear(int amount) {
        return new GuitarStringWearEvent(null, ItemStack.EMPTY, amount);
    }

    @Test
    void listenersRunInRegistrationOrder() {
        List<String> order = new ArrayList<>();
        var ev = new EventHolder<GuitarStringWearEvent>();
        ev.register(e -> order.add("a"));
        ev.register(e -> order.add("b"));
        ev.register(e -> order.add("c"));
        ev.post(wear(1));
        assertEquals(List.of("a", "b", "c"), order);
    }

    @Test
    void cancelIsVisibleToSenderAndLaterListeners() {
        var ev = new EventHolder<GuitarStringWearEvent>();
        boolean[] seenByLater = {false};
        ev.register(e -> e.setCanceled(true));
        ev.register(e -> seenByLater[0] = e.isCanceled());
        var e = wear(1);
        assertFalse(e.isCanceled());
        ev.post(e);
        assertTrue(e.isCanceled());
        assertTrue(seenByLater[0]);
    }

    @Test
    void amountChangeIsSeenBySenderAndClampedAtZero() {
        var ev = new EventHolder<GuitarStringWearEvent>();
        ev.register(e -> e.setAmount(e.getAmount() * 3));
        var e = wear(2);
        ev.post(e);
        assertEquals(6, e.getAmount());
        e.setAmount(-5);
        assertEquals(0, e.getAmount());
    }

    @Test
    void throwingListenerDoesNotStopLaterOnes() {
        var ev = new EventHolder<GuitarStringWearEvent>();
        int[] calls = {0};
        ev.register(e -> { throw new IllegalStateException("addon bug"); });
        ev.register(e -> calls[0]++);
        assertDoesNotThrow(() -> ev.post(wear(1)));
        assertEquals(1, calls[0]);
    }

    @Test
    void publicHoldersAreUsable() {
        int[] seen = {0};
        java.util.function.Consumer<GuitarPlayStateEvent> l = e -> seen[0] = e.getLevel();
        RiffEvents.PLAY_STATE.register(l);
        try {
            RiffEvents.PLAY_STATE.post(new GuitarPlayStateEvent(null, true, 9));
            assertEquals(9, seen[0]);
        } finally {
            RiffEvents.PLAY_STATE.unregister(l);
        }
    }
}
