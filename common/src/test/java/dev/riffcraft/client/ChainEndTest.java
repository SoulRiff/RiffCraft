package dev.riffcraft.client;

import static org.junit.jupiter.api.Assertions.*;

import dev.riffcraft.signal.SignalGraph.NodeKind;
import dev.riffcraft.signal.SignalGraph;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class ChainEndTest {
    private static final BlockPos A = new BlockPos(1, 64, 2), D = new BlockPos(9, 64, 9);

    private static SignalGraph.Node amp() { return new SignalGraph.Node(NodeKind.AMP, A.asLong()); }
    private static SignalGraph.Node desk() { return new SignalGraph.Node(NodeKind.DESK, D.asLong()); }

    @Test void ampOnlySoundsAtAmp() {
        ChainEnd e = ChainEnd.of(new SignalGraph.Ok(List.of(), Optional.of(amp()), Optional.empty()), 2);
        assertEquals(A, e.soundAt());
        assertTrue(e.desk().isEmpty());
        assertTrue(e.ampSim());
        assertEquals(2, e.cabinets());
    }

    @Test void ampToDeskSoundsAtDesk() {
        ChainEnd e = ChainEnd.of(new SignalGraph.Ok(List.of(), Optional.of(amp()), Optional.of(desk())), 0);
        assertEquals(D, e.soundAt());
        assertEquals(1, e.cabinets());
        assertTrue(e.ampSim());
    }

    @Test void dryRouteHasNoAmp() {
        ChainEnd e = ChainEnd.of(new SignalGraph.Ok(List.of(), Optional.empty(), Optional.of(desk())), 0);
        assertEquals(D, e.soundAt());
        assertFalse(e.ampSim());
        assertTrue(e.amp().isEmpty());
    }
}
