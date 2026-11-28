package dev.riffcraft.signal;

import java.util.*;

/**
 * 信号路径解析：从吉他（或配对的无线接收器）出发，沿"输出 → 输入"的线走到箱头。纯逻辑。
 * 每个节点最多一条出线（一个输出插口只能插一根线）。
 */
public final class SignalGraph {
    private SignalGraph() {}

    public enum NodeKind { GUITAR, RECEIVER, PEDAL, BOARD, AMP }

    public record Node(NodeKind kind, long id) {}

    /** from 的输出 → to 的输入。 */
    public record Edge(Node from, Node to) {}

    public enum Reason { NO_CABLE_FROM_GUITAR, DEAD_END, LOOP, NO_AMP, WIRELESS_OUT_OF_RANGE }

    public sealed interface Result permits Ok, Broken {}

    /** path：吉他/接收器之后、箱头之前的设备（按信号顺序）。 */
    public record Ok(List<Node> path, Node amp) implements Result {}

    public record Broken(Reason reason, Node at) implements Result {}

    public static Result resolve(Node guitar, Collection<Edge> edges, Optional<Node> pairedReceiver, boolean receiverInRange) {
        Map<Node, Node> next = new HashMap<>();
        for (Edge e : edges) next.putIfAbsent(e.from(), e.to());

        Node cur;
        if (next.containsKey(guitar)) {
            cur = next.get(guitar);
        } else if (pairedReceiver.isPresent()) {
            Node r = pairedReceiver.get();
            if (!receiverInRange) return new Broken(Reason.WIRELESS_OUT_OF_RANGE, r);
            if (!next.containsKey(r)) return new Broken(Reason.DEAD_END, r);
            cur = next.get(r);
        } else {
            return new Broken(Reason.NO_CABLE_FROM_GUITAR, guitar);
        }

        List<Node> path = new ArrayList<>();
        Set<Node> seen = new HashSet<>();
        while (true) {
            if (cur.kind() == NodeKind.AMP) return new Ok(List.copyOf(path), cur);
            if (!seen.add(cur) || cur.kind() == NodeKind.GUITAR) return new Broken(Reason.LOOP, cur);
            path.add(cur);
            Node n = next.get(cur);
            if (n == null) return new Broken(Reason.DEAD_END, cur);
            cur = n;
        }
    }
}
