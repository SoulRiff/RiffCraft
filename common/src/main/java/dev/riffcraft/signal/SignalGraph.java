package dev.riffcraft.signal;

import java.util.*;

/**
 * 信号路径解析：从吉他（或配对的无线接收器）出发，沿"输出 → 输入"的线走到箱头或录音台。纯逻辑。
 * 每个节点最多一条出线（一个输出插口只能插一根线）。
 */
public final class SignalGraph {
    private SignalGraph() {}

    public enum NodeKind { GUITAR, RECEIVER, PEDAL, BOARD, AMP, DESK }

    public record Node(NodeKind kind, long id) {}

    /** from 的输出 → to 的输入。 */
    public record Edge(Node from, Node to) {}

    public enum Reason { NO_CABLE_FROM_GUITAR, DEAD_END, LOOP, NO_AMP, WIRELESS_OUT_OF_RANGE }

    public sealed interface Result permits Ok, Broken {}

    /**
     * path：吉他/接收器之后、链终点之前的设备（按信号顺序）。amp、desk 至少有一个：
     * 只有 amp = 声音从箱体出来；有 desk = 链终点是录音台（可以没有箱头，即干声直连）。
     */
    public record Ok(List<Node> path, Optional<Node> amp, Optional<Node> desk) implements Result {
        public Ok {
            if (amp.isEmpty() && desk.isEmpty()) throw new IllegalArgumentException("链必须有箱头或录音台");
        }
    }

    public record Broken(Reason reason, Node at) implements Result {}

    public static Result resolve(Node guitar, Collection<Edge> edges, Optional<Node> paired, boolean pairedInRange) {
        Map<Node, Node> next = new HashMap<>();
        for (Edge e : edges) next.putIfAbsent(e.from(), e.to());

        Node cur;
        if (next.containsKey(guitar)) {
            cur = next.get(guitar);
        } else if (paired.isPresent()) {
            Node r = paired.get();
            if (!pairedInRange) return new Broken(Reason.WIRELESS_OUT_OF_RANGE, r);
            // 吉他直接和录音台无线配对：没有箱头，干声进录音台
            if (r.kind() == NodeKind.DESK) return new Ok(List.of(), Optional.empty(), Optional.of(r));
            if (!next.containsKey(r)) return new Broken(Reason.DEAD_END, r);
            cur = next.get(r);
        } else {
            return new Broken(Reason.NO_CABLE_FROM_GUITAR, guitar);
        }

        List<Node> path = new ArrayList<>();
        Set<Node> seen = new HashSet<>();
        while (true) {
            if (cur.kind() == NodeKind.DESK) return new Ok(List.copyOf(path), Optional.empty(), Optional.of(cur));
            if (cur.kind() == NodeKind.AMP) {
                // 箱头 / 二合一的线路输出接着录音台：链终点是录音台，否则就在箱头结束
                Node after = next.get(cur);
                Optional<Node> desk = after != null && after.kind() == NodeKind.DESK ? Optional.of(after) : Optional.empty();
                return new Ok(List.copyOf(path), Optional.of(cur), desk);
            }
            if (!seen.add(cur) || cur.kind() == NodeKind.GUITAR) return new Broken(Reason.LOOP, cur);
            path.add(cur);
            Node n = next.get(cur);
            if (n == null) return new Broken(Reason.DEAD_END, cur);
            cur = n;
        }
    }
}
