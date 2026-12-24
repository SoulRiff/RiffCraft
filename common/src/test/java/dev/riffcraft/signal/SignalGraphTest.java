package dev.riffcraft.signal;

import dev.riffcraft.signal.SignalGraph.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SignalGraphTest {
    static final Node G = new Node(NodeKind.GUITAR, 1), A = new Node(NodeKind.PEDAL, 10), B = new Node(NodeKind.BOARD, 11),
            C = new Node(NodeKind.AMP, 12), R = new Node(NodeKind.RECEIVER, 13), D = new Node(NodeKind.DESK, 14);

    static Result resolve(List<Edge> edges) { return SignalGraph.resolve(G, edges, Optional.empty(), false); }

    @Test void fullChain() {
        Result r = resolve(List.of(new Edge(G, A), new Edge(A, B), new Edge(B, C)));
        assertEquals(new Ok(List.of(A, B), Optional.of(C), Optional.empty()), r);
    }

    @Test void directToAmp() {
        assertEquals(new Ok(List.of(), Optional.of(C), Optional.empty()), resolve(List.of(new Edge(G, C))));
    }

    @Test void deadEnd() {
        assertEquals(new Broken(Reason.DEAD_END, A), resolve(List.of(new Edge(G, A))));
    }

    @Test void loop() {
        assertEquals(new Broken(Reason.LOOP, A), resolve(List.of(new Edge(G, A), new Edge(A, B), new Edge(B, A))));
    }

    @Test void noCable() {
        assertEquals(new Broken(Reason.NO_CABLE_FROM_GUITAR, G), resolve(List.of()));
    }

    @Test void wirelessInRange() {
        assertEquals(new Ok(List.of(), Optional.of(C), Optional.empty()), SignalGraph.resolve(G, List.of(new Edge(R, C)), Optional.of(R), true));
    }

    @Test void wirelessOutOfRange() {
        assertEquals(new Broken(Reason.WIRELESS_OUT_OF_RANGE, R), SignalGraph.resolve(G, List.of(new Edge(R, C)), Optional.of(R), false));
    }

    @Test void cablePreferredOverWireless() {
        assertEquals(new Ok(List.of(A), Optional.of(C), Optional.empty()), SignalGraph.resolve(G, List.of(new Edge(G, A), new Edge(A, C), new Edge(R, B)), Optional.of(R), true));
    }

    @Test void boardDeadEnd() {
        assertEquals(new Broken(Reason.DEAD_END, B), resolve(List.of(new Edge(G, B))));
    }

    @Test void ampThenDeskViaSpeaker() {
        assertEquals(new Ok(List.of(A), Optional.of(C), Optional.of(D)),
                resolve(List.of(new Edge(G, A), new Edge(A, C), new Edge(C, D))));
    }

    @Test void guitarStraightIntoDesk() {
        assertEquals(new Ok(List.of(), Optional.empty(), Optional.of(D)), resolve(List.of(new Edge(G, D))));
    }

    @Test void wirelessPairedToDesk() {
        assertEquals(new Ok(List.of(), Optional.empty(), Optional.of(D)), SignalGraph.resolve(G, List.of(), Optional.of(D), true));
        assertEquals(new Broken(Reason.WIRELESS_OUT_OF_RANGE, D), SignalGraph.resolve(G, List.of(), Optional.of(D), false));
    }

    @Test void ampWithoutDeskUnchanged() {
        Ok ok = (Ok) resolve(List.of(new Edge(G, C)));
        assertEquals(Optional.of(C), ok.amp());
        assertTrue(ok.desk().isEmpty());
    }

    @Test void pedalIntoDeskKeepsPath() {
        assertEquals(new Ok(List.of(A), Optional.empty(), Optional.of(D)), resolve(List.of(new Edge(G, A), new Edge(A, D))));
    }
}
